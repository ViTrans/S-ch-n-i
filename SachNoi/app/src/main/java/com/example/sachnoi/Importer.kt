package com.example.sachnoi

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.jsoup.Jsoup

/** Các hàm này chạy chậm, phải gọi ngoài luồng giao diện. Trả về (tiêu đề, nội dung). */
object Importer {

    fun fromFile(context: Context, uri: Uri): Pair<String, String> {
        val name = displayName(context, uri)
        val isPdf = context.contentResolver.getType(uri) == "application/pdf" ||
            name.endsWith(".pdf", ignoreCase = true)
        val input = context.contentResolver.openInputStream(uri) ?: error("Không mở được file")
        val text = input.use { stream ->
            if (isPdf) {
                PDFBoxResourceLoader.init(context.applicationContext)
                PDDocument.load(stream).use { doc ->
                    val stripper = PDFTextStripper().apply { sortByPosition = true }
                    TextProcessing.cleanPdf(stripper.getText(doc))
                }
            } else {
                decode(stream.readBytes())
            }
        }
        require(text.isNotBlank()) { "File không có chữ (PDF dạng ảnh scan chưa được hỗ trợ)" }
        return name.substringBeforeLast('.') to text
    }

    fun fromUrl(url: String): Pair<String, String> {
        val doc = Jsoup.connect(url).userAgent("Mozilla/5.0 (Android)").timeout(20_000).get()
        doc.select("script, style, nav, header, footer, aside, form, figure, .comment, .related").remove()
        // Chọn khối chứa nhiều chữ trong các thẻ <p> nhất.
        val main = doc.select("p").mapNotNull { it.parent() }.distinct()
            .maxByOrNull { parent -> parent.children().filter { it.tagName() == "p" }.sumOf { it.text().length } }
            ?: error("Không tìm thấy nội dung bài viết")
        val body = main.select("h2, h3, p, li").map { it.text().trim() }
            .filter { it.isNotEmpty() }.joinToString("\n\n")
        val title = doc.selectFirst("h1")?.text()?.ifBlank { null } ?: doc.title()
        require(body.isNotBlank()) { "Không tìm thấy nội dung bài viết" }
        return title to "$title.\n\n$body"
    }

    private fun decode(bytes: ByteArray): String {
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16
            else -> Charsets.UTF_8
        }
        return String(bytes, charset).removePrefix("\uFEFF")
    }

    private fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0) ?: "Sách"
        }
        return "Sách"
    }
}
