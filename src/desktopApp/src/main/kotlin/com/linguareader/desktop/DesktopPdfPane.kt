package com.linguareader.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.PdfWordLocation
import com.linguareader.shared.data.WordLookup
import com.linguareader.shared.sync.BookSourceFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.rendering.PDFRenderer
import java.awt.image.BufferedImage
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal data class DesktopPdfPage(
    val index: Int,
    val count: Int,
    val image: BufferedImage,
    val text: DesktopPdfText
)

internal fun renderDesktopPdfPage(source: File, requestedPage: Int): DesktopPdfPage =
    Loader.loadPDF(source, IOUtils.createTempFileOnlyStreamCache()).use { document ->
        val count = document.numberOfPages
        require(count > 0) { "PDF 没有可阅读的页面。" }
        val index = requestedPage.coerceIn(0, count - 1)
        val crop = document.getPage(index).cropBox
        val edge = maxOf(crop.width, crop.height)
        require(edge.isFinite() && minOf(crop.width, crop.height) > 0f) { "PDF 页面尺寸无效。" }
        val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }
        val image = renderer.renderImage(index, minOf(3f, 2304f / edge))
        val text = try {
            extractDesktopPdfText(document, index)
        } catch (_: IOException) {
            DesktopPdfText(emptyList(), "无法读取本页文字。")
        }
        DesktopPdfPage(index, count, image, text)
    }

@Composable
internal fun DesktopPdfPane(
    book: Book,
    library: LibraryRepository,
    progressScope: CoroutineScope,
    onBack: () -> Unit,
    initialLocation: PdfWordLocation? = null,
    lookup: (@Composable (Int, WordLookup, PdfWordLocation, () -> Unit, (String) -> Unit) -> Unit)? = null
) = key(book.id, book.addedAt, book.extractedDir) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var page by remember {
        mutableIntStateOf(initialLocation?.pageIndex ?: book.chapterIndex.coerceIn(0, book.chapters.lastIndex.coerceAtLeast(0)))
    }
    var pageCount by remember { mutableIntStateOf(0) }
    var pageField by remember { mutableStateOf((page + 1).toString()) }
    var zoom by remember { mutableIntStateOf(1) }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var pageText by remember { mutableStateOf<DesktopPdfText?>(null) }
    var selection by remember { mutableStateOf<PdfTextWord?>(null) }
    var openLookup by remember { mutableStateOf(false) }
    var bookmark by remember { mutableStateOf(initialLocation) }
    var notice by remember { mutableStateOf<String?>(null) }
    var renderError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var latestPosition by remember { mutableStateOf<DesktopReadingPosition?>(null) }
    val writer = remember {
        DesktopProgressWriter(progressScope, persist = { position ->
            library.saveProgress(book, position.chapter, 0, position.progress)
        }, onFailure = { error ->
            scope.launch { saveError = "无法保存 PDF 阅读进度。${error.message.orEmpty()}" }
        })
    }
    suspend fun flushPosition() {
        latestPosition?.let(writer::submit)
        writer.flush()
    }
    DisposableEffect(writer) {
        val flushOnExit: suspend () -> Unit = { flushPosition() }
        DesktopReaderLifecycle.flushBeforeExit = flushOnExit
        onDispose {
            if (DesktopReaderLifecycle.flushBeforeExit === flushOnExit) DesktopReaderLifecycle.flushBeforeExit = null
            writer.close()
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun goToPage(index: Int) {
        if (leaving || pageCount == 0) return
        val target = index.coerceIn(0, pageCount - 1)
        pageField = (target + 1).toString()
        if (page == target) return
        page = target
        bitmap = null
        pageText = null
        selection = null
        openLookup = false
        notice = null
        renderError = null
    }

    LaunchedEffect(page) {
        val requestedPage = page
        try {
            val (actual, count, raster, text) = withContext(Dispatchers.IO) {
                val source = BookSourceFile.locate(book) ?: throw FileNotFoundException("找不到保留的原版 PDF。")
                renderDesktopPdfPage(source, requestedPage)
            }
            pageCount = count
            pageField = (actual + 1).toString()
            if (page != actual) {
                page = actual
                return@LaunchedEffect
            }
            pageText = text
            bookmark?.let { location ->
                selection = if (location.pageIndex == actual) text.resolve(location) else null
                if (selection == null) notice = "无法定位该词的原文位置。"
                bookmark = null
            }
            bitmap = raster.toComposeImageBitmap()
            if (actual != book.chapterIndex || latestPosition != null) {
                val position = DesktopReadingPosition(
                    actual, 0, if (count > 1) actual.toFloat() / (count - 1) else 0f,
                    Book.NO_LOCUS, 0, Book.ANCHOR_EXACT, (latestPosition?.revision ?: 0) + 1
                )
                latestPosition = position
                saveError = null
                writer.submit(position)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            renderError = "无法显示原版 PDF。${failure.message.orEmpty()}"
        }
    }

    Column(
        Modifier.fillMaxSize().padding(12.dp)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.PageUp, Key.DirectionLeft -> goToPage(page - 1)
                    Key.PageDown, Key.DirectionRight -> goToPage(page + 1)
                    else -> return@onKeyEvent false
                }
                true
            }.focusRequester(focus).focusable(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            TextButton(enabled = !leaving, onClick = {
                leaving = true
                scope.launch {
                    try {
                        flushPosition()
                        onBack()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        saveError = "无法保存 PDF 阅读进度。${failure.message.orEmpty()}"
                        leaving = false
                    }
                }
            }) { Text("返回书架") }
            Text(book.title, Modifier.weight(1f), maxLines = 1)
            Text("原版 PDF", style = MaterialTheme.typography.labelMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !leaving && pageCount > 0 && page > 0, onClick = { goToPage(page - 1) }) { Text("上一页") }
            TextButton(enabled = !leaving && page + 1 < pageCount, onClick = { goToPage(page + 1) }) { Text("下一页") }
            OutlinedTextField(
                value = pageField,
                onValueChange = { field -> if (field.length <= 4 && field.all { it in '0'..'9' }) pageField = field },
                label = { Text("页码") },
                enabled = !leaving && pageCount > 0,
                singleLine = true,
                modifier = Modifier.width(88.dp).onPreviewKeyEvent { event ->
                    if (event.key != Key.Enter || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    pageField.toIntOrNull()?.let { goToPage(it - 1) }
                    true
                }
            )
            if (pageCount > 0) Text(" / $pageCount")
            TextButton(enabled = !leaving && (pageField.toIntOrNull() ?: 0) in 1..pageCount, onClick = {
                pageField.toIntOrNull()?.let { goToPage(it - 1) }
            }) { Text("跳转") }
            TextButton(enabled = bitmap != null && zoom > 1, onClick = { zoom-- }) { Text("缩小") }
            TextButton(enabled = bitmap != null && zoom < 3, onClick = { zoom++ }) { Text("放大") }
        }
        saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        (notice ?: pageText?.unavailable)?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val image = bitmap
            val error = renderError
            when {
                error != null -> Text(error, color = MaterialTheme.colorScheme.error)
                image == null -> CircularProgressIndicator()
                else -> key(page, zoom) {
                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val aspect = image.width.toFloat() / image.height
                        val width = minOf(maxWidth, maxHeight * aspect) * zoom
                        val vertical = rememberScrollState()
                        val horizontal = rememberScrollState()
                        val bounds = selection?.bounds
                        LaunchedEffect(zoom) {
                            if (zoom > 1 && bounds != null) {
                                // Content width and height are both scaled about the page origin.
                                horizontal.scrollTo((horizontal.maxValue * bounds.x).toInt())
                                vertical.scrollTo((vertical.maxValue * bounds.y).toInt())
                            }
                        }
                        Box(Modifier.verticalScroll(vertical).horizontalScroll(horizontal)) {
                            val text = pageText
                            Image(
                                bitmap = image,
                                contentDescription = "原版 PDF 第 ${page + 1} 页，共 $pageCount 页",
                                modifier = Modifier.size(width, width / aspect)
                                    .drawWithContent {
                                        drawContent()
                                        bounds?.let { box ->
                                            drawRect(
                                                color = Color(0x8864A5FF),
                                                topLeft = Offset(box.left * size.width, box.top * size.height),
                                                size = Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height)
                                            )
                                        }
                                    }
                                    .then(if (lookup != null && text?.words?.isNotEmpty() == true) {
                                        Modifier.pointerInput(text) {
                                            detectTapGestures { position ->
                                                selection = text.at(position.x / size.width, position.y / size.height)
                                                openLookup = selection != null
                                                notice = null
                                            }
                                        }
                                    } else Modifier)
                            )
                        }
                    }
                }
            }
        }
        val selected = selection
        if (openLookup && selected != null && lookup != null) {
            key(selected) {
                lookup(page, selected.request, selected.location(page),
                    { openLookup = false },
                    { headword -> notice = "已收藏 $headword" })
            }
        }
    }
}
