package com.linguareader.shared.sync

import org.json.JSONObject
import java.security.MessageDigest

/** Permanent source-scoped deletion facts; never occupy a global vocabulary/headword key. */
object DeletionFacts {
    const val COLLECTION = SyncCollections.DELETION
    const val CAPABILITY = "scoped-deletion-v1"
    const val UNATTRIBUTED_CAPABILITY = "unattributed-word-deletion-v1"
    // A real source-book directory cannot contain NUL. Older records can have no bookId.
    const val UNATTRIBUTED_WORD_SCOPE = "\u0000"
    fun create(collection: String, id: String, bookId: String, bookAddedAt: Long, at: Long, bookWide: Boolean = false): SyncRecord {
        require(collection == SyncCollections.PROGRESS || collection == SyncCollections.VOCABULARY)
        require(id.isNotBlank() && bookId.isNotBlank() && at > 0)
        require(!bookWide || (collection == SyncCollections.VOCABULARY && id == "*"))
        val digest = MessageDigest.getInstance("SHA-256").digest("$collection/$id\u0000$bookId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return SyncRecord(COLLECTION, digest, at, at, JSONObject().put("collection", collection).put("id", id)
            .put("bookId", bookId).put("bookAddedAt", bookAddedAt).put("bookWide", bookWide))
    }
    fun isFact(record: SyncRecord): Boolean = record.collection == COLLECTION
    fun validate(record: SyncRecord) {
        require(isFact(record) && record.updatedAt > 0 && record.deletedAt == record.updatedAt)
        val p = record.payload
        require(record.id == create(p.getString("collection"), p.getString("id"), p.getString("bookId"),
            p.optLong("bookAddedAt"), record.updatedAt, p.optBoolean("bookWide")).id)
    }
    fun bookId(record: SyncRecord): String = when (record.collection) {
        SyncCollections.PROGRESS -> record.payload.optString("bookId", record.id)
        SyncCollections.VOCABULARY -> record.payload.optString("bookId").ifBlank { UNATTRIBUTED_WORD_SCOPE }
        else -> record.payload.optString("bookId")
    }
    fun applies(fact: SyncRecord, record: SyncRecord): Boolean = isFact(fact) && !isFact(record) &&
        fact.payload.optString("collection") == record.collection && fact.payload.optString("bookId") == bookId(record) &&
        (fact.payload.optString("id") == record.id || fact.payload.optBoolean("bookWide"))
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
