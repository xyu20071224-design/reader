package com.linguareader.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 书架外观设置：持久化往返、预设解析、背景图导入与重置清理。
 * 图片本体存 filesDir/shelf_background/，prefs 只存文件名；文件被清理后
 * load 要自动忽略图片引用，不能指向不存在的图。
 */
@RunWith(RobolectricTestRunner::class)
class ShelfAppearanceTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /**
     * 第四轮审查 5-1 的护栏：浅色预设**不得**在深色外壳下被视为可用。
     *
     * 现象：深色墨色叠上 4 个浅色预设后对比度只有 1.02–2.56:1，几乎不可读，而默认蒙版
     * 档位（0.35）就已经失效。修复方式是深色外壳下停用预设（界面按 [isReadableOn] 判定）。
     * 这里用与 `审查附件-第四轮/contrast.py` 同源的 WCAG 相对亮度公式实测，钉死两侧行为。
     */
    @Test
    fun `light presets are readable on light chrome but not on dark chrome`() {
        ShelfBackgroundPresets.all.forEach { preset ->
            assertTrue(
                "预设 ${preset.id} 在浅色墨色下应达 4.5:1（否则浅色外壳也不可用）",
                preset.isReadableOn(LightLinguaPalette.ink)
            )
            assertFalse(
                "预设 ${preset.id} 在深色墨色下实测不可读，界面必须停用它（审查 5-1）",
                preset.isReadableOn(DarkLinguaPalette.ink)
            )
        }
    }

    @Test
    fun `default appearance follows the theme palette`() {
        val appearance = ShelfAppearance.load(context)
        assertNull(appearance.presetId)
        assertNull(appearance.imageFile)
        assertEquals(ShelfAppearance.DEFAULT_DIM_OPACITY, appearance.dimOpacity, 0.001f)
        assertFalse(appearance.isCustomized)
    }

    @Test
    fun `round trip persists preset dim and image`() {
        ShelfAppearance.save(
            context,
            ShelfAppearance(
                presetId = "sand",
                imageFile = ShelfBackgroundStore.BACKGROUND_FILE,
                dimOpacity = 0.5f
            )
        )
        val loaded = ShelfAppearance.load(context)
        assertEquals("sand", loaded.presetId)
        assertEquals(0.5f, loaded.dimOpacity, 0.001f)
        // 背景图文件并不存在（本用例没导入），load 要忽略该引用。
        assertNull(loaded.imageFile)
        assertTrue(loaded.isCustomized)
    }

    @Test
    fun `unknown preset id keeps stored value but resolves to null`() {
        assertEquals(4, ShelfBackgroundPresets.all.size)
        ShelfAppearance.save(context, ShelfAppearance(presetId = "nope"))
        val loaded = ShelfAppearance.load(context)
        assertEquals("nope", loaded.presetId)
        assertNull(loaded.preset)
        assertTrue(loaded.isCustomized)
    }

    @Test
    fun `import image replaces the fixed background file`() = runBlocking {
        val target = ShelfBackgroundStore.backgroundFile(context, ShelfBackgroundStore.BACKGROUND_FILE)
        target.parentFile?.mkdirs()
        val previous = byteArrayOf(1, 2, 3)
        target.writeBytes(previous)
        val src = File(context.cacheDir, "src.jpg")
        Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).also { bmp ->
            bmp.eraseColor(android.graphics.Color.RED)
            src.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }

        val ok = ShelfBackgroundStore.importImage(context, Uri.fromFile(src))

        assertTrue(ok)
        assertFalse(previous.contentEquals(target.readBytes()))
        ShelfAppearance.save(context, ShelfAppearance(imageFile = ShelfBackgroundStore.BACKGROUND_FILE))
        assertEquals(ShelfBackgroundStore.BACKGROUND_FILE, ShelfAppearance.load(context).imageFile)
    }

    @Test
    fun `import keeps the previous background on an unreadable uri`() = runBlocking {
        val target = ShelfBackgroundStore.backgroundFile(context, ShelfBackgroundStore.BACKGROUND_FILE)
        target.parentFile?.mkdirs()
        val previous = byteArrayOf(3, 4)
        target.writeBytes(previous)
        val ok = ShelfBackgroundStore.importImage(context, Uri.parse("file:///nonexistent/image.jpg"))
        assertFalse(ok)
        assertArrayEquals(previous, target.readBytes())
        assertEquals(listOf(target.name), target.parentFile!!.list()!!.toList())
    }

    @Test
    fun `cancel during import preserves the previous background and cleans the staged file`() = runBlocking {
        val dir = ShelfBackgroundStore.backgroundDir(context)
        dir.mkdirs()
        val target = File(dir, ShelfBackgroundStore.BACKGROUND_FILE)
        val previous = byteArrayOf(10, 20)
        target.writeBytes(previous)
        val uri = Uri.parse("content://shelf-test/background")
        val opened = CompletableDeferred<Unit>()
        val resume = CountDownLatch(1)
        val png = java.io.ByteArrayOutputStream().use { out ->
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            opened.complete(Unit)
            check(resume.await(10, TimeUnit.SECONDS))
            png.inputStream()
        }
        val import = launch { ShelfBackgroundStore.importImage(context, uri) }
        try {
            withTimeout(10_000) { opened.await() }
            import.cancel()
        } finally {
            resume.countDown()
        }
        import.join()
        assertArrayEquals(previous, target.readBytes())
        assertEquals(listOf(target.name), dir.list()!!.toList())
    }

    @Test
    fun `import clears the preset keeps the current dim and refreshes a same-name replacement`() {
        val first = ShelfAppearance(presetId = "mist", dimOpacity = 0.4f).withImportedBackground()
        val second = first.copy(dimOpacity = 0.6f).withImportedBackground()
        assertNull(second.presetId)
        assertEquals(ShelfBackgroundStore.BACKGROUND_FILE, second.imageFile)
        assertEquals(0.6f, second.dimOpacity, 0.001f)
        assertTrue(second.imageRevision > first.imageRevision)
    }

    @Test
    fun `reset clears prefs and the image file`() {
        val target = ShelfBackgroundStore.backgroundFile(context, ShelfBackgroundStore.BACKGROUND_FILE)
        target.parentFile?.mkdirs()
        target.writeBytes(byteArrayOf(1, 2, 3))
        ShelfAppearance.save(
            context,
            ShelfAppearance(presetId = "mist", imageFile = ShelfBackgroundStore.BACKGROUND_FILE)
        )

        val reset = ShelfAppearance.reset(context)

        assertFalse(target.exists())
        assertFalse(reset.isCustomized)
        assertFalse(ShelfAppearance.load(context).isCustomized)
    }
}
