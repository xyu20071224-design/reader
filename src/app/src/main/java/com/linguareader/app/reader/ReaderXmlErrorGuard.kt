package com.linguareader.app.reader

/**
 * 检测 WebView 当前页是否为 Chromium 的 XML 解析错误页。
 *
 * 历史/异常章节 XHTML 若仍含非法 XML 字符，WebView 会显示 Chromium 生成的错误页：
 * DOM 里带 `<parsererror>`，或正文含 “This page contains the following errors …
 * Below is a rendering of the page up to the first error.” 这类特征。错误页上不能
 * 继续注入阅读器脚本，否则脚本会叠加到错误页上。
 */
internal object ReaderXmlErrorGuard {
    private const val MAX_ERROR_PAGE_TEXT_LENGTH = 4000
    internal const val INTRO_MARKER = "this page contains the following errors"
    internal const val OUTRO_MARKER = "below is a rendering of the page up to the first error"
    internal const val ERROR_LINE_MARKER = "error on line"
    internal val DETAIL_MARKERS = listOf(
        "pcdata invalid char",
        "not well-formed",
        "xml parsing error",
        "unexpected end of",
        "extra content at the end of the document",
        "document is empty"
    )

    /** evaluateJavascript 回传 JSON 字面量；JS 检测脚本返回布尔值，这里做保守解析。 */
    fun parseDetectionResult(result: String?): Boolean =
        result?.trim()?.trim('"')?.equals("true", ignoreCase = true) == true

    /**
     * 与 [detectionScript] 同一口径的纯 Kotlin 判定，供单测覆盖错误页特征与正常章节不误伤。
     * [hasParserErrorElement] 对应错误页 DOM 里的 `<parsererror>` 节点。
     */
    fun looksLikeErrorPage(text: String, hasParserErrorElement: Boolean = false): Boolean {
        if (hasParserErrorElement) return true
        val normalized = text.trim()
        if (normalized.isEmpty() || normalized.length > MAX_ERROR_PAGE_TEXT_LENGTH) return false
        val lower = normalized.lowercase()
        val hasIntro = INTRO_MARKER in lower
        val hasOutro = OUTRO_MARKER in lower
        val hasErrorLine = ERROR_LINE_MARKER in lower
        val hasDetail = DETAIL_MARKERS.any { it in lower }
        return hasIntro && (hasOutro || (hasErrorLine && hasDetail))
    }

    val detectionScript: String = """
        (function() {
          try {
            var doc = document;
            if (!doc) return false;
            var root = doc.documentElement;
            var hasParserError = false;
            if (doc.getElementsByTagName) {
              hasParserError = doc.getElementsByTagName('parsererror').length > 0;
            }
            if (!hasParserError && root && root.nodeName &&
                String(root.nodeName).toLowerCase() === 'parsererror') {
              hasParserError = true;
            }
            if (hasParserError) return true;
            var text = '';
            if (doc.body && typeof doc.body.innerText === 'string') text = doc.body.innerText;
            if (!text && root) text = root.textContent || '';
            text = String(text || '').replace(/^\s+|\s+$/, '');
            if (!text || text.length > $MAX_ERROR_PAGE_TEXT_LENGTH) return false;
            var lower = text.toLowerCase();
            var hasIntro = lower.indexOf(${quoteJs(INTRO_MARKER)}) !== -1;
            var hasOutro = lower.indexOf(${quoteJs(OUTRO_MARKER)}) !== -1;
            var hasErrorLine = lower.indexOf(${quoteJs(ERROR_LINE_MARKER)}) !== -1;
            var hasDetail = false;
            var details = ${DETAIL_MARKERS.joinToString(", ", "[", "]") { quoteJs(it) }};
            for (var i = 0; i < details.length; i++) {
              if (lower.indexOf(details[i]) !== -1) { hasDetail = true; break; }
            }
            return hasIntro && (hasOutro || (hasErrorLine && hasDetail));
          } catch (e) {
            return false;
          }
        })()
    """.trimIndent()

    private fun quoteJs(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
