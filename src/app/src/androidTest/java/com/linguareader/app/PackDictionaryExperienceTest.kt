package com.linguareader.app

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.packs.PackRepository
import com.linguareader.shared.packs.PackFileEntry
import com.linguareader.shared.packs.PackManifest
import com.linguareader.shared.packs.PackPayload
import com.linguareader.shared.packs.PackType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class PackDictionaryExperienceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun previewBeforeInstallingThenTryTheInstalledDictionary() {
        val id = "trial-" + UUID.randomUUID().toString()
        val folder = File(context.cacheDir, id).apply { mkdirs() }
        val pack = dictionaryArchive(folder, id)
        val repo = PackRepository(context)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: AppViewModel
                scenario.onActivity {
                    vm = ViewModelProvider(it)[AppViewModel::class.java]
                    vm.dismissLaunchPrompt()
                    vm.closeBook()
                }
                compose.onNodeWithText(context.getString(R.string.pack_discover)).performClick()
                scenario.onActivity { vm.previewPack(Uri.fromFile(pack)) }
                compose.waitUntil(30_000) { vm.packDialog.value.preview != null }
                assertNull(repo.registry().byId(id))
                compose.onNodeWithText(context.getString(R.string.pack_new_definition, DEFINITION)).assertExists()
                compose.waitUntil(30_000) {
                    compose.onAllNodesWithText(context.getString(R.string.pack_current_definition, "").trim(), substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(context.getString(R.string.pack_confirm_install)).performClick()
                compose.waitUntil(30_000) { vm.state.value.packs.items.any { it.packId == id } }
                compose.onAllNodesWithText(context.getString(R.string.pack_try_word)).onFirst().performScrollTo().performClick()
                compose.onNode(hasSetTextAction()).performTextInput(WORD)
                compose.onNodeWithTag("pack-trial-query").performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodesWithText(DEFINITION, substring = true).fetchSemanticsNodes().isNotEmpty()
                }
            }
        } finally {
            runBlocking { repo.uninstall(id) }
            folder.deleteRecursively()
        }
    }

    private fun dictionaryArchive(folder: File, id: String): File {
        val db = File(folder, "dictionary.sqlite")
        SQLiteDatabase.openOrCreateDatabase(db, null).use {
            it.execSQL("CREATE TABLE entries (word TEXT PRIMARY KEY, phonetic TEXT, translation TEXT, definition TEXT)")
            it.execSQL("CREATE TABLE forms (form TEXT, lemma TEXT)")
            it.execSQL("INSERT INTO entries VALUES (?, '', ?, '')", arrayOf(WORD, DEFINITION))
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(db.readBytes()).joinToString("") { "%02x".format(it) }
        val manifest = PackManifest(id, PackType.DICTIONARY, "1", "示例词典", "Sample dictionary", 1, 1,
            listOf(PackFileEntry(db.name, digest, db.length())), PackPayload.Dictionary(db.name, 1, "Test", "CC0"))
        val archive = File(folder, "trial.lrpack")
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            it.write(manifest.toJson().toByteArray())
            it.closeEntry()
            it.putNextEntry(ZipEntry(db.name))
            db.inputStream().use { input -> input.copyTo(it) }
            it.closeEntry()
        }
        return archive
    }

    private companion object {
        const val WORD = "harbor"
        const val DEFINITION = "n. 港湾试读"
    }
}
