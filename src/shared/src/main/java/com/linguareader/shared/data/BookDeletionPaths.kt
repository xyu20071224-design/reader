package com.linguareader.shared.data

import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.ArrayDeque

/** Replace a file with a completed sibling temporary file, including on devices before API 26. */
fun replaceFileAtomically(temp: File, target: File) = BookDeletionPaths.replaceFileAtomically(temp, target)

/**
 * File.canonicalPath does not resolve Windows junctions. Use the JVM real-path API where
 * present; Android 23 has no java.nio.file, so access is reflective and Linux canonical paths
 * remain the fallback there. No Android or API-26 class is linked into this shared class.
 */
internal object BookDeletionPaths {
    private data class RealPathApi(val toPath: Method, val toRealPath: Method, val options: Any)
    private data class AtomicMoveApi(val move: Method, val options: Any)
    private val api: RealPathApi? by lazy {
        try {
            val option = Class.forName("java.nio.file.LinkOption")
            val options = java.lang.reflect.Array.newInstance(option, 0)
            RealPathApi(
                File::class.java.getMethod("toPath"),
                Class.forName("java.nio.file.Path").getMethod("toRealPath", options.javaClass),
                options
            )
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: NoSuchMethodException) {
            null
        }
    }
    private val atomicMoveApi: AtomicMoveApi? by lazy {
        if (api == null) null else try {
            val option = Class.forName("java.nio.file.CopyOption")
            val standard = Class.forName("java.nio.file.StandardCopyOption")
            val constants = standard.enumConstants
            val options = java.lang.reflect.Array.newInstance(option, 2)
            java.lang.reflect.Array.set(options, 0, constants.first { (it as Enum<*>).name == "REPLACE_EXISTING" })
            java.lang.reflect.Array.set(options, 1, constants.first { (it as Enum<*>).name == "ATOMIC_MOVE" })
            val path = Class.forName("java.nio.file.Path")
            AtomicMoveApi(Class.forName("java.nio.file.Files").getMethod("move", path, path, options.javaClass), options)
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: NoSuchMethodException) {
            null
        }
    }

    /** Failure is propagated; never downgrade a destructive rewrite to target.writeText. */
    fun replaceFileAtomically(temp: File, target: File) {
        require(temp.parentFile.canonicalFile == target.parentFile.canonicalFile) { "Replacement must stay in one directory" }
        val current = atomicMoveApi
        val paths = api
        if (current == null || paths == null) {
            // Android 23 uses Linux rename(2): same-directory replacement is atomic or fails.
            if (!temp.renameTo(target)) throw IOException("Could not atomically replace data file")
            return
        }
        try {
            current.move.invoke(null, paths.toPath.invoke(temp), paths.toPath.invoke(target), current.options)
        } catch (error: InvocationTargetException) {
            val cause = error.targetException
            if (cause is IOException) throw cause
            throw IOException("Could not atomically replace data file", cause)
        } catch (error: ReflectiveOperationException) {
            throw IOException("Could not verify atomic data replacement", error)
        }
    }

    private fun real(file: File): File {
        val current = api ?: return file.canonicalFile
        try {
            val path = current.toPath.invoke(file)
            return File(current.toRealPath.invoke(path, current.options).toString())
        } catch (error: InvocationTargetException) {
            val cause = error.targetException
            if (cause is IOException) throw cause
            throw IOException("Cannot resolve deletion path", cause)
        } catch (error: ReflectiveOperationException) {
            throw IOException("Cannot verify deletion path", error)
        }
    }

    private fun entryExists(file: File): Boolean {
        if (file.exists()) return true
        val parent = file.parentFile ?: return false
        if (!parent.exists()) return false
        val names = parent.list() ?: throw IOException("Cannot inspect deletion directory")
        return names.any { File(parent, it) == file }
    }

    private fun requireUnredirected(file: File) {
        if (real(file) != file.absoluteFile) throw IOException("Refusing redirected book data path: ${file.name}")
    }

    fun existingUnredirectedChild(root: File, relative: File): File? {
        require(!relative.isAbsolute && relative.invariantSeparatorsPath.split('/').none { it in setOf("", ".", "..") })
        val target = File(real(root), relative.path)
        return target.takeIf { it.exists() && real(it) == it.absoluteFile }
    }

    fun deleteBookDirectory(booksDir: File, book: Book) {
        deleteChildDirectory(booksDir, book.id, File(book.extractedDir))
    }

    fun deleteChildDirectory(parentDirectory: File, name: String, requested: File) {
        require(name.isNotBlank() && name !in setOf(".", "..") &&
            name.none { it == '/' || it == '\\' || it == ':' }) { "Invalid book directory" }
        val base = real(parentDirectory)
        val parent = requested.parentFile ?: throw IllegalArgumentException("Book directory has no parent")
        require(real(parent) == base && File(parent, name) == requested) { "Book directory does not match its name" }
        val root = File(base, name).absoluteFile
        if (!entryExists(root)) return
        requireUnredirected(root)
        if (!root.isDirectory) throw IOException("Book data root is not a directory")

        // Inspect everything before removing anything, without descending through a redirect.
        val pending = ArrayDeque<Pair<File, Boolean>>()
        val postOrder = mutableListOf<File>()
        pending.add(root to false)
        while (pending.isNotEmpty()) {
            val (file, visited) = pending.removeLast()
            requireUnredirected(file)
            if (visited || !file.isDirectory) {
                postOrder += file
            } else {
                val children = file.listFiles() ?: throw IOException("Cannot inspect book data directory")
                pending.add(file to true)
                children.forEach { pending.add(it.absoluteFile to false) }
            }
        }
        // Do not call deleteRecursively: a new directory is never traversed implicitly here.
        for (file in postOrder) {
            if (!entryExists(file)) continue
            requireUnredirected(file)
            if (!file.delete()) throw IOException("Could not remove book data: ${file.name}")
        }
    }
}
