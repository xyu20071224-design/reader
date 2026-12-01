package com.linguareader.desktop

import com.linguareader.shared.data.Book
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.UUID

internal data class DesktopReadingPosition(
    val chapter: Int,
    val page: Int,
    val progress: Float,
    val locusBlock: Int,
    val locusOffset: Int,
    val locusAnchor: String,
    val revision: Long = 0
)

/** A page owns a token: late messages from the previous chapter cannot change its successor. */
internal class DesktopReaderProgress(book: Book) {
    private val lastChapter = book.chapters.lastIndex.coerceAtLeast(0)
    @Volatile var token: String = UUID.randomUUID().toString()
        private set
    private var position = DesktopReadingPosition(
        book.chapterIndex.coerceIn(0, lastChapter), book.pageIndex.coerceAtLeast(0),
        book.progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f,
        book.locusBlockIndex, book.locusCharOffset.coerceAtLeast(0), book.locusAnchor
    )

    @Synchronized fun snapshot(): DesktopReadingPosition = position

    @Synchronized fun changeChapter(chapter: Int, atEnd: Boolean = false): DesktopReadingPosition {
        val target = chapter.coerceIn(0, lastChapter)
        if (target == position.chapter) return position
        token = UUID.randomUUID().toString()
        position = DesktopReadingPosition(target, 0, if (atEnd) 1f else 0f, Book.NO_LOCUS, 0,
            if (atEnd) Book.ANCHOR_CHAPTER_END else Book.ANCHOR_CHAPTER_START, position.revision + 1)
        return position
    }

    @Synchronized fun accept(
        documentToken: String, page: Int, count: Int, locusBlock: Int, locusOffset: Int,
        restoring: Boolean = false, scrollProgress: Float? = null, legacyLayoutSettled: Boolean = false
    ): DesktopReadingPosition? {
        if (documentToken != token || page < 0 || count < 1 || page >= count) return null
        if (scrollProgress != null && !scrollProgress.isFinite()) return null
        // Early font/image measurements can temporarily have one page. Do not destroy a legacy restore target.
        if (restoring && !legacyLayoutSettled && position.locusBlock < 0 && position.locusAnchor == Book.ANCHOR_EXACT &&
            page < position.page && count <= position.page) return null
        position = position.copy(
            page = page,
            progress = scrollProgress?.coerceIn(0f, 1f) ?: if (count > 1) page.toFloat() / (count - 1) else 0f,
            locusBlock = if (locusBlock >= 0) locusBlock else position.locusBlock,
            locusOffset = if (locusBlock >= 0) locusOffset.coerceAtLeast(0) else position.locusOffset,
            locusAnchor = if (locusBlock >= 0) Book.ANCHOR_EXACT else position.locusAnchor,
            revision = position.revision + 1
        )
        return position
    }
}

/** The scaffold owns the scope, so leaving the reader cannot cancel a queued final write. */
internal class DesktopProgressWriter(
    scope: CoroutineScope,
    private val persist: suspend (DesktopReadingPosition) -> Unit,
    private val onFailure: (Throwable) -> Unit
) {
    private data class Write(val position: DesktopReadingPosition?, val barrier: CompletableDeferred<Unit>? = null)
    private val writes = Channel<Write>(Channel.UNLIMITED)
    private var newestRevision = Long.MIN_VALUE
    init {
        scope.launch(Dispatchers.IO) {
            var failure: Throwable? = null
            for (write in writes) {
                if (write.position != null) {
                    try { persist(write.position); failure = null }
                    catch (error: Exception) { failure = error; onFailure(error) }
                }
                val problem = failure
                write.barrier?.let { if (problem == null) it.complete(Unit) else it.completeExceptionally(problem) }
            }
        }
    }
    @Synchronized fun submit(position: DesktopReadingPosition) {
        // An event may have been accepted before a chapter/back action and reach the queue later.
        if (position.revision < newestRevision) return
        newestRevision = position.revision
        check(writes.trySend(Write(position)).isSuccess)
    }
    suspend fun flush() {
        val barrier = CompletableDeferred<Unit>()
        writes.send(Write(null, barrier))
        barrier.await()
    }
    fun close() { writes.close() }
}

internal object DesktopReaderLifecycle {
    @Volatile var flushBeforeExit: (suspend () -> Unit)? = null
}
