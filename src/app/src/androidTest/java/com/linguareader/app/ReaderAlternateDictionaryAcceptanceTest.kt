package com.linguareader.app

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.printToString
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.data.Book
import com.linguareader.app.data.Chapter
import com.linguareader.app.data.WordLookup
import com.linguareader.app.packs.PackRepository
import com.linguareader.app.packs.RemotePackOrigin
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real archive + real Activity + Android taps. Run `restart` after a host-driven offline reboot. */
@RunWith(AndroidJUnit4::class)
class ReaderAlternateDictionaryAcceptanceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = PackRepository(context)
    private val fixtureDirectory get() = File(context.filesDir, "dictionary-acceptance")
    private val packId = "koreader-en-zh"
    private val toggle = "reader.lookup.alternate.toggle"
    private val resultTag = "reader.lookup.alternate.result"
    private val manageTag = "reader.lookup.alternate.manage"
    private val samples get() = JSONArray(instrumentation.context.assets.open("dictionary-alternatives-six.json")
        .bufferedReader().use { it.readText() }).let { array -> (0 until array.length()).map(array::getJSONObject) }

    @Test fun resourceCenterDefaultsButtons() {
        assumeTrue("Explicit resource-center acceptance only", InstrumentationRegistry.getArguments().getString("dictionaryPhase") == "settings")
        check(context.packageName.endsWith(".verify"))
        val repo = repository
        check(repo.registry().byId(packId) != null)
        if (InstrumentationRegistry.getArguments().getString("dictionaryOfflineProbe") == "true") {
            val connection = java.net.URL("https://github.com/").openConnection() as javax.net.ssl.HttpsURLConnection
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            val probe = try { runCatching { connection.connect() } } finally { connection.disconnect() }
            assertTrue("HTTPS must fail while the emulator has no default network", probe.isFailure)
            evidence("OFFLINE host-verified no default network; HTTPS https://github.com/ failed=${probe.exceptionOrNull()?.javaClass?.simpleName}")
        }
        launch { scenario, vm ->
            scenario.onActivity { vm.closeBook() }
            openInstalledPacks()
            clickTextVisible(context.getString(R.string.packs_set_active))
            compose.waitUntil(15_000) { repo.registry().activeDictionary == packId }
            screenshot("resource-center-koreader-active")
            clickTextVisible(context.getString(R.string.packs_restore_builtin))
            compose.waitUntil(15_000) { repo.registry().activeDictionary == null }
            screenshot("resource-center-builtin-restored")
            evidence("RESOURCE_CENTER real touch: set active KOReader -> restore builtin; registry confirmed both")
        }
    }

    @Test fun removeOnlyAcceptanceDictionaryForLive() {
        assumeTrue("Explicit cleanup of the task-owned fixture only", InstrumentationRegistry.getArguments().getString("dictionaryPhase") == "remove")
        check(context.packageName.endsWith(".verify"))
        check(File(fixtureDirectory, "koreader-en-zh-1.0.0.lrpack").isFile)
        val repo = repository
        check(repo.registry().byId(packId)?.version == "1.0.0")
        launch { scenario, vm ->
            scenario.onActivity { vm.closeBook() }
            openInstalledPacks()
            clickTextVisible(context.getString(R.string.packs_uninstall))
            clickTextVisible(context.getString(R.string.packs_uninstall), last = true)
            compose.waitUntil(15_000) { repo.registry().byId(packId) == null }
            assertNull(repo.registry().activeDictionary)
            evidence("CLEANUP real resource-center uninstall confirmation removed only the task-owned koreader-en-zh")
        }
    }

    @Test fun realArchiveReaderComparisonAndOfflineRestart() {
        val phase = InstrumentationRegistry.getArguments().getString("dictionaryPhase")
        assumeTrue("Explicit real-device dictionary acceptance only", phase in setOf("install", "restart", "live", "resume"))
        check(context.packageName.endsWith(".verify")) { "Only the isolated verify application is allowed" }
        val restart = phase == "restart"
        val repo = repository
        val roots = samples.associate { sample -> sample.getString("id") to fixture(sample) }
        if (!restart && phase != "resume") {
            check(repo.registry().byId(packId) == null) { "Refuse to replace an already installed dictionary" }
            launch { scenario, vm ->
                openAndTap(scenario, vm, roots.getValue("F03"), samples.first())
                expandAlternates()
                val install = hasText(context.getString(R.string.reader_other_dictionary_install))
                revealWithRealSwipes(install)
                compose.onNode(install).assertIsDisplayed()
                compose.onNodeWithTag(manageTag).assertExists()
                screenshot("uninstalled")
            }
            val archive = File(fixtureDirectory, "koreader-en-zh-1.0.0.lrpack")
            if (phase != "live") check(archive.isFile) { "Push the real .lrpack to ${archive.absolutePath} first" }
            launch { scenario, vm ->
                scenario.onActivity { vm.closeBook() }
                compose.onNodeWithText(context.getString(R.string.pack_discover)).performClick()
                if (phase == "live") {
                    val arguments = InstrumentationRegistry.getArguments()
                    val expectedSha = requireNotNull(arguments.getString("dictionaryExpectedSha256"))
                    val expectedBytes = requireNotNull(arguments.getString("dictionaryExpectedBytes")).toLong()
                    require(expectedSha.matches(Regex("[0-9a-f]{64}")) && expectedBytes > 0)
                    clickTextVisible(context.getString(R.string.ui_resources_fetch))
                    compose.waitUntil(60_000) { !vm.state.value.packs.remote.loading }
                    val remote = vm.state.value.packs.remote
                    assertNull("The real application catalog failed", remote.error)
                    assertEquals(RemotePackOrigin.GITHUB, remote.origin)
                    val asset = remote.assets.single { it.name == "koreader-en-zh-1.0.0.lrpack" }
                    assertEquals(expectedSha, asset.sha256)
                    assertEquals(expectedBytes, asset.bytes)
                    evidence("LIVE catalog origin=${remote.origin} id=${asset.packId} bytes=${asset.bytes} sha256=${asset.sha256}")
                    val downloads = compose.onAllNodesWithText(context.getString(R.string.pack_download_preview))
                    assertEquals("Each catalog row must have one real download action", remote.assets.size,
                        downloads.fetchSemanticsNodes().size)
                    val downloadId = downloads.fetchSemanticsNodes()[remote.assets.indexOf(asset)].id
                    clickVisibleMatch(SemanticsMatcher("Published KOReader download button") { it.id == downloadId }, asset.name)
                } else scenario.onActivity { vm.previewPack(android.net.Uri.fromFile(archive)) }
                compose.waitUntil(60_000) { vm.packDialog.value.preview != null || vm.packDialog.value.error != null }
                assertNull("Real archive preview failed", vm.packDialog.value.error)
                if (phase == "live") assertNull("Real download checksum verification failed", vm.state.value.packs.remote.error)
                val preview = requireNotNull(vm.packDialog.value.preview)
                assertEquals(packId, preview.manifest.packId)
                assertEquals("1.0.0", preview.manifest.version)
                if (phase == "live") {
                    val downloaded = File(requireNotNull(preview.source.path))
                    val sha = com.linguareader.shared.importer.ImportSupport.sha256(downloaded)
                    assertEquals(InstrumentationRegistry.getArguments().getString("dictionaryExpectedSha256"), sha)
                    assertEquals(InstrumentationRegistry.getArguments().getString("dictionaryExpectedBytes")!!.toLong(), downloaded.length())
                    evidence("PREVIEW manifest=${preview.manifest.packId}/${preview.manifest.version} actualArchiveBytes=${downloaded.length()} actualArchiveSha256=$sha remoteError=null")
                }
                clickTextVisible(context.getString(R.string.pack_confirm_install))
                compose.waitUntil(60_000) { vm.state.value.packs.items.any { it.packId == packId } }
            }
            assertTrue("Installed real archive must pass integrity verification", runBlocking { repo.verify(packId) }.ok)
            assertEquals("1.0.0", repo.registry().byId(packId)!!.version)
            assertNull("Installing the optional dictionary must preserve the built-in default", repo.registry().activeDictionary)
            evidence("INSTALL real archive, manifest version 1.0.0, verification OK, built-in default preserved")
        } else {
            check(repo.registry().byId(packId) != null) { "Run the full phase before the offline restart phase" }
            assertNull(repo.registry().activeDictionary)
            evidence("EXISTING phase=$phase dictionary installed, built-in default still selected")
        }
        launch { scenario, vm ->
            for (sample in samples) {
                openAndTap(scenario, vm, roots.getValue(sample.getString("id")), sample)
                expandAlternates()
                selectAlternate(packId)
                assertAlternate(expectedMeaning(sample.getString("id")))
                val expectedHeadword = when (sample.getString("id")) {
                    "F03" -> "make"
                    "N33" -> "place"
                    else -> sample.getString("lemma")
                }
                assertAlternate(expectedHeadword, exact = true)
                assertNull("A one-off comparison changed the default", repo.registry().activeDictionary)
                screenshot(sample.getString("id") + if (restart) "-offline-restart" else "-comparison")
                evidence("${sample.getString("id")} tap=${sample.getString("token")} offset=${sample.getInt("offset")} alternate=$expectedHeadword expected=${expectedMeaning(sample.getString("id"))} default=builtin phase=${if (restart) "restart" else "full"}")
            }
        }
        if (!restart) {
            launch { scenario, vm ->
                scenario.onActivity { vm.setActiveDictionary(packId) }
                compose.waitUntil(15_000) { repo.registry().activeDictionary == packId }
                try {
                    val sample = samples.first { it.getString("id") == "F19" }
                    val builtIn = runBlocking {
                        val source = vm.readerDictionaries().single { it.packId == null }
                        vm.lookupInReaderDictionary(request(sample), source).result.entry!!
                    }
                    openAndTap(scenario, vm, roots.getValue("F19"), sample)
                    expandAlternates()
                    selectAlternate("builtin")
                    assertAlternate(builtIn.headword, exact = true)
                    assertAlternate(builtIn.senses.first().text)
                    assertEquals(packId, repo.registry().activeDictionary)
                    screenshot("installed-default-compare-builtin")
                } finally {
                    // Keep later reboot and resource-center assertions independent of a failed comparison.
                    scenario.onActivity { vm.setActiveDictionary(null) }
                    compose.waitUntil(15_000) { repo.registry().activeDictionary == null }
                }
                evidence("DEFAULT optional dictionary selected; alternate built-in result visible; comparison preserved selected default; restored builtin")
            }
            // Keep registry intact while making the explicitly selected local source unreadable.
            val dictionary = repo.registry().byId(packId)!!.dictionaryFile(repo.packsRoot)!!
            val backup = File(dictionary.parentFile, dictionary.name + ".acceptance-backup")
            check(!backup.exists() && dictionary.renameTo(backup))
            try {
                dictionary.writeText("Deliberately invalid SQLite for isolated acceptance")
                launch { scenario, vm ->
                    openAndTap(scenario, vm, roots.getValue("F03"), samples.first())
                    expandAlternates()
                    selectAlternate(packId)
                    compose.waitUntil(20_000) {
                        compose.onAllNodes(hasText(context.getString(R.string.reader_other_dictionary_failed))).fetchSemanticsNodes().isNotEmpty()
                    }
                    val failed = hasText(context.getString(R.string.reader_other_dictionary_failed))
                    revealWithRealSwipes(failed)
                    compose.onNode(failed).assertIsDisplayed()
                    compose.onNodeWithTag(manageTag).assertExists()
                    assertNull(repo.registry().activeDictionary)
                    screenshot("corrupt-selected-source")
                    evidence("FAILURE selected corrupt source has explicit failure and management entry; default remains builtin")
                }
            } finally {
                check(dictionary.delete())
                check(backup.renameTo(dictionary))
            }
            assertTrue(runBlocking { repo.verify(packId) }.ok)
        }
    }

    private fun request(sample: JSONObject) = WordLookup(sample.getString("token"), sample.getString("sentence"),
        sample.getString("paragraph"), sample.getInt("sentenceOffset"), 0f, 0f)

    private fun expectedMeaning(id: String) = when (id) {
        "F03" -> "做出"
        "F19" -> "傍晚"
        "N27" -> "记得"
        "N29" -> "不安于现状"
        "N33" -> "安置"
        "N36" -> "田野"
        else -> error(id)
    }

    private fun launch(block: (ActivityScenario<MainActivity>, AppViewModel) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: AppViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[AppViewModel::class.java] }
            compose.waitUntil(20_000) { !vm.state.value.loading }
            scenario.onActivity { vm.dismissLaunchPrompt() }
            try { block(scenario, vm) }
            catch (error: Throwable) {
                screenshot("acceptance-failure")
                evidence("FAILURE semantics=" + semantics())
                throw error
            }
        }
    }

    private fun fixture(sample: JSONObject): Book {
        val id = "dictionary-acceptance-${sample.getString("id")}".lowercase()
        val root = File(context.filesDir, "books/$id").apply { mkdirs() }
        val paragraph = sample.getString("paragraph")
        assertEquals(sample.getString("token"), paragraph.substring(sample.getInt("offset"), sample.getInt("offset") + sample.getString("token").length))
        File(root, "chapter.xhtml").writeText("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"UTF-8\"/></head><body><p>" +
            paragraph.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</p></body></html>")
        return Book(id, "Dictionary acceptance ${sample.getString("id")}", "Frozen dictionary evaluation context", root.absolutePath,
            null, listOf(Chapter(sample.getString("id"), "chapter.xhtml")), System.currentTimeMillis()).also {
            File(root, "metadata.json").writeText(it.toJson().toString())
        }
    }

    private fun openAndTap(scenario: ActivityScenario<MainActivity>, vm: AppViewModel, book: Book, sample: JSONObject) {
        scenario.onActivity { vm.openBook(book) }
        compose.waitUntil(20_000) { vm.state.value.currentBook?.id == book.id }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(UiTags.READER_LOOKUP_SHEET)).fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(20_000) {
            evaluate(scenario, "!!window.lrLookupAt && !!window.lrScrollToLocus && document.body.textContent.includes(${JSONObject.quote(sample.getString("paragraph"))})") == "true"
        }
        compose.waitUntil("Initial reader controls must stop intercepting the text tap", 15_000) {
            compose.onAllNodesWithContentDescription(context.getString(R.string.reader_page_indicator)).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithContentDescription(context.getString(R.string.reader_back)).fetchSemanticsNodes().isEmpty()
        }
        evaluate(scenario, "window.lrScrollToLocus(0, ${sample.getInt("offset")}, 'exact', 'jump')")
        val deadline = SystemClock.uptimeMillis() + 20_000
        var point: Pair<Int, Int>? = null
        while (point == null && SystemClock.uptimeMillis() < deadline) {
            val raw = evaluate(scenario, """(() => {
                const p = Array.from(document.querySelectorAll('#lingua-reader-content p')).find(p => p.textContent === ${JSONObject.quote(sample.getString("paragraph"))});
                if (!p || !p.firstChild) return null;
                const r = document.createRange(); r.setStart(p.firstChild, ${sample.getInt("offset")}); r.setEnd(p.firstChild, ${sample.getInt("offset") + sample.getString("token").length});
                const rect = r.getBoundingClientRect(), x = rect.left + rect.width/2, y = rect.top + rect.height/2;
                if (rect.width <= 0 || x < 0 || x >= innerWidth || y < 50 || y >= innerHeight - 80) return null;
                const hit = window.lrLookupAt(x,y,false);
                if (!hit || hit.word.toLowerCase() !== ${JSONObject.quote(sample.getString("token"))} || hit.paragraph !== p.textContent || hit.blockOffset !== ${sample.getInt("offset")} || hit.sentenceOffset !== ${sample.getInt("sentenceOffset")}) return null;
                return JSON.stringify({x,y,innerWidth,visualWidth:window.visualViewport ? window.visualViewport.width : innerWidth});
            })()""")
            val value = raw?.let { JSONTokener(it).nextValue() }
            if (value is String) {
                val xy = JSONObject(value)
                scenario.onActivity { activity ->
                    val web = requireNotNull(findWebView(activity.window.decorView))
                    check(web.hasWindowFocus()) { "Reader window has no focus before the real tap" }
                    val origin = IntArray(2).also(web::getLocationOnScreen)
                    val scale = web.width / xy.getDouble("visualWidth")
                    point = (origin[0] + xy.getDouble("x") * scale).toInt() to (origin[1] + xy.getDouble("y") * scale).toInt()
                    evidence("TAP ${sample.getString("id")} css=$xy web=${web.width}x${web.height} origin=${origin.toList()} actualScale=$scale legacyScale=${web.scale} native=$point")
                }
            } else SystemClock.sleep(150)
        }
        val (x, y) = requireNotNull(point) { "No real visible target at ${sample.getString("id")}:${sample.getInt("offset")}" }
        screenshot(sample.getString("id") + "-before-tap")
        evaluate(scenario, """(() => {
            window.__dictionaryAcceptanceTouches=[];
            for (const kind of ['pointerdown','pointerup']) document.addEventListener(kind, e => {
                const hit=window.lrLookupAt(e.clientX,e.clientY,false);
                window.__dictionaryAcceptanceTouches.push({kind,x:e.clientX,y:e.clientY,time:Date.now(),word:hit && hit.word,blockOffset:hit && hit.blockOffset,sentenceOffset:hit && hit.sentenceOffset});
            }, {capture:true,once:true});
        })()""")
        instrumentation.uiAutomation.executeShellCommand("input tap $x $y").use { ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        try {
            val rawTouches = requireNotNull(evaluate(scenario, "JSON.stringify(window.__dictionaryAcceptanceTouches)"))
            val touches = JSONArray(JSONTokener(rawTouches).nextValue() as String)
            File(fixtureDirectory, "${sample.getString("id")}-touches.jsonl").appendText(touches.toString() + "\n")
            evidence("TOUCH ${sample.getString("id")} $touches")
            assertEquals("Android must dispatch both real pointer events", 2, touches.length())
            assertEquals("pointerdown", touches.getJSONObject(0).getString("kind"))
            assertEquals("pointerup", touches.getJSONObject(1).getString("kind"))
            for (index in 0 until touches.length()) {
                assertEquals("The real Android touch must hit the frozen token", sample.getString("token"),
                    touches.getJSONObject(index).getString("word").lowercase())
                assertEquals(sample.getInt("offset"), touches.getJSONObject(index).getInt("blockOffset"))
                assertEquals(sample.getInt("sentenceOffset"), touches.getJSONObject(index).getInt("sentenceOffset"))
            }
            compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag(toggle)).fetchSemanticsNodes().isNotEmpty() }
            val word = hasText(sample.getString("token"), ignoreCase = true) and hasAnyAncestor(hasTestTag(UiTags.READER_LOOKUP_SHEET))
            assertEquals("The normal reader panel must show the word actually requested", 1,
                compose.onAllNodes(word).fetchSemanticsNodes().size)
            // The sheet's semantics root can be present while the dialog content is still below
            // the screen. Wait for the actual word before dispatching the first physical swipe.
            compose.waitUntil("The lookup word must be visible in the dialog", 10_000) {
                compose.onNode(word).isDisplayed()
            }
            awaitStableBounds(hasTestTag(toggle))
        } catch (error: Throwable) {
            screenshot(sample.getString("id") + "-tap-failed")
            evidence("FAILED TAP touches=" + evaluate(scenario, "JSON.stringify(window.__dictionaryAcceptanceTouches)") +
                " semantics=" + semantics())
            throw error
        }
        compose.onNodeWithTag(UiTags.READER_LOOKUP_SHEET).assertIsDisplayed()
    }

    private fun assertAlternate(text: String, exact: Boolean = false) {
        val match = hasText(text, substring = !exact, ignoreCase = true) and hasAnyAncestor(hasTestTag(resultTag))
        compose.waitUntil(25_000) { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        val id = compose.onAllNodes(match).fetchSemanticsNodes().first().id
        val first = SemanticsMatcher("First matching dictionary result") { it.id == id }
        revealWithRealSwipes(first)
        evidence("ALTERNATE text=$text bounds=" + compose.onNode(first).fetchSemanticsNode().boundsInRoot)
        compose.onNode(first).assertIsDisplayed()
    }

    private fun selectAlternate(id: String) {
        val tag = "reader.lookup.alternate.option.$id"
        compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
        clickVisibleTag(tag)
    }

    private fun semantics(): String = runCatching {
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true)
        roots.fetchSemanticsNodes().indices.joinToString("\n") { roots[it].printToString(maxDepth = 15) }
    }.getOrElse { "Diagnostic unavailable: ${it.message}" }

    private fun openInstalledPacks() {
        compose.onNodeWithText(context.getString(R.string.pack_discover)).performClick()
        clickTextVisible(context.getString(R.string.ui_resources_more))
        clickTextVisible(context.getString(R.string.ui_resources_manage))
    }

    private fun clickVisibleTag(tag: String) {
        clickVisibleMatch(hasTestTag(tag), tag)
    }

    private fun clickTextVisible(text: String, last: Boolean = false) {
        val match = hasText(text)
        compose.waitUntil(15_000) {
            try { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
            catch (error: IllegalStateException) {
                if (error.message?.contains("No compose hierarchies found") == true) false else throw error
            }
        }
        val nodes = compose.onAllNodes(match).fetchSemanticsNodes()
        val id = (if (last) nodes.last() else nodes.first()).id
        clickVisibleMatch(SemanticsMatcher("Visible action $text") { it.id == id }, text)
    }

    private fun clickVisibleMatch(match: SemanticsMatcher, label: String) {
        revealWithRealSwipes(match)
        awaitStableBounds(match)
        val node = compose.onNode(match).assertIsDisplayed().fetchSemanticsNode()
        val bounds = node.boundsInRoot
        evidence("CONTROL $label root=$bounds window=${node.boundsInWindow}")
        compose.onNode(match).performTouchInput { click(center) }
        compose.waitForIdle()
    }

    private fun expandAlternates() {
        revealWithRealSwipes(hasTestTag(toggle))
        if (compose.onAllNodesWithText(context.getString(R.string.reader_other_dictionary_expand)).fetchSemanticsNodes().isNotEmpty()) {
            clickVisibleTag(toggle)
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(context.getString(R.string.reader_other_dictionary_collapse)).fetchSemanticsNodes().isNotEmpty()
        }
        screenshot("alternate-just-expanded")
    }

    private fun revealWithRealSwipes(match: SemanticsMatcher) {
        var swipes = 0
        val height = context.resources.displayMetrics.heightPixels
        fun safelyVisible(): Boolean {
            val bounds = compose.onNode(match).fetchSemanticsNode().boundsInRoot
            return compose.onNode(match).isDisplayed() && bounds.top >= 100 && bounds.bottom <= height - 100
        }
        while (!safelyVisible() && swipes < 10) {
            val bounds = compose.onNode(match).fetchSemanticsNode().boundsInRoot
            val width = context.resources.displayMetrics.widthPixels
            val up = bounds.bottom > height - 100 || bounds.top > height * .5f
            val start = (height * if (up) .87 else .35).toInt()
            val end = (height * if (up) .35 else .87).toInt()
            evidence("REAL_SWIPE before=$bounds direction=${if (up) "up" else "down"}")
            instrumentation.uiAutomation.executeShellCommand("input swipe ${width / 2} $start ${width / 2} $end 350").use {
                ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
            }
            compose.waitForIdle()
            swipes++
        }
    }

    private fun awaitStableBounds(match: SemanticsMatcher) {
        var previous = compose.onNode(match).fetchSemanticsNode().boundsInRoot
        var stable = 0
        repeat(30) {
            compose.waitForIdle()
            val current = compose.onNode(match).fetchSemanticsNode().boundsInRoot
            stable = if (current == previous) stable + 1 else 0
            previous = current
            if (stable >= 3) return
            SystemClock.sleep(80)
        }
        throw AssertionError("Reader control bounds did not settle after the real swipe")
    }

    private fun evaluate(scenario: ActivityScenario<MainActivity>, script: String): String? {
        val latch = CountDownLatch(1)
        var result: String? = null
        scenario.onActivity { activity ->
            val web = findWebView(activity.window.decorView)
            if (web == null) latch.countDown() else web.evaluateJavascript(script) { result = it; latch.countDown() }
        }
        assertTrue("WebView callback timed out", latch.await(10, TimeUnit.SECONDS))
        return result
    }

    private fun findWebView(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findWebView(view.getChildAt(it)) }
        else -> null
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try { File(fixtureDirectory.apply { mkdirs() }, "$name.png").outputStream().use {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        } } finally { bitmap.recycle() }
    }

    private fun evidence(message: String) = instrumentation.sendStatus(0, android.os.Bundle().apply {
        putString("stream", "DICTIONARY_ACCEPTANCE $message\n")
    })
}
