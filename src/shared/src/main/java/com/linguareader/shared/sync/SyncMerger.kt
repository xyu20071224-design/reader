package com.linguareader.shared.sync

import org.json.JSONObject

/**
 * 按集合分派的领域合并（阶段2 提案 §7 / D-03）。
 *
 * 引擎只负责传输与游标，真正的字段级语义在这里；语义本身来自 [ConflictResolver]，
 * 这里是它在「协议记录」层的适配。
 */
object SyncMerger {

    fun merge(local: SyncRecord, remote: SyncRecord, now: Long): SyncRecord {
        require(local.key == remote.key) { "merge requires matching keys: " + local.key + " vs " + remote.key }

        // A delete/live conflict must not mint a new event time and resurrect stale payloads.
        if (local.deletedAt > 0 || remote.deletedAt > 0 || DeletionFacts.isFact(local)) return DeletionFacts.newer(local, remote)

        return when (local.collection) {
            SyncCollections.PROGRESS -> mergeProgress(local, remote, now)
            SyncCollections.VOCABULARY -> mergeVocabulary(local, remote, now)
            SyncCollections.GLOSSARY -> mergeGlossary(local, remote, now)
            SyncCollections.PREFERENCE -> lastWriteWins(local, remote, now)
            else -> lastWriteWins(local, remote, now)
        }
    }

    private fun stamp(local: SyncRecord, remote: SyncRecord, now: Long): Long {
        val latest = maxOf(local.updatedAt, remote.updatedAt, now)
        check(latest < Long.MAX_VALUE) { "Sync version exhausted" }
        return latest + 1
    }

    private fun lastWriteWins(local: SyncRecord, remote: SyncRecord, now: Long): SyncRecord {
        val winner = if (remote.updatedAt > local.updatedAt) remote else local
        return winner.copy(updatedAt = stamp(local, remote, now))
    }

    private fun mergeProgress(local: SyncRecord, remote: SyncRecord, now: Long): SyncRecord {
        // Position is an indivisible LWW vector. A read/sync is not a new position edit.
        return DeletionFacts.newer(local, remote)
    }

    private fun mergeVocabulary(local: SyncRecord, remote: SyncRecord, now: Long): SyncRecord {
        val localWord = runCatching { SyncPayloadCodec.syncedWord(local) }.getOrNull()
        val remoteWord = runCatching { SyncPayloadCodec.syncedWord(remote) }.getOrNull()
        if (localWord == null || remoteWord == null) return lastWriteWins(local, remote, now)
        val merged = ConflictResolver.mergeSavedWord(localWord, remoteWord,
            if (local.updatedAt == remote.updatedAt) TieBreak.KEEP_REMOTE else TieBreak.KEEP_LOCAL)
        if (merged == remoteWord) return remote
        if (merged == localWord && local.updatedAt > remote.updatedAt) return local
        return SyncPayloadCodec.savedWordRecord(merged.copy(updatedAt = stamp(local, remote, now)))
    }

    private fun mergeGlossary(local: SyncRecord, remote: SyncRecord, now: Long): SyncRecord {
        val note = ConflictResolver.mergeText(
            local.payload.optString("note"), local.updatedAt,
            remote.payload.optString("note"), remote.updatedAt
        )
        val winner = if (remote.updatedAt > local.updatedAt) remote else local
        return SyncRecord(
            collection = SyncCollections.GLOSSARY,
            id = local.id,
            updatedAt = stamp(local, remote, now),
            payload = JSONObject(winner.payload.toString()).put("note", note)
        )
    }
}
