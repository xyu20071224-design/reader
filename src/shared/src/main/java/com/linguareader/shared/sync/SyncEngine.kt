package com.linguareader.shared.sync

/** The disk state stays authoritative across network suspension; stale acknowledgements cannot erase edits. */
class SyncEngine(
    private val api: SyncApi,
    private val state: SyncStateStore,
    private val merge: (SyncRecord, SyncRecord, Long) -> SyncRecord,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxConflictRounds: Int = 5,
    private val refreshLocal: suspend () -> List<SyncRecord> = { emptyList() }
) {
    suspend fun sync(applyRemote: suspend (List<SyncRecord>) -> Unit = {}): SyncReport {
        var uploaded = 0
        var unresolved: List<SyncRecord> = emptyList()
        var rounds = 0
        while (state.readOutbox().isNotEmpty()) {
            val batch = state.readOutbox().sortedWith(compareBy<SyncRecord> { !DeletionFacts.isFact(it) }.thenBy { it.updatedAt })
            if (batch.any { DeletionFacts.isFact(it) } && !api.supportsScopedDeletions()) {
                throw SyncException("scoped-deletion-v1 required; durable deletions were not uploaded", 426, SyncErrorKind.SERVER)
            }
            val result = api.push(batch)
            // The user may have edited the repository while the old push was suspended.
            val marks = state.readSynced()
            state.enqueue(refreshLocal().filter { it.updatedAt > (marks[it.key] ?: 0L) })
            // Persist barriers and domain effects before acknowledging or advancing a cursor.
            applyRemote(result.applied + result.conflicts)
            state.retainDeletionFacts((result.applied + result.conflicts).filter { DeletionFacts.isFact(it) })
            state.acknowledge(result.applied)
            state.markSynced(result.applied + result.conflicts)
            uploaded += result.applied.size
            for (remote in result.conflicts) {
                // A scoped fact conflict may have removed an obsolete live record already.
                val local = state.readOutbox().firstOrNull { it.key == remote.key } ?: continue
                val merged = merge(local, remote, clock())
                val remoteWon = merged.updatedAt == remote.updatedAt && merged.deletedAt == remote.deletedAt &&
                    merged.payload.toString() == remote.payload.toString()
                state.resolve(local, if (remoteWon) null else merged)
            }
            if (result.conflicts.isEmpty()) break
            rounds++
            if (rounds >= maxConflictRounds) { unresolved = result.conflicts; break }
        }
        val previousCursor = state.readCursor()
        val backfillProgress = state.needsProgressBackfill()
        var cursor = if (backfillProgress) 0L else previousCursor
        var downloaded = 0
        var pages = 0
        do {
            val page = api.pull(cursor)
            // As in deletion bootstrap, reject an invalid page before applying any effects.
            if (++pages > 10000 || page.nextSeq < cursor || page.hasMore && page.nextSeq == cursor) {
                throw SyncException("Invalid sync pagination", 0, SyncErrorKind.SERVER)
            }
            // Older clients advanced past progress for books they hadn't imported. Replay
            // only those historical positions, plus every ordinary change after the old cursor.
            val records = if (backfillProgress) page.records.filter {
                it.serverSeq > previousCursor || it.collection == SyncCollections.PROGRESS
            } else page.records
            applyRemote(records)
            state.retainDeletionFacts(records.filter { DeletionFacts.isFact(it) })
            state.markSynced(records)
            downloaded += records.size
            cursor = page.nextSeq
            state.writeCursor(cursor)
        } while (page.hasMore)
        if (backfillProgress) state.finishProgressBackfill()
        return SyncReport(uploaded, downloaded, unresolved, maxOf(previousCursor, cursor), state.readOutbox().size)
    }
}
