package com.hawkeye.app.ai

import android.content.Context
import android.util.Log
import com.hawkeye.app.execution.PythonExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class ModelManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<LoadState>(LoadState.Idle)
    val state: StateFlow<LoadState> = _state

    private var _screenAnalyzer: ScreenAnalyzer? = null
    private var _intentClassifier: IntentClassifier? = null
    private var _gemmaEngine: GemmaEngine? = null
    private var _processor: GameContextProcessor? = null

    val processor: GameContextProcessor
        get() = _processor ?: error("Models not loaded. Call loadModels() first.")

    fun loadModels() {
        if (_state.value is LoadState.Ready || _state.value is LoadState.Loading) return
        scope.launch {
            _state.value = LoadState.Loading("Starting Python runtime…")
            try {
                PythonExecutor.init(context)

                _state.value = LoadState.Loading("Initializing vision (ML Kit)…")
                _screenAnalyzer = ScreenAnalyzer(context).also { it.initialize() }

                _state.value = LoadState.Loading("Initializing intent classifier…")
                _intentClassifier = IntentClassifier(context).also { it.initialize() }

                _state.value = LoadState.Loading("Loading Gemma 3n E2B…")
                _gemmaEngine = GemmaEngine(context).also { it.initialize() }

                // AppFinderWorkflow needs ActionExecutor + SpeechOutput from CompanionService.
                // CompanionService calls processor.setAppFinder() after it starts.
                _processor = GameContextProcessor(
                    screenAnalyzer = _screenAnalyzer!!,
                    intentClassifier = _intentClassifier!!,
                    gemmaEngine = _gemmaEngine!!
                )

                _state.value = LoadState.Ready
                Log.i(TAG, "All models ready")
            } catch (e: Exception) {
                Log.e(TAG, "Model loading failed", e)
                _state.value = LoadState.Error(e.message ?: "Unknown error")
            }
        }
    }

    fun release() {
        _gemmaEngine?.release()
        _screenAnalyzer?.release()
        _intentClassifier?.release()
        _processor = null
        _gemmaEngine = null
        _screenAnalyzer = null
        _intentClassifier = null
        _state.value = LoadState.Idle
    }

    sealed class LoadState {
        object Idle : LoadState()
        data class Loading(val message: String) : LoadState()
        object Ready : LoadState()
        data class Error(val message: String) : LoadState()
    }

    companion object {
        private const val TAG = "ModelManager"
    }
}
