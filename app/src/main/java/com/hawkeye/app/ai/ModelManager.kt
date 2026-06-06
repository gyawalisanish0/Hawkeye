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
import java.io.File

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

    // ── Public API ────────────────────────────────────────────────────────────

    fun loadModels() {
        if (_state.value is LoadState.Ready || _state.value is LoadState.Loading
            || _state.value is LoadState.Downloading) return
        scope.launch { doLoad() }
    }

    /**
     * Stores the HuggingFace token and immediately (re)triggers loading if we
     * were blocked waiting for a token.
     */
    fun setHfToken(token: String) {
        prefs().edit().putString(PREF_HF_TOKEN, token.trim()).apply()
        if (_state.value is LoadState.NeedsToken) {
            _state.value = LoadState.Idle
            scope.launch { doLoad() }
        }
    }

    fun getHfToken(): String = prefs().getString(PREF_HF_TOKEN, "") ?: ""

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

    // ── Load pipeline ─────────────────────────────────────────────────────────

    private suspend fun doLoad() {
        _state.value = LoadState.Loading("Starting Python runtime…")
        try {
            PythonExecutor.init(context)

            // ── Model download (if needed) ────────────────────────────────
            val modelFile = File(context.getExternalFilesDir(null), GemmaEngine.MODEL_FILE)
            if (!modelFile.exists() || modelFile.length() == 0L) {
                val token = getHfToken()
                if (token.isBlank()) {
                    Log.w(TAG, "Model not found and no HF token set — waiting for token")
                    _state.value = LoadState.NeedsToken
                    return
                }
                downloadModel(modelFile, token)
                // downloadModel() returns only on success; any error throws
            }

            // ── LiteRT-LM init ────────────────────────────────────────────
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

    /** Downloads the model with progress updates; throws on failure. */
    private suspend fun downloadModel(dest: File, token: String) {
        Log.i(TAG, "Downloading model to ${dest.absolutePath}")
        val result = ModelDownloader.ensureModel(
            destFile = dest,
            downloadUrl = MODEL_DOWNLOAD_URL,
            bearerToken = token,
            onProgress = { downloaded, total ->
                if (total > 0L) {
                    val fraction = downloaded.toFloat() / total
                    val dlMb = (downloaded / MB).toInt()
                    val totalMb = (total / MB).toInt()
                    _state.value = LoadState.Downloading(fraction, dlMb, totalMb)
                } else {
                    val dlMb = (downloaded / MB).toInt()
                    _state.value = LoadState.Downloading(-1f, dlMb, -1)
                }
            }
        )
        result.getOrThrow()   // propagates exception → caught in doLoad()
    }

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ── State ─────────────────────────────────────────────────────────────────

    sealed class LoadState {
        object Idle : LoadState()
        data class Loading(val message: String) : LoadState()
        /**
         * [progress] is 0–1, or -1 if total size is unknown.
         * [downloadedMb] and [totalMb] are in mebibytes; [totalMb] is -1 if unknown.
         */
        data class Downloading(
            val progress: Float,
            val downloadedMb: Int,
            val totalMb: Int
        ) : LoadState()
        /** Model file absent and no HuggingFace token stored yet. */
        object NeedsToken : LoadState()
        object Ready : LoadState()
        data class Error(val message: String) : LoadState()
    }

    companion object {
        private const val TAG = "ModelManager"
        private const val MB = 1_048_576L
        private const val PREFS_NAME = "hawkeye_prefs"
        private const val PREF_HF_TOKEN = "hf_token"

        /**
         * HuggingFace resolve URL for the Gemma 3n E2B INT4 LiteRT-LM binary.
         * Update this path if the model repo renames the file.
         */
        private const val MODEL_DOWNLOAD_URL =
            "https://huggingface.co/google/gemma-3n-E2B-it-litert-preview/resolve/main/gemma3n-e2b.bin"
    }
}
