package com.linguareader.shared.sync

import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import java.io.File

/** Progress and words only; remote deletion never removes a device's book body or any blob/pack. */
class LocalSyncSource(
    private val library: LibraryRepository,
    private val vocabulary: VocabularyRepository,
    private val state: SyncStateStore = FileSyncStateStore(File(library.booksDir.parentFile, "sync"))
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
        for (word in vocabulary.loadForSync()) {
            vocabulary.updateFromSync(word.id) { current ->
                current?.takeUnless { DeletionFacts.blocked(SyncPayloadCodec.savedWordRecord(it), state.readDeletionFacts()) }
            }
        }
        for (record in remote.filterNot { DeletionFacts.isFact(it) }) {
            when (record.collection) {
                SyncCollections.PROGRESS -> {
                    if (record.deletedAt > 0 || DeletionFacts.blocked(record, state.readDeletionFacts())) continue
                    val book = library.loadBooks().firstOrNull { it.id == record.id } ?: continue
                    val remoteBook = SyncPayloadCodec.bookFromProgress(record)
                    library.saveProgressFromRemote(book, remoteBook.chapterIndex, remoteBook.pageIndex, remoteBook.progress,
                        remoteBook.locusBlockIndex, remoteBook.locusCharOffset, remoteBook.locusAnchor,
                        remoteBook.ttsChapterIndex, remoteBook.ttsSentenceIndex, record.updatedAt,
                        acceptIf = { !DeletionFacts.blocked(record, state.readDeletionFacts()) }, acceptEqual = true)
                }
                SyncCollections.VOCABULARY -> {
                    // Old unscoped global tombstones are not allowed to delete another book's card.
                    if (record.deletedAt > 0) continue
                    val incoming = SyncPayloadCodec.savedWordFrom(record).copy(updatedAt = record.updatedAt)
                    vocabulary.updateFromSync(record.id) { current ->
                        val freshFacts = state.readDeletionFacts()
                        if (DeletionFacts.blocked(record, freshFacts)) current?.takeUnless {
                            DeletionFacts.blocked(SyncPayloadCodec.savedWordRecord(it), freshFacts)
                        } else if (current != null && SyncPayloadCodec.savedWordRecord(current).updatedAt > record.updatedAt) current
                        else if (current == null) incoming else {
                            val merged = ConflictResolver.mergeSavedWord(current, incoming,
                                if (current.updatedAt == incoming.updatedAt) TieBreak.KEEP_REMOTE else TieBreak.KEEP_LOCAL)
                            // A real union of review/forms is a new edit; merely reading remote is not.
                            if (merged.toJson().toString() == incoming.toJson().toString()) incoming
                            else merged.copy(updatedAt = maxOf(current.updatedAt, incoming.updatedAt) + 1)
                        }
                    }
                }
            }
        }
    }
}
