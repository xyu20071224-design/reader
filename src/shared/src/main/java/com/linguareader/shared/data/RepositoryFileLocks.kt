package com.linguareader.shared.data

import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Facades and sync adapters can hold separate repository instances for the same path. */
internal object RepositoryFileLocks {
    private val locks = ConcurrentHashMap<String, Mutex>()
    fun forFile(file: File): Mutex = locks.computeIfAbsent(file.canonicalPath) { Mutex() }
}
