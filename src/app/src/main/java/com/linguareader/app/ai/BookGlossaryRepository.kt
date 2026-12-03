package com.linguareader.app.ai

import com.linguareader.app.data.Book
import com.linguareader.app.data.BookScopedStore
import com.linguareader.app.data.BookProfileFiles
import android.content.Context
import com.linguareader.shared.ai.glossaryTermKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Per-book glossary storage.
 *
 * Kept separate from [BookContextProfile] so regenerating the AI profile never
 * overwrites user-edited entries. Manual entries always win over auto-imported
 * ones during [importFromProfile].
 */
class BookGlossaryRepository(private val context: Context) : BookScopedStore {
    private val files = BookProfileFiles(context)
    private val glossaryDir get() = File(files.root, "ai/glossary").apply { mkdirs() }

    suspend fun load(bookId: String): BookGlossary = withContext(files.io()) {
        mutex.withLock { read(bookId) }
    }

    suspend fun addOrUpdate(
        bookId: String,
        term: String,
        translation: String,
        kind: String? = null
    ): BookGlossary = withContext(files.io()) {
        mutex.withLock {
            val current = read(bookId)
            val cleanTerm = term.trim()
            val key = glossaryTermKey(cleanTerm)
            if (key.isEmpty()) return@withLock current
            val existing = current.entries.firstOrNull { it.key == key }
            val owner = groupGlossaryEntries(current.entries).firstOrNull { group ->
                group.variants.any { it.key == key } ||
                    (existing == null && group.otherNames.any { glossaryTermKey(it) == key })
            }?.main
            val entry = (existing ?: GlossaryEntry(term = cleanTerm)).copy(
                term = existing?.term ?: cleanTerm,
                translation = translation.trim(),
                kind = kind ?: existing?.kind ?: if (owner != null) GlossaryEntry.KIND_CHARACTER_ALIAS else "custom",
                enabled = existing?.enabled ?: owner?.enabled ?: true,
                origin = "manual",
                updatedAt = System.currentTimeMillis(),
                aliasOf = owner?.key ?: existing?.aliasOf
            )
            val updated = current.entries.filterNot { it.key == entry.key } + entry
            val glossary = BookGlossary(bookId, updated)
            write(bookId, glossary)
            glossary
        }
    }

    suspend fun update(bookId: String, entry: GlossaryEntry): BookGlossary =
        withContext(files.io()) {
            mutex.withLock {
                val current = read(bookId)
                val key = entry.key
                val existing = current.entries.firstOrNull { it.key == key } ?: return@withLock current
                val groups = groupGlossaryEntries(current.entries)
                val group = groups.firstOrNull { it.main.key == key }
                val target = if (!entry.aliasOf.isNullOrEmpty() && entry.aliasOf != existing.aliasOf) {
                    groups.firstOrNull {
                        it.main.key == entry.aliasOf && it.main.key != key &&
                            it.canOwnAliases
                    }?.main ?: return@withLock current
                } else {
                    null
                }
                val now = System.currentTimeMillis()
                val variantKeys = group?.variants.orEmpty().mapTo(mutableSetOf()) { it.key }
                val updated = current.entries.map {
                    when {
                        it.key == key -> entry.copy(enabled = target?.enabled ?: entry.enabled, updatedAt = now)
                        it.key in variantKeys && target != null ->
                            it.copy(aliasOf = target.key, enabled = target.enabled, updatedAt = now)
                        it.key in variantKeys && entry.enabled != existing.enabled ->
                            it.copy(enabled = entry.enabled, updatedAt = now)
                        else -> it
                    }
                }
                val glossary = BookGlossary(bookId, updated)
                write(bookId, glossary)
                glossary
            }
        }

    /**
     * 给已有角色加别名：别名会进 LLM 标注的角色表提示词与答案校验
     * （[SpeakerRoster]），让「书中其他称呼」也能命中同一角色。
     * 大小写去重；与名字相同、空白或条目不存在时返回 null/原样。
     */
    suspend fun addAlias(bookId: String, name: String, alias: String): BookGlossary? {
        val clean = alias.trim()
        if (bookId.isBlank() || clean.isEmpty()) return null
        return mutateCharacter(bookId, name) { entry ->
            val key = glossaryTermKey(clean)
            if (key.isEmpty() || key == entry.key || entry.aliases.any { glossaryTermKey(it) == key }) {
                null
            } else {
                entry.copy(aliases = entry.aliases + clean)
            }
        }
    }

    /** 删除角色的一个别名（大小写不敏感）；条目不存在时返回 null。 */
    suspend fun removeAlias(bookId: String, name: String, alias: String): BookGlossary? =
        mutateCharacter(bookId, name) { entry ->
            val key = glossaryTermKey(alias)
            val remaining = entry.aliases.filterNot { glossaryTermKey(it) == key }
            if (remaining.size == entry.aliases.size) null else entry.copy(aliases = remaining)
        }

    /**
     * 对一个角色条目做原地修改的公共骨架：找不到条目返回 null；
     * [mutate] 返回 null 表示无需修改（如重复别名），原数据原样返回。
     */
    private suspend fun mutateCharacter(
        bookId: String,
        name: String,
        mutate: (GlossaryEntry) -> GlossaryEntry?
    ): BookGlossary? = withContext(files.io()) {
        mutex.withLock {
            val current = read(bookId)
            val key = glossaryTermKey(name)
            val existing = current.entries.firstOrNull { it.key == key }
                ?: return@withLock null
            val mutated = mutate(existing)
                ?: return@withLock BookGlossary(bookId, current.entries)
            val updated = mutated.copy(updatedAt = System.currentTimeMillis())
            val glossary = BookGlossary(
                bookId,
                current.entries.filterNot { it.key == key } + updated
            )
            write(bookId, glossary)
            glossary
        }
    }

    /**
     * 多角色面板的「添加角色」：把一个名字以手动条目写进角色表。
     *
     * 手动条目（origin=manual）不会被 [BookGlossary.sanitized] 过滤、不会被
     * 档案重导入覆盖；若同名条目已存在（哪怕是 place/glossary），按用户意图
     * 改判为 character 并保留已有翻译/别名。返回 null 表示名字无效。
     */
    suspend fun addManualCharacter(
        bookId: String,
        name: String,
        gender: String = ""
    ): BookGlossary? {
        if (bookId.isBlank()) return null
        val cleanName = name.trim()
        if (cleanName.isBlank()) return null
        return withContext(files.io()) {
            mutex.withLock {
                val current = read(bookId)
                val key = glossaryTermKey(cleanName)
                val existing = current.entries.firstOrNull { it.key == key }
                val entry = (existing ?: GlossaryEntry(term = cleanName)).copy(
                    term = cleanName,
                    kind = GlossaryEntry.KIND_CHARACTER,
                    origin = "manual",
                    enabled = true,
                    gender = gender.ifBlank { existing?.gender.orEmpty() },
                    updatedAt = System.currentTimeMillis()
                )
                val glossary = BookGlossary(
                    bookId,
                    current.entries.filterNot { it.key == key } + entry
                )
                write(bookId, glossary)
                glossary
            }
        }
    }

    /**
     * 多角色面板「编辑角色」：更新一个角色的 性别/年龄组/风格/重要性。
     * 不存在的条目返回 null；[name] 仅定位用，不改名。
     */
    suspend fun updateCharacter(
        bookId: String,
        name: String,
        gender: String,
        ageGroup: String,
        style: List<String>,
        importance: String
    ): BookGlossary? = mutateCharacter(bookId, name) { entry ->
        entry.copy(
            kind = GlossaryEntry.KIND_CHARACTER,
            gender = gender,
            ageGroup = ageGroup,
            style = style.map(String::trim).filter(String::isNotBlank),
            importance = importance
        )
    }

    suspend fun remove(bookId: String, term: String): BookGlossary =
        withContext(files.io()) {
            mutex.withLock {
                val current = read(bookId)
                val key = glossaryTermKey(term)
                val remaining = current.entries.filterNot { it.key == key }.map {
                    if (it.aliasOf == key) it.copy(aliasOf = "") else it
                }
                val glossary = BookGlossary(bookId, remaining)
                write(bookId, glossary)
                glossary
            }
        }

    /**
     * Imports auto-generated profile terms. Existing manual entries keep their
     * translation; existing auto/local entries gain a translation only when
     * they had none and the profile now provides one.
     * Returns whether the enabled character roster or its profiles changed.
     */
    suspend fun importFromProfile(bookId: String, profile: BookContextProfile): Boolean {
        if (bookId.isBlank()) return false
        return withContext(files.io()) {
            mutex.withLock {
                val current = read(bookId)
                val merged = linkedMapOf<String, GlossaryEntry>()
                current.entries.forEach { merged[it.key] = it }

                fun import(term: ContextTerm, kind: String) {
                    if (term.term.isBlank()) return
                    val entry = GlossaryEntry(
                        term = term.term,
                        translation = term.translation.trim(),
                        kind = kind,
                        note = term.note,
                        enabled = true,
                        origin = if (term.translation.isBlank()) "local" else "auto",
                        updatedAt = System.currentTimeMillis()
                    )
                    val existing = merged[entry.key]
                    when {
                        existing == null -> merged[entry.key] = entry
                        existing.origin == "manual" -> Unit
                        existing.kind == GlossaryEntry.KIND_CHARACTER_ALIAS && kind == GlossaryEntry.KIND_CHARACTER ->
                            merged[entry.key] = existing.copy(
                                kind = kind,
                                translation = existing.translation.ifBlank { entry.translation },
                                updatedAt = entry.updatedAt
                            )
                        profile.source != "local" && existing.category == GlossaryCategory.UNCLASSIFIED ->
                            merged[entry.key] = existing.copy(
                                kind = kind,
                                note = entry.note,
                                translation = existing.translation.ifBlank { entry.translation },
                                origin = if (entry.translation.isNotBlank()) "auto" else existing.origin,
                                updatedAt = entry.updatedAt
                            )
                        existing.translation.isBlank() && entry.translation.isNotBlank() ->
                            merged[entry.key] = existing.copy(
                                translation = entry.translation,
                                origin = "auto",
                                updatedAt = entry.updatedAt
                            )
                    }
                }

                // B 兜底：凡被 AI 同时归进 places/glossary 的 term，一律不设角色
                // 身份——即使模型也把它列进了 characters（地名/专名误识别过滤）。
                val characterTerms = profile.characters.map { glossaryTermKey(it.term) }.toSet()
                val nonCharacterTerms = buildSet {
                    profile.places.forEach { add(glossaryTermKey(it.term)) }
                    profile.glossary.forEach { add(glossaryTermKey(it.term)) }
                }
                profile.characters.forEach { term ->
                    if (glossaryTermKey(term.term) in nonCharacterTerms) return@forEach
                    import(term, GlossaryEntry.KIND_CHARACTER)
                }
                profile.places.forEach { import(it, "place") }
                profile.glossary.forEach { import(it, "glossary") }

                // Multi-voice M2 (PLAN-MULTI-VOICE §7): the profile also carries
                // voice-facing character attributes (aliases / gender / age /
                // style / importance / spoken language / voice design). They are merged onto the very same
                // character entries, so the roster the speaker tagger validates
                // against is the glossary the user can edit - and manual values
                // are never overwritten.
                profile.characterProfiles.forEach { characterProfile ->
                    val name = characterProfile.name.trim()
                    if (name.isBlank()) return@forEach
                    val key = glossaryTermKey(name)
                    val existing = merged[key]
                    // B 兜底：name 命中地名/专名（places/glossary），不建角色。
                    if (key in nonCharacterTerms) return@forEach
                    // 陌生名字（既不在 characters 列表、也没有既有条目）视为可疑，不建角色；
                    // 有既有条目则允许合并（别名/属性增量合并，不依赖 characters）。
                    if (key !in characterTerms && existing == null) return@forEach
                    // Never re-kind a place/glossary entry into a character.
                    if (existing != null && existing.kind != GlossaryEntry.KIND_CHARACTER) {
                        return@forEach
                    }
                    val base = existing ?: GlossaryEntry(
                        term = name,
                        kind = GlossaryEntry.KIND_CHARACTER,
                        origin = "auto"
                    )
                    val updated = base.mergeProfile(characterProfile)
                    if (updated != existing) {
                        merged[key] = updated.copy(updatedAt = System.currentTimeMillis())
                    }
                }
                mergeLegacyCharacters(merged, profile, characterTerms, nonCharacterTerms)
                val updated = BookGlossary(bookId, merged.values.toList())
                if (updated != current) write(bookId, updated)
                enabledCharacters(current) != enabledCharacters(updated)
            }
        }
    }

    private fun enabledCharacters(glossary: BookGlossary): Map<String, CharacterProfile> =
        glossary.entries.asSequence()
            .filter { it.enabled }
            .mapNotNull { it.characterProfile() }
            .associateBy { it.key }

    /**
     * A previous profile may have imported a spelling that is now explicitly
     * recognized as an alias. Keep any translation under its original spelling
     * for dictionary lookups, without treating it as another speaker.
     */
    private fun mergeLegacyCharacters(
        entries: MutableMap<String, GlossaryEntry>,
        profile: BookContextProfile,
        characterTerms: Set<String>,
        nonCharacterTerms: Set<String>
    ) {
        val canonicalKeys = profile.characterProfiles.map { glossaryTermKey(it.name) }.toSet() + characterTerms
        val currentAliasOwners = profile.characterProfiles
            .flatMap { character ->
                val key = glossaryTermKey(character.name)
                if (key.isNotEmpty() && key !in nonCharacterTerms) {
                    character.aliases.map { glossaryTermKey(it) to key }
                } else {
                    emptyList()
                }
            }
            .groupBy({ it.first }, { it.second })
        val storedAliasOwners = entries.values
            .filter { it.kind == GlossaryEntry.KIND_CHARACTER }
            .flatMap { entry -> entry.aliases.map { glossaryTermKey(it) to entry.key } }
            .groupBy({ it.first }, { it.second })

        currentAliasOwners.forEach { (alias, owners) ->
            if (alias.isBlank() || alias in canonicalKeys || alias in nonCharacterTerms) return@forEach
            val owner = owners.distinct().singleOrNull() ?: return@forEach
            if (storedAliasOwners[alias].orEmpty().any { it != owner && it != alias }) return@forEach
            val canonical = entries[owner]
                ?.takeIf { it.enabled && it.kind == GlossaryEntry.KIND_CHARACTER } ?: return@forEach
            val legacy = entries[alias]?.takeIf {
                it.enabled && it.kind == GlossaryEntry.KIND_CHARACTER && it.aliasOf == null &&
                    (it.origin == "auto" || it.origin == "local")
            } ?: return@forEach

            entries[owner] = canonical.copy(
                aliases = (canonical.aliases + legacy.term + legacy.aliases)
                    .filter { it.isNotBlank() && glossaryTermKey(it) != canonical.key }
                    .distinctBy(::glossaryTermKey),
                note = canonical.note.ifBlank { legacy.note },
                gender = canonical.gender.ifBlank { legacy.gender },
                ageGroup = canonical.ageGroup.ifBlank { legacy.ageGroup },
                style = canonical.style.ifEmpty { legacy.style },
                importance = canonical.importance.ifBlank { legacy.importance },
                language = canonical.language.ifBlank { legacy.language },
                voiceDesign = canonical.voiceDesign.ifBlank { legacy.voiceDesign },
                updatedAt = System.currentTimeMillis()
            )
            if (legacy.translation.isBlank()) entries.remove(alias)
            else entries[alias] = legacy.copy(kind = GlossaryEntry.KIND_CHARACTER_ALIAS)
        }
    }

    override val storeId: String = "ai/glossary"

    override fun storageRoots(): List<File> = listOf(glossaryDir)

    override suspend fun deleteBookData(book: Book) = withContext(files.io(book)) { delete(book.id) }

    fun delete(bookId: String) {
        glossaryFile(bookId).delete()
    }

    private fun read(bookId: String): BookGlossary {
        val file = glossaryFile(bookId)
        if (!file.isFile) return BookGlossary(bookId)
        return runCatching { BookGlossary.fromJson(JSONObject(file.readText())) }
            .getOrDefault(BookGlossary(bookId))
            .sanitized()
    }

    private fun write(bookId: String, glossary: BookGlossary) {
        val file = glossaryFile(bookId)
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(glossary.toJson().toString())
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    private fun glossaryFile(bookId: String): File = File(glossaryDir, "$bookId.json")

    private companion object {
        val mutex = Mutex()
    }
}
