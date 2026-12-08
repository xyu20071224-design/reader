package com.linguareader.app.packs

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.data.DictionaryRepository
import com.linguareader.app.data.WordLookup
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.packs.PackFileEntry
import com.linguareader.shared.packs.PackManifest
import com.linguareader.shared.packs.PackPayload
import com.linguareader.shared.packs.PackType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class PackRecoveryInstrumentedTest {
    @Test fun damagedRegistryPreservesAndRestoresRealDictionary() = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(target.cacheDir, "pack-recovery-" + System.nanoTime()).apply { check(mkdir()) }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
        }
        try {
            val database = File(root, "example.db")
            SQLiteDatabase.openOrCreateDatabase(database, null).use { db ->
                db.execSQL("CREATE TABLE entries (word TEXT PRIMARY KEY, phonetic TEXT, translation TEXT, definition TEXT)")
                db.execSQL("CREATE TABLE forms (form TEXT, lemma TEXT)")
                db.execSQL("INSERT INTO entries VALUES ('harbor', '', 'n. 港口', '')")
            }
            val digest = ImportSupport.sha256(database)
            val manifest = PackManifest(
                packId = "harbor-dict", type = PackType.DICTIONARY, version = "1.0",
                nameZh = "港口词典", nameEn = "Harbor dictionary", schemaVersion = 1, minAppVersion = 1,
                files = listOf(PackFileEntry(database.name, digest, database.length())),
                payload = PackPayload.Dictionary(database.name, 1, "fixture", "")
            )
            val selected = File(root, "harbor.lrpack")
            ZipOutputStream(selected.outputStream()).use { output ->
                output.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
                output.write(manifest.toJson().toByteArray())
                output.closeEntry()
                output.putNextEntry(ZipEntry(database.name))
                database.inputStream().use { it.copyTo(output) }
                output.closeEntry()
            }
            val repo = PackRepository(context)
            repo.preview(Uri.fromFile(selected)).use { preview ->
                assertEquals("harbor" to "n. 港口", preview.dictionaryExample)
                assertFalse(repo.installDetailed(preview.source).dictionaryChanged)
            }
            assertNull(repo.dictionarySource())
            repo.setActiveDictionary(manifest.packId)
            val installed = requireNotNull(repo.dictionarySource())
            File(repo.packsRoot, PackRepository.REGISTRY_NAME).writeText("{")
            val reopened = PackRepository(context)
            assertNotNull(reopened.reloadWithError().error)
            assertTrue(reopened.residuals().isEmpty())
            assertEquals(0L, reopened.cleanResiduals())
            assertEquals(digest, ImportSupport.sha256(installed))
            assertEquals(1, reopened.repairRegistry())
            reopened.setActiveDictionary(manifest.packId)
            assertTrue(reopened.verify(manifest.packId).ok)
            val dictionary = DictionaryRepository(context) { reopened.dictionarySource() }
            try {
                val lookup = WordLookup(
                    word = "harbor", sentence = "harbor", paragraph = "harbor",
                    sentenceOffset = 0, x = 0f, y = 0f
                )
                assertEquals("n. 港口", dictionary.lookup(lookup).entry?.senses?.first()?.text)
            } finally {
                dictionary.invalidate()
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
