package com.hawkeye.app.ai

import android.graphics.Bitmap
import android.util.Log
import com.hawkeye.app.execution.AppFinderWorkflow
import com.hawkeye.app.execution.PythonExecutor
import kotlinx.coroutines.flow.Flow

/**
 * Central routing pipeline:
 *
 *   Voice command
 *        │
 *   IntentClassifier (rule-based fast path — no model cost)
 *        │
 *   ┌────┴──────────────────────────────────┐
 *   │ LAUNCH_APP                            │ SIMPLE_TAP / SIMPLE_SWIPE
 *   ▼                                       ▼
 *  AppFinderWorkflow                   DirectAction (no AI)
 *        │
 *   ┌────┴──────────────────────────────────┐
 *   │ NEEDS_CODE                            │ NEEDS_GEMMA
 *   ▼                                       ▼
 *  Gemma.generateCode()             Gemma.generateSuggestion()
 *  → PythonExecutor                 → streaming HUD / TTS
 *  → spoken result + optional actions
 */
class GameContextProcessor(
    private val screenAnalyzer: ScreenAnalyzer,
    private val intentClassifier: IntentClassifier,
    private val gemmaEngine: GemmaEngine,
    private var appFinderWorkflow: AppFinderWorkflow? = null
) {

    fun setAppFinder(workflow: AppFinderWorkflow) { appFinderWorkflow = workflow }

    // ── Screen analysis ───────────────────────────────────────────────────────

    suspend fun analyzeScreen(bitmap: Bitmap): ScreenAnalyzer.GameState =
        screenAnalyzer.analyze(bitmap).also {
            Log.d(TAG, "Scene: ${it.scene} (${(it.confidence * 100).toInt()}%)")
        }

    // ── Command routing ───────────────────────────────────────────────────────

    suspend fun process(
        command: String,
        gameState: ScreenAnalyzer.GameState
    ): CompanionOutput {
        val intent = intentClassifier.classify(command, gameState.scene)
        Log.i(TAG, "Command='$command' → Intent=$intent")

        return when (intent) {
            IntentClassifier.Intent.LAUNCH_APP -> {
                val appName = intentClassifier.extractAppName(command)
                appFinderWorkflow?.findAndLaunch(appName, goHomeFirst = true)
                    ?: return CompanionOutput.Error("App finder not ready")
                CompanionOutput.Handled
            }

            IntentClassifier.Intent.SIMPLE_TAP ->
                CompanionOutput.DirectAction(ActionType.TAP)

            IntentClassifier.Intent.SIMPLE_SWIPE ->
                CompanionOutput.DirectAction(ActionType.SWIPE)

            IntentClassifier.Intent.NEEDS_CODE -> {
                val codeResult = gemmaEngine.generateCode(command, gameState)
                when (codeResult) {
                    is GemmaEngine.CodeResult.Success -> {
                        val execResult = PythonExecutor.execute(codeResult.code)
                        val output = execResult.getOrElse { "Execution error: ${it.message}" }
                        CompanionOutput.CodeResult(
                            code = codeResult.code,
                            output = output,
                            actions = parseActionDirectives(output)
                        )
                    }
                    is GemmaEngine.CodeResult.Error ->
                        CompanionOutput.Error(codeResult.message)
                }
            }

            IntentClassifier.Intent.NEEDS_GEMMA ->
                CompanionOutput.StreamingSuggestion(
                    gemmaEngine.generateSuggestion(command, gameState)
                )
        }
    }

    // ── Action directive parsing ──────────────────────────────────────────────

    /**
     * Parses action lines emitted by Gemma-generated Python via print().
     * Recognised formats:
     *   tap <normX> <normY>
     *   swipe <normX1> <normY1> <normX2> <normY2>
     */
    private fun parseActionDirectives(output: String): List<ActionInstruction> {
        val actions = mutableListOf<ActionInstruction>()
        output.lines().forEach { line ->
            val parts = line.trim().split(" ")
            when (parts.firstOrNull()) {
                "tap" -> if (parts.size >= 3) {
                    val x = parts[1].toFloatOrNull() ?: return@forEach
                    val y = parts[2].toFloatOrNull() ?: return@forEach
                    if (x in 0f..1f && y in 0f..1f)
                        actions.add(ActionInstruction.Tap(x, y))
                }
                "swipe" -> if (parts.size >= 5) {
                    val x1 = parts[1].toFloatOrNull() ?: return@forEach
                    val y1 = parts[2].toFloatOrNull() ?: return@forEach
                    val x2 = parts[3].toFloatOrNull() ?: return@forEach
                    val y2 = parts[4].toFloatOrNull() ?: return@forEach
                    if (listOf(x1, y1, x2, y2).all { it in 0f..1f })
                        actions.add(ActionInstruction.Swipe(x1, y1, x2, y2))
                }
            }
        }
        return actions
    }

    // ── Output types ──────────────────────────────────────────────────────────

    sealed class CompanionOutput {
        /** Action fully handled internally (e.g. app finder). No further dispatch needed. */
        object Handled : CompanionOutput()

        /** Rule-based intent — execute the gesture directly, no AI cost. */
        data class DirectAction(val type: ActionType) : CompanionOutput()

        /**
         * Gemma generated Python; PythonExecutor ran it.
         * [output] is the full stdout. [actions] are parsed tap/swipe directives
         * extracted from lines like `print("tap 0.5 0.85")`.
         */
        data class CodeResult(
            val code: String,
            val output: String,
            val actions: List<ActionInstruction> = emptyList()
        ) : CompanionOutput()

        /** Gemma produces a streaming natural-language suggestion. */
        data class StreamingSuggestion(val tokens: Flow<String>) : CompanionOutput()

        data class Error(val message: String) : CompanionOutput()
    }

    /** Screen action emitted by Gemma-generated Python output. */
    sealed class ActionInstruction {
        data class Tap(val normX: Float, val normY: Float) : ActionInstruction()
        data class Swipe(
            val normX1: Float, val normY1: Float,
            val normX2: Float, val normY2: Float
        ) : ActionInstruction()
    }

    enum class ActionType { TAP, SWIPE }

    companion object {
        private const val TAG = "GameContextProcessor"
    }
}
