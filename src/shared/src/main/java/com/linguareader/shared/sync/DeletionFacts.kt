package com.linguareader.shared.sync

import org.json.JSONObject

/** Permanent source-scoped deletion facts; never occupy a global vocabulary/headword key. */
object DeletionFacts {
    const val COLLECTION = SyncCollections.DELETION
    const val CAPABILITY = "scoped-deletion-v1"
    const val UNATTRIBUTED_CAPABILITY = "unattributed-word-deletion-v1"
    // A real source-book directory cannot contain NUL. Older records can have no bookId.
    const val UNATTRIBUTED_WORD_SCOPE = "\u0000"
    private fun deletionId(collection: String, id: String, bookId: String, bookWide: Boolean): String {
        require(collection == SyncCollections.PROGRESS || collection == SyncCollections.VOCABULARY)
        require(id.isNotBlank() && bookId.isNotBlank())
        require(!bookWide || (collection == SyncCollections.VOCABULARY && id == "*"))
        return HttpSyncApi.sha256Hex("$collection/$id\u0000$bookId".toByteArray(Charsets.UTF_8))
    }
    fun create(collection: String, id: String, bookId: String, bookAddedAt: Long, at: Long, bookWide: Boolean = false): SyncRecord {
        require(at > 0)
        val digest = deletionId(collection, id, bookId, bookWide)
        return SyncRecord(COLLECTION, digest, at, at, JSONObject().put("collection", collection).put("id", id)
            .put("bookId", bookId).put("bookAddedAt", bookAddedAt).put("bookWide", bookWide))
    }
    fun isFact(record: SyncRecord): Boolean = record.collection == COLLECTION
    fun validate(record: SyncRecord) {
        require(isFact(record) && record.updatedAt > 0 && record.deletedAt == record.updatedAt)
        val p = record.payload
        // The server only accepts a JSON boolean. optBoolean also coerces the string "true".
        val wide = if (p.has("bookWide")) requireNotNull(p.opt("bookWide") as? Boolean) else false
        require(record.id == deletionId(
            requireNotNull(p.opt("collection") as? String),
            requireNotNull(p.opt("id") as? String),
            requireNotNull(p.opt("bookId") as? String),
            wide
        ))
    }
    fun bookId(record: SyncRecord): String = when (record.collection) {
        SyncCollections.PROGRESS -> record.payload.optString("bookId", record.id)
        SyncCollections.VOCABULARY -> record.payload.optString("bookId").ifBlank { UNATTRIBUTED_WORD_SCOPE }
        else -> record.payload.optString("bookId")
    }
    fun applies(fact: SyncRecord, record: SyncRecord): Boolean = isFact(fact) && !isFact(record) &&
        fact.payload.optString("collection") == record.collection && fact.payload.optString("bookId") == bookId(record) &&
        (fact.payload.optString("id") == record.id || fact.payload.opt("bookWide") == true)
    fun blocks(fact: SyncRecord, record: SyncRecord): Boolean = applies(fact, record) && fact.updatedAt >= record.updatedAt
    fun blocked(record: SyncRecord, facts: List<SyncRecord>): Boolean = facts.any { blocks(it, record) }
    fun newer(a: SyncRecord, b: SyncRecord): SyncRecord = when {
        b.updatedAt > a.updatedAt -> b
        a.updatedAt > b.updatedAt -> a
        b.deletedAt > 0 && a.deletedAt == 0L -> b
        a.deletedAt > 0 && b.deletedAt == 0L -> a
        else -> b // Server equal-version facts/records are authoritative; no endless equal-time push.
    }
}
