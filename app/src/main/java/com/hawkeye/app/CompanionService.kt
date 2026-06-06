package com.hawkeye.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.hawkeye.app.ai.GameContextProcessor
import com.hawkeye.app.ai.ScreenAnalyzer
import com.hawkeye.app.capture.ScreenCaptureService
import com.hawkeye.app.execution.ActionExecutor
import com.hawkeye.app.overlay.OverlayService
import com.hawkeye.app.voice.VoiceCommandListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Central foreground service owning the full companion loop:
 *
 *   VoiceCommandListener  (runs on Main — SpeechRecognizer needs a Looper)
 *          │
 *   GameContextProcessor  (Default dispatcher)
 *     ├── analyzeScreen(latestFrame)  ← ScreenCaptureService.frameFlow
 *     └── process(command, gameState) ← IntentClassifier → route
 *          │
 *   ┌──────┴────────────────────────┐
 *   │ DirectAction                  │ CodeResult / StreamingSuggestion
 *   ▼                               ▼
 *  ActionExecutor              OverlayService (HUD)
 */
class CompanionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var actionExecutor: ActionExecutor

    override fun onCreate() {
        super.onCreate()
        actionExecutor = ActionExecutor(getSystemService(WINDOW_SERVICE) as WindowManager)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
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

        startService(Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_SHOW
        })

        startVoiceLoop()
        _isRunning = true
        Log.i(TAG, "Companion started")
        return START_NOT_STICKY
    }

    private fun startVoiceLoop() {
        scope.launch {
            // SpeechRecognizer must be created on a thread with a Looper → Main
            val listener = VoiceCommandListener(applicationContext)
            withContext(Dispatchers.Main) {
                listener.commandFlow()
                    .catch { e -> Log.e(TAG, "Voice flow error", e) }
                    .collect { command ->
                        // Hand off processing to Default so Main stays responsive
                        scope.launch { handleCommand(command) }
                    }
            }
        }
    }

    private suspend fun handleCommand(command: String) {
        val app = application as HawkeyeApplication
        val processor = runCatching { app.modelManager.processor }.getOrNull() ?: run {
            Log.w(TAG, "Models not ready — ignoring: \"$command\"")
            return
        }

        val latestFrame = ScreenCaptureService.frameFlow.replayCache.firstOrNull()
        val gameState = if (latestFrame != null) {
            processor.analyzeScreen(latestFrame)
        } else {
            ScreenAnalyzer.GameState("unknown", 0f)
        }

        Log.i(TAG, "Command: \"$command\" | scene=${gameState.scene}")

        when (val output = processor.process(command, gameState)) {
            is GameContextProcessor.CompanionOutput.DirectAction -> {
                hud("Executing ${output.type.name.lowercase()}…")
                val ok = when (output.type) {
                    GameContextProcessor.ActionType.TAP ->
                        actionExecutor.tap(0.5f, 0.5f)
                    GameContextProcessor.ActionType.SWIPE ->
                        actionExecutor.swipe(0.5f, 0.7f, 0.5f, 0.3f)
                }
                hud(if (ok) "Done ✓" else "Action failed")
            }

            is GameContextProcessor.CompanionOutput.CodeResult -> {
                hud(output.output)
                Log.d(TAG, "Code:\n${output.code}")
            }

            is GameContextProcessor.CompanionOutput.StreamingSuggestion -> {
                val buf = StringBuilder()
                output.tokens
                    .catch { e -> Log.e(TAG, "Stream error", e) }
                    .collectLatest { token ->
                        buf.append(token)
                        hud(buf.toString())
                    }
            }

            is GameContextProcessor.CompanionOutput.Error ->
                hud("⚠ ${output.message}")
        }
    }

    private fun hud(text: String) {
        startService(Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_UPDATE_TEXT
            putExtra(OverlayService.EXTRA_TEXT, text)
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunning = false
        scope.cancel()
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
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, CompanionService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, HawkeyeApplication.CHANNEL_OVERLAY)
            .setContentTitle("Hawkeye Active")
            .setContentText("Listening for voice commands…")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openApp)
            .addAction(android.R.drawable.ic_delete, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "CompanionService"
        private const val NOTIFICATION_ID = 1003
        const val ACTION_STOP = "hawkeye.companion.STOP"
        const val EXTRA_PROJECTION_CODE = "projection_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"

        private var _isRunning = false
        val isRunning get() = _isRunning
    }
}
