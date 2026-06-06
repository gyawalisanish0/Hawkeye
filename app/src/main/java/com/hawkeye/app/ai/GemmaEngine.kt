package com.hawkeye.app.ai

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.LlmInference
import com.google.ai.edge.litertlm.LlmInferenceOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Wraps LiteRT-LM for on-device Gemma 4 inference (~52 tok/s via GPU/OpenCL on Android).
 *
 * Push the model file before first run:
 *   adb push gemma4.bin /sdcard/Android/data/com.hawkeye.app/files/
 */
class GemmaEngine(private val context: Context) {

    private var llm: LlmInference? = null

    suspend fun initialize() = withContext(Dispatchers.IO) {
        val modelPath = File(context.getExternalFilesDir(null), MODEL_FILE).absolutePath
        val options = LlmInferenceOptions.builder()
            .setModelPath(modelPath)
            .setMaxTokens(MAX_TOKENS)
            .setPreferredBackend(LlmInferenceOptions.Backend.GPU)
            .build()
        llm = LlmInference.createFromOptions(context, options)
        Log.i(TAG, "GemmaEngine (LiteRT-LM) initialized — model: $modelPath")
    }

    /**
     * Streaming inference — collect the returned Flow to receive tokens as they arrive.
     */
    fun processCommand(command: String, gameState: ScreenAnalyzer.GameState): Flow<String> =
        callbackFlow {
            val inference = llm ?: run {
                close(IllegalStateException("GemmaEngine not initialized"))
                return@callbackFlow
            }
            val prompt = buildPrompt(command, gameState)
            inference.generateResponseAsync(prompt) { partial, done ->
                trySend(partial)
                if (done) close()
            }
            awaitClose { /* LiteRT-LM handles cleanup internally */ }
        }

    /**
     * Blocking inference — returns the full response once generation completes.
     */
    suspend fun processCommandBlocking(
        command: String,
        gameState: ScreenAnalyzer.GameState
    ): CompanionResponse = withContext(Dispatchers.Default) {
        val inference = llm ?: return@withContext CompanionResponse.Error("Not initialized")
        val prompt = buildPrompt(command, gameState)
        try {
            val raw = inference.generateResponse(prompt)
            parseResponse(raw)
        } catch (e: Exception) {
            Log.e(TAG, "Inference error", e)
            CompanionResponse.Error(e.message ?: "Inference failed")
        }
    }

    fun release() {
        llm?.close()
        llm = null
    }

    private fun buildPrompt(command: String, gameState: ScreenAnalyzer.GameState): String = """
        You are Hawkeye, an AI gaming companion running entirely on-device.

        Current game context:
        - Scene: ${gameState.scene}
        - Confidence: ${"%.0f".format(gameState.confidence * 100)}%

        Player command: "$command"

        Respond with a JSON object in this exact format:
        {
          "mode": "suggest" | "act",
          "suggestion": "<text to display on HUD if mode=suggest, max 80 chars>",
          "action": {
            "type": "tap" | "swipe" | "long_press" | "none",
            "x": <0.0–1.0 normalized screen x>,
            "y": <0.0–1.0 normalized screen y>,
            "endX": <swipe only>,
            "endY": <swipe only>,
            "durationMs": <optional>
          },
          "reasoning": "<brief internal reasoning>"
        }

        Rules:
        - mode="act" only when the command explicitly requests an action.
        - mode="suggest" for advice, analysis, or ambiguous commands.
        - Coordinates are normalized [0.0, 1.0] relative to screen dimensions.
    """.trimIndent()

    private fun parseResponse(raw: String): CompanionResponse = try {
        // Extract the JSON block — Gemma may wrap output in markdown fences
        val json = raw.substringAfter("{").substringBeforeLast("}").let { "{$it}" }
        CompanionResponse.Success(json)
    } catch (e: Exception) {
        CompanionResponse.Success(raw)
    }

    sealed class CompanionResponse {
        data class Success(val raw: String) : CompanionResponse()
        data class Error(val message: String) : CompanionResponse()
    }

    companion object {
        private const val TAG = "GemmaEngine"
        private const val MODEL_FILE = "gemma4.bin"
        private const val MAX_TOKENS = 512
    }
}
