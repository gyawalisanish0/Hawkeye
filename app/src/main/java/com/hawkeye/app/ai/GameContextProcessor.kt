package sg.act.hawkeye.ai

import android.graphics.Bitmap
import android.util.Log
import sg.act.hawkeye.execution.AppFinderWorkflow
import sg.act.hawkeye.execution.PythonExecutor
import kotlinx.coroutines.flow.Flow

/**
 * Central routing pipeline:
 *
 *   Voice command
 *        │
 *   IntentClassifier (rule-based, zero AI cost)
 *        │
 *   ┌────┬────────────┬──────────┬─────────────┬──────────────┐
 *   │    │            │          │              │              │
 *  LAUNCH TAP_LABEL  TAP_CENTER  LONG_PRESS  SWIPE_*       GO_BACK/HOME/RECENTS
 *   │    │            │          │           (4 dirs)          │
 *   │  OCR→find     center    OCR→find      fixed coords    accessibility
 *   │  label→tap    tap       label→hold    or center       global action
 *   ▼
 *  AppFinderWorkflow
 *        │
 *   ┌────┴──────────────────────────────┐
 *   │ NEEDS_CODE                        │ NEEDS_GEMMA
 *   ▼                                   ▼
 *  Gemma.generateCode()         Gemma.generateSuggestion()
 *  → PythonExecutor              → streaming TTS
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

            // Tap at a specific on-screen text label
            IntentClassifier.Intent.TAP_LABEL -> {
                val target = intentClassifier.extractTapTarget(command)
                if (target.isBlank()) return CompanionOutput.DirectAction(ActionType.TAP)
                val pos = gameState.findLabel(target)
                    ?: return CompanionOutput.Error("\"$target\" not found on screen")
                CompanionOutput.DirectAction(ActionType.TAP, pos.first, pos.second)
            }

            // Bare "tap" / "click" — center of screen
            IntentClassifier.Intent.TAP_CENTER ->
                CompanionOutput.DirectAction(ActionType.TAP)

            // Long press at label or center
            IntentClassifier.Intent.LONG_PRESS -> {
                val target = intentClassifier.extractLongPressTarget(command)
                val (x, y) = if (target.isNotBlank()) {
                    gameState.findLabel(target)
                        ?: return CompanionOutput.Error("\"$target\" not found on screen")
                } else 0.5f to 0.5f
                CompanionOutput.DirectAction(ActionType.LONG_PRESS, x, y)
            }

            IntentClassifier.Intent.SWIPE_LEFT  -> CompanionOutput.DirectAction(ActionType.SWIPE_LEFT)
            IntentClassifier.Intent.SWIPE_RIGHT -> CompanionOutput.DirectAction(ActionType.SWIPE_RIGHT)
            IntentClassifier.Intent.SWIPE_UP    -> CompanionOutput.DirectAction(ActionType.SWIPE_UP)
            IntentClassifier.Intent.SWIPE_DOWN  -> CompanionOutput.DirectAction(ActionType.SWIPE_DOWN)

            IntentClassifier.Intent.GO_BACK     -> CompanionOutput.DirectAction(ActionType.GO_BACK)
            IntentClassifier.Intent.GO_HOME     -> CompanionOutput.DirectAction(ActionType.GO_HOME)
            IntentClassifier.Intent.OPEN_RECENTS -> CompanionOutput.DirectAction(ActionType.OPEN_RECENTS)

            IntentClassifier.Intent.STOP_APP ->
                CompanionOutput.StopApp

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
        object Handled : CompanionOutput()

        /**
         * Direct gesture or navigation.
         * [normX], [normY] are the target position (0–1) for TAP and LONG_PRESS.
         * Swipe and navigation types ignore these fields.
         */
        data class DirectAction(
            val type: ActionType,
            val normX: Float = 0.5f,
            val normY: Float = 0.5f
        ) : CompanionOutput()

        data class CodeResult(
            val code: String,
            val output: String,
            val actions: List<ActionInstruction> = emptyList()
        ) : CompanionOutput()

        object StopApp : CompanionOutput()
        data class StreamingSuggestion(val tokens: Flow<String>) : CompanionOutput()
        data class Error(val message: String) : CompanionOutput()
    }

    sealed class ActionInstruction {
        data class Tap(val normX: Float, val normY: Float) : ActionInstruction()
        data class Swipe(
            val normX1: Float, val normY1: Float,
            val normX2: Float, val normY2: Float
        ) : ActionInstruction()
    }

    enum class ActionType {
        TAP,            // tap at (normX, normY)
        LONG_PRESS,     // long press at (normX, normY)
        SWIPE_LEFT,
        SWIPE_RIGHT,
        SWIPE_UP,
        SWIPE_DOWN,
        GO_BACK,
        GO_HOME,
        OPEN_RECENTS
    }

    companion object {
        private const val TAG = "GameContextProcessor"
    }
}
