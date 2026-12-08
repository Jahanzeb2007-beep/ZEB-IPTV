package `is`.xyz.mpv

import android.app.Application
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Saves the exact reason of every crash to files/last_crash.txt.
 * Next time the app opens, the Live screen shows it (with a Copy button), so the real cause is visible.
 */
class ZebApp : Application() {
    override fun onCreate() {
        super.onCreate()
        recordNativeExit()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(filesDir, CRASH_FILE).writeText(
                    "Thread: ${t.name}\nTime: ${java.util.Date()}\n" +
                        "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), " +
                        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n\n$sw"
                )
            } catch (_: Throwable) { }
            old?.uncaughtException(t, e)
        }
    }

    /**
     * A crash inside the native player (libmpv / libplayer) kills the process without any Java exception,
     * so the handler above never runs. Android keeps the reason of the last exits (API 30+), so on the
     * next start we read it and save it to the same file; the Live screen then shows it.
     */
    private fun recordNativeExit() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val list = am.getHistoricalProcessExitReasons(packageName, 0, 6)
            if (list.isEmpty()) return
            val marker = File(filesDir, "last_exit_seen.txt")
            val seen = if (marker.exists()) marker.readText().trim().toLongOrNull() ?: 0L else 0L
            marker.writeText(list.maxOf { it.timestamp }.toString())
            val bad = setOf(
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
                android.app.ApplicationExitInfo.REASON_CRASH,
                android.app.ApplicationExitInfo.REASON_SIGNALED,
                android.app.ApplicationExitInfo.REASON_ANR,
                android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE
            )
            val e = list.firstOrNull { it.timestamp > seen && it.reason in bad } ?: return
            val out = File(filesDir, CRASH_FILE)
            // a normal Java crash was already written by the handler: keep it, it is more exact
            if (out.exists() && out.lastModified() >= e.timestamp - 5000) return
            val sb = StringBuilder()
            sb.append("Native / system exit\nTime: ").append(java.util.Date(e.timestamp)).append('\n')
            sb.append("Reason code: ").append(e.reason).append("  signal/status: ").append(e.status).append('\n')
            sb.append("Description: ").append(e.description ?: "-").append('\n')
            sb.append("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ")
                .append("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n")
            sb.append("ABIs: ").append(android.os.Build.SUPPORTED_ABIS.joinToString()).append("\n\n")
            try {
                e.traceInputStream?.use { ins ->
                    val raw = ins.readBytes().toString(Charsets.ISO_8859_1)
                    // the tombstone is binary; keep only the readable parts (frames, library names, abort message)
                    val parts = Regex("[\\x20-\\x7e]{6,}").findAll(raw).map { it.value }.toList()
                    sb.append("--- native trace (readable parts) ---\n")
                    sb.append(parts.joinToString("\n").take(7000))
                }
            } catch (_: Throwable) { }
            out.writeText(sb.toString())
        } catch (_: Throwable) { }
    }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }
}
