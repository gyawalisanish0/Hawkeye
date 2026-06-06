package com.hawkeye.app.ai

import android.content.Context
import android.util.Log
import com.google.ai.edge.litert.InterpreterApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Lightweight intent classifier — your custom mini NN via LiteRT.
 *
 * Decides whether a voice command can be handled fast (no Gemma) or needs
 * Gemma for reasoning / code generation.
 *
 * Model contract (assets/hawkeye_intent_model.tflite):
 *   Input:  [1, VOCAB_SIZE]  — simple bag-of-words or char n-gram vector
 *   Output: [1, 4]           — softmax over Intent classes
 *
 * Replace the model and update VOCAB_SIZE as your mini NN evolves.
 */
class IntentClassifier(private val context: Context) {

    private var interpreter: InterpreterApi? = null

    suspend fun initialize() = withContext(Dispatchers.IO) {
        val options = InterpreterApi.Options().apply {
            runtime = InterpreterApi.Options.TfLiteRuntime.FROM_SYSTEM_ONLY
            numThreads = 2
        }
        interpreter = InterpreterApi.create(loadModelBuffer(), options)
        Log.i(TAG, "IntentClassifier initialized")
    }

    /**
     * Classifies [command] and returns the routing decision.
     * Falls back to [Intent.NEEDS_GEMMA] if the model is not loaded or confidence is low.
     */
    suspend fun classify(command: String, scene: String): Intent = withContext(Dispatchers.Default) {
        val interp = interpreter ?: return@withContext Intent.NEEDS_GEMMA

        val input = vectorize(command, scene)
        val output = Array(1) { FloatArray(INTENT_COUNT) }
        interp.run(input, output)

        val probs = output[0]
        val topIdx = probs.indices.maxByOrNull { probs[it] } ?: return@withContext Intent.NEEDS_GEMMA
        val confidence = probs[topIdx]

        if (confidence < CONFIDENCE_THRESHOLD) {
            Log.d(TAG, "Low confidence ($confidence) — routing to Gemma")
            return@withContext Intent.NEEDS_GEMMA
        }

        val intent = Intent.entries[topIdx]
        Log.d(TAG, "Intent: $intent (${(confidence * 100).toInt()}%)")
        intent
    }

    fun release() {
        interpreter?.close()
        interpreter = null
    }

    /**
     * Simple bag-of-words vectorizer. Replace with your actual tokenizer
     * once the mini NN is trained.
     */
    private fun vectorize(command: String, scene: String): Array<FloatArray> {
        val combined = "$scene $command".lowercase()
        val vec = FloatArray(VOCAB_SIZE)
        VOCAB.forEachIndexed { i, word ->
            if (combined.contains(word)) vec[i] = 1f
        }
        return arrayOf(vec)
    }

    private fun loadModelBuffer(): MappedByteBuffer {
        val fd = context.assets.openFd(MODEL_ASSET)
        return FileInputStream(fd.fileDescriptor).channel.map(
            FileChannel.MapMode.READ_ONLY,
            fd.startOffset,
            fd.declaredLength
        )
    }

    /**
     * Routing decision returned to [GameContextProcessor].
     *
     * - [SIMPLE_TAP]    → direct gesture, no AI needed
     * - [SIMPLE_SWIPE]  → direct swipe gesture
     * - [NEEDS_CODE]    → Gemma generates Python, PythonExecutor runs it
     * - [NEEDS_GEMMA]   → Gemma handles reasoning / suggestion (no code)
     */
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
        private const val MODEL_ASSET = "hawkeye_intent_model.tflite"
        private const val CONFIDENCE_THRESHOLD = 0.65f
        private const val INTENT_COUNT = 4
        private const val VOCAB_SIZE = 64

        // Seed vocabulary matching your training data
        private val VOCAB = listOf(
            "tap", "click", "press", "hit", "attack", "shoot", "fire",
            "swipe", "drag", "slide", "scroll",
            "calculate", "compute", "how much", "damage", "dps", "optimal",
            "best", "what", "should", "help", "suggest", "analyze", "explain",
            "combat", "inventory", "map", "shop", "menu", "game_over",
            "health", "mana", "stamina", "gold", "level", "score",
        )
    }
}
