package com.hawkeye.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class HawkeyeAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        _instance.value = this
        Log.i(TAG, "Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    // ── Global actions ────────────────────────────────────────────────────────

    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun goBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun openRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)

    override fun onDestroy() {
        super.onDestroy()
        _instance.value = null
        Log.i(TAG, "Accessibility service disconnected")
    }

    // ── Gesture execution ─────────────────────────────────────────────────────

    fun tap(x: Float, y: Float, onResult: (Boolean) -> Unit = {}) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS)
        dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription) = onResult(true)
                override fun onCancelled(g: GestureDescription) = onResult(false)
            },
            null
        )
    }

    fun swipe(
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        durationMs: Long = SWIPE_DURATION_MS,
        onResult: (Boolean) -> Unit = {}
    ) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription) = onResult(true)
                override fun onCancelled(g: GestureDescription) = onResult(false)
            },
            null
        )
    }

    fun longPress(x: Float, y: Float, onResult: (Boolean) -> Unit = {}) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, LONG_PRESS_DURATION_MS)
        dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription) = onResult(true)
                override fun onCancelled(g: GestureDescription) = onResult(false)
            },
            null
        )
    }

    companion object {
        private const val TAG = "HawkeyeA11y"
        private const val TAP_DURATION_MS = 50L
        private const val SWIPE_DURATION_MS = 300L
        private const val LONG_PRESS_DURATION_MS = 600L

        private val _instance = MutableStateFlow<HawkeyeAccessibilityService?>(null)
        val instance: StateFlow<HawkeyeAccessibilityService?> = _instance

        val isConnected get() = _instance.value != null
    }
}
