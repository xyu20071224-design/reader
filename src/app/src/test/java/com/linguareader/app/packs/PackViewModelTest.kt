package com.linguareader.app.packs

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.AppViewModel
import com.linguareader.app.data.WordLookup
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.packs.BundleMember
import com.linguareader.shared.packs.PackFileEntry
import com.linguareader.shared.packs.PackManifest
import com.linguareader.shared.packs.PackPayload
import com.linguareader.shared.packs.PackType
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class PackViewModelTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun archive(id: String, version: String, type: PackType, payload: PackPayload, files: Map<String, File>): File {
        val manifest = PackManifest(
            packId = id, type = type, version = version, nameZh = id, nameEn = id,
            schemaVersion = 1, minAppVersion = 1,
            files = files.map { (name, file) -> PackFileEntry(name, ImportSupport.sha256(file), file.length()) },
            payload = payload
        )
        val output = File.createTempFile("pkg", ".lrpack", app.cacheDir)
        ZipOutputStream(output.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            zip.write(manifest.toJson().toByteArray())
            zip.closeEntry()
            files.forEach { (name, file) ->
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return output
    }

    private fun dictionary(id: String, version: String, meaning: String): File {
        val file = File.createTempFile("sql", ".db", app.cacheDir)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE entries(word TEXT PRIMARY KEY, phonetic TEXT, translation TEXT, definition TEXT)")
            db.execSQL("CREATE TABLE forms(form TEXT, lemma TEXT)")
            db.execSQL("INSERT INTO entries VALUES ('harbor', '', ?, '')", arrayOf(meaning))
        }
        return archive(id, version, PackType.DICTIONARY, PackPayload.Dictionary("d.db", 1, "", ""), mapOf("d.db" to file))
    }

    private fun await(description: String, condition: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + 20_000_000_000L
        while (System.nanoTime() < deadline) {
            main.idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue(description, condition())
    }

    @Test fun partialBundleRefreshesLookupAndList() = runBlocking {
        val repo = PackRepository(app)
        repo.install(Uri.fromFile(dictionary("dict", "1", "n. 旧释义")))
        repo.install(Uri.fromFile(dictionary("addon", "2", "n. 扩展")))
        val members = listOf(
            BundleMember(PackType.DICTIONARY, "dict", "a.lrpack", "2"),
            BundleMember(PackType.DICTIONARY, "addon", "b.lrpack", "1")
        )
        val bundle = archive("set", "1", PackType.BUNDLE, PackPayload.Bundle(members), mapOf(
            "a.lrpack" to dictionary("dict", "2", "n. 新释义"),
            "b.lrpack" to dictionary("addon", "1", "n. 替补")
        ))
        val vm = AppViewModel(app)
        val lookup = WordLookup(word = "harbor", sentence = "harbor", paragraph = "harbor", sentenceOffset = 0, x = 0f, y = 0f)
        try {
            await("Initial pack list") { vm.state.value.packs.dictionaryPack?.version == "1" }
            assertEquals("n. 旧释义", vm.lookup(lookup).entry?.senses?.first()?.text)
            vm.previewPack(Uri.fromFile(bundle))
            await("Bundle preview") { vm.packDialog.value.preview != null && !vm.state.value.packs.installing }
            assertEquals(members, vm.packDialog.value.preview!!.manifest.bundlePayload!!.members)
            assertFalse(vm.state.value.packs.items.any { it.packId == "set" })
            vm.confirmPackPreview()
            await("Partial result and refreshed active dictionary") {
                vm.packDialog.value.outcome?.failedMembers?.singleOrNull()?.member?.packId == "addon" &&
                    vm.state.value.packs.dictionaryPack?.version == "2" &&
                    vm.state.value.packs.items.any { it.packId == "set" }
            }
            assertNull(vm.packDialog.value.preview)
            assertEquals("n. 新释义", vm.lookup(lookup).entry?.senses?.first()?.text)
            val installedDictionary = repo.registry().byId("dict")!!
            vm.uninstallPack("addon")
            await("Conflicting add-on uninstalled") { vm.state.value.packs.items.none { it.packId == "addon" } }
            vm.retryPackMembers()
            await("Only failed member retried and list refreshed") {
                vm.packDialog.value.outcome?.failedMembers?.isEmpty() == true &&
                    vm.state.value.packs.items.any { it.packId == "addon" && it.version == "1" }
            }
            assertEquals(installedDictionary, repo.registry().byId("dict"))
            assertEquals("n. 新释义", vm.lookup(lookup).entry?.senses?.first()?.text)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
