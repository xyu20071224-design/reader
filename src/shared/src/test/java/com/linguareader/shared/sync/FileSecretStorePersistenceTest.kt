package com.linguareader.shared.sync

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class FileSecretStorePersistenceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun invalidFileIsUnavailableAndPutAndRemoveCannotDiscardIt() {
        val file = temporary.newFile("fixture.json").apply { writeText("{incomplete") }
        val store = FileSecretStore(file)
        assertNull(store.get("a"))
        assertThrows(IOException::class.java) { store.put("b", "test") }
        assertEquals("{incomplete", file.readText())
        assertThrows(IOException::class.java) { store.remove("a") }
        assertEquals("{incomplete", file.readText())
    }

    @Test fun trailingDocumentCannotBeOverwrittenByASecondKey() {
        val json = """{"a":"first"} {"b":"second"}"""
        val file = temporary.newFile("two.json").apply { writeText(json) }
        val store = FileSecretStore(file)
        assertThrows(IOException::class.java) { store.put("c", "third") }
        assertEquals(json, file.readText())
        assertNull(store.get("a"))
    }

    @Test fun priorTemporaryFileIsNotModifiedByNormalWrites() {
        val file = File(temporary.root, "fixture.json")
        val prior = temporary.newFile("fixture.json.tmp").apply { writeText("prior") }
        val store = FileSecretStore(file)
        store.put("a", "first")
        FileSecretStore(file).put("b", "second")
        store.remove("b")
        assertEquals("first", FileSecretStore(file).get("a"))
        assertEquals("prior", prior.readText())
    }

    @Test fun invalidUtf8InsideAValueCannotBeRewrittenByAnotherPut() {
        val bytes = """{"a":"X"}""".toByteArray().apply { this[6] = 0xff.toByte() }
        val file = temporary.newFile("invalid.json").apply { writeBytes(bytes) }
        val store = FileSecretStore(file)
        val failure = runCatching { store.put("b", "fixture") }.exceptionOrNull()
        assertArrayEquals(bytes, file.readBytes())
        assertTrue(failure is IOException)
        assertNull(store.get("a"))
    }
}
