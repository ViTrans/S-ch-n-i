package com.example.sachnoi

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Book(val id: String, val title: String, var position: Int = 0, var total: Int = 0)

/** Lưu nội dung sách thành file .txt, danh sách và vị trí đang nghe trong SharedPreferences. */
class Library(private val context: Context) {
    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "books").apply { mkdirs() }

    @Synchronized
    fun all(): MutableList<Book> {
        val array = JSONArray(prefs.getString("books", "[]"))
        return MutableList(array.length()) { i ->
            val o = array.getJSONObject(i)
            Book(o.getString("id"), o.getString("title"), o.optInt("position"), o.optInt("total"))
        }
    }

    private fun save(books: List<Book>) {
        val array = JSONArray()
        books.forEach {
            array.put(
                JSONObject().put("id", it.id).put("title", it.title)
                    .put("position", it.position).put("total", it.total)
            )
        }
        prefs.edit().putString("books", array.toString()).apply()
    }

    fun find(id: String) = all().firstOrNull { it.id == id }

    fun text(id: String): String = File(dir, "$id.txt").readText()

    @Synchronized
    fun add(title: String, text: String): Book {
        val total = TextProcessing.split(text).size
        require(total > 0) { "Không tìm thấy chữ nào để đọc" }
        val book = Book(System.currentTimeMillis().toString(), title.ifBlank { "Không tên" }, 0, total)
        File(dir, "${book.id}.txt").writeText(text)
        save(listOf(book) + all())
        return book
    }

    @Synchronized
    fun setPosition(id: String, position: Int) {
        val books = all()
        books.firstOrNull { it.id == id }?.position = position
        save(books)
    }

    @Synchronized
    fun delete(id: String) {
        File(dir, "$id.txt").delete()
        save(all().filterNot { it.id == id })
    }
}
