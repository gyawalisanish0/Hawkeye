package com.hawkeye.app.execution

import android.graphics.Bitmap
import android.util.Log
import com.hawkeye.app.accessibility.HawkeyeAccessibilityService
import com.hawkeye.app.capture.ScreenCaptureService
import com.hawkeye.app.tts.SpeechOutput
import com.hawkeye.app.vision.GameTextRecognizer
import com.hawkeye.app.vision.TextBlock
import kotlinx.coroutines.delay

/**
 * Searches home screen panels for an app icon by label and taps it.
 *
 * Default flow:
 *   1. Press HOME (Accessibility GLOBAL_ACTION_HOME)
 *   2. OCR current panel — found? → tap → done
 *   3. Not found → swipe left to next panel → wait for settle
 *   4. Perceptual hash check — same panel seen before? → "not found"
 *   5. Repeat up to MAX_PANELS times
 *
 * [goHomeFirst] = false skips step 1 (searches from wherever the screen is).
 */
open class AppFinderWorkflow(
    private val actionExecutor: ActionExecutor,
    private val speechOutput: SpeechOutput
) {

    sealed class Result {
        object Launched : Result()
        object NotFound : Result()
        object ServiceUnavailable : Result()
    }

    open suspend fun findAndLaunch(
        appName: String,
        goHomeFirst: Boolean = true
    ): Result {
        val svc = HawkeyeAccessibilityService.instance.value
            ?: return Result.ServiceUnavailable.also {
                speechOutput.speak("Accessibility service not connected")
            }

        if (goHomeFirst) {
            Log.i(TAG, "Pressing HOME before searching for \"$appName\"")
            svc.goHome()
            delay(HOME_SETTLE_MS)
        }

        val visitedHashes = mutableSetOf<Long>()

        repeat(MAX_PANELS) { panelIndex ->
            val frame = ScreenCaptureService.frameFlow.replayCache.firstOrNull()
                ?: return Result.NotFound.also { speechOutput.speak("No screen feed") }

            val hash = perceptualHash(frame)
            val isLoop = visitedHashes.any { hamming(it, hash) < HASH_SIMILARITY_THRESHOLD }
            if (isLoop) {
                Log.i(TAG, "Loop detected at panel $panelIndex — \"$appName\" not found")
                speechOutput.speak("$appName not found")
                return Result.NotFound
            }
            visitedHashes.add(hash)

            val texts = GameTextRecognizer.recognize(frame)
            val match = fuzzyFind(texts, appName, frame.width, frame.height)

            if (match != null) {
                Log.i(TAG, "Found \"${match.text}\" at panel $panelIndex — tapping")
                speechOutput.speak("Opening $appName")
                actionExecutor.tap(match.normX, match.normY)
                return Result.Launched
            }

            Log.d(TAG, "Not on panel $panelIndex — swiping left")
            actionExecutor.swipe(0.75f, 0.5f, 0.25f, 0.5f, 280L)
            delay(SWIPE_SETTLE_MS)
        }

        speechOutput.speak("$appName not found")
        return Result.NotFound
    }

    // ── Matching ──────────────────────────────────────────────────────────────

    private data class FoundApp(val text: String, val normX: Float, val normY: Float)

    private fun fuzzyFind(
        texts: List<TextBlock>,
        query: String,
        screenW: Int,
        screenH: Int
    ): FoundApp? {
        val queryWords = query.lowercase().split(" ").filter { it.length > 1 }
        return texts.mapNotNull { block ->
            val label = block.text.lowercase()
            val score = queryWords.count { qw -> label.contains(qw) || qw.contains(label) }
                .toFloat() / queryWords.size
            if (score >= MATCH_THRESHOLD) FoundApp(
                text = block.text,
                normX = block.bounds.centerX().toFloat() / screenW,
                normY = block.bounds.centerY().toFloat() / screenH
            ) else null
        }.maxByOrNull { found ->
            queryWords.count { found.text.lowercase().contains(it) }.toFloat()
        }
    }

    // ── Perceptual hash (average hash) ────────────────────────────────────────

    private fun perceptualHash(bitmap: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(bitmap, HASH_SIZE, HASH_SIZE, false)
        val gray = IntArray(HASH_SIZE * HASH_SIZE) { i ->
            val p = small.getPixel(i % HASH_SIZE, i / HASH_SIZE)
            ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
        small.recycle()
        val mean = gray.average()
        var hash = 0L
        gray.forEachIndexed { i, v -> if (v >= mean) hash = hash or (1L shl i) }
        return hash
    }

    private fun hamming(a: Long, b: Long) = java.lang.Long.bitCount(a xor b)

    companion object {
        private const val TAG = "AppFinderWorkflow"
        private const val MAX_PANELS = 10
        private const val HOME_SETTLE_MS = 500L
        private const val SWIPE_SETTLE_MS = 600L
        private const val HASH_SIZE = 8
        private const val HASH_SIMILARITY_THRESHOLD = 8
        private const val MATCH_THRESHOLD = 0.5f

    }
}
