package com.linguareader.shared.sync

import com.linguareader.shared.importer.DocxImporter
import java.io.File
import java.util.zip.ZipFile

/**
 * 下载回来的云端 blob **没有文件名/扩展名**——服务端 [BlobInfo] 只有 bookId/size/sha256，
 * 而导入器按扩展名分发。因此按内容魔数判格式（纯逻辑、无平台依赖，可直接单测）：
 * `%PDF` → PDF；ZIP 包结构 → DOCX 或 EPUB；含 `<FictionBook` → FB2；其余像文本 → TXT；否则 UNKNOWN。
 */
object BookFormatDetector {

    const val DOCX = "docx"
    const val EPUB = "epub"
    const val PDF = "pdf"
    const val FB2 = "fb2"
    const val TXT = "txt"
    const val UNKNOWN = "unknown"

    private const val SNIFF_BYTES = 8192

    fun detect(file: File): String {
        if (!file.isFile || file.length() == 0L) return UNKNOWN
        val buffer = ByteArray(SNIFF_BYTES)
        val read = file.inputStream().use { input ->
            var total = 0
            while (total < buffer.size) {
                val count = input.read(buffer, total, buffer.size - total)
                if (count <= 0) break
                total += count
            }
            total
        }
        val head = if (read == buffer.size) buffer else buffer.copyOf(read)
        if (!isZip(head)) return detect(head)
        return try {
            ZipFile(file).use { zip ->
                when {
                    DocxImporter.mainPart(zip) != null -> DOCX
                    zip.getEntry("META-INF/container.xml") != null -> EPUB
                    else -> UNKNOWN
                }
            }
        } catch (_: java.io.IOException) {
            UNKNOWN
        }
    }

    fun detect(head: ByteArray): String {
        if (head.isEmpty()) return UNKNOWN
        if (matches(head, "%PDF")) return PDF
        if (isZip(head)) return EPUB
        val utf16 = head.size >= 2 &&
            ((head[0] == 0xff.toByte() && head[1] == 0xfe.toByte()) ||
                (head[0] == 0xfe.toByte() && head[1] == 0xff.toByte()))
        val sample = String(head, if (utf16) Charsets.UTF_16 else Charsets.UTF_8)
        if (sample.contains("<FictionBook", ignoreCase = true)) return FB2
        if (utf16) return if ('\u0000' in sample) UNKNOWN else TXT
        return if (looksLikeText(head)) TXT else UNKNOWN
    }

    private fun matches(bytes: ByteArray, text: String): Boolean {
        if (bytes.size < text.length) return false
        for (index in text.indices) {
            if (bytes[index].toInt() and 0xFF != text[index].code) return false
        }
        return true
    }

    private fun isZip(bytes: ByteArray): Boolean = bytes.size >= 4 &&
        bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
        (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte())

    /** 无 NUL 且控制字符占比 ≤5% → 视为纯文本。 */
    private fun looksLikeText(bytes: ByteArray): Boolean {
        var control = 0
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            if (value == 0) return false
            if (value < 0x09 || (value > 0x0D && value < 0x20)) control++
        }
        return control * 100 <= bytes.size * 5
    }
}
