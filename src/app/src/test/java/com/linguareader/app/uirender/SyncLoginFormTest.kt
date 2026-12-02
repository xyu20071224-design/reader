package com.linguareader.app.uirender

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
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
        // The editable fields are username, password, IPv4 address, full URL and certificate pin.
        for ((index, replacement) in listOf(0 to "beta", 2 to "127.0.0.2:8787",
            3 to "https://second.example.test", 4 to "aa".repeat(32))) {
            input(1, "old-target-password")
            label(R.string.sync_claim_legacy_library).performScrollTo().performClick()
            input(index, replacement)
            label(R.string.sync_claim_legacy_library).assertIsOff()
            label(R.string.sync_login).performScrollTo().performClick()
            assertEquals("" to false, submissions.last())
        }
        input(1, "chosen-password")
        label(R.string.sync_claim_legacy_library).performScrollTo().performClick()
        label(R.string.sync_login).performScrollTo().performClick()
        assertEquals("chosen-password" to true, submissions.last())
        label(R.string.sync_claim_legacy_library).assertIsOff()
        label(R.string.sync_login).performScrollTo().performClick()
        assertEquals("" to false, submissions.last())
        assertEquals(6, submissions.size)
    }
}
