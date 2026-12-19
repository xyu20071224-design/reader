package com.linguareader.app

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry

/** A restored modal can be laid out before its Android window has focus or its sheet stops moving. */
internal fun ComposeTestRule.tapRestoredSetting(label: String) {
    val button = onNodeWithText(label).performScrollTo().assertIsEnabled()
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val automation = instrumentation.uiAutomation
    var windowId = -1
    var previousBounds = Rect()
    var stableSince = 0L
    waitUntil("Foreground button '$label' has stable screen coordinates", 5_000) {
        val node = automation.rootInActiveWindow?.visibleNodeWithLabel(label)
        // A cached accessibility node can report the same old coordinates throughout
        // a sheet transition. Check its live bounds before starting the stability window.
        if (node == null || !node.refresh() || !node.isVisibleToUser || !node.isEnabled ||
            !button.isDisplayed()
        ) {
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
        // As in VocabularyNavigationAcceptanceTest, allow the window transition to settle.
        !bounds.isEmpty && now - stableSince >= 350
    }
    instrumentation.waitForIdleSync()
    val downTime = SystemClock.uptimeMillis()
    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
        // Keep a real press interval, without retrying a missed tap or triggering a long press.
        if (action == MotionEvent.ACTION_UP) SystemClock.sleep(ViewConfiguration.getTapTimeout() / 2L)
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
