package com.linguareader.desktop

import org.json.JSONException
import org.junit.Assert.*
import org.junit.Test

class DesktopBridgeMessageTest {
    @Test fun malformedJsonIsRejectedSynchronouslyBeforeUiDispatch() {
        try { parseDesktopBridgeMessage("onPageChanged|{broken"); fail("malformed JSON accepted") }
        catch (_: JSONException) { /* Native callback returns failure; no UI coroutine is launched. */ }
        assertNull(parseDesktopBridgeMessage("no-separator"))
        assertNull(parseDesktopBridgeMessage(null))
    }

    @Test fun escapedTextAndPipeInBodyKeepTheOriginalBridgeMeaning() {
        val parsed = parseDesktopBridgeMessage("onWord|{\"word\":\"can't\",\"sentence\":\"a|b \\\"quote\\\"\"}")!!
        assertEquals("onWord", parsed.method)
        assertEquals("can't", parsed.args.getString("word"))
        assertEquals("a|b \"quote\"", parsed.args.getString("sentence"))
    }
}
