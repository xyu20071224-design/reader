package com.linguareader.app.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.linguareader.app.Accent
import com.linguareader.app.Ink
import com.linguareader.app.R
import com.linguareader.app.UiTags
import com.linguareader.app.OfflineChapterPlayButton
import com.linguareader.app.offlineChapterStatusText
import com.linguareader.app.tts.OfflineChapterItem
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.components.SheetDivider
import com.linguareader.app.data.Book
import com.linguareader.app.skin.LocalDesignTokens

/**
 * 章节目录弹层。
 *
 * ## 职责
 *
 * 列出全书章节，点章节或节标题后跳转。已保存的章显示离线状态和独立播放按钮；
 * 选择待缓存章节由另一个面板处理，单击缓存选项不会触发 [onSelect]。
 *
 * ## 依赖的外部状态
 *
 * - [book]：只读 `chapters` 的标题列表（**不读** `book.id` / `progress` / 译本字段）；
 * - [currentChapter]：仅用于高亮当前行；
 * - [onSelect] / [onDismiss]：两个回调。
 *
 * 不读 `ReaderOverlays`、不碰 `ReaderController`、不参与 WebView 协议与 TTS 高亮。
 * 换章的真实动作（`selectChapter` + 落盘 + 通知 TTS）**全部留在 `ReaderScreen`**，
 * 这也是它能独立出来的原因：**这里只负责「用户点了第几章」这一个事实**。
 *
 * ## 为什么可以独立
 *
 * 目录是阅读页里唯一一个「纯数据展示」的弹层。抽出后调用点只剩：
 * `if (overlays.contents) { ReaderContentsSheet(...) }`。
 *
 * ## 迁移状态
 *
 * 本文件从 `ReaderScreen.kt` **原样搬出**（P3 拆解第二笔），逻辑零改动。
 * 样式已在阅读页第一笔迁到 [LocalDesignTokens]。
 *
 * @param book 当前书（只用章节标题）
 * @param currentChapter 当前章索引（0-based），用于高亮
 * @param onSelect 点击某章时回调，参数是 **0-based** 章索引
 * @param onDismiss 关闭弹层
 */
@Composable
internal fun ReaderContentsSheet(
    book: Book,
    currentChapter: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    onSelectSection: (Int, String) -> Unit = { i, _ -> onSelect(i) },
    onOpenAudio: (() -> Unit)? = null,
    onChooseOfflineChapters: (() -> Unit)? = null,
    offlineChapters: Map<Int, OfflineChapterItem> = emptyMap(),
    onPlayOffline: ((Int) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState()
) {
    LinguaSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.reader_contents),
        // 内容体自己带 LazyColumn（列表自身不产生块间距），关掉容器的默认 spacedBy，
        // 否则标题与列表之间会多出一份 spacing.m。
        contentArrangement = Arrangement.Top
    ) {
        onChooseOfflineChapters?.let {
            LinguaTextButton(stringResource(R.string.offline_chapter_select), onClick = it,
                modifier = Modifier.testTag("tts-cache-open"))
        }
        onOpenAudio?.let { LinguaTextButton(stringResource(R.string.pack_book_audio), onClick = it) }
        ContentsBody(
            book = book,
            currentChapter = currentChapter,
            onSelect = onSelect,
            onSelectSection = onSelectSection,
            offlineChapters = offlineChapters,
            onPlayOffline = onPlayOffline,
            listState = listState
        )
    }
}

/**
 * 目录的**内容体**，与 sheet 外壳解耦。
 *
 * 理由与其余已迁弹层一致：`ModalBottomSheet` 在渲染台里画不进位图，抽出内容体才能
 * 出迁移前后的对照图。代价也一样——**不再自带纸色底**，单独使用时调用方必须补齐
 * （渲染台见 `ReaderShellRenderTest`）。
 *
 * 横向留白不再自己写：由 [LinguaSheet] 的 content 槽提供 `spacing.l`。
 * 滚动容器 `LazyColumn` **仍然由本组件自己拥有**——换外壳时最容易丢的就是它
 * （PacksSheet 迁移踩过：`verticalScroll` 挂在外壳上，换壳后长内容拖不动）。
 */
@Composable
internal fun ContentsBody(
    book: Book,
    currentChapter: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onSelectSection: (Int, String) -> Unit = { i, _ -> onSelect(i) },
    offlineChapters: Map<Int, OfflineChapterItem> = emptyMap(),
    onPlayOffline: ((Int) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState()
) {
    val t = LocalDesignTokens.current
    // ⚠️ 高度上限必须保留：迁移前是 `LazyColumn(Modifier.fillMaxHeight(.72f))`。
    // 拿掉上限后列表会「撑到弹层满高」，章节多的书目录会顶到状态栏下面 —— 那是
    // 可见的布局变化，不属于「只换外壳」。这里原样保留 72%，只把字面量命名化。
    // READER_CONTENTS_SHEET 原本挂在 ModalBottomSheet 上（LinguaSheet 不收 modifier，
    // 与 ReviewUi 的 REVIEW_SHEET 同一处理）；内容体是它的子树，语义查找照样命中。
    LazyColumn(
        modifier
            .fillMaxWidth()
            .fillMaxHeight(ContentsMaxHeightFraction)
            .testTag(UiTags.READER_CONTENTS_SHEET),
        state = listState
    ) {
        book.chapters.forEachIndexed { chapterIndex, chapter ->
            val sections = chapter.sections
            items(maxOf(1, sections.size)) { sectionIndex ->
                val section = sections.getOrNull(sectionIndex)
                val number = if (sections.size > 1) "${chapterIndex + 1}.${sectionIndex + 1}" else "${chapterIndex + 1}"
                val pdf = book.sourceFormat == "pdf"
                val child = pdf && !section?.fragment.isNullOrEmpty()
                val title = section?.title ?: chapter.title
                val offline = if (sectionIndex == 0) offlineChapters[chapterIndex] else null
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)
                        .then(if (sectionIndex == 0) Modifier.testTag("tts-toc-$chapterIndex") else Modifier)
                        .clickable {
                            if (section == null) onSelect(chapterIndex) else onSelectSection(chapterIndex, section.fragment)
                        }
                        .defaultMinSize(minHeight = t.controlHeight)
                        .padding(vertical = t.spacing.s)) {
                        Text(
                            if (pdf) title else "$number. $title",
                            modifier = if (child) Modifier.padding(start = t.spacing.l) else Modifier,
                            color = if (chapterIndex == currentChapter) Accent else Ink,
                            style = if (child) t.typography.caption else t.typography.body,
                            fontWeight = when {
                                child -> FontWeight.Normal
                                chapterIndex == currentChapter -> FontWeight.Bold
                                pdf -> FontWeight.SemiBold
                                else -> FontWeight.Normal
                            }
                        )
                        if (offline != null) Text(offlineChapterStatusText(offline), style = t.typography.caption,
                            color = t.colors.inkSoft)
                    }
                    if (offline?.canPlay == true && onPlayOffline != null) {
                        OfflineChapterPlayButton(chapterIndex, chapter.title) { onPlayOffline(chapterIndex) }
                    }
                }
                SheetDivider()
            }
        }
    }
}

/**
 * 目录列表相对弹层可用高度的占比（迁移前就是 `.72f`）。
 *
 * 必须保留：不加上限时 LazyColumn 会把弹层撑到满高，长目录会顶进状态栏。
 * 这是**布局**约束不是样式值，因此待在调用点、不进 token。
 */
private const val ContentsMaxHeightFraction = .72f
