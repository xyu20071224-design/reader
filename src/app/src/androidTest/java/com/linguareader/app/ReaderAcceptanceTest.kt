package com.linguareader.app

import android.os.SystemClock
import android.view.InputDevice
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tap
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.data.Book
import com.linguareader.app.data.Chapter
import com.linguareader.app.data.DictionaryRepository
import com.linguareader.app.data.VocabularyRepository
import com.linguareader.app.data.WordLookup
import com.linguareader.app.tts.TtsPlaybackController
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ReaderAcceptanceTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val bookRoot = File(context.filesDir, "books/acceptance")
    private val unlistedWord = "qzxvocabfixture"

    @After
    fun tearDown() {
        bookRoot.deleteRecursively()
        runBlocking { VocabularyRepository(context).remove(unlistedWord) }
    }

    private fun findWebView(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findWebView(view.getChildAt(it)) }
        else -> null
    }

    private fun ActivityScenario<MainActivity>.readerJs(script: String): String {
        val ready = java.util.concurrent.CountDownLatch(1)
        var result = ""
        onActivity { activity ->
            val web = requireNotNull(findWebView(activity.window.decorView))
            web.evaluateJavascript(script) { result = it; ready.countDown() }
        }
        assertTrue("WebView callback timed out", ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
        return result
    }

    private fun ActivityScenario<MainActivity>.tapReaderAt(cssPoint: String) {
        // The DOM supplies layout coordinates only. Android dispatches the actual touch.
        val point = JSONArray(readerJs("(() => { const [x, y] = $cssPoint; return [x, y, innerWidth]; })()"))
        onView(isAssignableFrom(WebView::class.java)).perform(
            GeneralClickAction(Tap.SINGLE, { web ->
                check(web.hasWindowFocus()) { "Reader window lost focus before the tap" }
                val origin = IntArray(2).also(web::getLocationOnScreen)
                val scale = web.width / point.getDouble(2)
                val x = (point.getDouble(0) * scale).toFloat()
                val y = (point.getDouble(1) * scale).toFloat()
                check(x >= 0 && x < web.width && y >= 0 && y < web.height) { "Point $point is outside the WebView" }
                floatArrayOf(origin[0] + x, origin[1] + y)
            }, Press.FINGER, InputDevice.SOURCE_TOUCHSCREEN, 0)
        )
    }

    @Test
    fun importedFb2ChartIsVisibleAfterBookshelfReopen() {
        val title = "FB2 chart " + System.nanoTime()
        val source = File.createTempFile("chart-", ".fb2", context.cacheDir)
        val repository = com.linguareader.app.data.LibraryRepository(context)
        val bitmap = android.graphics.Bitmap.createBitmap(360, 100, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        val line = android.graphics.Paint().apply { color = android.graphics.Color.BLUE; strokeWidth = 4f }
        canvas.drawLine(0f, 90f, 360f, 10f, line)
        val jpeg = java.io.ByteArrayOutputStream().use { out ->
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out))
            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        }
        bitmap.recycle()
        source.writeText("""
            <FictionBook xmlns:l="http://www.w3.org/1999/xlink">
            <description><title-info><book-title>$title</book-title></title-info></description>
            <body><section><p>Read the chart.</p><image l:href="#chart"/>
            <table><tr><td>11</td><td>22</td></tr></table></section></body>
            <binary id="chart" content-type="image/jpeg">$jpeg</binary></FictionBook>
        """.trimIndent())
        val book = try {
            runBlocking { repository.importBook(android.net.Uri.fromFile(source)) }
        } finally {
            source.delete()
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                repeat(2) { attempt ->
                    openBook(title)
                    composeRule.waitUntil(10_000) {
                        composeRule.onAllNodesWithContentDescription(context.getString(R.string.reader_page_indicator))
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    val visible = """
                        (() => {
                            const img = document.querySelector('img'), table = document.querySelector('table');
                            if (!img || !table || !img.complete || img.naturalWidth !== 360 || img.naturalHeight !== 100) return false;
                            const rect = img.getBoundingClientRect(), cells = Array.from(table.querySelectorAll('td'));
                            return rect.width > 0 && rect.height > 0 && rect.top >= 0 && rect.bottom <= innerHeight &&
                                rect.left < innerWidth && rect.right > 0 && table.getBoundingClientRect().top >= rect.bottom &&
                                cells.map(td => td.textContent).join(',') === '11,22';
                        })()
                    """.trimIndent()
                    composeRule.waitUntil(10_000) { scenario.readerJs(visible) == "true" }
                    if (attempt == 0) scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                }
            }
        } finally {
            runBlocking { repository.deleteBook(book) }
        }
    }

    @Test
    fun chapterImageFitsTheViewportInPagedAndScrollModes() {
        seedBook(firstParagraph = """<p><img id="chart" src="chart.svg" alt="Chart"/></p>""")
        File(bookRoot, "chart.svg").writeText(
            """<svg xmlns="http://www.w3.org/2000/svg" width="200" height="1800"><rect width="200" height="1800" fill="blue"/></svg>"""
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBook()
            waitForPageIndicator()
            val visibleAtExpectedSize = """
                (() => {
                    const img = document.getElementById('chart');
                    if (!img || !img.complete || img.naturalHeight !== 1800) return false;
                    const rect = img.getBoundingClientRect();
                    const height = Math.min(innerHeight * 0.72, (innerWidth - 56) * 9, img.naturalHeight);
                    return Math.abs(rect.height - height) < 1 && Math.abs(rect.width - height / 9) < 1 &&
                        rect.top < innerHeight && rect.bottom > 0 && rect.left < innerWidth && rect.right > 0;
                })()
            """.trimIndent()
            fun assertImageFits() {
                composeRule.waitUntil(5_000) { scenario.readerJs(visibleAtExpectedSize) == "true" }
            }
            assertImageFits()
            scenario.readerJs("window.lrEnterScrollMode(0, 1)")
            assertImageFits()
            scenario.readerJs("window.lrExitScrollMode()")
            assertImageFits()
        }
    }

    @Test
    fun controlsHideTogetherWithoutChangingTextViewport() {
        seedBook(firstParagraph = SHORT_LINE)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBook()
            waitForPageIndicator()
            fun js(script: String) = scenario.readerJs(script)
            val metricsScript = "JSON.stringify([getComputedStyle(document.documentElement).getPropertyValue('--lr-chrome-top'), getComputedStyle(document.documentElement).getPropertyValue('--lr-chrome-bottom'), document.getElementById('lr-scroller').clientHeight])"
            val initialViewport = js(metricsScript)
            val initialPage = pageNumber()
            for ((label, point) in blankPoints) {
                composeRule.mainClock.advanceTimeBy(4_500)
                waitForHiddenControls()
                assertEquals(initialViewport, js(metricsScript))
                scenario.tapReaderAt(point)
                waitForPageIndicator()
                composeRule.onNodeWithContentDescription(context.getString(R.string.reader_back)).assertIsDisplayed()
                assertTrue("$label opened lookup", composeRule.onAllNodesWithTag(UiTags.READER_LOOKUP_SHEET)
                    .fetchSemanticsNodes().isEmpty())
                assertEquals("$label changed the page", initialPage, pageNumber())
                assertEquals("$label changed the viewport", initialViewport, js(metricsScript))
            }
            composeRule.onNodeWithContentDescription(context.getString(R.string.reader_next_page)).performClick()
            waitForHiddenControls()
            scenario.tapReaderAt(PAGE_MARGIN)
            waitForPageIndicator()
            assertTrue("page turn must advance text", pageNumber() > initialPage)
            assertEquals(initialViewport, js(metricsScript))
        }
    }

    @Test
    fun blankTapsKeepListeningStartSelectionPending() {
        seedBook(firstParagraph = SHORT_LINE)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBook()
            waitForPageIndicator()
            val back = context.getString(R.string.reader_back)
            val hint = context.getString(R.string.player_choose_start_hint)
            try {
                composeRule.onNodeWithText(context.getString(R.string.reader_listening)).performClick()
                composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText(hint).fetchSemanticsNodes().isNotEmpty() }
                var toolbarVisible = true
                for ((label, point) in blankPoints) {
                    composeRule.waitForIdle()
                    scenario.tapReaderAt(point)
                    toolbarVisible = !toolbarVisible
                    composeRule.waitUntil("Toolbar did not toggle at $label", 5_000) {
                        composeRule.onAllNodesWithContentDescription(back).fetchSemanticsNodes().isNotEmpty() == toolbarVisible
                    }
                    composeRule.onNodeWithText(hint).assertIsDisplayed()
                }
            } finally {
                TtsPlaybackController.stop(context)
            }
        }
    }

    @Test
    fun readerKeepsCurrentPageAfterConfigurationChange() {
        seedBook()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBook()
            waitForPageIndicator()

            composeRule.onNodeWithContentDescription(context.getString(R.string.reader_next_page)).performClick()
            // Page turns intentionally hide the controls. Reveal them through the real
            // document handler before inspecting the new page; viewport geometry stays fixed.
            waitForHiddenControls()
            scenario.tapReaderAt(PAGE_MARGIN)
            waitForPageIndicator()
            composeRule.waitUntil(5_000) { pageNumber() != 1 }
            val secondPage = pageNumber()

            scenario.recreate()
            composeRule.waitForIdle()
            waitForPageIndicator()

            // Rotation (configuration change) must restore the same chapter/page.
            // Total page count may shift slightly after remeasurement, so only
            // the current page index (and chapter) must match.
            assertTrue("expected page $secondPage but was ${pageNumber()}", pageNumber() == secondPage)
        }
    }

    @Test
    fun readerJumpsToTypedPageWithinChapter() {
        seedBook()
        ActivityScenario.launch(MainActivity::class.java).use {
            openBook()
            waitForPageIndicator()

            composeRule.onNodeWithContentDescription(context.getString(R.string.reader_page_indicator)).performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(context.getString(R.string.reader_jump_title)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNode(hasSetTextAction()).performTextClearance()
            composeRule.onNode(hasSetTextAction()).performTextInput("3")
            composeRule.onNodeWithText(context.getString(R.string.reader_jump_action)).performClick()

            composeRule.waitUntil(5_000) { pageIndicatorText().contains("· 3/") }
            assertTrue(pageIndicatorText().contains("· 3/"))
        }
    }

    @Test
    fun readerWordTapOpensLookupSheet() {
        seedBook(firstParagraph = SHORT_LINE)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBook()
            waitForPageIndicator()

            scenario.tapReaderAt(pointAtLine("(line.left + line.right) / 2"))
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithTag(UiTags.READER_LOOKUP_SHEET).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(context.getString(R.string.reader_add_to_vocab)).assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.common_speak)).assertIsDisplayed()
        }
    }

    @Test
    fun dictionaryHitShowsChineseMeaningAfterWordTap() = assertDictionaryMeaningAfterTap("lantern", "灯笼")

    @Test
    fun horseLookupRepairsEmptyCopyAfterWordTap() = assertDictionaryMeaningAfterTap("horse", "马", emptyCopy = true)

    private fun assertDictionaryMeaningAfterTap(word: String, chinese: String, emptyCopy: Boolean = false) {
        val repository = DictionaryRepository(context)
        val result = runBlocking {
            repository.lookup(WordLookup(word, "$word.", "", 0, 0f, 0f))
        }
        val meaning = requireNotNull(result.entry).senses.first().text
        repository.invalidate()
        assertTrue("Bundled dictionary must contain Chinese meaning", meaning.contains(chinese))
        if (emptyCopy) {
            val target = File(context.filesDir, "dictionary/ecdict-v2.sqlite")
            assertTrue(target.delete())
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(target, null).use { db ->
                db.execSQL("CREATE TABLE entries(word TEXT PRIMARY KEY, phonetic TEXT, translation TEXT, definition TEXT)")
                db.execSQL("CREATE TABLE forms(form TEXT, lemma TEXT)")
            }
        }
        seedBook(word)
        ActivityScenario.launch(MainActivity::class.java).use {
            openBook()
            waitForPageIndicator()
            val metrics = context.resources.displayMetrics
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            var y = (metrics.heightPixels * 0.25).toInt()
            while (y < metrics.heightPixels * 0.55 &&
                composeRule.onAllNodesWithTag(UiTags.READER_LOOKUP_SHEET).fetchSemanticsNodes().isEmpty()) {
                ui.executeShellCommand("input tap ${metrics.widthPixels / 2} $y").close()
                SystemClock.sleep(700)
                y += 60
            }
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText(meaning).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(meaning).assertIsDisplayed()
        }
    }

    @Test
    fun dictionaryMissCanBeSavedReopenedAndRemoved() {
        val repository = VocabularyRepository(context)
        val request = WordLookup(unlistedWord, "$unlistedWord.", "", 0, 0f, 0f)
        assertTrue("测试词必须未被本地词典收录", runBlocking {
            DictionaryRepository(context).lookup(request).entry == null
        })
        runBlocking { repository.remove(unlistedWord) }
        seedBook(unlistedWord)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBook()
            waitForPageIndicator()
            val metrics = context.resources.displayMetrics
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            var y = (metrics.heightPixels * 0.25).toInt()
            while (y < metrics.heightPixels * 0.55 &&
                composeRule.onAllNodesWithTag(UiTags.READER_LOOKUP_SHEET).fetchSemanticsNodes().isEmpty()) {
                ui.executeShellCommand("input tap ${metrics.widthPixels / 2} $y").close()
                SystemClock.sleep(700)
                y += 60
            }
            val add = context.getString(R.string.reader_add_to_vocab)
            val remove = context.getString(R.string.reader_remove_from_vocab)
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodes(hasText(add) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(add).assertIsDisplayed().performClick()
            composeRule.waitUntil(5_000) {
                runBlocking { repository.load().any { it.id == unlistedWord } }
            }
            val saved = runBlocking { repository.load().first { it.id == unlistedWord } }
            assertTrue(saved.headword == unlistedWord && saved.sentence.contains(unlistedWord))

            scenario.recreate()
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodes(hasText(remove) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            // performClick injects a touch. Wait for the restored sheet to finish moving
            // before using its button's screen coordinates.
            composeRule.waitForIdle()
            composeRule.onNodeWithText(remove).assertIsDisplayed().performClick()
            composeRule.waitUntil(5_000) {
                runBlocking { repository.load().none { it.id == unlistedWord } }
            }
            composeRule.onNodeWithText(add).assertIsDisplayed()
        }
    }

    @Test
    fun backFromReaderPreferencesReturnsToTheSameSettingsRow() {
        seedBook()
        ActivityScenario.launch(MainActivity::class.java).use {
            openBook()
            composeRule.onNodeWithText("Aa").performClick()
            for ((entryId, titleId) in listOf(
                R.string.review_pace_section to R.string.review_settings_title,
                R.string.tts_settings_title to R.string.tts_settings_title
            )) {
                val entry = composeRule.onNodeWithText(context.getString(entryId))
                entry.performScrollTo().performClick()
                composeRule.onNodeWithText(context.getString(titleId)).assertIsDisplayed()
                androidx.test.espresso.Espresso.pressBack()
                composeRule.onNodeWithText(context.getString(R.string.reader_settings_title)).assertIsDisplayed()
                entry.assertIsDisplayed()
            }
        }
    }

    private fun openBook(title: String = "Acceptance Book") {
        dismissLaunchPromptIfShown()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(title).performClick()
    }

    private companion object {
        const val PAGE_MARGIN = "[4, innerHeight / 2]"
        const val SHORT_LINE = """<p id="short-line" style="text-align:center;margin-top:5em">lantern</p>"""

        fun pointAtLine(x: String, y: String = "(line.top + line.bottom) / 2") = """
            (() => {
              const range = document.createRange();
              range.selectNodeContents(document.getElementById('short-line'));
              const line = range.getClientRects()[0];
              return [$x, $y];
            })()
        """.trimIndent()

        // In listening mode the first tap hides the toolbar, exposing the top margin for the second tap.
        val blankPoints = listOf(
            "before short line" to pointAtLine("line.left - 8"),
            "top margin" to pointAtLine("innerWidth / 2",
                "(document.getElementById('lr-scroller').getBoundingClientRect().top + line.top) / 2"),
            "left page margin" to pointAtLine("4"),
            "right page margin" to pointAtLine("innerWidth - 4"),
            "after short line" to pointAtLine("line.right + 8")
        )
    }

    private fun dismissLaunchPromptIfShown() {
        composeRule.waitForIdle()
        listOf(R.string.launch_greeting_start, R.string.common_got_it).map(context::getString).forEach { label ->
            if (composeRule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithText(label).performClick()
                composeRule.waitForIdle()
            }
        }
    }

    private fun waitForHiddenControls() {
        val indicator = context.getString(R.string.reader_page_indicator)
        val back = context.getString(R.string.reader_back)
        composeRule.waitUntil("Reader controls did not finish hiding", 5_000) {
            composeRule.onAllNodesWithContentDescription(indicator).fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithContentDescription(back).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun waitForPageIndicator() {
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithContentDescription(context.getString(R.string.reader_page_indicator))
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The indicator appears as soon as the toolbar renders, before the
        // chapter has finished paginating (pageCount starts at 1). A page turn
        // tapped in that window is silently dropped because window.lrTurn is
        // not installed until the WebView fires onReady. Wait until the real
        // page count is known so the reader is actually ready to turn pages.
        composeRule.waitUntil(15_000) {
            runCatching { pageCount() }.getOrDefault(1) > 1
        }
    }

    private fun pageIndicatorText(): String =
        composeRule.onNodeWithContentDescription(context.getString(R.string.reader_page_indicator))
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString("") { it.text }

    private fun pageNumber(): Int =
        pageIndicatorText().substringAfter("·").trim().substringBefore("/").trim().toInt()

    private fun pageCount(): Int =
        pageIndicatorText().substringAfter("·").trim().substringAfter("/").trim().toInt()

    private fun seedBook(repeatedWord: String? = null, firstParagraph: String = "") {
        bookRoot.mkdirs()
        val firstBody = repeatedWord?.let { word ->
            (1..40).joinToString("\n") { "<p>${List(50) { word }.joinToString(" ") }.</p>" }
        } ?: longBody(1)
        File(bookRoot, "chapter_001.xhtml").writeText(chapterXhtml("Chapter One", firstParagraph + firstBody))
        File(bookRoot, "chapter_002.xhtml").writeText(chapterXhtml("Chapter Two", longBody(2)))
        val book = Book(
            id = "acceptance",
            title = "Acceptance Book",
            author = "Tester",
            extractedDir = bookRoot.absolutePath,
            coverRelativePath = null,
            chapters = listOf(
                Chapter("Chapter One", "chapter_001.xhtml"),
                Chapter("Chapter Two", "chapter_002.xhtml")
            ),
            addedAt = System.currentTimeMillis(),
            sourceFormat = "epub"
        )
        File(bookRoot, "metadata.json").writeText(book.toJson().toString())
    }

    private fun chapterXhtml(title: String, body: String): String = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head>
<meta charset="UTF-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"/>
<title>${escape(title)}</title>
</head><body>
$body
</body></html>"""

    private fun longBody(seed: Int): String =
        (1..140).joinToString("\n") { index ->
            "<p>${escape(paragraph(seed, index))}</p>"
        }

    private fun paragraph(seed: Int, index: Int): String {
        // All common dictionary words so any tapped position opens a lookup.
        val words = listOf(
            "the", "quick", "brown", "fox", "jumps", "over", "lazy", "dog",
            "and", "then", "every", "word", "here", "is", "common", "text"
        )
        return List(70) { words[(seed + index + it) % words.size] }.joinToString(" ")
    }

    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
