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

    @Test fun defaultsPersistAcrossBooksWithoutPersistingInferenceConsent() {
        val defaults = ReadingExplanationDefaults("detailed", ReadingExplanationDomain.PHILOSOPHY, ReadingExplanationPolicy.MATERIALS_ONLY)
        store().saveDefaults(defaults)
        assertEquals(defaults, store().defaults())
        assertFalse(defaults.toJson().has("allowPhilosophicalInference"))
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
