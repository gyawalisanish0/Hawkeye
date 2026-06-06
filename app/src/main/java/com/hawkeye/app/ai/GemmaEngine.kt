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
 * On-device Gemma 3n E2B via LiteRT-LM.
 *
 * Gemma 3n uses the MatFormer / Per-Layer Embedding architecture — effective 2B
 * footprint with near-7B quality. Runs at 30-50 tok/s on Adreno GPU via OpenCL.
 * Place the INT4 model at: getExternalFilesDir(null)/gemma3n-e2b.bin
 *
 * Maintains a rolling session history (last [HISTORY_CAPACITY] exchanges) so
 * Gemma remembers recent commands and their results — critical for multi-step
 * calculations and context-aware action planning.
 *
 * Two generation modes:
 *  - [generateCode]       → Python for PythonExecutor; may embed tap/swipe directives
 *  - [generateSuggestion] → concise natural-language spoken tip (streaming)
 */
class GemmaEngine(private val context: Context) {

    private var llm: LlmInference? = null

    // Rolling history of (user-prompt-snippet, model-response-snippet)
    private val sessionHistory = ArrayDeque<Pair<String, String>>(HISTORY_CAPACITY)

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

    fun clearHistory() = sessionHistory.clear()

    // ── Code generation ───────────────────────────────────────────────────────

    /**
     * Generates Python code for a calculation / logic task.
     * The code is executed by [com.hawkeye.app.execution.PythonExecutor].
     * Output lines matching "tap X Y" or "swipe X1 Y1 X2 Y2" are action directives.
     */
    suspend fun generateCode(command: String, gameState: ScreenAnalyzer.GameState): CodeResult =
        withContext(Dispatchers.Default) {
            val inference = llm ?: return@withContext CodeResult.Error("Not initialized")
            val userPrompt = buildCodePrompt(command, gameState)
            val fullPrompt = buildConversation(userPrompt)
            try {
                val raw = inference.generateResponse(fullPrompt)
                val result = extractCode(raw)
                if (result is CodeResult.Success) {
                    addHistory(userPrompt.take(HISTORY_SNIPPET_LEN), raw.take(HISTORY_SNIPPET_LEN))
                }
                result
            } catch (e: Exception) {
                Log.e(TAG, "Code generation failed", e)
                CodeResult.Error(e.message ?: "Generation failed")
            }
        }

    // ── Suggestion generation ─────────────────────────────────────────────────

    /**
     * Streaming natural-language suggestion. Collect tokens as they arrive.
     * History is updated once streaming completes.
     */
    fun generateSuggestion(command: String, gameState: ScreenAnalyzer.GameState): Flow<String> =
        callbackFlow {
            val inference = llm ?: run {
                close(IllegalStateException("Not initialized"))
                return@callbackFlow
            }
            val userPrompt = buildSuggestionPrompt(command, gameState)
            val fullPrompt = buildConversation(userPrompt)
            val accumulated = StringBuilder()
            inference.generateResponseAsync(fullPrompt) { partial, done ->
                accumulated.append(partial)
                trySend(partial)
                if (done) {
                    addHistory(
                        userPrompt.take(HISTORY_SNIPPET_LEN),
                        accumulated.toString().take(HISTORY_SNIPPET_LEN)
                    )
                    close()
                }
            }
            awaitClose {}
        }

    fun release() {
        llm?.close()
        llm = null
        sessionHistory.clear()
    }

    // ── Session management ────────────────────────────────────────────────────

    private fun addHistory(userSnippet: String, modelSnippet: String) {
        if (sessionHistory.size >= HISTORY_CAPACITY) sessionHistory.removeFirst()
        sessionHistory.addLast(userSnippet to modelSnippet)
    }

    /**
     * Builds a full Gemma chat-format prompt:
     *   [system anchor turn] → [history turns] → [current turn, model open]
     */
    private fun buildConversation(currentUserPrompt: String) = buildString {
        append("<start_of_turn>user\n")
        append(SYSTEM_CONTEXT)
        append("<end_of_turn>\n")
        append("<start_of_turn>model\n")
        append("Understood. I am Hawkeye — ready to help with calculations, strategy, and on-screen actions.")
        append("<end_of_turn>\n")

        for ((user, model) in sessionHistory) {
            append("<start_of_turn>user\n$user<end_of_turn>\n")
            append("<start_of_turn>model\n$model<end_of_turn>\n")
        }

        append("<start_of_turn>user\n$currentUserPrompt<end_of_turn>\n")
        append("<start_of_turn>model\n")
    }

    // ── Prompts ───────────────────────────────────────────────────────────────

    private fun buildCodePrompt(command: String, gameState: ScreenAnalyzer.GameState) = """
        Game context:
        - Scene: ${gameState.scene}
        - Visible text: ${gameState.allText.take(200)}
        - Numbers on screen: ${gameState.numbers.take(10)}
        - UI elements: ${gameState.uiElements.map { it.type.name }.distinct()}

        Player request: "$command"

        Output ONLY a Python code block between triple backticks.
        Use print() for results. To trigger a screen action, print a directive line:
          tap <normX> <normY>              — tap at normalized coords (0.0–1.0)
          swipe <x1> <y1> <x2> <y2>       — swipe gesture

        Example:
        ```python
        damage = 150 * 1.25
        print(f"Expected damage: {damage:.1f}")
        print("tap 0.5 0.85")
        ```
    """.trimIndent()

    private fun buildSuggestionPrompt(command: String, gameState: ScreenAnalyzer.GameState) = """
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
        const val MODEL_FILE = "gemma4-e2b.litertlm"
        private const val MAX_TOKENS = 512
        private const val HISTORY_CAPACITY = 5
        private const val HISTORY_SNIPPET_LEN = 300

        private val SYSTEM_CONTEXT = """
            You are Hawkeye, an on-device AI gaming companion running on Android.
            Your job: help players with damage calculations, resource math, optimal
            build decisions, and screen interactions (tap, swipe).

            For calculations output Python in triple backticks — use print() for all results.
            You may include action directives inside print() calls:
              "tap <x> <y>"              — tap at normalized screen coords (0.0–1.0)
              "swipe <x1> <y1> <x2> <y2>" — swipe gesture

            Keep responses concise. No markdown outside code blocks.
        """.trimIndent()
    }
}
