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

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }
}
