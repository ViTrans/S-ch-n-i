package com.example.sachnoi

import java.text.Normalizer

/** Một câu để đọc; endsParagraph dùng để nghỉ lâu hơn giữa các đoạn. */
data class Sentence(val text: String, val endsParagraph: Boolean)

object TextProcessing {
    private const val MAX_LEN = 350
    private val SENTENCE_END = Regex("(?<=[.!?…][\"”’)]?)\\s+")
    private val ABBREVIATION = Regex("(^|\\s)(TP|Tp|TS|ThS|PGS|GS|BS|Mr|Mrs|Dr|[A-ZĐ]|\\d{1,3})\\.$")

    /** Ghép các dòng bị ngắt cứng (thường gặp ở PDF) thành đoạn văn. */
    fun cleanPdf(raw: String): String {
        val lines = raw.lines().map { it.trim() }.filterNot { it.matches(Regex("\\d{1,4}")) }
        val fullWidth = lines.maxOfOrNull { it.length } ?: 0
        val out = StringBuilder()
        for (line in lines) {
            if (line.isEmpty()) {
                out.append("\n\n")
                continue
            }
            out.append(line)
            val paragraphEnd = line.last() in ".!?…:\"”" && line.length < fullWidth * 0.75
            out.append(if (paragraphEnd) "\n\n" else " ")
        }
        return out.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    fun split(text: String): List<Sentence> {
        val result = mutableListOf<Sentence>()
        // PDF tiếng Việt hay lưu dấu dạng tổ hợp, cần chuẩn hóa để máy đọc đúng.
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
        for (paragraph in normalized.split(Regex("\\n\\s*\\n|\\r?\\n"))) {
            val sentences = mutableListOf<String>()
            var pending = ""
            for (part in paragraph.trim().split(SENTENCE_END)) {
                pending = if (pending.isEmpty()) part else "$pending $part"
                if (ABBREVIATION.containsMatchIn(pending)) continue
                sentences.add(pending)
                pending = ""
            }
            if (pending.isNotEmpty()) sentences.add(pending)

            val pieces = sentences.flatMap { shorten(it) }
                .filter { s -> s.any { it.isLetterOrDigit() } }
            pieces.forEachIndexed { i, s -> result.add(Sentence(s, i == pieces.lastIndex)) }
        }
        return result
    }

    /** Cắt câu quá dài tại dấu phẩy hoặc khoảng trắng. */
    private fun shorten(sentence: String): List<String> {
        val out = mutableListOf<String>()
        var rest = sentence.trim()
        while (rest.length > MAX_LEN) {
            var cut = rest.lastIndexOfAny(charArrayOf(',', ';', ':'), MAX_LEN - 1)
            if (cut < MAX_LEN / 3) cut = rest.lastIndexOf(' ', MAX_LEN - 1)
            if (cut <= 0) cut = MAX_LEN - 1
            out.add(rest.substring(0, cut + 1).trim())
            rest = rest.substring(cut + 1).trim()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }
}
