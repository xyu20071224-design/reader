package com.linguareader.desktop

import org.cef.CefSettings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopCefProfileTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun profileAndLogAreCreatedUnderEachExplicitHomeRatherThanSystemDefaults() {
        val firstHome = tmp.newFolder("first-home")
        val secondHome = tmp.newFolder("second-home")
        val first = CefSettings()
        val second = CefSettings()
        val firstRoot = configureDesktopCefProfile(firstHome, first)
        val secondRoot = configureDesktopCefProfile(secondHome, second)
        assertTrue(firstRoot.isDirectory)
        assertTrue(File(first.cache_path).isDirectory)
        assertEquals(File(firstHome, "chromium-profile").canonicalPath, first.root_cache_path)
        assertEquals(File(firstRoot, "Default").canonicalPath, first.cache_path)
        assertEquals(File(firstHome, "jcef.log").canonicalPath, first.log_file)
        assertNotEquals(firstRoot.canonicalPath, secondRoot.canonicalPath)
        assertTrue(File(second.cache_path).toPath().startsWith(secondRoot.toPath()))
    }

    @Test fun existingNonDirectoryProfileIsPreservedAndConfigurationFailsExplicitly() {
        val home = tmp.newFolder("blocked-home")
        val original = File(home, "chromium-profile").apply { writeText("preserve existing data") }
        val settings = CefSettings()
        try { configureDesktopCefProfile(home, settings); fail("non-directory profile accepted") }
        catch (expected: IllegalStateException) { assertTrue(expected.message.orEmpty().contains("Chromium")) }
        assertEquals("preserve existing data", original.readText())
        assertNull(settings.root_cache_path)
    }
}
