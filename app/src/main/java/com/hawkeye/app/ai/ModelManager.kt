package com.hawkeye.app.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Central lifecycle owner for all on-device AI models.
 * Loads models lazily and provides them to the rest of the app.
 */
class ModelManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<LoadState>(LoadState.Idle)
    val state: StateFlow<LoadState> = _state

    private var _gemmaEngine: GemmaEngine? = null
    private var _screenAnalyzer: ScreenAnalyzer? = null

    val gemmaEngine: GemmaEngine
        get() = _gemmaEngine ?: error("GemmaEngine not loaded. Call loadModels() first.")

    val screenAnalyzer: ScreenAnalyzer
        get() = _screenAnalyzer ?: error("ScreenAnalyzer not loaded. Call loadModels() first.")

    fun loadModels() {
        if (_state.value is LoadState.Ready || _state.value is LoadState.Loading) return
        scope.launch {
            _state.value = LoadState.Loading("Initializing screen analyzer…")
            try {
                _screenAnalyzer = ScreenAnalyzer(context).also { it.initialize() }
                _state.value = LoadState.Loading("Loading Gemma 4…")
                _gemmaEngine = GemmaEngine(context).also { it.initialize() }
                _state.value = LoadState.Ready
                Log.i(TAG, "All models loaded successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Model loading failed", e)
                _state.value = LoadState.Error(e.message ?: "Unknown error")
            }
        }
    }

    fun release() {
        _gemmaEngine?.release()
        _screenAnalyzer?.release()
        _gemmaEngine = null
        _screenAnalyzer = null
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
