package com.linguareader.app.data

import android.content.Context
import com.linguareader.shared.sync.SyncProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import java.io.File
import kotlin.coroutines.CoroutineContext

/** Shares the initiating account's directory across nested book repositories and dispatcher changes. */
internal class BookProfileFiles(context: Context) {
    private val profiles = SyncProfiles.forFiles(context.filesDir)
    private data class Owner(val profiles: SyncProfiles, val root: File)

    val root: File get() = owner.get()?.takeIf { it.profiles === profiles }?.root ?: profiles.dataDir
    val isActive: Boolean get() = root == profiles.dataDir

    /** Bind several repository calls without changing the caller's dispatcher (e.g. a UI job). */
    fun binding(book: Book): CoroutineContext =
        owner.asContextElement(Owner(profiles, profiles.dataDirForBook(book) ?: root))

    fun io(book: Book? = null): CoroutineContext {
        val selected = root
        val bookRoot = book?.let(profiles::dataDirForBook)
        check(bookRoot == null || bookRoot == selected) { "Book belongs to a different account" }
        return Dispatchers.IO + owner.asContextElement(Owner(profiles, selected))
    }

    private companion object {
        val owner = ThreadLocal<Owner?>()
    }
}
