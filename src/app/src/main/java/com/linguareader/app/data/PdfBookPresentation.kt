package com.linguareader.app.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.linguareader.shared.importer.PdfTitleResolver
import java.io.File
import kotlin.math.roundToInt

/** All paths are relative to the unpublished generated book, alongside chapter XHTML. */
internal class PdfBookPresentation private constructor(
    val title: String,
    val author: String,
    val coverRelativePath: String?,
    val imagePaths: Map<Int, String>
) {
    internal data class Identity(val title: String, val author: String?, val volume: String? = null)

    companion object {
        private const val MAX_RENDERED_PAGES = 32
        private const val MAX_LONG_SIDE = 1280
        private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024

        fun prepare(source: File, output: File, parsed: ParsedPdf, fallbackTitle: String): PdfBookPresentation {
            val identity = identify(parsed, fallbackTitle)
            val images = renderImages(source, output, renderCandidates(parsed))
            return PdfBookPresentation(identity.title, identity.author.orEmpty(), images[0], images)
        }

        // A single ordinary body line is never sufficient evidence for replacing the filename.
        // Prefer a half-title repeated on a short title page, then an explicit byline.
        internal fun identify(parsed: ParsedPdf, fallbackTitle: String): Identity {
            val author = parsed.author.trim().ifEmpty { null }
            val front = pages(parsed).take(6).mapNotNull { page ->
                val short = page.text.trim().takeIf { it.length in 1..512 } ?: return@mapNotNull null
                short.lines().map { it.trim().replace(whitespace, " ") }.filter(String::isNotEmpty)
            }.toList()
            val detected = repeatedTitle(front) ?: front.firstNotNullOfOrNull(::explicitByline)
            val inferredTitle = detected?.run { if (volume == null) title else "$title (Volume $volume)" }
            val title = PdfTitleResolver.resolve(parsed.title, inferredTitle ?: fallbackTitle)
            val compatible = detected?.takeIf {
                title.equals(it.title, ignoreCase = true) || title.equals(inferredTitle, ignoreCase = true)
            }
            return Identity(title, author ?: compatible?.author)
        }

        private val whitespace = Regex("""\s+""")
        private val volume = Regex("""(?i)\bvol(?:ume|\.)?\s+([ivxlcdm]{1,7}|\d{1,3})$""")
        private val publisher = Regex("""(?i)\b(?:press|publishing|publishers?|university|edition|isbn|copyright)\b""")
        private val joinedImprint = Regex("""\s+\p{Lu}{2,}\s+(?:PRESS|PUBLISHING|PUBLISHERS)\b.*$""")
        private val by = Regex("""(?i)^by\s+""")
        private val person = Regex("""[\p{L}\p{M}.'’\-]+(?: [\p{L}\p{M}.'’\-]+){1,4}""")

        private fun plausibleTitle(value: String): Boolean =
            value.length in 4..140 && ' ' in value && value.count(Char::isLetter) >= 4 &&
                !value.endsWith('.') && !value.contains("intentionally left blank", ignoreCase = true) &&
                !value.contains("contents", ignoreCase = true) && !value.contains("ISBN", ignoreCase = true)

        private fun repeatedTitle(front: List<List<String>>): Identity? {
            for ((index, half) in front.withIndex()) {
                if (half.size > 3) continue
                val title = half.joinToString(" ")
                if (!plausibleTitle(title)) continue
                for (full in front.drop(index + 1)) {
                    val page = full.joinToString(" ")
                    val start = page.indexOf(title, ignoreCase = true)
                    if (start < 0) continue
                    val prefix = page.take(start).trim()
                    val number = volume.find(prefix)?.groupValues?.get(1)?.uppercase()
                    if (prefix.isNotEmpty() && number == null) continue
                    val end = start + title.length
                    if (page.getOrNull(end) != ' ') continue
                    val lines = full.joinToString("\n").drop(end).trim().lines()
                    if (number == null && !publisher.containsMatchIn(page) &&
                        !by.containsMatchIn(page.drop(end).trim())) continue
                    val writer = readAuthor(lines) ?: continue
                    return Identity(title, writer, number)
                }
            }
            return null
        }

        private fun explicitByline(lines: List<String>): Identity? {
            val at = lines.indexOfFirst { it.equals("by", true) || by.containsMatchIn(it) }
            if (at !in 1..3) return null
            val title = lines.take(at).joinToString(" ")
            if (!plausibleTitle(title)) return null
            return Identity(title, readAuthor(lines.drop(at)) ?: return null)
        }

        private fun readAuthor(lines: List<String>): String? {
            val name = lines.map { it.replace(joinedImprint, "") }.takeWhile { !publisher.containsMatchIn(it) }
                .joinToString(" ").replaceFirst(by, "")
            if (!person.matches(name) || name.none(Char::isLetter)) return null
            // PDF small caps may be encoded as all-lowercase text. Keep mixed-case names intact.
            if (name.any(Char::isLowerCase) && name.any(Char::isUpperCase)) return name
            return name.lowercase().split(" ").joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
        }

        private fun pages(parsed: ParsedPdf) = parsed.chapters.asSequence().flatMap { it.pages.asSequence() }

        internal fun renderCandidates(parsed: ParsedPdf): List<Int> =
            pages(parsed).filter { it.index == 0 || it.imageOnly || it.captionOnly }.map { it.index }
                .distinct().take(MAX_RENDERED_PAGES).toList()

        // The original PDF remains available for pages beyond the budget and on unsupported devices.
        private fun renderImages(source: File, output: File, indices: List<Int>): Map<Int, String> {
            val images = mutableMapOf<Int, String>()
            var remaining = MAX_IMAGE_BYTES
            try {
                ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        for (index in indices) {
                            if (remaining <= 0) break
                            val file = File(output, "pdf-page-$index.jpg")
                            try {
                                renderer.openPage(index).use { page -> render(page, file) }
                                val size = file.length()
                                if (size in 1..remaining) {
                                    remaining -= size
                                    images[index] = file.name
                                }
                            } catch (_: Exception) {
                                // A single failed preview must not discard text or other successful pages.
                            } finally {
                                if (index !in images && file.exists()) file.delete()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // PdfRenderer and PDFBox can disagree on whether a document is readable.
            } catch (_: LinkageError) {
                // Some runtimes expose PdfRenderer but lack the native method it calls.
                // Previews are optional: retain the text and the original-page fallback.
            }
            return images
        }

        private fun render(page: PdfRenderer.Page, file: File) {
            val width = page.width
            val height = page.height
            if (width <= 0 || height <= 0) return
            val scale = MAX_LONG_SIDE.toDouble() / maxOf(width, height)
            val image = Bitmap.createBitmap(
                (width * scale).roundToInt().coerceAtLeast(1),
                (height * scale).roundToInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            try {
                image.eraseColor(Color.WHITE)
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                file.outputStream().buffered().use { check(image.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
            } finally {
                image.recycle()
            }
        }
    }
}
