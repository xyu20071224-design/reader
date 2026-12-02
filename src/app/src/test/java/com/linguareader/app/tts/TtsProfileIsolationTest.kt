package com.linguareader.app.tts

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.data.AndroidAppContext
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.AccountSyncSession
import com.linguareader.shared.sync.InMemorySecretStore
import com.linguareader.shared.sync.PullPage
import com.linguareader.shared.sync.PushResult
import com.linguareader.shared.sync.SyncApi
import com.linguareader.shared.sync.SyncRecord
import com.linguareader.shared.sync.SyncSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TtsProfileIsolationTest {
    @Test fun sameBookHasSeparateAudioAndVoiceMappingsAcrossAccounts() = runBlocking {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val context = AndroidAppContext(application)
        val library = LibraryRepository(context)
        val session = AccountSyncSession(library.profiles, context.prefs(SyncSettings.PREFS_NAME),
            InMemorySecretStore(), library, VocabularyRepository(context)) {
            object : SyncApi {
                override suspend fun login(username: String, password: String) = "test-$username"
                override suspend fun pull(since: Long, limit: Int): PullPage = error("Unexpected pull")
                override suspend fun push(records: List<SyncRecord>): PushResult = error("Unexpected push")
                override suspend fun fullState(): PullPage = error("Unexpected state request")
            }
        }
        val first = SyncSettings(serverUrl = "https://example.test", username = "first")
        val second = first.copy(username = "second")
        val cache = TtsAudioCache(application)
        val maps = VoiceMapRepository(application)
        fun audio(owner: TtsAudioCache) = owner.fileFor("shared-book", 2, 4, 0, "voice", "engine")

        session.login(first, "test")
        val prefetch = cache.forCurrentProfile()
        audio(cache).apply { parentFile!!.mkdirs(); writeText("first") }
        val firstMap = maps.lock("shared-book", "Speaker", "first-voice")
        session.login(second, "test")
        assertFalse(audio(cache).exists())
        assertNull(maps.load("shared-book"))
        audio(cache).apply { parentFile!!.mkdirs(); writeText("second") }
        val secondMap = maps.lock("shared-book", "Speaker", "second-voice")
        audio(prefetch).writeText("first background result")
        assertEquals("second", audio(cache).readText())

        session.login(first, "test")
        assertEquals("first background result", audio(cache).readText())
        assertEquals(firstMap, maps.load("shared-book"))
        cache.clearAll()
        session.login(second, "test")
        assertEquals("second", audio(cache).readText())
        assertEquals(secondMap, maps.load("shared-book"))
    }
}
