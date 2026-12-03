package com.linguareader.shared.sync

import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** Production session boundary shared by Android and desktop, including authenticated blob calls. */
class AccountSyncSession(
    private val profiles: SyncProfiles,
    private val prefs: PreferencesStore,
    private val secrets: SecretStore,
    private val library: LibraryRepository,
    private val vocabulary: VocabularyRepository,
    private val apiFor: (SyncSettings) -> SyncApi = { HttpSyncApi(it.serverUrl.trim(), pinnedCertSha256 = it.pinnedCertSha256) }
) {
    init { profiles.initialize(SyncSettings.load(prefs)) { !secrets.get(SyncCoordinator.TOKEN_KEY).isNullOrBlank() } }

    val activeId: String? get() = profiles.activeId
    val canClaimLegacyData: Boolean get() = profiles.canClaimLegacyData
    private data class Cached(val id: String, val pin: String, val revision: Long, val present: Boolean)
    @Volatile private var cached: Cached? = null

    private fun scoped(id: String) = object : SecretStore {
        override fun get(key: String) = secrets.get("$key.$id")
        override fun put(key: String, value: String) = secrets.put("$key.$id", value)
        override fun remove(key: String) = secrets.remove("$key.$id")
    }

    private fun authenticated(id: String): SyncSettings? =
        prefs.getString("sync.authenticated.$id")?.let { SyncSettings.fromJson(JSONObject(it)) }
            ?.takeIf { SyncProfiles.identity(it) == id }

    private fun matchesPin(settings: SyncSettings, pin: String) =
        HttpSyncApi.normalizeFingerprint(settings.pinnedCertSha256) == pin

    fun hasSession(settings: SyncSettings): Boolean {
        val id = SyncProfiles.identity(settings) ?: return false
        if (id != activeId) return false
        val revision = profiles.sessionRevision
        val pin = HttpSyncApi.normalizeFingerprint(settings.pinnedCertSha256)
        cached?.takeIf { it.id == id && it.pin == pin && it.revision == revision }?.let { return it.present }
        val present = authenticated(id)?.let { matchesPin(it, pin) } == true && !scoped(id).get(SyncCoordinator.TOKEN_KEY).isNullOrBlank()
        cached = Cached(id, pin, revision, present)
        return present
    }

    suspend fun login(settings: SyncSettings, password: String, claimLegacyData: Boolean = false): SyncSettings = profiles.operations.withLock {
        val id = SyncProfiles.identity(settings) ?: throw SyncException("缺少服务器地址或用户名", 401)
        if (claimLegacyData) profiles.checkClaim(id)
        val api = apiFor(settings)
        val token = api.login(settings.username.trim(), password)
        // Authenticate the target before binding any local ownership or credential.
        val store = scoped(id)
        store.put(SyncCoordinator.TOKEN_KEY, token)
        check(store.get(SyncCoordinator.TOKEN_KEY) == token) { "无法保存同步凭据" }
        profiles.credentialsChanged()
        val enabled = settings.copy(enabled = true)
        prefs.putString("sync.authenticated.$id", enabled.toJson().toString())
        profiles.activate(id, claimLegacyData)
        SyncSettings.save(prefs, enabled)
        if (secrets.get(SyncCoordinator.TOKEN_KEY) != null) secrets.remove(SyncCoordinator.TOKEN_KEY)
        enabled
    }

    suspend fun <T> withSession(settings: SyncSettings, action: suspend (SyncApi, SyncCoordinator) -> T): T =
        profiles.operations.withLock {
            val id = SyncProfiles.identity(settings)
            val configured = SyncSettings.load(prefs)
            val pin = HttpSyncApi.normalizeFingerprint(settings.pinnedCertSha256)
            if (id == null || activeId != id || SyncProfiles.identity(configured) != id || !matchesPin(configured, pin) ||
                authenticated(id)?.let { matchesPin(it, pin) } != true) {
                throw SyncException("当前服务器或账号需要重新登录", 401)
            }
            val api = apiFor(settings)
            val state = profiles.activeState()
            val coordinator = SyncCoordinator(api, LocalSyncSource(library, vocabulary, state), state, scoped(id))
            if (!coordinator.restoreSession()) throw SyncException("同步账号未登录", 401)
            action(api, coordinator)
        }

    /** Revocation always targets the authenticated endpoint, including its original TLS pin. */
    suspend fun logout(): Boolean = profiles.operations.withLock {
        val id = activeId ?: return@withLock true
        val store = scoped(id)
        if (store.get(SyncCoordinator.TOKEN_KEY).isNullOrBlank()) return@withLock true
        try {
            val saved = authenticated(id)
            if (saved == null) {
                store.remove(SyncCoordinator.TOKEN_KEY)
                return@withLock false
            }
            val state = profiles.activeState()
            val coordinator = SyncCoordinator(apiFor(saved), LocalSyncSource(library, vocabulary, state), state, store)
            coordinator.logoutAndRevoke()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Handle failures before a transport could be constructed as well as failed revocations.
            store.remove(SyncCoordinator.TOKEN_KEY)
            false
        } finally {
            profiles.credentialsChanged()
        }
    }
}
