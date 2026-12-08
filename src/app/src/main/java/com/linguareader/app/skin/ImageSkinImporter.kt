package com.linguareader.app.skin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.linguareader.shared.ui.skin.ImageSkinBuilder
import com.linguareader.shared.ui.skin.SkinSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** 从相册读取少量像素，在后台线程生成图片皮肤。 */
object ImageSkinImporter {
    private const val TARGET_SIZE = 128

    /** 无法打开、解码或提取颜色时返回 null，由界面保留当前皮肤。 */
    suspend fun import(
        context: Context,
        uri: Uri,
        name: String = "图片皮肤"
    ): SkinSpec? = withContext(Dispatchers.IO) {
        val bitmap = try {
            decodeSampled(context, uri)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return@withContext null

        try {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            ImageSkinBuilder.fromImageOrNull(pixels, width, height, name)
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeSampled(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val input = resolver.openInputStream(uri) ?: return null
        input.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    /** 按长边采样，限制全景照片和长截图的解码内存。 */
    internal fun sampleSizeFor(width: Int, height: Int): Int {
        var sample = 1
        val longest = maxOf(width, height)
        while (longest / (sample * 2) >= TARGET_SIZE) sample *= 2
        return sample
    }
}
