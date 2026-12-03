package com.linguareader.shared.sync

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookDeletionPaths
import com.linguareader.shared.data.RepositoryFileLocks
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Stable data owner of a device. Editing a server address never changes this selection. */
class SyncProfiles private constructor(private val home: File) {
    private val manifest = File(home, "sync/accounts.json")
    private data class Selection(val original: String?, val active: String?, val legacyUnclaimed: Boolean = false)
    private var selection: Selection? = null
    internal val operations = Mutex()
    internal val deletionLock = Mutex()
    @Volatile internal var sessionRevision = 0L
        private set

    internal fun credentialsChanged() { sessionRevision++ }

    @Synchronized private fun current(): Selection {
        selection?.let { return it }
        val loaded = if (manifest.exists()) {
            val json = JSONObject(manifest.readText())
            fun id(key: String) = json.getString(key).takeIf { it.isNotEmpty() }?.also {
                require(it.matches(Regex("[0-9a-f]{64}"))) { "Invalid sync profile id" }
            }
            Selection(id("original"), id("active"), json.optBoolean("legacyUnclaimed")).also {
                require(if (it.legacyUnclaimed) it.original == null else (it.original == null) == (it.active == null))
            }
        } else Selection(null, null)
        selection = loaded
        return loaded
    }

    /** Legacy settings could have been edited after the last login. They cannot prove who owns the files. */
    @Synchronized internal fun initialize(saved: SyncSettings, hasLegacyToken: () -> Boolean) {
        if (manifest.exists()) return
        val stateFiles = listOf("state-v2.json", "cursor.json", "outbox.json", "synced.json")
        val usedSync = saved.enabled || saved.username.isNotBlank() || saved.serverUrl.isNotBlank() ||
            stateFiles.any { File(manifest.parentFile, it).exists() } || hasLegacyToken()
        persist(Selection(null, null, legacyUnclaimed = usedSync))
    }

    @Synchronized private fun persist(next: Selection) {
        val parent = manifest.parentFile
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) throw IOException("Could not create sync directory")
        val temp = File.createTempFile("accounts-", ".tmp", parent)
        try {
            val json = JSONObject().put("original", next.original.orEmpty()).put("active", next.active.orEmpty())
                .put("legacyUnclaimed", next.legacyUnclaimed)
            FileOutputStream(temp).use { out -> out.write(json.toString().toByteArray(Charsets.UTF_8)); out.fd.sync() }
            BookDeletionPaths.replaceFileAtomically(temp, manifest)
            selection = next
        } finally { temp.delete() }
    }

    internal val activeId: String? get() = current().active
    val canClaimLegacyData: Boolean get() = current().legacyUnclaimed

    /** Original and pre-login data stay at their legacy paths without a copy or a cursor reset. */
    val dataDir: File get() = current().let {
        if (it.active == it.original) home else File(home, "sync/profiles/" + it.active)
    }

    /** Resolve the app-owned library encoded in a Book retained by a reader, player or import. */
    fun dataDirForBook(book: Book): File? {
        val extracted = File(book.extractedDir).canonicalFile
        if (!extracted.startsWith(home)) return null
        // Older importers used books/<id>/content. Identify the library even for a stale/mismatched id;
        // operations that delete files separately validate the exact book directory and generation.
        var directory = extracted.parentFile
        while (directory != null && directory != home) {
            if (directory.name == "books") {
                val owner = directory.parentFile
                if (owner == home || (owner.parentFile == File(home, "sync/profiles") && owner.name.matches(Regex("[0-9a-f]{64}")))) {
                    return owner
                }
            }
            directory = directory.parentFile
        }
        return null
    }

    fun requireActiveBook(book: Book) {
        val owner = dataDirForBook(book)
        if (owner != null && owner != dataDir) throw IOException("Book belongs to a different account")
    }

    /** Keep a local import on the library that requested it while login may change the selection. */
    suspend fun <T> withSelectedLibrary(owner: File, action: suspend () -> T): T = operations.withLock {
        check(dataDir == owner) { "Book belongs to a different account" }
        action()
    }

    fun activeState(): FileSyncStateStore = FileSyncStateStore(File(dataDir, "sync"))
    internal val bookLock = RepositoryFileLocks.forFile(File(home, "books"))
    internal val vocabularyLock = RepositoryFileLocks.forFile(File(home, "vocabulary.json"))

    /** Checked under the session lock before any stored credentials are changed. */
    internal fun checkClaim(id: String) {
        check(canClaimLegacyData) { "旧书库已经有归属" }
        check(!File(home, "sync/profiles/$id").exists()) { "该账号已有本地书库，无法用旧书库覆盖" }
    }

    /** Called after authentication. Serialize with repository writes in deletion's existing lock order. */
    internal suspend fun activate(id: String, claimLegacyData: Boolean = false) = deletionLock.withLock {
        bookLock.withLock {
            vocabularyLock.withLock {
                val previous = current()
                if (previous.active != id || claimLegacyData) {
                    val primary = when {
                        claimLegacyData -> id
                        previous.legacyUnclaimed -> null
                        else -> previous.original ?: id
                    }
                    if (id != primary) {
                        val dir = File(home, "sync/profiles/$id")
                        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Could not create profile directory")
                    }
                    persist(Selection(primary, id, legacyUnclaimed = previous.legacyUnclaimed && !claimLegacyData))
                }
            }
        }
    }

    companion object {
        private val byHome = ConcurrentHashMap<String, SyncProfiles>()
        fun forFiles(filesDir: File): SyncProfiles = byHome.computeIfAbsent(filesDir.canonicalPath) { SyncProfiles(File(it)) }

        fun identity(settings: SyncSettings): String? {
            val server = settings.serverUrl.trim().trimEnd('/')
            val username = settings.username.trim()
            if (server.isEmpty() || username.isEmpty()) return null
            // Keep schemes, ports and case-sensitive deployment paths distinct.
            return HttpSyncApi.sha256Hex((server + "\u0000" + username).toByteArray(Charsets.UTF_8))
        }
    }
}
