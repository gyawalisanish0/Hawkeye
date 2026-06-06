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
 *   IntentClassifier (mini NN — fast, no Gemma)
 *        │
 *   ┌────┴──────────────────────────┐
 *   │ SIMPLE_TAP / SIMPLE_SWIPE    │ NEEDS_CODE            │ NEEDS_GEMMA
 *   ▼                               ▼                       ▼
 *  DirectAction              Gemma.generateCode()    Gemma.generateSuggestion()
 *  (no AI cost)              → PythonExecutor         → HUD streaming text
 *                            → result on HUD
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

    /**
     * Routes [command] through the pipeline and returns a [CompanionOutput].
     * Gemma is only called when [IntentClassifier] decides it's necessary.
     */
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
                        CompanionOutput.CodeResult(
                            code = codeResult.code,
                            output = execResult.getOrElse { "Execution error: ${it.message}" }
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

    // ── Output types ──────────────────────────────────────────────────────────

    sealed class CompanionOutput {
        /** Action fully handled internally (e.g. app finder). No further dispatch needed. */
        object Handled : CompanionOutput()

        /** Mini NN is confident — execute the gesture directly, no AI cost. */
        data class DirectAction(val type: ActionType) : CompanionOutput()

        /** Gemma generated Python; PythonExecutor ran it; [output] is the result. */
        data class CodeResult(val code: String, val output: String) : CompanionOutput()

        /** Gemma produces a streaming natural-language suggestion for the HUD. */
        data class StreamingSuggestion(val tokens: Flow<String>) : CompanionOutput()

        data class Error(val message: String) : CompanionOutput()
    }

    enum class ActionType { TAP, SWIPE }

    companion object {
        private const val TAG = "GameContextProcessor"
    }
}
