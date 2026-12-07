package `is`.xyz.mpv.live

import `is`.xyz.mpv.MPVLib
import android.content.Context
import androidx.preference.PreferenceManager
import java.io.File

/** Video "Enhance" presets + network tuning, applied every time the player starts. */
object NazaraEnhance {
    const val KEY_PRESET = "nz_preset"
    const val KEY_BRIGHT = "nz_bright"
    const val KEY_CONTRAST = "nz_contrast"
    const val KEY_SAT = "nz_sat"
    const val KEY_LOW = "nz_lowdata"
    const val KEY_BOOST = "nz_netboost"

    const val OFF = 0
    const val LIGHT = 1
    const val BALANCED = 2
    const val QUALITY = 3
    const val DEFAULT_PRESET = LIGHT

    /** brightness, contrast, saturation for a preset */
    fun defaults(preset: Int): Triple<Int, Int, Int> = when (preset) {
        LIGHT -> Triple(3, 8, 10)
        BALANCED -> Triple(4, 10, 14)
        QUALITY -> Triple(4, 12, 16)
        else -> Triple(0, 0, 0)
    }

    fun needsGpuNext(ctx: Context): Boolean {
        val p = PreferenceManager.getDefaultSharedPreferences(ctx)
        return p.getInt(KEY_PRESET, DEFAULT_PRESET) >= BALANCED
    }

    fun applyToMpv(ctx: Context) {
        val p = PreferenceManager.getDefaultSharedPreferences(ctx)
        val preset = p.getInt(KEY_PRESET, DEFAULT_PRESET)
        val d = defaults(preset)
        val b = p.getInt(KEY_BRIGHT, d.first)
        val c = p.getInt(KEY_CONTRAST, d.second)
        val s = p.getInt(KEY_SAT, d.third)

        if (b != 0) MPVLib.setOptionString("brightness", b.toString())
        if (c != 0) MPVLib.setOptionString("contrast", c.toString())
        if (s != 0) MPVLib.setOptionString("saturation", s.toString())

        if (preset >= BALANCED) {
            // AMD FSR 1 upscaler (agyild port). UpscaleMode=1 = the cheaper luma path.
            val shader = File(ctx.filesDir, "shaders/FSR.glsl")
            if (shader.exists()) {
                MPVLib.setOptionString("glsl-shaders", shader.path)
                MPVLib.setOptionString("glsl-shader-opts", "FSR/UpscaleMode=1,FSR/Sharpness=0.3")
            }
        }
        if (preset >= QUALITY) {
            MPVLib.setOptionString("deband", "yes")
        }

        // ---- network: fewer stalls on weak connections ----
        MPVLib.setOptionString("network-timeout", "15")
        // weak phones (about 4 GB RAM or less) get smaller buffers and fewer decoder threads
        MPVLib.setOptionString("demuxer-readahead-secs", DeviceProfile.readAheadSecs(ctx).toString())
        MPVLib.setOptionString("demuxer-max-bytes", DeviceProfile.cacheBytes(ctx).toString())
        MPVLib.setOptionString("demuxer-max-back-bytes", DeviceProfile.backCacheBytes(ctx).toString())
        if (DeviceProfile.isLowEnd(ctx)) {
            MPVLib.setOptionString("vd-lavc-threads", "4")
        }
        MPVLib.setOptionString("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")
        if (p.getBoolean(KEY_BOOST, false)) {
            // "Network boost": bigger read-ahead buffer and more patience on a bad connection
            val low = DeviceProfile.isLowEnd(ctx)
            val secs = if (low) 25 else 45
            val megs = if (low) 48L else 128L
            MPVLib.setOptionString("demuxer-readahead-secs", secs.toString())
            MPVLib.setOptionString("cache-secs", secs.toString())
            MPVLib.setOptionString("demuxer-max-bytes", (megs * 1024 * 1024).toString())
            MPVLib.setOptionString("network-timeout", "30")
            MPVLib.setOptionString("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=10")
        }
        if (p.getBoolean(KEY_LOW, false)) {
            MPVLib.setOptionString("hls-bitrate", "min")
        }
    }
}
