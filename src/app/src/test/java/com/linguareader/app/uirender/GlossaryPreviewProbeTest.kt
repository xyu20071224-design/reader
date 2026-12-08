package com.linguareader.app.uirender

import androidx.compose.material3.MaterialTheme
import com.linguareader.app.AppShapes
import com.linguareader.app.GlossaryEditorBody
import com.linguareader.app.LocalLinguaPalette
import com.linguareader.app.colorSchemeFor
import com.linguareader.app.data.Book
import com.linguareader.app.skin.provideLinguaTheme
import com.linguareader.shared.ai.BookGlossary
import com.linguareader.shared.ai.GlossaryEntry
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h780dp-xxhdpi")
class GlossaryPreviewProbeTest {
    @Test
    fun renderGlossary() {
        val book = Book(
            id = "glossary-preview",
            title = "The Fellowship of the Ring (The Lord of the Rings, Book 1)",
            author = "J. R. R. Tolkien",
            extractedDir = "",
            coverRelativePath = null,
            chapters = emptyList(),
            addedAt = 0
        )
        val glossary = BookGlossary(book.id, listOf(
            GlossaryEntry("Bilbo", "比尔博", "glossary", "本书出现 269 次", origin = "local", enabled = false),
            GlossaryEntry("Baggins", "巴金斯", "glossary", "本书出现 65 次", origin = "manual"),
            GlossaryEntry(
                "Bilbo Baggins", "比尔博·巴金斯", GlossaryEntry.KIND_CHARACTER,
                "弗罗多的叔叔，前任魔戒持有者。", origin = "auto"
            ),
            GlossaryEntry("Bag End", "袋底洞", "place", "比尔博和弗罗多的家。", origin = "auto"),
            GlossaryEntry("Bilbo's gold", "比尔博的黄金", "glossary", "关于比尔博黄金的传说。", origin = "auto")
        ))
        ComposeRenderHarness.renderDp("glossary-full-screen", 411, 780) {
            provideLinguaTheme(SkinBuiltIns.light) {
                MaterialTheme(colorScheme = colorSchemeFor(LocalLinguaPalette.current), shapes = AppShapes) {
                    GlossaryEditorBody(
                        books = listOf(book),
                        lockedBookId = book.id,
                        onLoad = { glossary },
                        onAdd = { _, _, _ -> glossary },
                        onUpdate = { _, _ -> glossary },
                        onRemove = { _, _ -> glossary },
                        onBack = {}
                    )
                }
            }
        }
    }
}
