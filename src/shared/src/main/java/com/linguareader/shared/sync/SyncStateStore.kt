package com.linguareader.shared.sync

import com.linguareader.shared.data.BookDeletionPaths
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

interface SyncStateStore {
    fun readCursor(): Long
    fun writeCursor(seq: Long)
    fun readOutbox(): List<SyncRecord>
    fun writeOutbox(records: List<SyncRecord>)
    fun readSynced(): Map<String, Long>
    fun writeSynced(marks: Map<String, Long>)
    fun readDeletionFacts(): List<SyncRecord>
    fun deletionCutoff(bookId: String, bookAddedAt: Long): Long?
    fun recordDeletions(facts: List<SyncRecord>)
    fun retainDeletionFacts(facts: List<SyncRecord>)
    fun enqueue(records: List<SyncRecord>)
    fun acknowledge(records: List<SyncRecord>)
    fun resolve(expected: SyncRecord, replacement: SyncRecord?)
    fun markSynced(records: List<SyncRecord>)
    fun rememberMissingProgress(records: List<SyncRecord>)
    fun pendingProgress(bookId: String): SyncRecord?
    fun forgetProgress(record: SyncRecord)
    fun needsProgressBackfill(): Boolean
    fun finishProgressBackfill()
    fun readScopedDeletionBootstrap(): String?
    fun writeScopedDeletionBootstrap(context: String?)
}

private class State(
    var cursor: Long = 0,
    val outbox: LinkedHashMap<String, SyncRecord> = LinkedHashMap(),
    val synced: LinkedHashMap<String, Long> = LinkedHashMap(),
    val facts: LinkedHashMap<String, SyncRecord> = LinkedHashMap(),
    val missingProgress: MutableMap<String, SyncRecord> = LinkedHashMap(),
    var needsProgressBackfill: Boolean = false,
    val intents: LinkedHashMap<String, Long> = LinkedHashMap(),
    var scopedDeletionBootstrap: String? = null
) {
    fun retain(records: List<SyncRecord>) {
        records.forEach { r -> DeletionFacts.validate(r); facts[r.key] = facts[r.key]?.let { DeletionFacts.newer(it, r) } ?: r }
        outbox.entries.removeAll { DeletionFacts.blocked(it.value, facts.values.toList()) }
        missingProgress.values.removeAll { DeletionFacts.blocked(it, records) }
    }
    fun rememberMissingProgress(records: List<SyncRecord>) {
        val deletionFacts = facts.values.toList()
        for (record in records) {
            require(record.collection == SyncCollections.PROGRESS)
            if (DeletionFacts.blocked(record, deletionFacts)) continue
            val prior = missingProgress[record.id]
            missingProgress[record.id] = prior?.let { DeletionFacts.newer(it, record) } ?: record
        }
    }
    fun forgetProgress(record: SyncRecord) {
        if (missingProgress[record.id]?.toJson()?.toString() == record.toJson().toString()) {
            missingProgress.remove(record.id)
        }
    }
    fun pendingProgress(bookId: String): SyncRecord? =
        missingProgress[bookId]?.takeUnless { DeletionFacts.blocked(it, facts.values.toList()) }
    fun add(records: List<SyncRecord>) {
        for (r in records) {
            val effective = if (DeletionFacts.isFact(r)) { retain(listOf(r)); facts.getValue(r.key) } else r
            if (DeletionFacts.blocked(effective, facts.values.toList())) continue
            outbox[effective.key] = outbox[effective.key]?.let { DeletionFacts.newer(it, effective) } ?: effective
        }
    }
    fun localDelete(records: List<SyncRecord>) {
        retain(records)
        records.forEach { r -> val k = r.payload.getString("bookId") + "/" + r.payload.optLong("bookAddedAt")
            intents[k] = maxOf(intents[k] ?: 0L, r.updatedAt) }
        add(records)
    }
    fun json(): JSONObject = JSONObject().put("version", 1).put("cursor", cursor)
        .put("outbox", SyncRecord.listToJson(outbox.values.toList()))
        .put("synced", JSONObject().apply { synced.forEach { (k, v) -> put(k, v) } })
        .put("deletions", SyncRecord.listToJson(facts.values.toList()))
        .put("missingProgress", SyncRecord.listToJson(missingProgress.values.toList()))
        .put("needsProgressBackfill", needsProgressBackfill)
        .put("intents", JSONObject().apply { intents.forEach { (k, v) -> put(k, v) } })
        .put("scopedDeletionBootstrap", scopedDeletionBootstrap ?: JSONObject.NULL)
}

/** One durable atomic bundle. Existing cursor/outbox/synced files migrate without being removed. */
class FileSyncStateStore(
    private val dir: File,
    private val replaceFile: (File, File) -> Unit = BookDeletionPaths::replaceFileAtomically
) : SyncStateStore {
    private val file = File(dir, "state-v2.json")
    private val lock = locks.computeIfAbsent(file.canonicalPath) { Any() }
    private fun records(json: JSONObject, key: String): List<SyncRecord> {
        val array = json.getJSONArray(key)
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            item.getString("collection"); item.getString("id"); item.getLong("updatedAt"); item.getLong("deletedAt"); item.getJSONObject("payload")
            SyncRecord.fromJson(item).also { r ->
            require(r.collection.isNotBlank() && r.id.isNotBlank() && r.updatedAt >= 0 && r.deletedAt >= 0)
        } }
    }
    private fun read(): State {
        if (!file.exists()) {
            val s = State()
            s.cursor = legacy("cursor.json")?.getLong("cursor") ?: 0L
            legacy("outbox.json")?.let { j -> records(j, "records").forEach { s.outbox[it.key] = it } }
            legacy("synced.json")?.let { j -> for (k in j.keys()) s.synced[k] = j.getLong(k) }
            s.needsProgressBackfill = s.cursor > 0
            return s
        }
        val json = JSONObject(file.readText()); require(json.getInt("version") == 1)
        val s = State(json.getLong("cursor"))
        records(json, "outbox").forEach { s.outbox[it.key] = it }
        val marks = json.getJSONObject("synced"); for (k in marks.keys()) s.synced[k] = marks.getLong(k)
        s.retain(records(json, "deletions"))
        if (json.has("missingProgress")) {
            for (record in records(json, "missingProgress")) {
                require(record.collection == SyncCollections.PROGRESS)
                s.missingProgress[record.id] = record
            }
        }
        s.needsProgressBackfill = json.optBoolean("needsProgressBackfill", !json.has("missingProgress") && s.cursor > 0)
        json.optJSONObject("intents")?.let { j -> for (k in j.keys()) s.intents[k] = j.getLong(k) }
        val bootstrap = json.opt("scopedDeletionBootstrap")
        require(bootstrap == null || bootstrap === JSONObject.NULL || bootstrap is String && bootstrap.matches(Regex("[a-f0-9]{64}")))
        s.scopedDeletionBootstrap = bootstrap as? String
        return s
    }
    private fun legacy(name: String): JSONObject? = File(dir, name).let { if (!it.exists()) null else JSONObject(it.readText()) }
    private fun <T> access(write: Boolean = false, block: (State) -> T): T = synchronized(lock) {
        val state = read(); val answer = block(state)
        if (write) {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw java.io.IOException("Cannot create sync state directory")
            val temp = File.createTempFile("sync-state-", ".tmp", dir)
            try {
                FileOutputStream(temp).use { out -> out.write(state.json().toString().toByteArray(Charsets.UTF_8)); out.fd.sync() }
                replaceFile(temp, file)
            } finally { temp.delete() }
        }
        answer
    }
    override fun readCursor(): Long = access { it.cursor }
    override fun writeCursor(seq: Long) { access(true) { it.cursor = maxOf(it.cursor, seq) } }
    override fun readOutbox(): List<SyncRecord> = access { it.outbox.values.toList() }
    override fun writeOutbox(records: List<SyncRecord>) { access(true) { it.outbox.clear(); it.add(records) } }
    override fun readSynced(): Map<String, Long> = access { it.synced.toMap() }
    override fun writeSynced(marks: Map<String, Long>) { access(true) { it.synced.clear(); it.synced.putAll(marks) } }
    override fun readDeletionFacts(): List<SyncRecord> = access { it.facts.values.toList() }
    override fun deletionCutoff(bookId: String, bookAddedAt: Long): Long? = access { it.intents["$bookId/$bookAddedAt"] }
    override fun retainDeletionFacts(facts: List<SyncRecord>) { if (facts.isNotEmpty()) access(true) { it.retain(facts) } }
    override fun recordDeletions(facts: List<SyncRecord>) { access(true) { it.localDelete(facts) } }
    override fun enqueue(records: List<SyncRecord>) { if (records.isNotEmpty()) access(true) { it.add(records) } }
    override fun acknowledge(records: List<SyncRecord>) { access(true) { s -> records.forEach { r ->
        val pending = s.outbox[r.key]; if (pending != null && pending.updatedAt <= r.updatedAt) s.outbox.remove(r.key)
    } } }
    override fun resolve(expected: SyncRecord, replacement: SyncRecord?) { access(true) { s ->
        if (s.outbox[expected.key]?.toJson()?.toString() == expected.toJson().toString()) {
            s.outbox.remove(expected.key); if (replacement != null) s.add(listOf(replacement))
        }
    } }
    override fun markSynced(records: List<SyncRecord>) { if (records.isNotEmpty()) access(true) { s -> records.forEach { r ->
        s.synced[r.key] = maxOf(s.synced[r.key] ?: 0L, r.updatedAt)
    } } }
    override fun readScopedDeletionBootstrap(): String? = access { it.scopedDeletionBootstrap }
    override fun rememberMissingProgress(records: List<SyncRecord>) {
        if (records.isNotEmpty()) access(true) { it.rememberMissingProgress(records) }
    }
    override fun pendingProgress(bookId: String): SyncRecord? = access { it.pendingProgress(bookId) }
    override fun forgetProgress(record: SyncRecord) { access(true) { it.forgetProgress(record) } }
    override fun needsProgressBackfill(): Boolean = access { it.needsProgressBackfill }
    override fun finishProgressBackfill() { access(true) { it.needsProgressBackfill = false } }
    override fun writeScopedDeletionBootstrap(context: String?) { access(true) { it.scopedDeletionBootstrap = context } }
    companion object { private val locks = ConcurrentHashMap<String, Any>() }
}

class InMemorySyncStateStore : SyncStateStore {
    private val state = State()
    @Synchronized override fun readCursor(): Long = state.cursor
    @Synchronized override fun writeCursor(seq: Long) { state.cursor = maxOf(state.cursor, seq) }
    @Synchronized override fun readOutbox(): List<SyncRecord> = state.outbox.values.toList()
    @Synchronized override fun writeOutbox(records: List<SyncRecord>) { state.outbox.clear(); state.add(records) }
    @Synchronized override fun readSynced(): Map<String, Long> = state.synced.toMap()
    @Synchronized override fun writeSynced(marks: Map<String, Long>) { state.synced.clear(); state.synced.putAll(marks) }
    @Synchronized override fun readDeletionFacts(): List<SyncRecord> = state.facts.values.toList()
    @Synchronized override fun deletionCutoff(bookId: String, bookAddedAt: Long): Long? = state.intents["$bookId/$bookAddedAt"]
    @Synchronized override fun retainDeletionFacts(facts: List<SyncRecord>) { state.retain(facts) }
    @Synchronized override fun recordDeletions(facts: List<SyncRecord>) { state.localDelete(facts) }
    @Synchronized override fun enqueue(records: List<SyncRecord>) { state.add(records) }
    @Synchronized override fun acknowledge(records: List<SyncRecord>) { records.forEach { r ->
        if ((state.outbox[r.key]?.updatedAt ?: Long.MAX_VALUE) <= r.updatedAt) state.outbox.remove(r.key)
    } }
    @Synchronized override fun resolve(expected: SyncRecord, replacement: SyncRecord?) {
        if (state.outbox[expected.key]?.toJson()?.toString() == expected.toJson().toString()) {
            state.outbox.remove(expected.key); if (replacement != null) state.add(listOf(replacement))
        }
    }
    @Synchronized override fun markSynced(records: List<SyncRecord>) { records.forEach { r ->
        state.synced[r.key] = maxOf(state.synced[r.key] ?: 0L, r.updatedAt)
    } }
    @Synchronized override fun readScopedDeletionBootstrap(): String? = state.scopedDeletionBootstrap
    @Synchronized override fun rememberMissingProgress(records: List<SyncRecord>) = state.rememberMissingProgress(records)
    @Synchronized override fun pendingProgress(bookId: String): SyncRecord? = state.pendingProgress(bookId)
    @Synchronized override fun forgetProgress(record: SyncRecord) = state.forgetProgress(record)
    @Synchronized override fun needsProgressBackfill(): Boolean = state.needsProgressBackfill
    @Synchronized override fun finishProgressBackfill() { state.needsProgressBackfill = false }
    @Synchronized override fun writeScopedDeletionBootstrap(context: String?) { state.scopedDeletionBootstrap = context }
}
