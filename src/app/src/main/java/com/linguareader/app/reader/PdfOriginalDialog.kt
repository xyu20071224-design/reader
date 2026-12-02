package com.linguareader.app.reader

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linguareader.app.R
import com.linguareader.app.data.Book
import com.linguareader.shared.sync.BookSourceFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private data class PageRaster(val page: Int, val bitmap: Bitmap)

@Composable
internal fun PdfOriginalDialog(book: Book, initialPage: Int, onDismiss: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(initialPage.coerceAtLeast(0)) }
    var total by remember { mutableIntStateOf(0) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var translation by remember { mutableStateOf(Offset.Zero) }
    var rendered by remember { mutableStateOf<PageRaster?>(null) }
    var unavailable by remember { mutableStateOf(false) }

    fun goToPage(index: Int) {
        zoom = 1f
        translation = Offset.Zero
        page = index
    }

    // A single open renderer lives only while the dialog is visible. Decode at display
    // size first, then increase resolution after a zoom gesture settles.
    LaunchedEffect(book.id) {
        try {
            withContext(Dispatchers.IO) {
                val source = BookSourceFile.locate(book) ?: throw java.io.FileNotFoundException()
                ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        withContext(Dispatchers.Main.immediate) {
                            total = renderer.pageCount
                            page = page.coerceIn(0, total - 1)
                        }
                        snapshotFlow { Triple(page, viewport, ceil(zoom.toDouble()).toInt()) }
                            .collectLatest { (index, size, zoomStep) ->
                                if (size.width <= 0 || size.height <= 0) return@collectLatest
                                if (zoomStep > 1) delay(140)
                                val bitmap = renderer.openPage(index).use { pdfPage ->
                                    val fit = min(size.width.toDouble() / pdfPage.width, size.height.toDouble() / pdfPage.height)
                                    val maxEdge = 4096.0 / maxOf(pdfPage.width, pdfPage.height)
                                    val maxArea = sqrt(3_000_000.0 / (pdfPage.width.toDouble() * pdfPage.height))
                                    val scale = minOf(fit * zoomStep, maxEdge, maxArea)
                                    Bitmap.createBitmap(
                                        (pdfPage.width * scale).toInt().coerceAtLeast(1),
                                        (pdfPage.height * scale).toInt().coerceAtLeast(1),
                                        Bitmap.Config.ARGB_8888
                                    ).also {
                                        it.eraseColor(android.graphics.Color.WHITE)
                                        pdfPage.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                }
                                withContext(Dispatchers.Main.immediate) { rendered = PageRaster(index, bitmap) }
                            }
                    }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            unavailable = true
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_back))
                    }
                    Text(
                        if (total == 0) stringResource(R.string.pdf_open_original)
                        else stringResource(R.string.pdf_original_number, page + 1, total),
                        Modifier.weight(1f)
                    )
                    IconButton(onClick = { goToPage(page - 1) }, enabled = page > 0 && !unavailable) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.pdf_previous_original))
                    }
                    IconButton(onClick = { goToPage(page + 1) }, enabled = page + 1 < total && !unavailable) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.pdf_next_original))
                    }
                }
                if (initialPage < 0 && !unavailable) {
                    Text(stringResource(R.string.pdf_original_unmapped), Modifier.padding(horizontal = 16.dp))
                }
                val raster = rendered?.takeIf { it.page == page }?.bitmap
                val gestures = rememberTransformableState { scale, pan, _ ->
                    val next = (zoom * scale).coerceIn(1f, 4f)
                    if (raster != null && viewport.width > 0 && viewport.height > 0) {
                        val fit = min(viewport.width.toFloat() / raster.width, viewport.height.toFloat() / raster.height)
                        val maxX = ((raster.width * fit * next - viewport.width) / 2f).coerceAtLeast(0f)
                        val maxY = ((raster.height * fit * next - viewport.height) / 2f).coerceAtLeast(0f)
                        translation = Offset(
                            (translation.x * next / zoom + pan.x).coerceIn(-maxX, maxX),
                            (translation.y * next / zoom + pan.y).coerceIn(-maxY, maxY)
                        )
                    }
                    zoom = next
                }
                Box(
                    Modifier.fillMaxWidth().weight(1f).onSizeChanged { viewport = it }.clipToBounds()
                        .transformable(gestures),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        unavailable -> Text(stringResource(R.string.pdf_original_unavailable), Modifier.padding(16.dp))
                        raster == null -> CircularProgressIndicator()
                        else -> Image(
                            raster.asImageBitmap(), stringResource(R.string.pdf_original_image, page + 1),
                            Modifier.fillMaxSize().graphicsLayer {
                                scaleX = zoom; scaleY = zoom
                                translationX = translation.x; translationY = translation.y
                            },
                            contentScale = ContentScale.Fit
                        )
                    }
                }
                if (raster != null && !unavailable) {
                    val zoomLabel = stringResource(R.string.pdf_original_zoom)
                    TextButton(
                        onClick = {
                            zoom = if (zoom < 1.9f) 2f else if (zoom < 3.9f) 4f else 1f
                            translation = Offset.Zero
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally).semantics { contentDescription = zoomLabel }
                    ) { Text("${(zoom * 100).roundToInt()}%") }
                }
            }
        }
    }
}
