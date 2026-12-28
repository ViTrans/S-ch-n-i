package com.example.sachnoi

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private val library by lazy { Library(this) }
    private var books: List<Book> = emptyList()

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) addBook { Importer.fromFile(applicationContext, uri) }
    }
    private val askNotification =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).applySystemBarPadding()

        findViewById<Button>(R.id.addFile).setOnClickListener {
            pickFile.launch(arrayOf("application/pdf", "text/plain"))
        }
        findViewById<Button>(R.id.addText).setOnClickListener { showTextDialog() }
        findViewById<Button>(R.id.addLink).setOnClickListener { showLinkDialog("") }

        val list = findViewById<ListView>(R.id.books)
        list.emptyView = findViewById(R.id.empty)
        list.setOnItemClickListener { _, _, position, _ -> open(books[position]) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val book = books[position]
            AlertDialog.Builder(this)
                .setMessage("Xóa \"${book.title}\"?")
                .setPositiveButton("Xóa") { _, _ -> library.delete(book.id); refresh() }
                .setNegativeButton("Hủy", null)
                .show()
            true
        }

        if (Build.VERSION.SDK_INT >= 33) askNotification.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** Nhận link hoặc đoạn chữ được "Chia sẻ" từ trình duyệt. */
    private fun handleShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return
        val link = Regex("https?://\\S+").find(shared)?.value
        if (link != null && shared.length - link.length < 200) showLinkDialog(link)
        else addBook { shared.take(40) to shared }
    }

    private fun refresh() {
        books = library.all()
        val rows = books.map {
            val percent = if (it.total > 0) it.position * 100 / it.total else 0
            "${it.title}\nĐã nghe $percent%"
        }
        findViewById<ListView>(R.id.books).adapter =
            ArrayAdapter(this, android.R.layout.simple_list_item_1, rows)
    }

    private fun open(book: Book) {
        startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_BOOK_ID, book.id))
    }

    private fun addBook(load: () -> Pair<String, String>) {
        val progress = findViewById<ProgressBar>(R.id.progress)
        progress.visibility = View.VISIBLE
        thread {
            val result = runCatching {
                val (title, text) = load()
                library.add(title, text)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                result.onSuccess { refresh(); open(it) }
                    .onFailure { Toast.makeText(this, "Lỗi: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showTextDialog() {
        val title = EditText(this).apply { hint = "Tên" }
        val body = EditText(this).apply {
            hint = "Dán nội dung vào đây"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            maxLines = 10
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(title)
            addView(body)
        }
        AlertDialog.Builder(this).setTitle("Thêm văn bản").setView(box)
            .setPositiveButton("Thêm") { _, _ ->
                val name = title.text.toString()
                val text = body.text.toString()
                addBook { name.ifBlank { text.take(40) } to text }
            }
            .setNegativeButton("Hủy", null).show()
    }

    private fun showLinkDialog(initial: String) {
        val input = EditText(this).apply {
            hint = "https://..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(initial)
        }
        AlertDialog.Builder(this).setTitle("Thêm bài viết từ link").setView(input)
            .setPositiveButton("Tải") { _, _ ->
                var url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    if (!url.startsWith("http")) url = "https://$url"
                    addBook { Importer.fromUrl(url) }
                }
            }
            .setNegativeButton("Hủy", null).show()
    }
}
