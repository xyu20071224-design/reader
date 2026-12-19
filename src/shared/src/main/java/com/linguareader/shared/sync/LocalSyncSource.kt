package com.linguareader.shared.sync

import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.data.VocabularyRepository

/** Progress and words only; remote deletion never removes a device's book body or any blob/pack. */
class LocalSyncSource(
    private val library: LibraryRepository,
    private val vocabulary: VocabularyRepository,
    private val state: SyncStateStore = library.profiles.activeState()
) : SyncSource {
    override suspend fun snapshot(): List<SyncRecord> {
        val facts = state.readDeletionFacts()
        val live = library.loadBooks().map { SyncPayloadCodec.progressRecord(it) } +
            vocabulary.loadForSync().map { SyncPayloadCodec.savedWordRecord(it) }
        return live.filterNot { DeletionFacts.blocked(it, facts) } + facts
    }
    override suspend fun apply(remote: List<SyncRecord>) {
        val incomingFacts = remote.filter { DeletionFacts.isFact(it) }
        state.retainDeletionFacts(incomingFacts)
        // Replay durable facts too: a crash after saving a fact and before domain cleanup is safe.
        val facts = state.readDeletionFacts()
        for (book in library.loadBooks()) {
            val record = SyncPayloadCodec.progressRecord(book)
            facts.filter { DeletionFacts.blocks(it, record) }.maxByOrNull { it.updatedAt }?.let {
                library.clearProgressFromRemote(book, it.updatedAt)
            }
        }
        vocabulary.updateFromSync { words ->
            // Re-read after acquiring the vocabulary lock. A local delete may have finished
            // while we were waiting for it. Never let an earlier page undo that delete.
            val freshFacts = state.readDeletionFacts()
            val cards = LinkedHashMap<String, SavedWord>(words.size)
            for (word in words) {
                if (freshFacts.isNotEmpty() && DeletionFacts.blocked(SyncPayloadCodec.savedWordRecord(word), freshFacts)) continue
                check(cards.put(word.id, word) == null) { "Duplicate vocabulary record" }
            }
            for (record in remote) {
                // Old unscoped tombstones cannot remove another book's card.
                if (record.collection != SyncCollections.VOCABULARY || record.deletedAt > 0 ||
                    DeletionFacts.blocked(record, freshFacts)) continue
                val incoming = SyncPayloadCodec.syncedWord(record)
                val current = cards[record.id]
                if (current == null) {
                    cards[record.id] = incoming
                    continue
                }
                if (SyncPayloadCodec.versionOf(current) > record.updatedAt || current == incoming) continue
                val merged = ConflictResolver.mergeSavedWord(current, incoming, TieBreak.KEEP_REMOTE)
                // A real union of review/forms is a new edit. Replaying the server value is not.
                cards[record.id] = if (merged == incoming) incoming else {
                    check(record.updatedAt < Long.MAX_VALUE) { "Vocabulary version exhausted" }
                    merged.copy(updatedAt = record.updatedAt + 1)
                }
            }
            cards.values.toList()
        }
        library.applySyncedProgress(remote.filter { it.collection == SyncCollections.PROGRESS }, state)
    }
}
