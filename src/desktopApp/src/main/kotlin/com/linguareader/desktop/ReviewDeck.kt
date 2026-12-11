package com.linguareader.desktop

/** Stable review selection with an in-flight guard for asynchronous answers. */
internal data class ReviewDeck(
    val wordIds: List<String>,
    val cursor: Int = 0,
    val pendingWordId: String? = null
) {
    val currentId: String? get() = wordIds.getOrNull(cursor)
    val answerPending: Boolean get() = pendingWordId != null

    fun beginAnswer(wordId: String): ReviewDeck? =
        if (pendingWordId == null && currentId == wordId) copy(pendingWordId = wordId) else null

    fun finishAnswer(wordId: String, succeeded: Boolean): ReviewDeck? =
        if (pendingWordId != wordId) null
        else copy(cursor = if (succeeded) cursor + 1 else cursor, pendingWordId = null)
}
