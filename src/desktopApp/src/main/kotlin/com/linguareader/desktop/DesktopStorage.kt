package com.linguareader.desktop

import com.linguareader.shared.data.BookDataOrphan
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.StorageReport
import com.linguareader.shared.data.StoreUsage
import com.linguareader.shared.data.VocabularyRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

internal class DesktopStorage(
    private val library: LibraryRepository,
    private val vocabulary: VocabularyRepository,
    private val packs: File,
    private val extras: List<BookScopedStore>
) {
    private val profile = library.profiles.dataDir

    suspend fun scan(): StorageReport = withContext(Dispatchers.IO) {
        library.profiles.withSelectedLibrary(profile) { inspect() }
    }

    suspend fun clean(preview: StorageReport): Long = withContext(Dispatchers.IO) {
        library.profiles.withSelectedLibrary(profile) {
            val approved = preview.orphans.map { it.storeId to it.path }.toSet()
            var freed = 0L
            for (orphan in inspect().orphans) {
                if (orphan.storeId to orphan.path !in approved) continue
                // Preflight the entire tree. A link, junction or unreadable child leaves it intact.
                val paths = safeTree(orphan.path) ?: continue
                for (path in paths.asReversed()) {
                    val bytes = if (path.isFile) path.length() else 0L
                    if (Files.deleteIfExists(path.toPath())) freed += bytes
                }
            }
            freed
        }
    }

    private suspend fun inspect(): StorageReport {
        val books = library.loadBooks()
        val roots = listOf(library, vocabulary) + extras
        val usages = roots.map { store -> StoreUsage(store.storeId, store.storageRoots().sumOf(::size)) } +
            StoreUsage("packs", size(packs))
        val orphans = mutableListOf<BookDataOrphan>()
        val booksRoot = library.booksDir
        for (dir in booksRoot.listFiles().orEmpty()) {
            if (!bookId.matches(dir.name) || !plainDirectory(dir)) continue
            // A malformed metadata file or an unknown user file deserves recovery, not removal.
            val items = dir.listFiles() ?: continue
            if (items.isEmpty() || !items.all { generatedRevision(it) }) continue
            orphans += BookDataOrphan(library.storeId, dir, size(dir))
        }
        for (store in extras) {
            for (item in store.orphans(books)) {
                val id = item.name.removeSuffix(".json")
                if (!bookId.matches(id) || File(booksRoot, id).exists()) continue
                if (item.parentFile !in store.storageRoots() || !item.toPath().startsWith(profile.toPath())) continue
                if (safeTree(item) != null) orphans += BookDataOrphan(store.storeId, item, size(item))
            }
        }
        return StorageReport(usages, orphans)
    }

    private fun generatedRevision(file: File): Boolean {
        if (!plainDirectory(file)) return false
        val uuid = revision.matchEntire(file.name)?.groupValues?.get(1) ?: return false
        return runCatching { UUID.fromString(uuid).toString() == uuid }.getOrDefault(false)
    }

    private fun plainDirectory(file: File) = Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS) &&
        file.toPath().toRealPath() == file.absoluteFile.toPath().normalize()

    private fun safeTree(root: File): List<File>? {
        if (!root.exists()) return null
        val entries = mutableListOf<File>()
        return Files.walk(root.toPath()).use { paths ->
            val iter = paths.iterator()
            while (iter.hasNext()) {
                val path = iter.next()
                if (Files.isSymbolicLink(path) || path.toRealPath() != path.toAbsolutePath().normalize()) return null
                entries += path.toFile()
            }
            entries
        }
    }

    private fun size(root: File): Long = safeTree(root)?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    private companion object {
        val bookId = Regex("[0-9a-f]{20}")
        val revision = Regex("lr-body-(?:epub|txt|fb2|docx|pdf)-([0-9a-f-]{36})")
    }
}
