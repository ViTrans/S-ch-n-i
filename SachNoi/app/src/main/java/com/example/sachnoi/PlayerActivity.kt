package com.example.sachnoi

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageButton
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class PlayerActivity : AppCompatActivity() {
    private var service: PlaybackService? = null
    private var shownBook: String? = null
    private var shownIndex = -1
    private lateinit var list: ListView
    private var adapter: ArrayAdapter<String>? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = (binder as PlaybackService.LocalBinder).service
            service = s
            s.onChange = ::render
            s.onError = { Toast.makeText(this@PlayerActivity, it, Toast.LENGTH_LONG).show() }
            intent.getStringExtra(EXTRA_BOOK_ID)?.let { s.load(it) }
            findViewById<SeekBar>(R.id.speed).progress = toProgress(s.speed)
            findViewById<SeekBar>(R.id.pitch).progress = toProgress(s.pitch)
            render()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        findViewById<View>(R.id.root).applySystemBarPadding()
        list = findViewById(R.id.sentences)
        list.setOnItemClickListener { _, _, position, _ ->
            service?.seek(position)
            service?.play()
        }
        findViewById<ImageButton>(R.id.play).setOnClickListener { service?.toggle() }
        findViewById<ImageButton>(R.id.previous).setOnClickListener { service?.let { it.seek(it.index - 1) } }
        findViewById<ImageButton>(R.id.next).setOnClickListener { service?.let { it.seek(it.index + 1) } }
        findViewById<Button>(R.id.voice).setOnClickListener { chooseVoice() }
        findViewById<Button>(R.id.install).setOnClickListener {
            runCatching { startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
                .onFailure {
                    Toast.makeText(this, "Hãy mở Cài đặt > Chuyển văn bản thành giọng nói", Toast.LENGTH_LONG).show()
                }
        }
        slider(R.id.speed, R.id.speedLabel, "Tốc độ") { service?.speed = it }
        slider(R.id.pitch, R.id.pitchLabel, "Cao độ") { service?.pitch = it }
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, PlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        service?.onChange = null
        service?.onError = null
        service = null
        unbindService(connection)
        super.onStop()
    }

    // Thanh trượt 0..30 tương ứng 0.5x..2.0x
    private fun toValue(progress: Int) = 0.5f + progress * 0.05f
    private fun toProgress(value: Float) = Math.round((value - 0.5f) / 0.05f)

    private fun slider(barId: Int, labelId: Int, name: String, apply: (Float) -> Unit) {
        val label = findViewById<TextView>(labelId)
        findViewById<SeekBar>(barId).setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                label.text = "$name ${"%.2f".format(toValue(progress))}x"
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) = apply(toValue(bar.progress))
        })
    }

    private fun chooseVoice() {
        val s = service ?: return
        val voices = s.vietnameseVoices()
        if (voices.isEmpty()) {
            Toast.makeText(this, "Chưa có giọng tiếng Việt, hãy bấm \"Tải giọng\"", Toast.LENGTH_LONG).show()
            return
        }
        val names = voices.mapIndexed { i, v ->
            "Giọng ${i + 1}" + if (v.isNetworkConnectionRequired) " (cần mạng)" else " (offline)"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Chọn giọng đọc")
            .setItems(names) { _, i ->
                s.setVoice(voices[i])
                s.play()
            }.show()
    }

    private fun render() {
        val s = service ?: return
        val book = s.book ?: return
        if (shownBook != book.id) {
            shownBook = book.id
            shownIndex = -1
            findViewById<TextView>(R.id.title).text = book.title
            adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, s.sentences.map { it.text }) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = super.getView(position, convertView, parent)
                    val current = position == service?.index
                    view.setBackgroundColor(if (current) Color.argb(70, 255, 179, 0) else Color.TRANSPARENT)
                    return view
                }
            }
            list.adapter = adapter
        }
        if (shownIndex != s.index) {
            if (shownIndex == -1) list.setSelection(s.index) else list.smoothScrollToPositionFromTop(s.index, 120)
            shownIndex = s.index
            adapter?.notifyDataSetChanged()
        }
        findViewById<ImageButton>(R.id.play).setImageResource(
            if (s.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
    }

    companion object {
        const val EXTRA_BOOK_ID = "bookId"
    }
}
