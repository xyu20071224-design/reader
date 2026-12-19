package com.linguareader.shared.reader

import com.linguareader.shared.ai.ReadingExplanationAnchor
import org.json.JSONObject

/** Read only the browser's active range. No translation is triggered by selecting text. */
object ReadingPassageSelection {
    const val MAX_LENGTH = 4000
    // Explanation anchors follow the evidence order, including non-spoken PDF footnotes.
    const val BLOCKS = "p, li, h1, h2, h3, h4, h5, h6, blockquote, td, figcaption, pre, div, section, article, header, footer, " +
        "aside[data-pdf-page][role=\"doc-footnote\"]"

    val script = """
        (function () {
            const selection = window.getSelection();
            const root = document.getElementById('lingua-reader-content');
            if (!root || !selection || !selection.rangeCount || selection.isCollapsed) return null;
            const range = selection.getRangeAt(0);
            if (!root.contains(range.commonAncestorContainer)) return null;
            const text = selection.toString().trim();
            if (!text) return null;
            if (text.length > $MAX_LENGTH) return {tooLong:true};
            const selector = '$BLOCKS';
            const blocks = Array.from(root.querySelectorAll(selector))
                .filter(el => !el.querySelector(selector) && el.innerText.trim());
            const index = blocks.findIndex(el => el.contains(range.startContainer));
            const block = blocks[index];
            let start = -1, end = -1;
            if (block && block.contains(range.endContainer)) {
                const prefix = document.createRange();
                prefix.selectNodeContents(block);
                prefix.setEnd(range.startContainer, range.startOffset);
                const leading = range.toString().match(/^\s*/)[0];
                start = (prefix.toString() + leading).replace(/\s+/g, ' ').trimStart().length;
                end = start + text.replace(/\s+/g, ' ').length;
            }
            return {text:text, block:index, start:start, end:end};
        })()
    """.trimIndent()

    fun anchor(bookId: String, chapter: Int, payload: JSONObject): ReadingExplanationAnchor? {
        val text = payload.optString("text").trim()
        if (text.isBlank() || text.length > MAX_LENGTH) return null
        return ReadingExplanationAnchor(bookId, chapter, payload.optInt("block", -1),
            payload.optInt("start", -1), payload.optInt("end", -1), text)
    }
}
