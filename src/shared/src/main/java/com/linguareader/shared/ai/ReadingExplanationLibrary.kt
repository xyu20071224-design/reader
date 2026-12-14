package com.linguareader.shared.ai

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookScopedStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

enum class ReadingExplanationMaterialRole { DESIGNATED, SUPPLEMENTARY }

data class ReadingExplanationMaterial(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val text: String,
    val versionOrLocator: String = "",
    val role: ReadingExplanationMaterialRole = ReadingExplanationMaterialRole.DESIGNATED,
    val selected: Boolean = true,
    val author: String = "",
    /** Optional explicit paragraph selection, zero based in the imported text. */
    val selectedParagraphIndices: List<Int> = emptyList(),
    val sourceKind: String = ReadingExplanationAttribution.INTERPRETER
) {
    init {
        require(sourceKind in listOf(ReadingExplanationAttribution.ORIGINAL,
            ReadingExplanationAttribution.INTERPRETER, ReadingExplanationAttribution.BACKGROUND))
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("text", text)
        .put("sourceKind", sourceKind)
        .put("versionOrLocator", versionOrLocator).put("role", role.name)
        .put("selected", selected).put("author", author).put("selectedParagraphIndices", JSONArray(selectedParagraphIndices))

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationMaterial(
            id = json.getString("id"), name = json.getString("name"), text = json.getString("text"),
            versionOrLocator = json.optString("versionOrLocator"),
            sourceKind = json.optString("sourceKind", ReadingExplanationAttribution.INTERPRETER),
            role = ReadingExplanationMaterialRole.valueOf(json.optString("role", "DESIGNATED")),
            selected = json.optBoolean("selected", true), author = json.optString("author"),
            selectedParagraphIndices = json.optJSONArray("selectedParagraphIndices")?.let { array ->
                (0 until array.length()).map { array.getInt(it) }.filter { it >= 0 }.distinct()
            }.orEmpty()
        )
    }
}

data class ReadingExplanationDefaults(
    val detailLevel: String = "medium",
    val domain: String = ReadingExplanationDomain.CLASSICAL,
    val materialPolicy: String = ReadingExplanationPolicy.MATERIALS_FIRST
) {
    fun toJson(): JSONObject = JSONObject().put("detailLevel", detailLevel).put("domain", domain)
        .put("materialPolicy", materialPolicy)

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationDefaults(
            detailLevel = json.optString("detailLevel", "medium"),
            domain = json.optString("domain", ReadingExplanationDomain.CLASSICAL),
            materialPolicy = json.optString("materialPolicy", ReadingExplanationPolicy.MATERIALS_FIRST)
        )
    }
}

/**
 * User-configured generation settings for one book.
 *
 * Once the reader explicitly saves a choice for a book, every later explanation
 * in that book reuses it without asking again. [configured] lets the UI know
 * whether this book still needs its one-time setup.
 */
data class ReadingExplanationBookSettings(
    val detailLevel: String = "medium",
    val domain: String = ReadingExplanationDomain.CLASSICAL,
    val materialPolicy: String = ReadingExplanationPolicy.MATERIALS_FIRST,
    val providerId: String = "",
    val configured: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().put("detailLevel", detailLevel).put("domain", domain)
        .put("materialPolicy", materialPolicy).put("providerId", providerId).put("configured", configured)

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationBookSettings(
            detailLevel = json.optString("detailLevel", "medium"),
            domain = json.optString("domain", ReadingExplanationDomain.CLASSICAL),
            materialPolicy = json.optString("materialPolicy", ReadingExplanationPolicy.MATERIALS_FIRST),
            providerId = json.optString("providerId", ""),
            configured = json.optBoolean("configured", false)
        )
    }
}

/** Result retains actual source excerpts; materials retain metadata without duplicating full imported texts. */
data class ReadingExplanationRecord(
    val result: ReadingExplanationResult,
    val materials: List<ReadingExplanationMaterial> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("createdAt", createdAt)
        .put("result", result.toJson()).put("materials", JSONArray(materials.map { it.copy(text = "").toJson() }))

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationRecord(
            result = ReadingExplanationResult.fromJson(json.getJSONObject("result")),
            materials = json.optJSONArray("materials").objects().map(ReadingExplanationMaterial::fromJson),
            id = json.getString("id"), createdAt = json.getLong("createdAt")
        )
    }
}

/** Blocking file operations; callers use their IO dispatcher. No Android dependencies. */
class ReadingExplanationStore(private val directory: File) : BookScopedStore {
    // A shared lock also serializes two store instances targeting the same directory.
    private val lock = directory.canonicalPath.intern()
    private val booksDirectory = File(directory, "books")
    private val generations = synchronized(generationMaps) {
        generationMaps.getOrPut(directory.canonicalPath) { mutableMapOf() }
    }
    override val storeId: String = "ai/reading-explanations"
    override fun storageRoots(): List<File> = listOf(booksDirectory)

    fun materials(bookId: String): List<ReadingExplanationMaterial> = synchronized(lock) {
        readBook(bookId).optJSONArray("materials").objects().map(ReadingExplanationMaterial::fromJson)
    }

    fun saveMaterial(bookId: String, material: ReadingExplanationMaterial) = synchronized(lock) {
        require(material.id.isNotBlank() && material.name.isNotBlank() && material.text.isNotBlank())
        val json = readBook(bookId)
        val existing = json.optJSONArray("materials").objects().map(ReadingExplanationMaterial::fromJson)
        val updated = if (existing.any { it.id == material.id }) {
            existing.map { if (it.id == material.id) material else it }
        } else existing + material
        writeBook(bookId, json.put("materials", JSONArray(updated.map { it.toJson() })))
    }

    fun removeMaterial(bookId: String, materialId: String) = synchronized(lock) {
        val json = readBook(bookId)
        val remaining = json.optJSONArray("materials").objects().filter { it.getString("id") != materialId }
        writeBook(bookId, json.put("materials", JSONArray(remaining)))
    }

    /** Latest first, including earlier versions at the exact same anchor. */
    fun history(bookId: String): List<ReadingExplanationRecord> = synchronized(lock) {
        readBook(bookId).optJSONArray("history").objects().map(ReadingExplanationRecord::fromJson)
            .sortedByDescending { it.createdAt }
    }

    fun append(record: ReadingExplanationRecord) = synchronized(lock) {
        val bookId = record.result.anchor.bookId
        val json = readBook(bookId)
        val history = json.optJSONArray("history") ?: JSONArray()
        require(history.objects().none { it.getString("id") == record.id }) { "Duplicate explanation record id" }
        writeBook(bookId, json.put("history", history.put(record.toJson())))
    }

    fun generationToken(bookId: String): Long = synchronized(lock) { generations[bookId] ?: 0L }

    fun appendIfCurrent(record: ReadingExplanationRecord, token: Long): Boolean = synchronized(lock) {
        if (generationToken(record.result.anchor.bookId) != token) false
        else { append(record); true }
    }

    fun defaults(): ReadingExplanationDefaults = synchronized(lock) {
        val file = File(directory, "defaults.json")
        if (!file.exists()) ReadingExplanationDefaults() else ReadingExplanationDefaults.fromJson(readJson(file))
    }

    fun saveDefaults(defaults: ReadingExplanationDefaults) = synchronized(lock) {
        writeJson(File(directory, "defaults.json"), defaults.toJson())
    }

    /**
     * Per-book settings. Books saved before this field existed fall back to the
     * legacy global defaults and remain unconfigured for this book.
     */
    fun bookSettings(bookId: String): ReadingExplanationBookSettings = synchronized(lock) {
        val stored = readBook(bookId).optJSONObject("settings")
        if (stored != null) return@synchronized ReadingExplanationBookSettings.fromJson(stored)
        val fallback = defaults()
        ReadingExplanationBookSettings(
            detailLevel = fallback.detailLevel,
            domain = fallback.domain,
            materialPolicy = fallback.materialPolicy,
            providerId = "",
            configured = false
        )
    }

    fun saveBookSettings(bookId: String, settings: ReadingExplanationBookSettings) = synchronized(lock) {
        val json = readBook(bookId)
        writeBook(bookId, json.put("settings", settings.toJson()))
    }

    override suspend fun deleteBookData(book: Book) = delete(book.id)

    fun delete(bookId: String) = synchronized(lock) {
        generations[bookId] = generationToken(bookId) + 1
        val file = bookFile(bookId)
        if (file.exists()) check(file.delete()) { "Cannot delete explanation data" }
        val backup = File(file.parentFile, "${file.name}.bak")
        if (backup.exists()) check(backup.delete()) { "Cannot delete explanation backup" }
        val temporary = File(file.parentFile, "${file.name}.tmp")
        if (temporary.exists()) check(temporary.delete()) { "Cannot delete explanation temporary data" }
    }

    override fun orphans(books: List<Book>): List<File> = synchronized(lock) {
        val known = books.map { filename(it.id) }.toSet()
        booksDirectory.listFiles().orEmpty().filter { it.name.removeSuffix(".bak").removeSuffix(".tmp") !in known }
    }

    private fun readBook(bookId: String): JSONObject {
        val file = bookFile(bookId)
        val backup = File(file.parentFile, "${file.name}.bak")
        val json = when {
            file.exists() -> readJson(file)
            backup.exists() -> readJson(backup)
            else -> JSONObject().put("schemaVersion", 1).put("bookId", bookId)
        }
        check(json.getString("bookId") == bookId) { "Explanation book mismatch" }
        return json
    }

    private fun writeBook(bookId: String, json: JSONObject) = writeJson(bookFile(bookId), json)
    private fun bookFile(bookId: String): File {
        require(bookId.isNotBlank())
        return File(booksDirectory, filename(bookId))
    }

    private fun filename(bookId: String): String = MessageDigest.getInstance("SHA-256")
        .digest(bookId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) } + ".json"

    private fun readJson(file: File): JSONObject = JSONObject(file.readText(Charsets.UTF_8))

    private fun writeJson(file: File, json: JSONObject) {
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs()) { "Cannot create explanation directory" }
        val temporary = File(file.parentFile, "${file.name}.tmp")
        val backup = File(file.parentFile, "${file.name}.bak")
        temporary.outputStream().use { stream ->
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        if (file.exists()) {
            if (backup.exists()) check(backup.delete()) { "Cannot replace explanation backup" }
            check(file.renameTo(backup)) { "Cannot back up explanation data" }
        }
        if (!temporary.renameTo(file)) {
            if (backup.exists()) backup.renameTo(file)
            error("Cannot commit explanation data")
        }
        if (backup.exists()) check(backup.delete()) { "Cannot remove explanation backup" }
    }

    companion object {
        private val generationMaps = mutableMapOf<String, MutableMap<String, Long>>()
    }
}

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList()
else (0 until length()).map { getJSONObject(it) }
