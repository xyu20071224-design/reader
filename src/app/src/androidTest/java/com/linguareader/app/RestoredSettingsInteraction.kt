package com.linguareader.app

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry

/** A restored modal can be laid out before its Android window has focus or its sheet stops moving. */
internal fun ComposeTestRule.tapRestoredSetting(label: String) {
    onNodeWithText(label).performScrollTo().assertIsEnabled()
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val automation = instrumentation.uiAutomation
    var windowId = -1
    var previousBounds = Rect()
    var stableSince = 0L
    waitUntil("Foreground button '$label' has stable screen coordinates", 5_000) {
        val node = automation.rootInActiveWindow?.visibleNodeWithLabel(label)
        if (node == null) {
            previousBounds.setEmpty()
            return@waitUntil false
        }
        val bounds = Rect().also(node::getBoundsInScreen)
        val now = SystemClock.uptimeMillis()
        if (bounds != previousBounds || windowId != node.windowId) {
            previousBounds = bounds
            windowId = node.windowId
            stableSince = now
        }
        !bounds.isEmpty && now - stableSince >= 120
    }
    val downTime = SystemClock.uptimeMillis()
    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
            previousBounds.exactCenterX(), previousBounds.exactCenterY(), 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event)
        } finally {
            event.recycle()
        }
    }
}

private fun AccessibilityNodeInfo.visibleNodeWithLabel(label: String): AccessibilityNodeInfo? {
    if (isVisibleToUser && (text?.toString() == label || contentDescription?.toString() == label)) return this
    return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.visibleNodeWithLabel(label) }
}
