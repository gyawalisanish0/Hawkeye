package com.hawkeye.app.execution

import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.hawkeye.app.accessibility.HawkeyeAccessibilityService
import com.hawkeye.app.execution.ActionEventBus.ActionEvent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Converts normalized [0.0, 1.0] coordinates to real pixels and
 * dispatches gestures via HawkeyeAccessibilityService.
 *
 * Emits to ActionEventBus before each gesture so the canvas overlay
 * can draw the tap/swipe path on screen simultaneously.
 */
class ActionExecutor(private val windowManager: WindowManager) {

    private val metrics = DisplayMetrics().also {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getMetrics(it)
    }

    private val screenW get() = metrics.widthPixels.toFloat()
    private val screenH get() = metrics.heightPixels.toFloat()

    suspend fun tap(normX: Float, normY: Float): Boolean {
        val svc = HawkeyeAccessibilityService.instance.value ?: run {
            Log.w(TAG, "Accessibility service not connected")
            return false
        }
        ActionEventBus.emit(ActionEvent.Tap(normX, normY))
        return suspendCancellableCoroutine { cont ->
            svc.tap(normX * screenW, normY * screenH) { cont.resume(it) }
        }
    }

    suspend fun swipe(
        normX1: Float, normY1: Float,
        normX2: Float, normY2: Float,
        durationMs: Long = 300L
    ): Boolean {
        val svc = HawkeyeAccessibilityService.instance.value ?: run {
            Log.w(TAG, "Accessibility service not connected")
            return false
        }
        ActionEventBus.emit(ActionEvent.Swipe(normX1, normY1, normX2, normY2, durationMs))
        return suspendCancellableCoroutine { cont ->
            svc.swipe(
                normX1 * screenW, normY1 * screenH,
                normX2 * screenW, normY2 * screenH,
                durationMs
            ) { cont.resume(it) }
        }
    }

    suspend fun longPress(normX: Float, normY: Float): Boolean {
        val svc = HawkeyeAccessibilityService.instance.value ?: run {
            Log.w(TAG, "Accessibility service not connected")
            return false
        }
        ActionEventBus.emit(ActionEvent.LongPress(normX, normY))
        return suspendCancellableCoroutine { cont ->
            svc.longPress(normX * screenW, normY * screenH) { cont.resume(it) }
        }
    }

    fun goBack() {
        HawkeyeAccessibilityService.instance.value?.goBack()
            ?: Log.w(TAG, "goBack: accessibility not connected")
    }

    fun goHome() {
        HawkeyeAccessibilityService.instance.value?.goHome()
            ?: Log.w(TAG, "goHome: accessibility not connected")
    }

    fun openRecents() {
        HawkeyeAccessibilityService.instance.value?.openRecents()
            ?: Log.w(TAG, "openRecents: accessibility not connected")
    }

    companion object {
        private const val TAG = "ActionExecutor"
    }
}
