package com.hawkeye.app.execution

import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.hawkeye.app.accessibility.HawkeyeAccessibilityService
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Converts normalized [0.0, 1.0] coordinates into real screen pixels
 * and dispatches gestures via [HawkeyeAccessibilityService].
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
        val x = normX * screenW
        val y = normY * screenH
        Log.d(TAG, "Tap → ($x, $y)")
        return suspendCancellableCoroutine { cont ->
            svc.tap(x, y) { cont.resume(it) }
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
        return suspendCancellableCoroutine { cont ->
            svc.longPress(normX * screenW, normY * screenH) { cont.resume(it) }
        }
    }

    companion object {
        private const val TAG = "ActionExecutor"
    }
}
