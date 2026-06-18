package sg.act.hawkeye.ai

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import sg.act.hawkeye.diagnostics.CrashLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device Gemma via LiteRT-LM 0.13.x.
 *
 * Uses the Engine + Conversation API (replaced LlmInference in 0.13).
 * Conversation state is maintained by the [Engine.createConversation] object,
 * so explicit history management is no longer needed.
 *
 * Two generation modes:
 *  - [generateCode]       → Python for PythonExecutor; may embed tap/swipe directives
 *  - [generateSuggestion] → concise natural-language streaming tip
 */
class GemmaEngine(private val context: Context) {

    private var engine: Engine? = null
    private var conversation: com.google.ai.edge.litertlm.Conversation? = null

    suspend fun initialize() = withContext(Dispatchers.IO) {
        val modelPath = File(context.getExternalFilesDir(null), MODEL_FILE).absolutePath
        var backendName = ""
        engine = try {
            buildEngine(modelPath, Backend.GPU()).also { backendName = "GPU" }
        } catch (e: Exception) {
            // Some devices (notably MIUI/HyperOS with restricted GPU drivers) fail
            // GPU delegate init at the JNI layer. Fall back to CPU rather than
            // leaving the user permanently stuck in "Model Error".
            Log.w(TAG, "GPU backend init failed, retrying on CPU", e)
            CrashLogger.logError(context, TAG, e)
            buildEngine(modelPath, Backend.CPU()).also { backendName = "CPU (GPU fallback)" }
        }
        Log.i(TAG, "GemmaEngine ready — model: $modelPath, backend: $backendName")
        CrashLogger.logEvent(context, TAG, "GemmaEngine initialized — backend=$backendName")
    }

    private fun buildEngine(modelPath: String, backend: Backend): Engine {
        val config = EngineConfig(
            modelPath = modelPath,
            backend = backend,
            maxNumTokens = MAX_TOKENS
        )
        val e = Engine(config)
        try {
            e.initialize()
        } catch (ex: Exception) {
            runCatching { e.close() }
            throw ex
        }
        conversation = e.createConversation(
            ConversationConfig(systemInstruction = Contents.of(SYSTEM_CONTEXT))
        )
        return e
    }

    fun clearHistory() {
        val e = engine ?: return
        conversation?.close()
        conversation = e.createConversation(
            ConversationConfig(systemInstruction = Contents.of(SYSTEM_CONTEXT))
        )
    }

    suspend fun generateCode(command: String, gameState: ScreenAnalyzer.GameState): CodeResult =
        withContext(Dispatchers.Default) {
            val conv = conversation ?: return@withContext CodeResult.Error("Not initialized")
            val prompt = buildCodePrompt(command, gameState)
            try {
                val response = conv.sendMessage(prompt)
                val raw = response.contents.contents
                    .filterIsInstance<Content.Text>()
                    .joinToString("") { it.text }
                extractCode(raw)
            } catch (e: Exception) {
                Log.e(TAG, "Code generation failed", e)
                CodeResult.Error(e.message ?: "Generation failed")
            }
        }

    fun generateSuggestion(command: String, gameState: ScreenAnalyzer.GameState): Flow<String> {
        val conv = conversation ?: error("GemmaEngine not initialized")
        val prompt = buildSuggestionPrompt(command, gameState)
        return conv.sendMessageAsync(prompt).map { msg ->
            msg.contents.contents
                .filterIsInstance<Content.Text>()
                .joinToString("") { it.text }
        }
    }

    fun release() {
        conversation?.close()
        conversation = null
        engine?.close()
        engine = null
    }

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
