package com.linguareader.app.skin

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.linguareader.shared.ui.skin.ImageSkinBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

internal fun skinTestPng(color: Int): ByteArray {
    val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    try {
        bitmap.eraseColor(color)
        return ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            output.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageSkinImporterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val uri = Uri.parse("content://skin-test/photos/selection")

    private fun provideImage(bytes: ByteArray) {
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
    }

    @Test
    fun selectedContentUriProducesItsOwnPaletteAndPersists() = runBlocking {
        val teal = 0xff176963.toInt()
        provideImage(skinTestPng(teal))
        val imported = requireNotNull(ImageSkinImporter.import(context, uri, "Teal"))
        val expected = ImageSkinBuilder.fromImage(intArrayOf(teal), 1, 1, "Teal")
        assertEquals(expected.id, imported.id)
        assertEquals(expected.colors, imported.colors)
        SkinStore.selectCustom(context, imported)
        val saved = requireNotNull(SkinStore.selected(context))
        assertEquals(expected.name, saved.name)
        assertEquals(expected.colors, saved.colors)
    }

    @Test
    fun unreadableImageReturnsNoReplacement() = runBlocking {
        provideImage(byteArrayOf(1, 2, 3))
        assertNull(ImageSkinImporter.import(context, uri))
    }

    @Test
    fun transparentImageReturnsNoReplacement() = runBlocking {
        provideImage(skinTestPng(0x00000000))
        assertNull(ImageSkinImporter.import(context, uri))
    }

    @Test
    fun panoramasAreSampledBeforeAllocatingPixels() {
        assertEquals(128, ImageSkinImporter.sampleSizeFor(20_000, 120))
        assertEquals(128, ImageSkinImporter.sampleSizeFor(120, 20_000))
    }
}
