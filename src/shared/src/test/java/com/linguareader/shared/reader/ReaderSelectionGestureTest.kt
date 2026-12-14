package com.linguareader.shared.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** Execute the production pointer handlers; the browser's native Range is covered on device. */
class ReaderSelectionGestureTest {
    @Test
    fun selectionHasPriorityWithoutBreakingWordTapsAndTouchSwipes() {
        val nodeAvailable = runCatching {
            val process = ProcessBuilder("node", "--version").redirectErrorStream(true).start()
            process.waitFor(15, TimeUnit.SECONDS) && process.exitValue() == 0
        }.getOrDefault(false)
        assumeTrue("Node is needed to execute the production pointer handlers", nodeAvailable)
        val fragment = ReaderCoreJs.CONTENT
            .substringAfter("// Native ranges and their handles")
            .substringBefore("let savedWords = [];")
            .let { "// Native ranges and their handles$it" }
        val file = File.createTempFile("reader-selection-handlers-", ".js").apply {
            writeText(fragment)
            deleteOnExit()
        }
        val runner = File("src/test/resources/reader/run-selection-gestures.js")
        val process = ProcessBuilder("node", runner.absolutePath, file.absolutePath)
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue("Selection gesture runner timed out", process.waitFor(30, TimeUnit.SECONDS))
        assertEquals(output, 0, process.exitValue())
        assertTrue(output, output.contains("SELECTION_GESTURES_OK 10 scenarios"))
    }
}
