package sg.act.hawkeye.ai

import android.content.Context
import android.util.Log
import sg.act.hawkeye.diagnostics.CrashLogger
import sg.act.hawkeye.execution.PythonExecutor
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

    fun loadModels() {
        if (_state.value is LoadState.Ready || _state.value is LoadState.Loading
            || _state.value is LoadState.Downloading) return
        scope.launch { doLoad() }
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

    // ── Load pipeline ─────────────────────────────────────────────────────────

    private suspend fun doLoad() {
        _state.value = LoadState.Loading("Starting Python runtime…")
        try {
            PythonExecutor.init(context)

            // Download model on first launch if not already present.
            // Also discard implausibly small files left over from earlier
            // builds that could mistake a 404/error response for a real model.
            val modelFile = File(context.getExternalFilesDir(null), GemmaEngine.MODEL_FILE)
            if (modelFile.exists() && modelFile.length() < MIN_MODEL_BYTES) {
                Log.w(TAG, "Existing model file is too small (${modelFile.length()} bytes) — re-downloading")
                modelFile.delete()
            }
            if (!modelFile.exists() || modelFile.length() == 0L) {
                downloadModel(modelFile)
            }

            _state.value = LoadState.Loading("Initializing vision (ML Kit)…")
            _screenAnalyzer = ScreenAnalyzer(context).also { it.initialize() }

            _state.value = LoadState.Loading("Initializing intent classifier…")
            _intentClassifier = IntentClassifier(context).also { it.initialize() }

            _state.value = LoadState.Loading("Loading Gemma 4 E2B…")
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
            CrashLogger.logEvent(context, TAG, "All models ready")
        } catch (e: Exception) {
            Log.e(TAG, "Model loading failed", e)
            CrashLogger.logError(context, TAG, e)
            _state.value = LoadState.Error(e.message ?: "Unknown error")
        }
    }

    private suspend fun downloadModel(dest: File) {
        Log.i(TAG, "Downloading model to ${dest.absolutePath}")
        val result = ModelDownloader.ensureModel(
            destFile = dest,
            downloadUrl = MODEL_DOWNLOAD_URL,
            bearerToken = null,
            onProgress = { downloaded, total ->
                if (total > 0L) {
                    _state.value = LoadState.Downloading(
                        progress = downloaded.toFloat() / total,
                        downloadedMb = (downloaded / MB).toInt(),
                        totalMb = (total / MB).toInt()
                    )
                } else {
                    _state.value = LoadState.Downloading(
                        progress = -1f,
                        downloadedMb = (downloaded / MB).toInt(),
                        totalMb = -1
                    )
                }
            }
        )
        result.getOrThrow()
    }

    // ── State ─────────────────────────────────────────────────────────────────

    sealed class LoadState {
        object Idle : LoadState()
        data class Loading(val message: String) : LoadState()
        /**
         * [progress] is 0–1, or -1 if total size is unknown.
         * [totalMb] is -1 if unknown.
         */
        data class Downloading(
            val progress: Float,
            val downloadedMb: Int,
            val totalMb: Int
        ) : LoadState()
        object Ready : LoadState()
        data class Error(val message: String) : LoadState()
    }

    companion object {
        private const val TAG = "ModelManager"
        private const val MB = 1_048_576L

        /** Real model is ~2.4GB; anything far smaller is a corrupt/error download. */
        private const val MIN_MODEL_BYTES = 1_000_000_000L

        /**
         * Public (Apache-2.0, no auth) Gemma 4 E2B model in LiteRT-LM format.
         * Hosted by the litert-community org on HuggingFace.
         */
        private const val MODEL_DOWNLOAD_URL =
            "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
    }
}
