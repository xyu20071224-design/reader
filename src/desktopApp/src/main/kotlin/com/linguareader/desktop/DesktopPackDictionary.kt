package com.linguareader.desktop

import com.linguareader.shared.data.DictionaryDatabase
import com.linguareader.shared.data.RawDictionaryEntry
import com.linguareader.shared.packs.DictionarySource
import com.linguareader.shared.packs.PackType
import java.io.File

/**
 * Reader receives one stable driver, but each call resolves the current registry.
 * Connections close before returning so Windows can replace/uninstall the payload.
 * A missing/corrupt active payload falls back to the existing desktop default.
 */
class DesktopPackDictionary(
    private val repository: DesktopPackRepository,
    private val defaultFile: () -> File? = { DesktopDictionaryDatabase.resolve(repository.home) }
) : DictionaryDatabase {
    fun available(): Boolean = selectedFile() != null || defaultFile() != null

    internal data class Alternate(val packId: String?, val label: String)

    internal fun alternates(): List<Alternate> = synchronized(repository) {
        val registry = repository.snapshot().registry
        buildList {
            if (registry.activeDictionaryPack() != null && defaultFile() != null) {
                add(Alternate(null, "内置词典"))
            }
            registry.ofType(PackType.DICTIONARY)
                .filter { it.packId != registry.activeDictionary && it.dictionaryFile(repository.packsRoot) != null }
                .forEach { add(Alternate(it.packId, it.nameZh.ifBlank { it.packId })) }
        }
    }

    internal fun alternate(source: Alternate): DictionaryDatabase = object : DictionaryDatabase {
        private fun <T> read(block: (DesktopDictionaryDatabase) -> T): T = synchronized(repository) {
            val file = if (source.packId == null) defaultFile()
            else repository.snapshot().registry.byId(source.packId)?.dictionaryFile(repository.packsRoot)
            checkNotNull(file) { "所选词典不可用" }
            DesktopDictionaryDatabase.open(file).use(block)
        }

        override fun lemmaCandidates(form: String): List<String> = read { it.lemmaCandidates(form) }
        override fun queryEntry(word: String): RawDictionaryEntry? = read { it.queryEntry(word) }
    }

    private fun selectedFile() = DictionarySource.resolve(repository.snapshot().registry, repository.packsRoot)

    private fun <T> query(fallback: T, block: (DesktopDictionaryDatabase) -> T): T = synchronized(repository) {
        val files = listOfNotNull(selectedFile(), defaultFile()).distinctBy { it.absolutePath }
        for (file in files) {
            try { return DesktopDictionaryDatabase.open(file).use(block) }
            catch (_: java.sql.SQLException) { /* Continue to the default dictionary. */ }
        }
        fallback
    }

    override fun lemmaCandidates(form: String): List<String> = query(emptyList()) { it.lemmaCandidates(form) }
    override fun queryEntry(word: String): RawDictionaryEntry? = query(null) { it.queryEntry(word) }
}
