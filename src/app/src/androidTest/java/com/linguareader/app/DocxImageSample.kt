package com.linguareader.app

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Repeatable DOCX with 32 distinct 640×360 JPEGs and a second reference to each image. */
internal class DocxImageSample {
    private val pictures = List(32) { index ->
        val random = Random(200L + index)
        val pixels = IntArray(640 * 360) { random.nextInt() or (0xff shl 24) }
        val bitmap = Bitmap.createBitmap(pixels, 640, 360, Bitmap.Config.ARGB_8888)
        try {
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out))
                out.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    fun write(file: File, round: Int) {
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            fun part(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name).apply { time = 1_000_000_000_000L })
                zip.write(bytes)
                zip.closeEntry()
            }
            zip.setComment("reader-format-sample-$round")
            val types = """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
            val paragraphs = (pictures.indices + pictures.indices).joinToString("") { i ->
                """<w:p><w:r><w:drawing><a:blip r:embed="picture$i"/></w:drawing></w:r></w:p>"""
            }
            val doc = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><w:body>$paragraphs</w:body></w:document>"""
            val relationships = pictures.indices.joinToString("") { i ->
                """<Relationship Id="picture$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/$i.jpg"/>"""
            }
            part("[Content_Types].xml", types.toByteArray())
            part("word/document.xml", doc.toByteArray())
            part("word/_rels/document.xml.rels", "<Relationships>$relationships</Relationships>".toByteArray())
            pictures.forEachIndexed { i, image -> part("word/media/$i.jpg", image) }
        }
    }
}
