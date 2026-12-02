package com.linguareader.shared.sync

import java.security.MessageDigest

/** Network remains opt-in at the platform caller. Only confirmed/applied versions advance watermarks. */
class SyncCoordinator(
    private val api: SyncApi,
    private val source: SyncSource,
    private val state: SyncStateStore,
    private val secrets: SecretStore,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val engine = SyncEngine(api, state, SyncMerger::merge, clock, refreshLocal = { source.snapshot() })
    fun hasSession(): Boolean = !secrets.get(TOKEN_KEY).isNullOrBlank()
    fun restoreSession(): Boolean {
        val token = secrets.get(TOKEN_KEY)?.takeIf { it.isNotBlank() } ?: return false
        api.setToken(token)
        return true
    }
    suspend fun login(username: String, password: String) {
        val token = api.login(username, password); secrets.put(TOKEN_KEY, token); api.setToken(token)
        invalidateBootstrapCache()
    }
    fun logout() { secrets.remove(TOKEN_KEY); api.setToken(""); invalidateBootstrapCache() }

    /** A missing or expired token is already signed out. Other failures are reported to the UI. */
    suspend fun logoutAndRevoke() {
        try {
            if (restoreSession()) api.revokeSession()
        } catch (error: SyncException) {
            if (error.status != 401) throw error
        } finally {
            logout()
        }
    }
    private fun invalidateBootstrapCache() {
        // This cache is also token-bound. If damaged state cannot be rewritten, it stays intact
        // and cannot match a subsequent session; logging out must still revoke the local token.
        try { state.writeScopedDeletionBootstrap(null) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }
    private fun bootstrapContext(): String = MessageDigest.getInstance("SHA-256")
        .digest((api.endpointIdentity() + "\u0000" + secrets.get(TOKEN_KEY).orEmpty()).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private suspend fun bootstrapDeletionFacts(): Int {
        val context = bootstrapContext()
        val completed = state.readScopedDeletionBootstrap()
        if (completed == context) return 0
        if (completed != null) state.writeScopedDeletionBootstrap(null)
        // Old/missing health capability must not disable ordinary live synchronization.
        val capable = try { api.supportsScopedDeletions() } catch (_: SyncException) { false }
        if (!capable) return 0
        var cursor = 0L; var downloaded = 0; var pages = 0
        do {
            val page = api.pull(cursor)
            if (++pages > 10000 || page.nextSeq < cursor || page.hasMore && page.nextSeq <= cursor ||
                page.records.any { it.serverSeq <= cursor || it.serverSeq > page.nextSeq }) {
                throw SyncException("Invalid deletion bootstrap pagination", 0, SyncErrorKind.SERVER)
            }
            val facts = page.records.filter { DeletionFacts.isFact(it) }
            state.retainDeletionFacts(facts)
            if (facts.isNotEmpty()) source.apply(facts)
            state.markSynced(facts)
            downloaded += facts.size
            cursor = page.nextSeq
        } while (page.hasMore)
        // All pages AND domain writes succeeded. Failure/crash before this atomically saved
        // marker replays from zero next time; normal cursor/outbox/synced are never reset.
        state.writeScopedDeletionBootstrap(context)
        return downloaded
    }
    suspend fun sync(): SyncReport {
        val bootstrapped = bootstrapDeletionFacts()
        val synced = state.readSynced()
        // Do not mark a second/latest snapshot as synced: edits can occur while push is suspended.
        state.enqueue(source.snapshot().filter { it.updatedAt > (synced[it.key] ?: 0L) })
        val result = engine.sync { source.apply(it) }
        return result.copy(downloaded = result.downloaded + bootstrapped)
    }
    companion object { const val TOKEN_KEY = "sync.token" }
}
