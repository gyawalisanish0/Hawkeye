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
 * On-device Gemma 4 via LiteRT-LM.
 *
 * Gemma is invoked selectively — only when IntentClassifier routes
 * NEEDS_CODE or NEEDS_GEMMA. Simple tap/swipe commands never reach here.
 *
 * Two generation modes:
 *  - [generateCode]       → outputs executable Python for PythonExecutor
 *  - [generateSuggestion] → outputs a concise natural-language HUD tip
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
        Log.i(TAG, "GemmaEngine ready — model: $modelPath")
    }

    // ── Code generation ───────────────────────────────────────────────────────

    /**
     * Generates Python code for a calculation / logic task.
     * The code will be executed by [com.hawkeye.app.execution.PythonExecutor].
     */
    suspend fun generateCode(command: String, gameState: ScreenAnalyzer.GameState): CodeResult =
        withContext(Dispatchers.Default) {
            val inference = llm ?: return@withContext CodeResult.Error("Not initialized")
            val prompt = buildCodePrompt(command, gameState)
            try {
                val raw = inference.generateResponse(prompt)
                extractCode(raw)
            } catch (e: Exception) {
                Log.e(TAG, "Code generation failed", e)
                CodeResult.Error(e.message ?: "Generation failed")
            }
        }

    // ── Suggestion generation ─────────────────────────────────────────────────

    /**
     * Generates a concise HUD suggestion. Streaming — collect tokens as they arrive.
     */
    fun generateSuggestion(command: String, gameState: ScreenAnalyzer.GameState): Flow<String> =
        callbackFlow {
            val inference = llm ?: run {
                close(IllegalStateException("Not initialized"))
                return@callbackFlow
            }
            val prompt = buildSuggestionPrompt(command, gameState)
            inference.generateResponseAsync(prompt) { partial, done ->
                trySend(partial)
                if (done) close()
            }
            awaitClose {}
        }

    fun release() {
        llm?.close()
        llm = null
    }

    // ── Prompts ───────────────────────────────────────────────────────────────

    private fun buildCodePrompt(command: String, gameState: ScreenAnalyzer.GameState) = """
        You are a Python code generator for a gaming companion app.
        Available: math, numpy (as np), basic builtins. No file I/O or network.

        Game context:
        - Scene: ${gameState.scene}
        - Visible text: ${gameState.allText.take(200)}
        - Numbers on screen: ${gameState.numbers.take(10)}
        - UI elements: ${gameState.uiElements.map { it.type.name }.distinct()}

        Player request: "$command"

        Output ONLY a Python code block between triple backticks.
        Use print() to output the final result.
        Example:
        ```python
        damage = 150 * 1.25
        print(f"Expected damage: {damage:.1f}")
        ```
    """.trimIndent()

    private fun buildSuggestionPrompt(command: String, gameState: ScreenAnalyzer.GameState) = """
        You are Hawkeye, a concise on-device gaming companion.
        Scene: ${gameState.scene}.
        Visible text: ${gameState.allText.take(200)}
        Player says: "$command"
        Reply in 1–2 short sentences. No markdown. Be direct and helpful.
    """.trimIndent()

    // ── Code extraction ───────────────────────────────────────────────────────

    private fun extractCode(raw: String): CodeResult {
        val fence = Regex("```(?:python)?\\n([\\s\\S]*?)```")
        val match = fence.find(raw)
        return if (match != null) {
            CodeResult.Success(match.groupValues[1].trim())
        } else {
            // Gemma returned code without fences — use as-is if it looks like code
            val trimmed = raw.trim()
            if (trimmed.contains("print(") || trimmed.contains("=")) {
                CodeResult.Success(trimmed)
            } else {
                CodeResult.Error("No executable code found in response")
            }
        }
    }

    sealed class CodeResult {
        data class Success(val code: String) : CodeResult()
        data class Error(val message: String) : CodeResult()
    }

    companion object {
        private const val TAG = "GemmaEngine"
        private const val MODEL_FILE = "gemma4.bin"
        private const val MAX_TOKENS = 256  // code blocks are short
    }
}
