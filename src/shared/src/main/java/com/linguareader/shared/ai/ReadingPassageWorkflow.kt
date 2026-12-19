package com.linguareader.shared.ai

import com.linguareader.shared.data.Book
import com.linguareader.shared.importer.flattenDocxScripts
import com.linguareader.shared.reader.ReadingPassageSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.File

/** Both readers use the same source selection, permissions and offline/history rules. */
object ReadingPassageWorkflow {
    suspend fun generate(
        book: Book,
        anchor: ReadingExplanationAnchor,
        question: String,
        domain: String,
        materialPolicy: String,
        allowInference: Boolean,
        previousQuestions: List<String>,
        bookContext: String,
        store: ReadingExplanationStore,
        client: AiChatClient?,
        offlineReason: String,
        failureReason: String
    ): ReadingExplanationResult = withContext(Dispatchers.IO) {
        require(anchor.bookId == book.id && anchor.chapterIndex in book.chapters.indices)
        require(anchor.originalText.isNotBlank() && anchor.originalText.length <= ReadingPassageSelection.MAX_LENGTH)
        val token = store.generationToken(book.id)
        val materials = store.materials(book.id)
        val chapters = book.chapters.map { chapter ->
            currentCoroutineContext().ensureActive()
            val file = File(book.extractedDir, chapter.relativePath)
            val text = if (!file.isFile) "" else {
                val document = Jsoup.parse(file, "UTF-8")
                if (book.sourceFormat == "docx") flattenDocxScripts(document)
                val body = document.body()
                val blocks = body.select(ReadingPassageSelection.BLOCKS)
                    .filter { block -> block.select(ReadingPassageSelection.BLOCKS).none { it !== block } }
                blocks.joinToString("\n") { it.text() }.ifBlank { body.text() }
            }
            ReadingExplanationChapter(chapter.title, text)
        }
        val excerpts = ReadingExplanationEvidence.extract(chapters, anchor, materials, materialPolicy, question)
            .map { source ->
                if (source.workId == book.id) source.copy(author = book.author, title = book.title) else source
            }
        val request = ReadingExplanationRequest(
            anchor = anchor, domain = domain, question = question.trim().take(2000), sources = excerpts,
            materialPolicy = materialPolicy, allowPhilosophicalInference = allowInference && domain == ReadingExplanationDomain.PHILOSOPHY,
            bookContext = bookContext.take(1800), previousQuestions = previousQuestions.takeLast(4).map { it.take(800) },
            bookTitle = book.title, bookAuthor = book.author
        )
        if (client == null) return@withContext ReadingExplanationEngine.offline(request, offlineReason)
        val result = try {
            ReadingExplanationEngine(client).generate(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withContext ReadingExplanationEngine.offline(request, failureReason)
        }
        currentCoroutineContext().ensureActive()
        val used = result.sources.mapTo(HashSet()) { it.workId }
        val snapshot = materials.filter { it.id in used }.map { it.copy(text = "") }
        check(store.appendIfCurrent(ReadingExplanationRecord(result = result, materials = snapshot), token))
        result
    }
}
