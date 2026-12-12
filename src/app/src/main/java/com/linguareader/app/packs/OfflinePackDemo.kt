package com.linguareader.app.packs

import android.content.Context
import android.net.Uri
import com.linguareader.app.data.Book
import com.linguareader.app.data.LibraryRepository
import com.linguareader.shared.tts.TtsPipelineContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** An opt-in, self-contained book and narration. Reopening the demo keeps reading progress. */
object OfflinePackDemo {
    private const val BOOK_ID = "db4a9644fdb16cb3e302"
    private const val PACK_ID = "harbor-demo-audio"
    private val installLock = Mutex()

    suspend fun install(context: Context, library: LibraryRepository, packs: PackRepository): Book =
        withContext(Dispatchers.IO) {
            installLock.withLock {
                val book = library.loadBooks().firstOrNull { it.id == BOOK_ID }
                    ?: withAsset(context, "harbor.epub") { file ->
                        library.importDownloadedFile(file, "The Harbor Light")
                    }
                check(book.id == BOOK_ID)
                val audio = packs.registry().byId(PACK_ID)?.manifest?.audioPayload
                // A valid checksum alone does not guarantee compatible segment numbers.
                if (audio == null || audio.bookId != book.id ||
                    audio.pipelineVersion != TtsPipelineContract.VERSION || !packs.verify(PACK_ID).ok
                ) {
                    withAsset(context, "harbor.lrpack") { file -> packs.install(Uri.fromFile(file)) }
                }
                book
            }
        }

    private suspend fun <T> withAsset(context: Context, name: String, action: suspend (File) -> T): T {
        val file = File.createTempFile("harbor-", "." + name.substringAfterLast('.'), context.cacheDir)
        try {
            context.assets.open("offline-demo/$name").use { source ->
                file.outputStream().use { output -> source.copyTo(output) }
            }
            return action(file)
        } finally {
            file.delete()
        }
    }
}
