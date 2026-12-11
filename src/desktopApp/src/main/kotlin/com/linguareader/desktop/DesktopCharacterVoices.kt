package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.replaceFileAtomically
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale

/** Each profile owns separate files for its books, with independent assignments for each provider. */
internal class DesktopCharacterVoices(private val profileDirectory: () -> File) : BookScopedStore {
    constructor(profileDirectory: File) : this({ profileDirectory })

    override val storeId = "character_voices"
    override fun storageRoots(): List<File> = listOf(File(profileDirectory(), "character-voices"))

    fun assignments(bookId: String, provider: DesktopTtsProvider): Map<String, String> = synchronized(fileLock) {
        val file = checkedFile(bookId)
        val json = runCatching { JSONObject(file.readText()).optJSONObject(provider.name) }.getOrNull()
            ?: return@synchronized emptyMap()
        json.keys().asSequence().associateWith { json.getString(it) }
    }

    fun save(bookId: String, provider: DesktopTtsProvider, assignments: Map<String, String>) = synchronized(fileLock) {
        val values = mutableMapOf<String, String>()
        for ((speaker, voice) in assignments) {
            val name = speaker.normalized()
            if (name.isNotEmpty() && voice.isNotBlank()) values[name] = voice.trim()
        }
        val file = checkedFile(bookId)
        val json = if (file.isFile) JSONObject(file.readText()) else JSONObject()
        if (values.isEmpty()) json.remove(provider.name) else json.put(provider.name, JSONObject(values))
        if (json.isEmpty) {
            Files.deleteIfExists(file.toPath())
        } else {
            val parent = file.parentFile
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建角色音色目录")
            val temp = File.createTempFile("voice-", ".tmp", parent)
            try {
                temp.writeText(json.toString())
                replaceFileAtomically(temp, file)
            } finally {
                temp.delete()
            }
        }
        Unit
    }

    fun voiceForSpeaker(bookId: String, speaker: String, provider: DesktopTtsProvider): String? {
        val voices = assignments(bookId, provider)
        val role = speaker.normalized()
        return voices[role] ?: voices["dialogue"].takeUnless { role == "narrator" }
    }

    override suspend fun deleteBookData(book: Book): Unit = withContext(Dispatchers.IO) {
        synchronized(fileLock) { Files.deleteIfExists(checkedFile(book.id).toPath()) }
    }

    private fun checkedFile(bookId: String): File {
        require(bookId.matches(bookIdPattern)) { "Invalid book ID" }
        val owner = profileDirectory().toPath().let { it.toRealPath() }
        val root = owner.resolve("character-voices")
        if (Files.exists(root) && root.toRealPath() != root) throw IOException("角色音色目录不在当前书库内")
        val path = root.resolve("$bookId.json")
        if (Files.isSymbolicLink(path)) throw IOException("角色音色文件不在当前书库内")
        return path.toFile()
    }

    private fun String.normalized(): String = trim().lowercase(Locale.ROOT)

    private companion object {
        val fileLock = Any()
        val bookIdPattern = Regex("[A-Za-z0-9_-]+")
    }
}
