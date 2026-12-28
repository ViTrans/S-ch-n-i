package com.example.sachnoi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/** Đọc sách ở nền: tắt màn hình vẫn nghe được, điều khiển từ thông báo và tai nghe. */
class PlaybackService : Service() {

    inner class LocalBinder : Binder() {
        val service get() = this@PlaybackService
    }

    var book: Book? = null
        private set
    var sentences: List<Sentence> = emptyList()
        private set
    var index = 0
        private set
    var playing = false
        private set

    /** Gọi trên luồng chính mỗi khi trạng thái đổi. */
    var onChange: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private val binder = LocalBinder()
    private val main = Handler(Looper.getMainLooper())
    private val library by lazy { Library(this) }
    private val settings by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private lateinit var tts: TextToSpeech
    private var ready = false
    private var generation = 0
    private var resumeAfterFocus = false

    private lateinit var session: MediaSession
    private lateinit var audioManager: AudioManager
    private lateinit var focusRequest: AudioFocusRequest
    private lateinit var wakeLock: PowerManager.WakeLock

    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Rút tai nghe thì tạm dừng.
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    var speed: Float
        get() = settings.getFloat("speed", 1.0f)
        set(value) {
            settings.edit().putFloat("speed", value).apply()
            restartSentence()
        }

    var pitch: Float
        get() = settings.getFloat("pitch", 1.0f)
        set(value) {
            settings.edit().putFloat("pitch", value).apply()
            restartSentence()
        }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(speechAttributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> onFocusChange(change) }, main)
            .build()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sachnoi:playback")

        session = MediaSession(this, "SachNoi").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onSkipToNext() = seek(index + 1)
                override fun onSkipToPrevious() = seek(index - 1)
                override fun onStop() = pause()
            })
            isActive = true
        }

        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(noisyReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, filter)
        }

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Đang đọc sách", NotificationManager.IMPORTANCE_LOW)
        )

        tts = TextToSpeech(this) { status ->
            main.post { onTtsReady(status) }
        }
    }

    private fun onTtsReady(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            onError?.invoke("Máy chưa có công cụ đọc văn bản")
            return
        }
        val result = tts.setLanguage(VIETNAMESE)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            onError?.invoke("Chưa có giọng tiếng Việt. Bấm \"Tải giọng\" để cài.")
        }
        tts.setAudioAttributes(speechAttributes)
        settings.getString("voice", null)?.let { name ->
            vietnameseVoices().firstOrNull { it.name == name }?.let { tts.voice = it }
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {}

            override fun onDone(utteranceId: String) {
                main.post { onUtteranceDone(utteranceId) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) {
                main.post {
                    if (utteranceId.startsWith("$generation:")) {
                        pause()
                        onError?.invoke("Giọng đọc bị lỗi, hãy thử giọng khác")
                    }
                }
            }
        })
        ready = true
        if (playing) speakCurrent()
    }

    fun vietnameseVoices(): List<Voice> =
        runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
            .filter { it.locale.language == "vi" }
            .filterNot { it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedBy { it.name }

    fun setVoice(voice: Voice) {
        settings.edit().putString("voice", voice.name).apply()
        tts.voice = voice
        restartSentence()
    }

    fun load(bookId: String) {
        if (book?.id == bookId) {
            onChange?.invoke()
            return
        }
        pause()
        val loaded = library.find(bookId) ?: return
        book = loaded
        sentences = TextProcessing.split(library.text(bookId))
        index = loaded.position.coerceIn(0, (sentences.size - 1).coerceAtLeast(0))
        notifyChange()
    }

    fun play() {
        if (sentences.isEmpty() || playing) return
        if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        playing = true
        resumeAfterFocus = false
        if (!wakeLock.isHeld) wakeLock.acquire(6 * 60 * 60 * 1000L)
        // Android có thể từ chối chạy nền trong vài trường hợp; không để app bị văng.
        runCatching {
            startForegroundService(Intent(this, PlaybackService::class.java))
            showForeground()
        }
        speakCurrent()
        notifyChange()
    }

    fun pause() {
        resumeAfterFocus = false
        stopPlaying()
    }

    fun toggle() = if (playing) pause() else play()

    fun seek(position: Int) {
        if (sentences.isEmpty()) return
        index = position.coerceIn(0, sentences.lastIndex)
        book?.let { library.setPosition(it.id, index) }
        restartSentence()
        notifyChange()
    }

    private fun stopPlaying(keepForeground: Boolean = false) {
        if (!playing) return
        playing = false
        generation++
        tts.stop()
        if (wakeLock.isHeld) wakeLock.release()
        // Khi chỉ bị gián đoạn (cuộc gọi...), giữ dịch vụ nền để đọc tiếp được.
        if (!keepForeground) stopForeground(STOP_FOREGROUND_DETACH)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        notifyChange()
    }

    private fun restartSentence() {
        if (playing) speakCurrent()
    }

    private fun speakCurrent() {
        if (!ready) return
        generation++
        val sentence = sentences[index]
        tts.setSpeechRate(speed)
        tts.setPitch(pitch)
        tts.speak(sentence.text, TextToSpeech.QUEUE_FLUSH, null, "$generation:s")
        // Nghỉ lấy hơi giống người dẫn podcast.
        val pause = if (sentence.endsParagraph) 700L else 250L
        tts.playSilentUtterance((pause / speed).toLong(), TextToSpeech.QUEUE_ADD, "$generation:pause")
    }

    private fun onUtteranceDone(utteranceId: String) {
        if (!playing || utteranceId != "$generation:pause") return
        if (index >= sentences.lastIndex) {
            index = 0
            book?.let { library.setPosition(it.id, 0) }
            pause()
            return
        }
        index++
        book?.let { library.setPosition(it.id, index) }
        speakCurrent()
        notifyChange()
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> if (playing) {
                stopPlaying(keepForeground = true)
                resumeAfterFocus = true
            }
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeAfterFocus) play()
        }
    }

    private fun notifyChange() {
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(
            PlaybackState.Builder().setActions(actions)
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, speed).build()
        )
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, book?.title ?: "Sách Nói").build()
        )
        if (playing) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        }
        onChange?.invoke()
    }

    private fun showForeground() {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> toggle()
            ACTION_PREVIOUS -> seek(index - 1)
            ACTION_NEXT -> seek(index + 1)
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_BOOK_ID, book?.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        fun action(icon: Int, label: String, name: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(
                this, 0, Intent(this, PlaybackService::class.java).setAction(name),
                PendingIntent.FLAG_IMMUTABLE
            )
        ).build()

        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(book?.title ?: "Sách Nói")
            .setContentText("Câu ${index + 1}/${sentences.size}")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, "Trước", ACTION_PREVIOUS))
            .addAction(
                action(
                    if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (playing) "Dừng" else "Nghe", ACTION_TOGGLE
                )
            )
            .addAction(action(android.R.drawable.ic_media_next, "Sau", ACTION_NEXT))
            .setStyle(
                Notification.MediaStyle().setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    override fun onDestroy() {
        unregisterReceiver(noisyReceiver)
        audioManager.abandonAudioFocusRequest(focusRequest)
        if (wakeLock.isHeld) wakeLock.release()
        tts.shutdown()
        session.release()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_TOGGLE = "toggle"
        private const val ACTION_PREVIOUS = "previous"
        private const val ACTION_NEXT = "next"
        val VIETNAMESE: Locale = Locale("vi", "VN")
    }
}
