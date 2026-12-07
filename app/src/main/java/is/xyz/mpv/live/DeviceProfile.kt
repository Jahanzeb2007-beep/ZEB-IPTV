package `is`.xyz.mpv.live

import android.app.ActivityManager
import android.content.Context

/**
 * Detects phones with little memory (about 4 GB or less) so the app can use lighter
 * settings there: fewer parallel checks, smaller buffers. Strong phones keep the full settings.
 */
object DeviceProfile {
    @Volatile
    private var cached: Boolean? = null

    fun isLowEnd(ctx: Context): Boolean {
        cached?.let { return it }
        var low = false
        try {
            val am = ctx.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val gb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
            low = am.isLowRamDevice || gb <= 4.2
        } catch (e: Exception) {
            low = true
        }
        cached = low
        return low
    }

    /** How many channel links are tested at the same time. */
    fun checkThreads(ctx: Context): Int = if (isLowEnd(ctx)) 6 else 16

    /** Seconds of video read ahead (less on weak phones = less RAM). */
    fun readAheadSecs(ctx: Context): Int = if (isLowEnd(ctx)) 10 else 20

    fun cacheBytes(ctx: Context): Long = if (isLowEnd(ctx)) 32L * 1024 * 1024 else 64L * 1024 * 1024

    fun backCacheBytes(ctx: Context): Long = if (isLowEnd(ctx)) 8L * 1024 * 1024 else 32L * 1024 * 1024
}
