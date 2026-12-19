package com.linguareader.shared.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.io.InputStreamReader

/** A malformed byte inside a JSON string must not silently become U+FFFD on the next save. */
fun File.readUtf8Strict(): String =
    InputStreamReader(inputStream(), Charsets.UTF_8.newDecoder()).buffered().use { it.readText() }

// org.json accepts the first document in a stream. A read-modify-write must not discard
// a second document, including one hidden after a raw NUL (treated as EOF on the JVM).
private inline fun <T> parseSingleDocument(text: String, parse: (JSONTokener) -> T): T {
    if ('\u0000' in text) throw IOException("Unexpected NUL in JSON data")
    val tokens = JSONTokener(text)
    val result = parse(tokens)
    while (tokens.more()) {
        if (tokens.next() !in " \t\r\n") throw IOException("Unexpected data after JSON document")
    }
    return result
}

internal fun parseSingleJsonObject(text: String): JSONObject = parseSingleDocument(text) { JSONObject(it) }

fun File.readJsonObjectStrict(): JSONObject = parseSingleJsonObject(readUtf8Strict())

internal fun File.readJsonArrayStrict(): JSONArray = parseSingleDocument(readUtf8Strict()) { JSONArray(it) }

/** Publish a complete UTF-8 file or leave the previous version in place. Callers lock read/modify/write. */
fun writeTextAtomically(file: File, text: String) {
    val target = file.absoluteFile
    val parent = target.parentFile ?: throw IOException("No parent directory")
    if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
        throw IOException("Cannot create storage directory")
    }
    val temp = File.createTempFile("reader-", ".tmp", parent)
    try {
        temp.outputStream().use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        replaceFileAtomically(temp, target)
    } finally {
        temp.delete()
    }
}
