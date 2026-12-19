package com.linguareader.app.packs

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.AppViewModel
import com.linguareader.app.data.AndroidAppContext
import com.linguareader.app.data.LibraryRepository
import com.linguareader.app.data.WordLookup
import com.linguareader.shared.data.LibraryRepository as SharedLibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.AccountSyncSession
import com.linguareader.shared.sync.HttpSyncApi
import com.linguareader.shared.sync.InMemorySecretStore
import com.linguareader.shared.sync.SyncApi
import com.linguareader.shared.sync.SyncSettings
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

    @Test fun switchingLibrariesRefreshesAudioBookTitlesAndDiscardsChapterTargets() = runBlocking {
        val context = AndroidAppContext(app)
        val library = SharedLibraryRepository(context)
        val accounts = AccountSyncSession(library.profiles, context.prefs(SyncSettings.PREFS_NAME),
            InMemorySecretStore(), library, VocabularyRepository(context)) { settings ->
            object : SyncApi by HttpSyncApi(settings.serverUrl) {
                override suspend fun login(username: String, password: String) = "token-$username"
            }
        }
        val first = SyncSettings(serverUrl = "http://127.0.0.1", username = "first")
        accounts.login(first, "fixture")
        val book = OfflinePackDemo.install(app, LibraryRepository(app), PackRepository(app))
        val vm = AppViewModel(app)
        fun audio() = vm.state.value.packs.items.singleOrNull { it.audio?.bookId == book.id }?.audio
        try {
            await("First account's audio book") { audio()?.bookTitle == book.title }
            assertTrue(vm.openPackChapter(book, 0))
            assertEquals(book.id to 0, vm.packReaderTarget.value)
            vm.refreshPacks()

            accounts.login(first.copy(username = "second"), "fixture")
            vm.onLibraryProfileChanged()
            assertNull(vm.packReaderTarget.value)
            assertNull(audio()?.bookTitle)
            await("Installed pack remains available without the first account's book") { audio() != null }
            assertNull(audio()?.bookTitle)
            assertFalse(vm.openPackChapter(book, 0))
            assertNull(vm.state.value.currentBook)
            assertNull(vm.packReaderTarget.value)

            accounts.login(first, "fixture")
            vm.onLibraryProfileChanged()
            await("Returning to the first account restores the book title") { audio()?.bookTitle == book.title }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test fun partialBundleRefreshesLookupAndList() = runBlocking {
        val repo = PackRepository(app)
        repo.install(Uri.fromFile(dictionary("dict", "1", "n. 旧释义")))
        repo.setActiveDictionary("dict")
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
            // refreshPacks and refresh finish independently. Let the latter publish the initial
            // vocabulary on Main and release its transaction before runBlocking calls lookup.
            await("Initial pack list and vocabulary") {
                !vm.state.value.loading && vm.state.value.packs.dictionaryPack?.version == "1"
            }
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

    @Test fun readerComparisonPreservesDefaultAndVocabularyAndCanUseBuiltinFromPackDefault() = runBlocking {
        val repo = PackRepository(app)
        repo.install(Uri.fromFile(dictionary("reader-first", "1", "n. 第一词典释义")))
        repo.install(Uri.fromFile(dictionary("reader-second", "1", "n. 第二词典释义")))
        assertNull("Installing comparison dictionaries keeps ECDICT as default", repo.registry().activeDictionary)
        val vm = AppViewModel(app)
        val request = WordLookup("harbor", "The harbor is quiet.", "The harbor is quiet.", 4, 0f, 0f)
        try {
            await("Initial vocabulary") { !vm.state.value.loading }
            val choices = vm.readerDictionaries()
            assertTrue(choices.any { it.packId == null })
            assertTrue(choices.any { it.packId == "reader-first" })
            assertTrue(choices.any { it.packId == "reader-second" })
            val vocabularyBefore = vm.state.value.savedWords
            val first = vm.lookupInReaderDictionary(request, choices.single { it.packId == "reader-first" })
            val second = vm.lookupInReaderDictionary(request, choices.single { it.packId == "reader-second" })
            assertEquals("n. 第一词典释义", first.result.entry?.senses?.single()?.text)
            assertEquals("n. 第二词典释义", second.result.entry?.senses?.single()?.text)
            assertEquals("reader-first", first.source.packId)
            assertEquals("reader-second", second.source.packId)
            assertNull(repo.registry().activeDictionary)
            assertEquals(vocabularyBefore, vm.state.value.savedWords)

            repo.setActiveDictionary("reader-first")
            val primary = vm.lookupForReader(request)
            assertEquals("reader-first", primary.source.packId)
            assertEquals(first.result, primary.result)
            val builtin = vm.lookupInReaderDictionary(request, choices.single { it.packId == null })
            assertNull(builtin.source.packId)
            assertTrue(builtin.source.license.contains("MIT"))
            assertTrue(builtin.result.entry?.senses?.isNotEmpty() == true)
            assertEquals("reader-first", repo.registry().activeDictionary)
            assertEquals(first.result, vm.lookupForReader(request).result)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
