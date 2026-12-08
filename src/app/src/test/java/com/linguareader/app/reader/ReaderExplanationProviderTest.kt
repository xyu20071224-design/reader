package com.linguareader.app.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.shared.ai.AiProtocol
import com.linguareader.shared.ai.AiProviderProfile
import com.linguareader.shared.ai.AiSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReaderExplanationProviderTest {
    private val current = AiProviderProfile("current", "Current", "https://current.invalid/v1", "current-test-key", model = "current-model")
    private val dsh = AiProviderProfile("dsh", "DSH", "https://dsh.invalid/v1", "dsh-test-key", AiProtocol.ANTHROPIC, "dsh-model")
    private val settings = AiSettings(enabled = true, powerEnabled = true,
        providers = listOf(current, dsh), activeProviderId = current.id).withActiveMirrored()

    @Test fun defaultChoiceUsesTheOriginalCurrentProviderWithoutChangingSettings() {
        assertSame(settings, resolveReaderExplanationSettings(settings, ""))
        val legacy = AiSettings(enabled = true, apiKey = "legacy-test-key")
        assertSame(legacy, resolveReaderExplanationSettings(legacy, ""))
    }

    @Test fun independentProfileOnlyChangesTheRequestSnapshot() {
        val resolved = requireNotNull(resolveReaderExplanationSettings(settings, dsh.id))
        assertEquals(dsh.id, resolved.activeProviderId)
        assertEquals(dsh.apiKey, resolved.apiKey)
        assertEquals(dsh.baseUrl, resolved.baseUrl)
        assertEquals(dsh.model, resolved.model)
        assertEquals(AiProtocol.ANTHROPIC, resolved.effectiveProtocol)
        assertEquals(current.id, settings.activeProviderId)
        assertEquals(current.apiKey, settings.apiKey)
        assertEquals(listOf(current, dsh), settings.providers)
    }

    @Test fun bothGlobalSwitchesGateCurrentAndIndependentProviders() {
        for (id in listOf("", dsh.id)) {
            assertNull(resolveReaderExplanationSettings(settings.copy(powerEnabled = false), id))
            assertNull(resolveReaderExplanationSettings(settings.copy(enabled = false), id))
        }
    }

    @Test fun deletedOrAmbiguousProfileNeverFallsBackToAnotherProvider() {
        assertNull(resolveReaderExplanationSettings(settings.copy(providers = listOf(current)), dsh.id))
        assertNull(resolveReaderExplanationSettings(settings.copy(providers = listOf(current, dsh, dsh)), dsh.id))
        assertEquals(current.id, settings.activeProviderId)
    }

    @Test fun independentProviderNeedsItsOwnKeyButNotTheCurrentProvidersKey() {
        assertNull(resolveReaderExplanationSettings(settings.copy(providers = listOf(current, dsh.copy(apiKey = ""))), dsh.id))
        val noCurrentKey = settings.copy(apiKey = "", providers = listOf(current.copy(apiKey = ""), dsh))
        assertEquals(dsh.id, resolveReaderExplanationSettings(noCurrentKey, dsh.id)?.activeProviderId)
    }

    @Test fun preferencePersistsOnlyTheIdAndMissingSelectionStaysPinned() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("reading_explanation_provider", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val store = ReaderExplanationProviderStore(context)
        assertEquals("", store.load())
        store.save(dsh.id)
        assertEquals(dsh.id, ReaderExplanationProviderStore(context).load())
        assertEquals(mapOf("provider_id" to dsh.id), preferences.all)
        assertNull(resolveReaderExplanationSettings(settings.copy(providers = listOf(current)), store.load()))
        assertEquals(dsh.id, store.load())
        store.save("")
        assertEquals("", ReaderExplanationProviderStore(context).load())
    }
}
