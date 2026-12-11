package com.linguareader.shared.data

import com.linguareader.shared.res.SharedString
import org.json.JSONArray
import org.json.JSONObject

data class ChapterSection(val title: String, val fragment: String)

data class Chapter(
    val title: String,
    val relativePath: String,
    val sections: List<ChapterSection> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject()
        .put("title", title)
        .put("relativePath", relativePath)
        .apply {
            if (sections.isNotEmpty()) put("sections", JSONArray().apply {
                sections.forEach { put(JSONObject().put("title", it.title).put("fragment", it.fragment)) }
            })
        }

    companion object {
        fun fromJson(json: JSONObject) = Chapter(
            title = json.getString("title"),
            relativePath = json.getString("relativePath"),
            sections = json.optJSONArray("sections")?.let { list ->
                (0 until list.length()).map { i ->
                    val entry = list.getJSONObject(i)
                    ChapterSection(entry.getString("title"), entry.getString("fragment"))
                }
            }.orEmpty()
        )
    }
}

data class Book(
    val id: String,
    val title: String,
    val author: String,
    val extractedDir: String,
    val coverRelativePath: String?,
    val chapters: List<Chapter>,
    val addedAt: Long,
    val chapterIndex: Int = 0,
    /**
     * 章内页码。**派生展示量，不是位置真相**——它随字号、行距、屏幕方向、分栏
     * 变化，同一段文字在竖屏是第 4 页、横屏可能是第 7 页（2026-09-01 真机实测
     * 旋转后内容位置倒退约一成）。位置真相是下面的 [locusBlockIndex] 锚点。
     *
     * 迁移期（到 v1.6.0）继续双写：老书首次打开时还没有锚点，仍靠它落位，
     * 落位后立刻算出锚点写回。见「重构方案-位置语义统一与因果标记.md」§5。
     */
    val pageIndex: Int = 0,
    val progress: Float = 0f,
    /**
     * 阅读位置的语义锚点：章内第 N 个 TTS_BLOCK 叶子块（与听书侧同一套块序）。
     * -1 = 尚无锚点（老数据或从未打开过），此时回退到 [pageIndex]。
     */
    val locusBlockIndex: Int = -1,
    /** 锚点块内的归一化文本字符偏移；长段落横跨多页时靠它区分。 */
    val locusCharOffset: Int = 0,
    /** 语义锚：exact / chapter-start / chapter-end。末页不再用哨兵页码表达。 */
    val locusAnchor: String = ANCHOR_EXACT,
    /**
     * 阅读/听书位置最后一次变更的墙钟时间（毫秒）。同步冲突裁决用，见
     * `com.linguareader.shared.sync.ConflictResolver`。0 = 从未记录（老数据）。
     */
    val progressUpdatedAt: Long = 0L,
    val sourceFormat: String = "epub",
    /** Last listened position: chapter and sentence index inside that chapter. */
    val ttsChapterIndex: Int = 0,
    val ttsSentenceIndex: Int = 0,

    /**
     * 用户为这本英文书配的中文译本。id 指向导入到 files/translations/ 的书，
     * 它本身不出现在书架上。
     */
    val translationBookId: String = "",
    val translationTitle: String = "",
    val translationAlignedAt: Long = 0L,
    /** Null for legacy metadata, where the default pair (0, 0) is ambiguous. */
    val listeningPositionRecorded: Boolean? = null
) {
    val hasTranslation: Boolean get() = translationBookId.isNotBlank()

    /**
     * 译本是否为 AI 生成（[AI_TRANSLATION_ID_PREFIX] 前缀）。导入的出版译本
     * 不得被机器改写——句级重翻等编辑入口只对 AI 译本开放。导入书的 id 是
     * SHA-256 十六进制，不可能以 "ai-" 开头（'i' 非十六进制字符），天然无歧义。
     */
    val isAiTranslation: Boolean get() = translationBookId.startsWith(AI_TRANSLATION_ID_PREFIX)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("author", author)
        .put("extractedDir", extractedDir)
        .put("coverRelativePath", coverRelativePath)
        .put("chapters", JSONArray().apply { chapters.forEach { put(it.toJson()) } })
        .put("addedAt", addedAt)
        .put("chapterIndex", chapterIndex)
        .put("pageIndex", pageIndex)
        .put("progress", progress.toDouble())
        .put("locusBlockIndex", locusBlockIndex)
        .put("locusCharOffset", locusCharOffset)
        .put("locusAnchor", locusAnchor)
        .put("progressUpdatedAt", progressUpdatedAt)
        .put("sourceFormat", sourceFormat)
        .put("ttsChapterIndex", ttsChapterIndex)
        .put("ttsSentenceIndex", ttsSentenceIndex)
        .put("listeningPositionRecorded", listeningPositionRecorded)
        .put("translationBookId", translationBookId)
        .put("translationTitle", translationTitle)
        .put("translationAlignedAt", translationAlignedAt)

    /** 有语义锚点可用（否则调用方回退到 [pageIndex]）。 */
    val hasLocus: Boolean get() = locusBlockIndex >= 0 || locusAnchor != ANCHOR_EXACT

    companion object {
        /** AI 生成译本的 id / 目录名前缀（实现在 ai/AiTranslationRepository）。 */
        const val AI_TRANSLATION_ID_PREFIX = "ai-"

        /** [locusBlockIndex] 的「尚无锚点」取值。 */
        const val NO_LOCUS = -1
        const val ANCHOR_EXACT = "exact"
        const val ANCHOR_CHAPTER_START = "chapter-start"
        const val ANCHOR_CHAPTER_END = "chapter-end"

        fun fromJson(json: JSONObject): Book {
            val chapterArray = json.getJSONArray("chapters")
            return Book(
                id = json.getString("id"),
                title = json.getString("title"),
                author = json.optString("author"),
                extractedDir = json.getString("extractedDir"),
                coverRelativePath = json.optString("coverRelativePath").takeIf { it.isNotBlank() },
                chapters = (0 until chapterArray.length()).map {
                    Chapter.fromJson(chapterArray.getJSONObject(it))
                },
                addedAt = json.optLong("addedAt"),
                chapterIndex = json.optInt("chapterIndex"),
                pageIndex = json.optInt("pageIndex"),
                progress = json.optDouble("progress").toFloat(),
                // 老数据没有这三个键：blockIndex 缺省 -1 表示「还没有锚点」，
                // 打开这本书时会走一次旧的页码还原，落位后立刻补写。
                locusBlockIndex = json.optInt("locusBlockIndex", NO_LOCUS),
                locusCharOffset = json.optInt("locusCharOffset", 0),
                locusAnchor = json.optString("locusAnchor").ifBlank { ANCHOR_EXACT },
                // 老 metadata.json 没有这个键：0 = 无版本信息（同步时按 tie-break 保守处理）。
                progressUpdatedAt = json.optLong("progressUpdatedAt"),
                sourceFormat = json.optString("sourceFormat", "epub").ifBlank { "epub" },
                ttsChapterIndex = json.optInt("ttsChapterIndex"),
                ttsSentenceIndex = json.optInt("ttsSentenceIndex"),
                translationBookId = json.optString("translationBookId"),
                translationTitle = json.optString("translationTitle"),
                translationAlignedAt = json.optLong("translationAlignedAt"),
                listeningPositionRecorded = json.opt("listeningPositionRecorded") as? Boolean
            )
        }
    }
}

data class WordLookup(
    val word: String,
    val sentence: String,
    val paragraph: String,
    val sentenceOffset: Int,
    val x: Float,
    val y: Float
)

/** Position of the selected occurrence on the crop- and rotation-adjusted original PDF page. */
data class PdfWordLocation(val pageIndex: Int, val x: Float, val y: Float, val surface: String) {
    init {
        require(pageIndex >= 0 && x in 0f..1f && y in 0f..1f && surface.isNotBlank())
    }

    internal fun toJson(): JSONObject = JSONObject()
        .put("pageIndex", pageIndex)
        .put("x", x.toDouble())
        .put("y", y.toDouble())
        .put("surface", surface)

    companion object {
        internal fun fromJson(json: JSONObject): PdfWordLocation? {
            val page = json.optInt("pageIndex", -1)
            val x = json.optDouble("x").toFloat()
            val y = json.optDouble("y").toFloat()
            val surface = json.optString("surface")
            if (page < 0 || x !in 0f..1f || y !in 0f..1f || surface.isBlank()) return null
            return PdfWordLocation(page, x, y, surface)
        }
    }
}

data class SavedWord(
    val id: String,
    val headword: String,
    val phonetic: String,
    val meaning: String,
    /** Book-specific AI meaning saved alongside the local dictionary sense. */
    val aiMeaning: String = "",
    val aiSource: String = "",
    val aiExplanation: String = "",
    val sentence: String,
    val bookId: String,
    val bookTitle: String,
    val chapterTitle: String,
    val addedAt: Long,
    val reviewLevel: Int = 0,
    val nextReviewAt: Long = 0L,
    val reviewCount: Int = 0,
    /**
     * 正文里实际出现过的形态（headword=study 时的 studied/studying…）。
     * 阅读页整词高亮要用：只按原型做子串匹配会漏掉变形，又会误伤 apple 里的 app。
     * 老数据没有这个字段，读取时回退为空列表。
     */
    val surfaceForms: List<String> = emptyList(),
    /**
     * 该记录最后一次修改的墙钟时间（毫秒）。同步冲突裁决用，见
     * `com.linguareader.shared.sync.ConflictResolver`。0 = 从未记录（老数据）。
     */
    val updatedAt: Long = 0L,
    val pdfLocation: PdfWordLocation? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("headword", headword)
        .put("phonetic", phonetic)
        .put("meaning", meaning)
        .put("aiMeaning", aiMeaning)
        .put("aiSource", aiSource)
        .put("aiExplanation", aiExplanation)
        .put("sentence", sentence)
        .put("bookId", bookId)
        .put("bookTitle", bookTitle)
        .put("chapterTitle", chapterTitle)
        .put("addedAt", addedAt)
        .put("reviewLevel", reviewLevel)
        .put("nextReviewAt", nextReviewAt)
        .put("reviewCount", reviewCount)
        .put("surfaceForms", JSONArray().apply { surfaceForms.forEach { put(it) } })
        .put("updatedAt", updatedAt)
        .put("pdfLocation", pdfLocation?.toJson())

    companion object {
        fun fromJson(json: JSONObject) = SavedWord(
            id = json.getString("id"),
            headword = json.getString("headword"),
            phonetic = json.optString("phonetic"),
            meaning = json.optString("meaning"),
            aiMeaning = json.optString("aiMeaning"),
            aiSource = json.optString("aiSource"),
            aiExplanation = json.optString("aiExplanation"),
            sentence = json.optString("sentence"),
            bookId = json.optString("bookId"),
            bookTitle = json.optString("bookTitle"),
            chapterTitle = json.optString("chapterTitle"),
            addedAt = json.optLong("addedAt"),
            reviewLevel = json.optInt("reviewLevel"),
            nextReviewAt = json.optLong("nextReviewAt"),
            reviewCount = json.optInt("reviewCount"),
            surfaceForms = json.optJSONArray("surfaceForms")?.let { array ->
                (0 until array.length())
                    .map { array.optString(it) }
                    .filter { it.isNotBlank() }
            }.orEmpty(),
            // 老 vocabulary.json 没有这个键：0 = 无版本信息。
            updatedAt = json.optLong("updatedAt"),
            pdfLocation = json.optJSONObject("pdfLocation")?.let(PdfWordLocation::fromJson)
        )
    }
}

data class ReaderPreferences(
    val fontPercent: Int = 100,
    val lineHeight: Float = 1.65f,
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val fontFamily: ReaderFont = ReaderFont.SERIF
)

/**
 * 阅读主题。显示名走资源间接层（[labelRes] 是 [SharedString] 符号，决策 4；
 * 平台侧经 resolve() 映射到各自资源表，Android 见 app/res/AndroidStrings.kt）；
 * 颜色仍以 hex 存储并经 ReaderScripts.preferenceScript
 * 注入为 CSS 变量。除正文底/字色外还携带「标记类」变体：生词下划线、链接装饰、选区与
 * TTS 高亮的浅色值在夜间(#171717)底上对比不足（#8D5535 约 2.97:1，卡在 3:1 门槛下，
 * 真机人工判「费劲」辨认），深色主题换提亮变体（#C98A5E 约 6.2:1，与外壳
 * DarkLinguaPalette.accent 同源，保持色相只提亮度）。
 */
enum class ReaderTheme(
    val labelRes: SharedString,
    val background: String,
    val foreground: String,
    /** 生词点状下划线（.lr-saved-word 的 text-decoration-color）。 */
    val markColor: String,
    /** 链接下划线装饰色（正文链接文字仍是 foreground）。 */
    val linkColor: String,
    /**
     * 待复习生词下划线色（.lr-due-word 的 text-decoration-color）。
     * 与普通生词的 markColor 点线并存，用于分辨「已到复习时间」的词。
     */
    val dueColor: String,
    /** 文本选区背景（半透明棕）。 */
    val selectionWash: String,
    /** TTS 整句高亮底（半透明棕）。 */
    val highlightWash: String,
    val artworkMode: String? = null
) {
    // dueColor 初值沿用各主题既有的 linkColor：该值已被 ReaderScriptsTest 的
    // ≥3:1 对比度守卫覆盖，待复习词的区分主要靠「实线 + 2px」而非换色相；
    // 将来要单独调色只改这一列，不会牵动链接装饰。
    PAPER(SharedString.THEME_PAPER, "#F7F3EA", "#27231F", "#8D5535", "#9b6b43", "#9b6b43", "rgba(184,132,83,.28)", "rgba(184,132,83,.32)"),
    WHITE(SharedString.THEME_WHITE, "#FFFFFF", "#181818", "#8D5535", "#9b6b43", "#9b6b43", "rgba(184,132,83,.28)", "rgba(184,132,83,.32)"),
    SEPIA(SharedString.THEME_SEPIA, "#E9DFC7", "#352F26", "#8D5535", "#9b6b43", "#9b6b43", "rgba(184,132,83,.28)", "rgba(184,132,83,.32)"),
    GREEN(SharedString.THEME_GREEN, "#CCE8CF", "#243329", "#8D5535", "#9b6b43", "#9b6b43", "rgba(184,132,83,.26)", "rgba(184,132,83,.30)"),
    MORANDI(SharedString.THEME_MORANDI, "#E2D8D2", "#3A3330", "#8D5535", "#9b6b43", "#9b6b43", "rgba(184,132,83,.28)", "rgba(184,132,83,.32)"),
    DARK(SharedString.THEME_DARK, "#171717", "#E8E3DA", "#C98A5E", "#D7A072", "#D7A072", "rgba(201,138,94,.30)", "rgba(201,138,94,.38)"),
    AMOLED(SharedString.THEME_AMOLED, "#000000", "#E8E3DA", "#C98A5E", "#D7A072", "#D7A072", "rgba(201,138,94,.30)", "rgba(201,138,94,.38)"),
    LANTERN_DAY(SharedString.THEME_LANTERN_DAY, "#F7F3EA", "#27231F", "#8D5535", "#9b6b43", "#9b6b43", "rgba(184,132,83,.28)", "rgba(184,132,83,.32)", artworkMode = "day"),
    LANTERN_NIGHT(SharedString.THEME_LANTERN_NIGHT, "#171717", "#E8E3DA", "#C98A5E", "#D7A072", "#D7A072", "rgba(201,138,94,.30)", "rgba(201,138,94,.38)", artworkMode = "night")
}

enum class ReaderFont(val labelRes: SharedString, val css: String) {
    SERIF(SharedString.FONT_SERIF, "Georgia, 'Times New Roman', serif"),
    SANS(SharedString.FONT_SANS, "-apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif"),
    MONO(SharedString.FONT_MONO, "'Droid Sans Mono', 'Courier New', monospace"),
    CONDENSED(SharedString.FONT_CONDENSED, "'Roboto Condensed', 'sans-serif-condensed', 'Arial Narrow', sans-serif"),
    CURSIVE(SharedString.FONT_CURSIVE, "'Dancing Script', 'Segoe Script', cursive")
}
