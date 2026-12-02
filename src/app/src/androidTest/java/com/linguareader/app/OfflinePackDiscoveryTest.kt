package com.linguareader.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.data.LibraryRepository
import com.linguareader.app.packs.PackRepository
import com.linguareader.app.tts.TtsPlaybackController
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflinePackDiscoveryTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun discoverDemoFromShelfAndHearTheNextRecordedSentence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val library = LibraryRepository(context)
        val packs = PackRepository(context)
        val before = runBlocking { library.loadBooks() }
        val existingPack = packs.registry().byId("harbor-demo-audio")
        val demoId = "db4a9644fdb16cb3e302"
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                if (before.isEmpty()) {
                    val discover = context.getString(R.string.pack_discover)
                    compose.waitUntil(10_000) { compose.onAllNodesWithText(discover).fetchSemanticsNodes().isNotEmpty() }
                    compose.onNodeWithText(discover).performClick()
                } else {
                    compose.onNodeWithTag(UiTags.SHELF_SETTINGS).performClick()
                    compose.onNodeWithText(context.getString(R.string.settings_storage)).performScrollTo().performClick()
                    compose.onNodeWithText(context.getString(R.string.storage_packs_manage)).performScrollTo().performClick()
                }
                val demo = context.getString(R.string.pack_demo)
                val sources = context.getString(R.string.download_sources_title)
                compose.onNodeWithText(sources).performScrollTo().performClick()
                // The link and sheet have the same title; these controls belong only to source settings.
                compose.onNodeWithText(context.getString(R.string.update_source_title)).assertIsDisplayed()
                compose.onNodeWithText(context.getString(R.string.update_mirror_label)).performScrollTo().assertIsDisplayed()
                Espresso.pressBack()
                compose.waitUntil(10_000) { compose.onAllNodesWithText(demo).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(demo).performScrollTo().performClick()
                compose.waitUntil(25_000) {
                    val state = TtsPlaybackController.state.value
                    state.bookId == demoId && state.isPlaying && state.sentenceIndex >= 1
                }
                val book = runBlocking { library.loadBooks().single { it.id == demoId } }
                assertEquals(2, book.chapters.size)
                assertTrue(packs.verify("harbor-demo-audio").ok)
            }
        } finally {
            TtsPlaybackController.stop(context)
            runBlocking {
                if (existingPack == null) packs.uninstall("harbor-demo-audio")
                if (before.none { it.id == demoId }) {
                    library.loadBooks().firstOrNull { it.id == demoId }?.let { library.deleteBook(it) }
                }
            }
        }
    }
}
