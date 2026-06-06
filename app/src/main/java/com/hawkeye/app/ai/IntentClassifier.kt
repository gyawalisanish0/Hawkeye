package com.hawkeye.app.ai

import android.content.Context
import android.util.Log

/**
 * Intent classifier — routes voice commands to the right handler.
 *
 * Currently uses a keyword/rule-based fast path (no model needed).
 * Swap [classifyWithModel] back in once your custom mini NN is trained.
 */
class IntentClassifier(private val context: Context) {

    suspend fun initialize() {
        Log.i(TAG, "IntentClassifier ready (rule-based)")
    }

    fun release() = Unit

    fun classify(command: String, scene: String): Intent {
        val lower = command.lowercase().trim()
        val intent = when {
            // Direct action keywords — no AI needed
            TAP_WORDS.any { lower.contains(it) }   -> Intent.SIMPLE_TAP
            SWIPE_WORDS.any { lower.contains(it) } -> Intent.SIMPLE_SWIPE

            // Calculation / code generation
            CODE_WORDS.any { lower.contains(it) }  -> Intent.NEEDS_CODE

            // Everything else → Gemma suggestion
            else -> Intent.NEEDS_GEMMA
        }
        Log.d(TAG, "\"$command\" → $intent")
        return intent
    }

    enum class Intent {
        SIMPLE_TAP,
        SIMPLE_SWIPE,
        NEEDS_CODE,
        NEEDS_GEMMA;

        val needsGemma get() = this == NEEDS_CODE || this == NEEDS_GEMMA
        val isDirectAction get() = this == SIMPLE_TAP || this == SIMPLE_SWIPE
    }

    companion object {
        private const val TAG = "IntentClassifier"

        private val TAP_WORDS = listOf(
            "tap", "click", "press", "hit", "attack", "shoot", "fire", "use", "select", "confirm"
        )
        private val SWIPE_WORDS = listOf(
            "swipe", "drag", "slide", "scroll", "move"
        )
        private val CODE_WORDS = listOf(
            "calculate", "compute", "how much", "how many", "damage", "dps",
            "optimal", "best build", "efficiency", "per hour", "total", "average",
            "percentage", "stat", "formula"
        )
    }
}
