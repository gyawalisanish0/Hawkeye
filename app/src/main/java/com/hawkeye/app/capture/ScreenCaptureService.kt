package com.hawkeye.app.capture

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.hawkeye.app.HawkeyeApplication
import com.hawkeye.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class ScreenCaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var mediaProjection: MediaProjection? = null
    private var projectionCapture: MediaProjectionCapture? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA) ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startCapture(resultCode, data)
            }
            ACTION_STOP -> stopCapture()
        }
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        startForeground(NOTIFICATION_ID, buildNotification())
        val mpm = getSystemService(MediaProjectionManager::class.java)
        mediaProjection = mpm.getMediaProjection(resultCode, data).also { mp ->
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() = stopCapture()
            }, null)
            projectionCapture = MediaProjectionCapture(mp, this@ScreenCaptureService).also {
                it.start(scope)
            }
        }
        Log.i(TAG, "Screen capture started")
    }

    private fun stopCapture() {
        projectionCapture?.stop()
        projectionCapture = null
        mediaProjection?.stop()
        mediaProjection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Log.i(TAG, "Screen capture stopped")
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun buildNotification(): Notification {
        val tapIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, HawkeyeApplication.CHANNEL_CAPTURE)
            .setContentTitle("Hawkeye")
            .setContentText("Watching the game…")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(tapIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "ScreenCaptureService"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "hawkeye.action.START_CAPTURE"
        const val ACTION_STOP = "hawkeye.action.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"

        // Shared frame bus — other components subscribe here
        val frameFlow: SharedFlow<Bitmap> = MutableSharedFlow(replay = 1)
        internal val _frameFlow get() = frameFlow as MutableSharedFlow<Bitmap>
    }
}
