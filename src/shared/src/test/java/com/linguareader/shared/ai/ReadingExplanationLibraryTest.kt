package com.linguareader.shared.ai

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReadingExplanationLibraryTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun store() = ReadingExplanationStore(File(temporary.root, "explanations"))
    private fun result(bookId: String = "book") = ReadingExplanationResult(
        anchor = ReadingExplanationAnchor(bookId, 1, 2, originalText = "道可道"),
        question = "如何理解？", domain = ReadingExplanationDomain.CLASSICAL,
        items = listOf(ReadingExplanationItem("one", "释义", "original", "原文", "短", "中", "详细")),
        sources = listOf(ReadingExplanationSource("original", "本书", "道可道，非常道"))
    )

    @Test fun materialsAreBookScopedAndCanBeSelectedAfterRestart() {
        val material = ReadingExplanationMaterial(name = "讲义", text = "道可道指可言说之道。", versionOrLocator = "2025版，第1页")
        store().saveMaterial("book", material)
        store().saveMaterial("other", material.copy(text = "另一本书"))
        store().saveMaterial("book", material.copy(selected = false))
        assertFalse(store().materials("book").single().selected)
        assertEquals("另一本书", store().materials("other").single().text)
        assertEquals("2025版，第1页", store().materials("book").single().versionOrLocator)
    }

    @Test fun changingMaterialsAndPolicyKeepsOldOfflineSnapshots() {
        val original = ReadingExplanationMaterial(name = "注本", text = "第一版注释")
        val old = ReadingExplanationRecord(result(), listOf(original), "old", 1)
        store().append(old)
        store().saveMaterial("book", original.copy(text = "修订版注释"))
        store().append(ReadingExplanationRecord(result().copy(materialPolicy = ReadingExplanationPolicy.MATERIALS_FIRST),
            listOf(original.copy(text = "修订版注释")), "new", 2))
        store().removeMaterial("book", original.id)
        val history = store().history("book")
        assertEquals(listOf("new", "old"), history.map { it.id })
        assertEquals("", history.last().materials.single().text)
        assertEquals("注本", history.last().materials.single().name)
        assertEquals("详细", history.last().result.items.single().detailed)
        assertEquals("道可道，非常道", history.last().result.sources.single().text)
        assertEquals(ReadingExplanationPolicy.MATERIALS_ONLY, history.last().result.materialPolicy)
        assertFalse(store().storageRoots().single().listFiles()!!.single().readText().contains("第一版注释"))
    }

    @Test fun unsafeBookIdentifiersStayInsideBookStorageAndDeleteIsIsolated() {
        store().saveMaterial("../elsewhere", ReadingExplanationMaterial(name = "注本", text = "文本"))
        store().saveMaterial("other", ReadingExplanationMaterial(name = "保留", text = "文本"))
        val files = store().storageRoots().single().listFiles().orEmpty()
        assertEquals(2, files.size)
        assertTrue(files.all { it.name.matches(Regex("[0-9a-f]{64}\\.json")) })
        store().delete("../elsewhere")
        store().delete("../elsewhere")
        assertTrue(store().materials("../elsewhere").isEmpty())
        assertEquals(1, store().materials("other").size)
    }

    @Test fun corruptDataIsReportedAndNeverSilentlyOverwritten() {
        store().saveMaterial("book", ReadingExplanationMaterial(name = "注本", text = "文本"))
        val file = store().storageRoots().single().listFiles()!!.single()
        file.writeText("invalid json")
        assertThrows(Exception::class.java) { store().saveMaterial("book", ReadingExplanationMaterial(name = "新注本", text = "内容")) }
        assertEquals("invalid json", file.readText())
    }

    @Test fun interruptedRenameRecoversTheLastCommittedBook() {
        store().saveMaterial("book", ReadingExplanationMaterial(name = "注本", text = "已提交文本"))
        val file = store().storageRoots().single().listFiles()!!.single()
        assertTrue(file.renameTo(File(file.parentFile, "${file.name}.bak")))
        assertEquals("已提交文本", store().materials("book").single().text)
    }

    @Test fun invalidMaterialCollectionCannotBeSilentlyReplacedWithASingleEntry() {
        val material = ReadingExplanationMaterial(name = "Note", text = "Snapshot")
        store().saveMaterial("book", material)
        val file = store().storageRoots().single().listFiles()!!.single()
        val broken = org.json.JSONObject(file.readText()).put("materials", material.toJson()).toString()
        file.writeText(broken)
        val result = runCatching { store().saveMaterial("book", material.copy(id = "replacement")) }
        assertEquals(broken, file.readText())
        assertTrue(result.isFailure)
    }

    @Test fun trailingDocumentCannotBeReplacedByASettingsChange() {
        store().saveMaterial("book", ReadingExplanationMaterial(name = "Note", text = "Snapshot"))
        val file = store().storageRoots().single().listFiles()!!.single()
        file.appendText("\n" + file.readText())
        val original = file.readBytes()
        val result = runCatching { store().saveBookSettings("book", ReadingExplanationBookSettings(configured = true)) }
        assertArrayEquals(original, file.readBytes())
        assertTrue(result.isFailure)
    }

    @Test fun materialErrorsCannotCommitSettingsBeforeTheMaterial() {
        val note = ReadingExplanationMaterial(name = "Note", text = "Body")
        store().saveMaterial("book", note)
        val file = store().storageRoots().single().listFiles()!!.single()
        val json = org.json.JSONObject(file.readText())
        json.getJSONArray("materials").getJSONObject(0).remove("text")
        file.writeText(json.toString())
        val before = file.readBytes()
        val settings = ReadingExplanationBookSettings(configured = true)
        assertThrows(org.json.JSONException::class.java) { store().saveMaterial("book", note, settings) }
        assertArrayEquals(before, file.readBytes())
        assertFalse(store().bookSettings("book").configured)
    }

    @Test fun confirmedMaterialSnapshotAndSettingsMatchTheSameCommit() {
        val note = ReadingExplanationMaterial(name = "Note", text = "Body")
        val settings = ReadingExplanationBookSettings(configured = true, providerId = "fixture")
        assertEquals(listOf(note), store().saveMaterial("book", note, settings))
        assertEquals(settings, store().bookSettings("book"))
        val deselected = note.copy(selected = false)
        assertEquals(listOf(deselected), store().saveMaterial("book", deselected, null))
        assertEquals(listOf(deselected), store().materials("book"))
        assertEquals(settings, store().bookSettings("book"))
        val next = settings.copy(detailLevel = "short")
        assertEquals(emptyList<ReadingExplanationMaterial>(), store().removeMaterial("book", note.id, next))
        assertTrue(store().materials("book").isEmpty())
        assertEquals(next, store().bookSettings("book"))
    }

    @Test fun invalidUtf8InExistingMaterialBlocksSettingsWrite() {
        store().saveMaterial("book", ReadingExplanationMaterial(name = "Note", text = "Snapshot"))
        val file = store().storageRoots().single().listFiles()!!.single()
        val json = file.readText()
        val bytes = json.toByteArray().apply { this[json.indexOf("Snapshot")] = 0xff.toByte() }
        file.writeBytes(bytes)
        val result = runCatching { store().saveBookSettings("book", ReadingExplanationBookSettings(configured = true)) }
        assertArrayEquals(bytes, file.readBytes())
        assertTrue(result.isFailure)
    }

    @Test fun interruptedDefaultsRenameStillSeedsUnconfiguredBooks() {
        val defaults = ReadingExplanationDefaults("detailed", ReadingExplanationDomain.PHILOSOPHY,
            ReadingExplanationPolicy.MATERIALS_ONLY)
        store().saveDefaults(defaults)
        val file = File(temporary.root, "explanations/defaults.json")
        assertTrue(file.renameTo(File(file.parentFile, "${file.name}.bak")))
        assertEquals(defaults, store().defaults())
        assertEquals(defaults.materialPolicy, store().bookSettings("new-book").materialPolicy)
        val replacement = defaults.copy(detailLevel = "short")
        store().saveDefaults(replacement)
        assertEquals(replacement, store().defaults())
    }

    @Test fun savingDefaultsDoesNotReuseAnExistingTemporaryFile() {
        val prior = File(temporary.newFolder("explanations"), "defaults.json.tmp").apply { writeText("prior") }
        store().saveDefaults(ReadingExplanationDefaults())
        assertEquals("prior", prior.readText())
    }

    @Test fun defaultsPersistAcrossBooksWithoutPersistingInferenceConsent() {
        val defaults = ReadingExplanationDefaults("detailed", ReadingExplanationDomain.PHILOSOPHY, ReadingExplanationPolicy.MATERIALS_ONLY)
        store().saveDefaults(defaults)
        assertEquals(defaults, store().defaults())
        assertFalse(defaults.toJson().has("allowPhilosophicalInference"))
    }

    @Test fun bookSettingsAreSavedPerBookAndLegacyDefaultsOnlySeedUnconfiguredBooks() {
        val legacy = ReadingExplanationDefaults("detailed", ReadingExplanationDomain.PHILOSOPHY, ReadingExplanationPolicy.MATERIALS_ONLY)
        store().saveDefaults(legacy)
        assertEquals(
            ReadingExplanationBookSettings("detailed", ReadingExplanationDomain.PHILOSOPHY,
                ReadingExplanationPolicy.MATERIALS_ONLY, "", configured = false),
            store().bookSettings("book-a")
        )
        val settingsA = ReadingExplanationBookSettings("short", ReadingExplanationDomain.CLASSICAL,
            ReadingExplanationPolicy.MATERIALS_FIRST, "provider-a", configured = true)
        val settingsB = ReadingExplanationBookSettings("medium", ReadingExplanationDomain.PHILOSOPHY,
            ReadingExplanationPolicy.MATERIALS_ONLY, "provider-b", configured = true)
        store().saveBookSettings("book-a", settingsA)
        store().saveBookSettings("book-b", settingsB)
        assertEquals(settingsA, store().bookSettings("book-a"))
        assertEquals(settingsB, store().bookSettings("book-b"))
        // Per-book settings never rewrite the legacy global defaults or each other.
        assertEquals(legacy, store().defaults())
        // Saving settings keeps this book's materials and history intact.
        val material = ReadingExplanationMaterial(name = "注本", text = "注释文本")
        store().saveMaterial("book-a", material)
        store().append(ReadingExplanationRecord(result("book-a")))
        store().saveBookSettings("book-a", settingsA.copy(providerId = "provider-c"))
        assertEquals("provider-c", store().bookSettings("book-a").providerId)
        assertEquals("注本", store().materials("book-a").single().name)
        assertEquals(1, store().history("book-a").size)
        assertFalse(settingsA.toJson().has("allowPhilosophicalInference"))
    }

    @Test fun defaultDomainFollowsLegacyChoiceWithoutResettingBookSettings() {
        val initial = store().bookSettings("book")
        assertTrue(initial.useDefaultDomain)
        assertEquals(ReadingExplanationDomain.CLASSICAL, initial.domain)
        val explicit = ReadingExplanationBookSettings("short", ReadingExplanationDomain.CLASSICAL,
            ReadingExplanationPolicy.MATERIALS_ONLY, "provider", configured = true)
        val oldJson = explicit.toJson().apply { remove("useDefaultDomain") }
        assertEquals(explicit, ReadingExplanationBookSettings.fromJson(oldJson))
        store().saveBookSettings("other", explicit)
        val inherited = explicit.copy(useDefaultDomain = true)
        store().saveBookSettings("book", inherited)
        val legacy = ReadingExplanationDefaults(domain = ReadingExplanationDomain.PHILOSOPHY)
        store().saveDefaults(legacy)
        assertEquals(inherited.copy(domain = legacy.domain), store().bookSettings("book"))
        assertEquals(explicit, store().bookSettings("other"))
        store().saveMaterial("book", ReadingExplanationMaterial(name = "Note", text = "Text"),
            store().bookSettings("book").copy(detailLevel = "medium"))
        assertTrue(store().bookSettings("book").useDefaultDomain)
        assertEquals(legacy, store().defaults())
    }

    @Test fun deletionInvalidatesInFlightGenerationsAcrossStoreInstances() {
        val oldToken = store().generationToken("book")
        store().delete("book")
        assertFalse(store().appendIfCurrent(ReadingExplanationRecord(result()), oldToken))
        assertTrue(store().history("book").isEmpty())
        val newToken = store().generationToken("book")
        assertTrue(store().appendIfCurrent(ReadingExplanationRecord(result()), newToken))
        assertEquals(1, store().history("book").size)
    }

    @Test fun simultaneousMaterialSavesAcrossInstancesDoNotLoseUpdates() {
        val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val futures = (1..16).map { index -> executor.submit {
                store().saveMaterial("book", ReadingExplanationMaterial(id = "m$index", name = "注本$index", text = "内容"))
            } }
            futures.forEach { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(16, store().materials("book").size)
        } finally {
            executor.shutdownNow()
        }
    }
}
