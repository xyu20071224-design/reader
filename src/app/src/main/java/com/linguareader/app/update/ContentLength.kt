package com.linguareader.app.update

import java.net.URLConnection

/** API 23 没有 getContentLengthLong；直接解析响应头，避免 Int 长度在大资源上溢出。 */
internal fun URLConnection.compatibleContentLength(): Long =
    getHeaderField("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it >= 0L } ?: -1L
