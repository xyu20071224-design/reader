package com.linguareader.app.uirender

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.AppShapes
import com.linguareader.app.LocalLinguaPalette
import com.linguareader.app.R
import com.linguareader.app.SyncSheet
import com.linguareader.app.colorSchemeFor
import com.linguareader.app.skin.provideLinguaTheme
import com.linguareader.shared.sync.SyncServerDefaults
import com.linguareader.shared.sync.SyncSettings
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
class SyncLoginFormTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun label(id: Int) = compose.onNodeWithText(context.getString(id))
    private fun input(index: Int, value: String) =
        compose.onAllNodes(hasSetTextAction())[index].performScrollTo().performTextReplacement(value)

    @Test fun targetChangesAndSubmissionClearPasswordAndLegacyConsent() {
        val submissions = mutableListOf<Pair<String, Boolean>>()
        compose.setContent {
            provideLinguaTheme(SkinBuiltIns.light) {
                MaterialTheme(colorScheme = colorSchemeFor(LocalLinguaPalette.current), shapes = AppShapes) {
                    SyncSheet(
                        settings = SyncSettings(serverUrl = "https://127.0.0.1:8787", username = "alpha"),
                        status = null, busy = false, canClaimLegacyData = true, onSave = {},
                        onLogin = { _, password, claim -> submissions += password to claim },
                        onSyncNow = {}, onLogout = {}, onDismiss = {},
                        syncDefaults = SyncServerDefaults.of("", "")
                    )
                }
            }
        }
        label(R.string.sync_claim_legacy_library).assertIsOff()
        label(R.string.sync_advanced_toggle).performScrollTo().performClick()
        // SyncSheet merges IPv4 and full URL into the same server field.
        val server = 0
        val fingerprint = 1
        val username = 2
        val password = 3
        fun login() = label(R.string.ui_sync_login_enable).performScrollTo()
        fun consent() = label(R.string.sync_claim_legacy_library).performScrollTo()
        for ((index, replacement) in listOf(username to "beta", server to "127.0.0.2:8787",
            server to "https://second.example.test", fingerprint to "aa".repeat(32))) {
            val before = submissions.size
            input(password, "old-target-password")
            login().assertIsEnabled()
            consent().performClick()
            consent().assertIsOn()
            input(index, replacement)
            consent().assertIsOff()
            // A cleared password disables login. A new password must not revive legacy consent.
            login().assertIsNotEnabled()
            assertEquals(before, submissions.size)
            input(password, "new-target-password")
            login().assertIsEnabled().performClick()
            assertEquals("new-target-password" to false, submissions.last())
            login().assertIsNotEnabled()
        }
        input(password, "chosen-password")
        consent().performClick()
        login().assertIsEnabled().performClick()
        assertEquals("chosen-password" to true, submissions.last())
        consent().assertIsOff()
        login().assertIsNotEnabled()
        input(password, "next-password")
        login().assertIsEnabled().performClick()
        assertEquals("next-password" to false, submissions.last())
        assertEquals(6, submissions.size)
    }
}
