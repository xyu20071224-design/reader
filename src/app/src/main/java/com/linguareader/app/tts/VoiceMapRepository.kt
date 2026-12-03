package com.linguareader.app.tts

import android.content.Context
import com.linguareader.app.data.Book
import com.linguareader.app.data.BookScopedStore
import com.linguareader.shared.packs.VoicePackSource
import com.linguareader.shared.sync.SyncProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Owns the per-book [BookVoiceMap] (PLAN-MULTI-VOICE §3.3/§5.3).
 *
 * Storage is `files/voice_maps/<bookId>.json`, written atomically behind a
 * [Mutex] like the other repositories. The mapping is deliberately sticky:
 *
 * - a book keeps its mapping across chapters and sessions;
 * - new characters are assigned incrementally without moving existing ones;
 * - switching engine (different voice library) recomputes everything **except**
 *   the entries the user locked.
 *
 * The character list and the co-occurrence statistics are injected as suspend
 * providers, so this class stays free of AI-layer types and is easy to test.
 */
class VoiceMapRepository(
    context: Context,
    private val charactersProvider: suspend (String) -> List<VoiceCharacter> = { emptyList() },
    private val cooccurrenceProvider: suspend (String) -> Map<Pair<String, String>, Int> =
        { emptyMap() }
) : BookScopedStore {
    private val profiles = SyncProfiles.forFiles(context.applicationContext.filesDir)
    private val mapsDir: File get() = File(profiles.dataDir, "voice_maps")

    suspend fun load(bookId: String): BookVoiceMap? {
        if (bookId.isBlank()) return null
        val file = mapFile(bookId)
        return withContext(Dispatchers.IO) { mutex.withLock { read(file, bookId) } }
    }

    suspend fun contextVoicePrompt(voiceId: String, dataDir: File = profiles.dataDir): String? {
        val bookId = ContextVoiceDesign.bookId(voiceId) ?: return null
        val file = File(File(dataDir, storeId), "$bookId.json")
        return withContext(Dispatchers.IO) {
            mutex.withLock { read(file, bookId)?.contextVoicePrompts?.get(voiceId) }
        }
    }

    /**
     * The mapping to play [bookId] with: loaded, extended for new characters and
     * recomputed when the engine changed. Returns null when the engine offers no
     * voice library at all (D2: 系统语音).
     */
    suspend fun ensureFor(
        bookId: String,
        library: VoiceLibrary,
        narratorLanguages: List<String> = listOf(TtsLanguage.ENGLISH, TtsLanguage.CHINESE),
        reserved: Set<String> = emptySet(),
        observedCharacters: List<VoiceCharacter> = emptyList(),
        preferredNarrators: Map<String, String> = emptyMap()
    ): BookVoiceMap? {
        if (bookId.isBlank()) return null
        val file = mapFile(bookId)
        val available = library.voices.filter { it.available }.map { it.id }.toSet()
        if (library.isEmpty) return PackVoiceSelectionPolicy.effectiveMap(load(bookId), available)
        val characters = charactersProvider(bookId)
        val cooccurrence = if (characters.isEmpty()) emptyMap() else cooccurrenceProvider(bookId)
        val isMiMo = library.engine == "mimo" || library.engine.startsWith("mimo@")
        val designs = if (isMiMo) {
            characters.mapNotNull { character ->
                ContextVoiceDesign.forCharacter(bookId, character)?.let { character.key to it }
            }.toMap()
        } else {
            emptyMap()
        }
        val canonicalKeys = characters.mapTo(mutableSetOf()) { it.key }
        val aliasCandidates = characters
            .flatMap { character -> character.aliases.map { BookVoiceMap.keyOf(it) to character.name } }
            .filter { (key, _) -> key !in canonicalKeys && isNamedSpeaker(key) }
            .groupBy({ it.first }, { it.second })
        val aliases = aliasCandidates
            .mapNotNull { (key, names) -> names.distinct().singleOrNull()?.let { key to it } }
            .toMap()
        val registeredKeys = canonicalKeys + aliasCandidates.keys
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (file != mapFile(bookId)) throw kotlinx.coroutines.CancellationException("Voice map profile changed")
                val existing = read(file, bookId)
                val knownObserved = existing?.observedCharacters.orEmpty()
                val observed = if (isMiMo) {
                    val previous = knownObserved.map { (name, language) -> VoiceCharacter(name, language = language) }
                    (previous + observedCharacters)
                        .filter { it.key !in registeredKeys && isNamedSpeaker(it.key) }
                        .distinctBy { it.key }
                } else {
                    emptyList()
                }
                val previous = existing?.moveAliasLocks(available, characters, aliasCandidates.keys, aliases)
                val assigned = VoiceAssigner.assign(
                    bookId = bookId,
                    characters = characters + observed,
                    library = library,
                    cooccurrence = cooccurrence,
                    existing = previous,
                    narratorLanguages = narratorLanguages,
                    reserved = reserved,
                    preferredNarrators = preferredNarrators,
                    designedVoices = designs.mapValues { it.value.voiceId }
                ).copy(
                    observedCharacters = if (isMiMo) observed.associate { it.name to it.language } else knownObserved,
                    characterAliases = aliases,
                    // An already queued request may still refer to an older revision.
                    contextVoicePrompts = existing?.contextVoicePrompts.orEmpty() +
                        designs.values.associate { it.voiceId to it.prompt },
                    inactiveAliasLocks = previous?.inactiveAliasLocks.orEmpty()
                )
                val persistent = PackVoiceSelectionPolicy.preserveUnavailableIntent(assigned, previous, available)
                if (persistent != existing) store(file, persistent)
                assigned
            }
        }
    }

    private fun BookVoiceMap.moveAliasLocks(
        available: Set<String>,
        characters: List<VoiceCharacter>,
        aliasCandidates: Set<String>,
        aliases: Map<String, String>
    ): BookVoiceMap {
        val inactive = inactiveAliasLocks.toMutableMap()
        for ((name, voice) in characterVoice) {
            val key = BookVoiceMap.keyOf(name)
            if (key in aliasCandidates && isLocked(key)) inactive[key] = voice
        }
        var updated = copy(
            characterVoice = characterVoice.filterKeys { BookVoiceMap.keyOf(it) !in aliasCandidates },
            userLocked = userLocked.filterNot { BookVoiceMap.keyOf(it) in aliasCandidates }.toSet()
        )
        val previousAssignments = characterVoice.entries.associate { BookVoiceMap.keyOf(it.key) to it.value }
        val aliasesByCharacter = aliases.entries.groupBy({ BookVoiceMap.keyOf(it.value) }, { it.key })
        for (character in characters) {
            val key = character.key
            val previousVoice = previousAssignments[key]
            if (previousVoice != null && updated.isLocked(key) &&
                (previousVoice in available || VoicePackSource.isPackVoice(previousVoice))
            ) continue
            val aliasKeys = aliasesByCharacter[key].orEmpty()
            // A returning canonical name recovers its own pin first. Otherwise
            // a merge transfers only a single available voice agreed by its aliases.
            val ownVoice = inactive[key]?.takeIf { it in available }
            val voice = ownVoice ?: aliasKeys.mapNotNull(inactive::get)
                .distinct()
                .singleOrNull()
                ?.takeIf { it in available }
                ?: continue
            updated = updated.lock(character.name, voice)
            inactive.remove(key)
            if (ownVoice == null) aliasKeys.filter { inactive[it] == voice }.forEach { inactive.remove(it) }
        }
        return updated.copy(inactiveAliasLocks = inactive)
    }

    private fun isNamedSpeaker(key: String): Boolean =
        key.isNotBlank() && key != SpeakerRuleTagger.NARRATOR && key != SpeakerRuleTagger.DIALOGUE

    /** Pins one speaker to a voice (user override, never auto-reassigned). */
    suspend fun lock(bookId: String, speaker: String, voiceId: String): BookVoiceMap =
        update(bookId) { (it ?: BookVoiceMap(bookId)).lock(speaker, voiceId) }

    /** Pins the narration voice of one language. */
    suspend fun lockNarrator(bookId: String, language: String, voiceId: String): BookVoiceMap =
        update(bookId) { (it ?: BookVoiceMap(bookId)).lockNarrator(language, voiceId) }

    /** Releases a pin so automatic assignment may move that speaker again. */
    suspend fun unlock(bookId: String, speaker: String): BookVoiceMap =
        update(bookId) { (it ?: BookVoiceMap(bookId)).unlock(speaker) }

    /** Removes a character's pin/mapping (roster entry was deleted). */
    suspend fun removeCharacter(bookId: String, speaker: String): BookVoiceMap =
        update(bookId) { (it ?: BookVoiceMap(bookId)).removeCharacter(speaker) }

    private suspend fun update(
        bookId: String,
        transform: (BookVoiceMap?) -> BookVoiceMap
    ): BookVoiceMap {
        if (bookId.isBlank()) return transform(null)
        val file = mapFile(bookId)
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = read(file, bookId)
                transform(existing).also { changed ->
                    if (changed != (existing ?: BookVoiceMap(bookId))) store(file, changed)
                }
            }
        }
    }

    override val storeId: String = "voice_maps"

    override fun storageRoots(): List<File> = listOf(mapsDir)

    override suspend fun deleteBookData(book: Book) {
        withContext(Dispatchers.IO) { mutex.withLock { delete(book.id) } }
    }

    fun delete(bookId: String) {
        if (bookId.isBlank()) return
        mapFile(bookId).delete()
    }

    private fun read(file: File, bookId: String): BookVoiceMap? {
        if (!file.isFile) return null
        return runCatching { BookVoiceMap.fromJson(JSONObject(file.readText())) }
            .getOrNull()
            ?.copy(bookId = bookId)
    }

    private fun store(file: File, map: BookVoiceMap) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(map.toJson().toString())
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    private fun mapFile(bookId: String): File = File(mapsDir, bookId + ".json")

    private companion object {
        // The settings sheet and playback service use separate repository instances.
        val mutex = Mutex()
    }
}
