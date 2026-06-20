package sg.act.hawkeye

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import sg.act.hawkeye.ai.GameContextProcessor
import sg.act.hawkeye.ai.GameContextProcessor.ActionType
import sg.act.hawkeye.ai.ScreenAnalyzer
import sg.act.hawkeye.capture.ScreenCaptureService
import sg.act.hawkeye.diagnostics.CrashLogger
import sg.act.hawkeye.execution.ActionExecutor
import sg.act.hawkeye.execution.AppFinderWorkflow
import sg.act.hawkeye.overlay.OverlayService
import sg.act.hawkeye.tts.SpeechOutput
import sg.act.hawkeye.voice.VoiceCommandListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen controller service — pure voice-in / action-out loop.
 *
 *   VoiceCommandListener
 *          │
 *   GameContextProcessor (screen analysis + intent routing)
 *          │
 *   ┌──────┴────────────────────────┐
 *   │ DirectAction                  │ CodeResult / Suggestion
 *   ▼                               ▼
 *  ActionExecutor              SpeechOutput (TTS)
 *  (tap / swipe on screen)     ("Damage is 1234", "Use your skill now")
 */
class CompanionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var actionExecutor: ActionExecutor
    private lateinit var speechOutput: SpeechOutput
    private var voiceListener: VoiceCommandListener? = null

    override fun onCreate() {
        super.onCreate()
        actionExecutor = ActionExecutor(getSystemService(WINDOW_SERVICE) as WindowManager)
        speechOutput = SpeechOutput(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_LISTEN -> {
                // Notification "Listen" button — bypass wake word and activate mic immediately.
                voiceListener?.triggerListenNow()
                return START_NOT_STICKY
            }
        }

        startForeground(NOTIFICATION_ID, buildNotification())

        val code = intent?.getIntExtra(EXTRA_PROJECTION_CODE, 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>(EXTRA_PROJECTION_DATA)
        if (data != null && code != 0) {
            startService(Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, code)
                putExtra(ScreenCaptureService.EXTRA_DATA, data)
            })
        }

        // Start full-screen canvas overlay for tap/swipe visualisation
        startService(Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_SHOW
        })

        // Inject AppFinderWorkflow now that ActionExecutor + SpeechOutput exist
        val app = application as HawkeyeApplication
        runCatching { app.modelManager.processor }
            .getOrNull()
            ?.setAppFinder(AppFinderWorkflow(actionExecutor, speechOutput))

        startVoiceLoop()
        _isRunning = true
        speechOutput.speak("Hawkeye active — say Hawkeye or tap Listen to give a command")
        Log.i(TAG, "Companion started")
        CrashLogger.logEvent(this, TAG, "Companion started (hasProjection=${data != null && code != 0})")
        return START_NOT_STICKY
    }

    private fun startVoiceLoop() {
        val listener = VoiceCommandListener(applicationContext)
        voiceListener = listener
        scope.launch {
            withContext(Dispatchers.Main) {
                listener.commandFlow()
                    .catch { e ->
                        Log.e(TAG, "Voice error", e)
                        CrashLogger.logError(this@CompanionService, TAG, e)
                    }
                    .collect { command -> scope.launch { handle(command) } }
            }
        }
    }

    private suspend fun handle(command: String) {
        try {
            handleInternal(command)
        } catch (e: Exception) {
            Log.e(TAG, "Command handling failed: \"$command\"", e)
            CrashLogger.logError(this, TAG, e)
            speechOutput.speak("Something went wrong")
        }
    }

    private suspend fun handleInternal(command: String) {
        val app = application as HawkeyeApplication
        val processor = runCatching { app.modelManager.processor }.getOrNull() ?: run {
            speechOutput.speak("Models loading, please wait")
            return
        }

        val latestFrame = ScreenCaptureService.frameFlow.replayCache.firstOrNull()
        val gameState = if (latestFrame != null) processor.analyzeScreen(latestFrame)
                        else ScreenAnalyzer.GameState("unknown", 0f)

        Log.i(TAG, "Command: \"$command\" | scene=${gameState.scene}")
        CrashLogger.logEvent(this, TAG, "Command: \"$command\" | scene=${gameState.scene} | hasFrame=${latestFrame != null}")

        when (val output = processor.process(command, gameState)) {

            is GameContextProcessor.CompanionOutput.StopApp -> stopSelf()

            is GameContextProcessor.CompanionOutput.Handled -> { /* workflow handled TTS internally */ }

            is GameContextProcessor.CompanionOutput.DirectAction -> {
                when (output.type) {
                    ActionType.TAP          -> { val ok = actionExecutor.tap(output.normX, output.normY); if (!ok) speechOutput.speak("Tap failed") }
                    ActionType.LONG_PRESS   -> { val ok = actionExecutor.longPress(output.normX, output.normY); if (!ok) speechOutput.speak("Long press failed") }
                    ActionType.SWIPE_LEFT   -> actionExecutor.swipe(0.75f, 0.5f,  0.25f, 0.5f)
                    ActionType.SWIPE_RIGHT  -> actionExecutor.swipe(0.25f, 0.5f,  0.75f, 0.5f)
                    ActionType.SWIPE_UP     -> actionExecutor.swipe(0.5f,  0.75f, 0.5f,  0.25f)
                    ActionType.SWIPE_DOWN   -> actionExecutor.swipe(0.5f,  0.25f, 0.5f,  0.75f)
                    ActionType.GO_BACK      -> actionExecutor.goBack()
                    ActionType.GO_HOME      -> actionExecutor.goHome()
                    ActionType.OPEN_RECENTS -> actionExecutor.openRecents()
                }
            }

            is GameContextProcessor.CompanionOutput.CodeResult -> {
                // Execute any action directives Gemma embedded in the Python output
                for (action in output.actions) {
                    when (action) {
                        is GameContextProcessor.ActionInstruction.Tap ->
                            actionExecutor.tap(action.normX, action.normY)
                        is GameContextProcessor.ActionInstruction.Swipe ->
                            actionExecutor.swipe(action.normX1, action.normY1, action.normX2, action.normY2)
                    }
                }
                // Speak non-directive lines only
                val spoken = output.output.lines()
                    .filter { !it.startsWith("tap ") && !it.startsWith("swipe ") }
                    .joinToString(" ")
                    .trim()
                    .take(120)
                if (spoken.isNotBlank()) speechOutput.speak(spoken)
                Log.d(TAG, "Code output: ${output.output}")
            }

            is GameContextProcessor.CompanionOutput.StreamingSuggestion -> {
                // Collect full response then speak once (avoid choppy word-by-word TTS)
                val buf = StringBuilder()
                output.tokens
                    .catch { e ->
                        Log.e(TAG, "Stream error", e)
                        CrashLogger.logError(this@CompanionService, TAG, e)
                    }
                    .collectLatest { buf.append(it) }
                Log.d(TAG, "Suggestion: $buf")
                if (buf.isNotBlank()) speechOutput.speak(buf.toString().take(200))
                else speechOutput.speak("I don't have a response for that")
            }

            is GameContextProcessor.CompanionOutput.Error -> {
                Log.e(TAG, "Error: ${output.message}")
                CrashLogger.logEvent(this, TAG, "Command error: ${output.message}")
                speechOutput.speak("Something went wrong")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunning = false
        voiceListener = null
        scope.cancel()
        speechOutput.speak("Hawkeye off")
        speechOutput.release()
        startService(Intent(this, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_STOP
        })
        startService(Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_HIDE
        })
        Log.i(TAG, "Companion stopped")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val listen = PendingIntent.getService(
            this, 1,
            Intent(this, CompanionService::class.java).apply { action = ACTION_LISTEN },
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 2,
            Intent(this, CompanionService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, HawkeyeApplication.CHANNEL_OVERLAY)
            .setContentTitle("Hawkeye")
            .setContentText("Listening… say Hawkeye or tap Listen")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_btn_speak_now, "Listen", listen)
            .addAction(android.R.drawable.ic_delete, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "CompanionService"
        private const val NOTIFICATION_ID = 1003
        const val ACTION_STOP = "hawkeye.companion.STOP"
        const val ACTION_LISTEN = "hawkeye.companion.LISTEN"
        const val EXTRA_PROJECTION_CODE = "projection_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"

        private var _isRunning = false
        val isRunning get() = _isRunning
    }
}
