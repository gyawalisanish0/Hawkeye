package com.hawkeye.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.ai.edge.litert.InterpreterApi
import com.google.ai.edge.litert.support.image.ImageProcessor
import com.google.ai.edge.litert.support.image.TensorImage
import com.google.ai.edge.litert.support.image.ops.ResizeOp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Runs the custom screen-recognition neural network via LiteRT.
 *
 * Model contract (assets/hawkeye_screen_model.tflite):
 *   Input:  [1, MODEL_HEIGHT, MODEL_WIDTH, 3]  float32 normalized [0,1]
 *   Output: [1, NUM_CLASSES]                   softmax probabilities
 *
 * Replace the model file and update NUM_CLASSES + CLASS_LABELS as your
 * custom NN evolves.
 */
class ScreenAnalyzer(private val context: Context) {

    private var interpreter: InterpreterApi? = null
    private lateinit var imageProcessor: ImageProcessor

    suspend fun initialize() = withContext(Dispatchers.IO) {
        val options = InterpreterApi.Options().apply {
            runtime = InterpreterApi.Options.TfLiteRuntime.FROM_SYSTEM_ONLY
            addDelegateFactory(
                com.google.ai.edge.litert.gpu.GpuDelegateFactory()
            )
        }
        interpreter = InterpreterApi.create(loadModelBuffer(), options)
        imageProcessor = ImageProcessor.Builder()
            .add(ResizeOp(MODEL_HEIGHT, MODEL_WIDTH, ResizeOp.ResizeMethod.BILINEAR))
            .build()
        Log.i(TAG, "ScreenAnalyzer initialized")
    }

    suspend fun analyze(bitmap: Bitmap): GameState = withContext(Dispatchers.Default) {
        val interp = interpreter ?: return@withContext GameState.Unknown

        val tensorImage = imageProcessor.process(TensorImage.fromBitmap(bitmap))
        val output = Array(1) { FloatArray(NUM_CLASSES) }
        interp.run(tensorImage.buffer, output)

        val probs = output[0]
        val topIdx = probs.indices.maxByOrNull { probs[it] } ?: return@withContext GameState.Unknown
        val confidence = probs[topIdx]

        if (confidence < CONFIDENCE_THRESHOLD) return@withContext GameState.Unknown

        GameState(
            scene = CLASS_LABELS.getOrElse(topIdx) { "unknown" },
            confidence = confidence,
            rawProbabilities = probs.toList()
        )
    }

    fun release() {
        interpreter?.close()
        interpreter = null
    }

    private fun loadModelBuffer(): MappedByteBuffer {
        val fd = context.assets.openFd(MODEL_ASSET)
        return FileInputStream(fd.fileDescriptor).channel.map(
            FileChannel.MapMode.READ_ONLY,
            fd.startOffset,
            fd.declaredLength
        )
    }

    data class GameState(
        val scene: String,
        val confidence: Float,
        val rawProbabilities: List<Float> = emptyList()
    ) {
        companion object {
            val Unknown = GameState("unknown", 0f)
        }
    }

    companion object {
        private const val TAG = "ScreenAnalyzer"
        private const val MODEL_ASSET = "hawkeye_screen_model.tflite"
        private const val MODEL_WIDTH = 224
        private const val MODEL_HEIGHT = 224
        private const val CONFIDENCE_THRESHOLD = 0.6f

        // Update these to match your trained model's output classes
        private const val NUM_CLASSES = 10
        private val CLASS_LABELS = listOf(
            "main_menu", "in_game", "inventory", "map",
            "combat", "cutscene", "loading", "shop",
            "pause_menu", "game_over"
        )
    }
}
