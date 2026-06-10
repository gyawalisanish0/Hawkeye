package sg.act.hawkeye.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only diagnostics log. Persists fatal crashes, caught errors and key
 * lifecycle events to a plain-text file under app-external storage so they
 * can be viewed/shared from the Options screen without adb access.
 */
object CrashLogger {

    private const val LOG_FILE_NAME = "hawkeye_diagnostics.log"
    private const val MAX_LOG_BYTES = 512 * 1024L
    private const val MB = 1_048_576L

    private val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { append(context, "FATAL", "Crash", thread.name, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
        logEvent(context, "App", "Hawkeye started — ${deviceInfo(context)}")
    }

    fun logError(context: Context, tag: String, throwable: Throwable) {
        runCatching { append(context, "ERROR", tag, null, throwable) }
    }

    fun logEvent(context: Context, tag: String, message: String) {
        runCatching { appendLine(context, "[${timestamp()}] EVENT [$tag] $message") }
    }

    fun logFile(context: Context): File =
        File(context.getExternalFilesDir(null), LOG_FILE_NAME)

    fun clear(context: Context) {
        logFile(context).delete()
    }

    private fun append(context: Context, kind: String, tag: String, threadName: String?, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val header = buildString {
            append("[${timestamp()}] $kind [$tag]")
            if (threadName != null) append(" on thread $threadName")
        }
        appendLine(context, "$header\n$sw")
    }

    private fun appendLine(context: Context, text: String) {
        val file = logFile(context)
        if (file.exists() && file.length() > MAX_LOG_BYTES) {
            // Keep only the most recent half so the file doesn't grow unbounded.
            val tail = file.readText().takeLast((MAX_LOG_BYTES / 2).toInt())
            file.writeText(tail)
        }
        file.appendText(text.trimEnd('\n') + "\n")
    }

    private fun timestamp(): String = timestampFormat.format(Date())

    private fun deviceInfo(context: Context): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val miui = systemProperty("ro.miui.ui.version.name")
        return buildString {
            append("device=${Build.MANUFACTURER} ${Build.MODEL}, ")
            append("android=${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            if (!miui.isNullOrBlank()) append(", miui=$miui")
            append(", ramAvail=${mem.availMem / MB}MB, ramTotal=${mem.totalMem / MB}MB")
            append(", lowMemory=${mem.lowMemory}")
        }
    }

    private fun systemProperty(key: String): String? = try {
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java)
            .invoke(null, key) as? String
    } catch (e: Exception) {
        null
    }
}
