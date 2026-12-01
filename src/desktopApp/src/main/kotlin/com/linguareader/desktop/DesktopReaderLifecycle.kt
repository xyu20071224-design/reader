package com.linguareader.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** No initializer holds this monitor while downloading or creating a native runtime. */
internal class DesktopNativeLifetime<T : AutoCloseable> {
    private var generation = 0L
    private var closing = false
    private var resource: T? = null

    @Synchronized fun ticket(): Long? = if (closing) null else generation
    @Synchronized fun isActive(ticket: Long): Boolean = !closing && ticket == generation
    @Synchronized fun current(): T? = resource

    fun publish(ticket: Long, value: T): Boolean {
        val accepted = synchronized(this) {
            if (closing || ticket != generation || resource != null) false
            else { resource = value; true }
        }
        if (!accepted) value.close()
        return accepted
    }

    fun discard(value: T) {
        synchronized(this) { if (resource === value) resource = null }
        value.close()
    }

    fun close() {
        val previous = synchronized(this) {
            closing = true
            generation++
            resource.also { resource = null }
        }
        previous?.close()
    }
}

internal data class DesktopBridgeMessage(val method: String, val args: JSONObject)

/** Parse before posting to a UI coroutine, so malformed EPUB messages receive a bridge failure. */
internal fun parseDesktopBridgeMessage(request: String?): DesktopBridgeMessage? {
    val pipe = request?.indexOf('|') ?: -1
    if (pipe <= 0) return null
    return DesktopBridgeMessage(request!!.take(pipe), JSONObject(request.substring(pipe + 1)))
}

internal class DesktopPositionBarrier {
    data class Ticket(val id: String, val documentToken: String, val result: CompletableDeferred<JSONObject>)
    private val pending = ConcurrentHashMap<String, Ticket>()

    fun begin(documentToken: String): Ticket = Ticket(UUID.randomUUID().toString(), documentToken, CompletableDeferred()).also {
        pending[it.id] = it
    }

    fun receive(args: JSONObject): Boolean {
        val ticket = pending.remove(args.optString("requestId")) ?: return false
        val error = when {
            args.optString("documentToken") != ticket.documentToken -> "章节已切换，未取得当前文档位置"
            args.optString("error").isNotBlank() -> args.optString("error")
            args.optInt("page", -1) < 0 || args.optInt("pageCount", 0) < 1 ||
                args.optInt("page") >= args.optInt("pageCount") -> "阅读器返回的位置无效"
            else -> null
        }
        if (error == null) ticket.result.complete(args) else ticket.result.completeExceptionally(IllegalStateException(error))
        return true
    }

    suspend fun await(ticket: Ticket, timeoutMillis: Long = 5_000): JSONObject = try {
        withTimeout(timeoutMillis) { ticket.result.await() }
    } finally { pending.remove(ticket.id, ticket) }

    fun cancel(ticket: Ticket, error: Throwable) {
        pending.remove(ticket.id, ticket)
        ticket.result.completeExceptionally(error)
    }

    fun cancelAll() {
        pending.values.forEach { cancel(it, IllegalStateException("阅读器已关闭，位置往返未完成")) }
    }

    fun script(ticket: Ticket): String = """
        requestAnimationFrame(function(){
          let payload={requestId:${JSONObject.quote(ticket.id)},documentToken:window.ReaderBridge&&window.ReaderBridge.__documentToken||''};
          try {
            if(!window.__linguaReaderInstalled || !window.lrGetPage) throw Error('阅读器尚未完成位置初始化');
            if(window.ReaderBridge.__restorePending && window.ReaderBridge.__restorePending()) {
              if(window.ReaderBridge.__startLegacyRestore)window.ReaderBridge.__startLegacyRestore();
              throw Error(window.__lrDesktopLegacyRestoreError||'阅读位置仍在还原，请稍后重试');
            }
            let locus=window.lrLocusHere?window.lrLocusHere():null;
            if(typeof locus==='string') locus=JSON.parse(locus);
            payload.page=window.lrGetPage();
            payload.pageCount=window.__lrDesktopPageCount;
            if(locus){payload.locusBlock=locus.blockIndex;payload.locusOffset=locus.charOffset;}
            if(Number.isFinite(window.__lrDesktopScrollProgress)) payload.progress=window.__lrDesktopScrollProgress;
          } catch(error){payload.error=String(error.message||error);}
          window.cefQuery({request:'desktopPosition|'+JSON.stringify(payload)});
        });
    """.trimIndent()
}
