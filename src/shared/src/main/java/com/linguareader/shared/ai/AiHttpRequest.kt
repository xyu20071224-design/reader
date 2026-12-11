package com.linguareader.shared.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.EmptyCoroutineContext

/** Cancel the caller immediately, then close the connection off the UI thread. */
internal suspend fun <T> withAiConnection(url: URL, request: (HttpURLConnection) -> T): T =
    suspendCancellableCoroutine { continuation ->
        Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable {
            if (!continuation.isActive) return@Runnable
            val result = runCatching {
                val connection = url.openConnection() as HttpURLConnection
                continuation.invokeOnCancellation {
                    Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable { connection.disconnect() })
                }
                try {
                    if (!continuation.isActive) return@Runnable
                    request(connection)
                } finally {
                    connection.disconnect()
                }
            }
            continuation.resumeWith(result)
        })
    }
