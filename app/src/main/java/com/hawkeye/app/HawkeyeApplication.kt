package sg.act.hawkeye

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import sg.act.hawkeye.ai.ModelManager
import sg.act.hawkeye.diagnostics.CrashLogger

class HawkeyeApplication : Application() {

    lateinit var modelManager: ModelManager
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLogger.init(this)
        createNotificationChannels()
        modelManager = ModelManager(this)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannels(
                listOf(
                    NotificationChannel(
                        CHANNEL_CAPTURE,
                        "Screen Capture",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply { description = "Active while Hawkeye is capturing the screen" },
                    NotificationChannel(
                        CHANNEL_OVERLAY,
                        "HUD Overlay",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply { description = "Active while the Hawkeye HUD is displayed" },
                )
            )
        }
    }

    companion object {
        const val CHANNEL_CAPTURE = "hawkeye_capture"
        const val CHANNEL_OVERLAY = "hawkeye_overlay"
    }
}
