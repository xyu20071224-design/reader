package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.alignment.CorpusReviewText
import com.linguareader.shared.data.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class TranslationReviewAnchor(val chapter: Int, val sentence: String, val paragraph: String)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun TranslationReviewDialog(
    service: DesktopTranslationService,
    book: Book,
    method: ReviewMethod,
    anchor: TranslationReviewAnchor? = null,
    onClose: () -> Unit,
    onChanged: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var workspace by remember { mutableStateOf<DesktopTranslationService.ReviewWorkspace?>(null) }
    var busy by remember { mutableStateOf(true) }
    var notice by remember { mutableStateOf("") }
    var sourceFrom by remember { mutableStateOf("") }
    var sourceTo by remember { mutableStateOf("") }
    var targetFrom by remember { mutableStateOf("") }
    var targetTo by remember { mutableStateOf("") }
    var level by remember { mutableStateOf(ReviewLevel.SENTENCE) }
    var reviewer by remember { mutableStateOf("") }
    var basis by remember { mutableStateOf("") }
    var attested by remember { mutableStateOf(false) }
    val independent = method == ReviewMethod.INDEPENDENT

    fun operate(action: suspend () -> Unit) {
        busy = true
        notice = ""
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice = failure.message ?: "无法保存审核"
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(book.id, method, anchor) {
        operate {
            val opened = service.reviewWorkspace(book, method)
            workspace = opened
            val corpus = opened.corpus
            if (anchor != null) {
                val positions = corpus.source.chapterOccurrences(anchor.chapter, anchor.sentence, anchor.paragraph)
                sourceFrom = positions.singleOrNull()?.let { (it + 1).toString() }.orEmpty()
                if (positions.size > 1) notice = "当前原句出现多次，请使用下方编号核对上下文。"
                val suggestion = opened.candidate(anchor.chapter, anchor.sentence, anchor.paragraph)
                suggestion?.let { match ->
                    val span = corpus.target.locate(match.chinese)
                    targetFrom = span?.let { (it.first + 1).toString() }.orEmpty()
                    targetTo = span?.takeIf { it.count > 1 }?.let { (it.first + it.count).toString() }.orEmpty()
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (independent) "独立人工审核" else "纠正本地译文") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 605.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val opened = workspace
                if (opened != null) {
                    val corpus = opened.corpus
                    if (!opened.canEdit) Text("原文已修改。请重新对齐后再提交审核。")
                    if (independent) Text("请直接依据原文和译本标定完整跨度。")
                    ReviewSpanFields("原文 · ${corpus.sourceEdition.title}", corpus.source, sourceFrom, sourceTo,
                        { sourceFrom = it }, { sourceTo = it })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReviewLevel.entries.forEach { choice ->
                            FilterChip(selected = level == choice, onClick = { level = choice },
                                label = { Text(choice.label()) })
                        }
                    }
                    if (level != ReviewLevel.MISS) {
                        ReviewSpanFields("译文 · ${corpus.targetEdition.title}", corpus.target, targetFrom, targetTo,
                            { targetFrom = it }, if (level == ReviewLevel.SENTENCE) ({ targetTo = it }) else null)
                    }
                    if (!independent) {
                        corpus.source.sentences.getOrNull(position(sourceFrom) ?: -1)?.let { sentence ->
                            val paragraph = corpus.source.chapters[sentence.chapter].paragraphs[sentence.paragraph]
                            val raw = opened.candidate(sentence.chapter, sentence.text, paragraph)
                            Text(raw?.let { "算法候选 · ${it.chinese}" } ?: "当前跨度无算法候选",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    OutlinedTextField(reviewer, { reviewer = it }, Modifier.fillMaxWidth(), label = { Text("审核人") },
                        singleLine = true)
                    OutlinedTextField(basis, { basis = it }, Modifier.fillMaxWidth(),
                        label = { Text(if (independent) "依据（版本、核对方法或参考资料）" else "修订说明（选填）") })
                    if (independent) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(attested, { attested = it })
                        Text("我独立核对了这条对应关系，未参考算法候选或个人修订")
                    }
                    if (opened.history.isNotEmpty()) Text("审核历史", style = MaterialTheme.typography.titleSmall)
                    opened.history.asReversed().forEach { review ->
                        val status = corpus.status(review)
                        Text("${status.label()} · ${review.reviewer} · ${review.time.take(10)}",
                            style = MaterialTheme.typography.labelMedium)
                        Text(review.source.text, style = MaterialTheme.typography.bodySmall)
                        Text(review.target?.text ?: "此处无对应译文", style = MaterialTheme.typography.bodySmall)
                        if (status != ReviewStatus.UNDONE) TextButton(enabled = !busy, onClick = {
                            operate {
                                service.undoReview(book, review.id)
                                workspace = service.reviewWorkspace(book, method)
                                notice = "已撤销审核"
                                onChanged()
                            }
                        }) { Text("撤销") }
                    }
                }
                if (notice.isNotBlank()) Text(notice)
            }
        },
        confirmButton = {
            val opened = workspace
            val from = position(sourceFrom)
            val to = position(sourceTo) ?: from
            val zhFrom = position(targetFrom)
            val zhTo = position(targetTo) ?: zhFrom
            TextButton(enabled = !busy && opened?.canEdit == true && from != null && to != null &&
                (level == ReviewLevel.MISS || zhFrom != null) && reviewer.isNotBlank() &&
                (!independent || attested && basis.isNotBlank()), onClick = {
                if (opened != null && from != null && to != null) operate {
                    val result = service.saveReview(book, opened, method,
                        TranslationReviewRequest(from, to, zhFrom, zhTo, level, reviewer, basis, attested))
                    workspace = service.reviewWorkspace(book, method)
                    notice = if (result == ReviewStatus.ACTIVE) "审核已保存并生效" else "已保存，完整跨度无法唯一定位，待复核"
                    attested = false
                    onChanged()
                }
            }) { Text("确认审核") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("关闭") } }
    )
}

@Composable
private fun ReviewSpanFields(title: String, side: CorpusReviewText, first: String, last: String,
    editFirst: (String) -> Unit, editLast: ((String) -> Unit)?) {
    Text(title, style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(first, editFirst, Modifier.weight(1f),
            label = { Text(if (editLast == null) "段内任一句编号" else "起始句编号") }, singleLine = true)
        if (editLast != null) OutlinedTextField(last, editLast, Modifier.weight(1f),
            label = { Text("结束句（选填）") }, singleLine = true)
    }
    if (side.sentences.isEmpty()) return
    val cursor = (position(first) ?: 0).coerceIn(side.sentences.indices)
    val end = (position(last) ?: cursor).takeIf { editLast != null }?.coerceIn(side.sentences.indices) ?: cursor
    val preview = if (editLast == null) side.paragraph(cursor) else runCatching { side.select(cursor, end) }.getOrNull()
    Text("共 ${side.sentences.size} 句 · 第 ${side.sentences[cursor].chapter + 1} 章",
        style = MaterialTheme.typography.labelMedium)
    if (first.isNotBlank() && preview != null) Text(preview.text, style = MaterialTheme.typography.bodyMedium)
    Column {
        side.sentences.subList((cursor - 2).coerceAtLeast(0), (cursor + 4).coerceAtMost(side.sentences.size))
            .forEach { sentence ->
                TextButton(onClick = { editFirst((sentence.index + 1).toString()) }) {
                    Text("${sentence.index + 1}. ${sentence.text}")
                }
            }
    }
    Row {
        TextButton(enabled = cursor > 0, onClick = { editFirst((cursor - 4).coerceAtLeast(0).plus(1).toString()) }) {
            Text("前几句")
        }
        TextButton(enabled = cursor < side.sentences.lastIndex, onClick = {
            editFirst((cursor + 4).coerceAtMost(side.sentences.lastIndex).plus(1).toString())
        }) { Text("后几句") }
    }
}

private fun position(value: String): Int? = value.trim().toIntOrNull()?.takeIf { it > 0 }?.minus(1)
private fun ReviewLevel.label() = when (this) {
    ReviewLevel.SENTENCE -> "连续句"
    ReviewLevel.PARAGRAPH -> "整段译文"
    ReviewLevel.MISS -> "无对应"
}
private fun ReviewStatus.label() = when (this) {
    ReviewStatus.ACTIVE -> "已生效"
    ReviewStatus.NEEDS_REVIEW -> "待复核"
    ReviewStatus.UNDONE -> "已撤销"
}

