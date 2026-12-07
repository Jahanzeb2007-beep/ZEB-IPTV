package `is`.xyz.mpv.live

import `is`.xyz.mpv.BuildConfig
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks at the newest GitHub Release of this app's repo and says whether it is newer than the
 * installed version. No library, no extra permission: the download opens in the browser.
 * Release tag example: v1.10  (the digits are compared with versionName, e.g. zeb-iptv-1.9).
 */
object Updater {
    const val PREF_AUTO = "zeb_auto_update"
    const val PREF_LAST = "zeb_update_last_check"
    const val FALLBACK_REPO = "Jahanzeb2007-beep/ZEB-IPTV"
    const val CHECK_EVERY_MS = 12L * 3600 * 1000

    data class Info(
        val tag: String,
        val notes: String,
        val pageUrl: String,
        val apkUrl: String?,
        val newer: Boolean
    )

    val repo: String
        get() = BuildConfig.REPO.ifEmpty { FALLBACK_REPO }

    /** Blocking network call: run it on a background thread. Returns null when the check failed. */
    fun fetch(): Info? {
        var conn: HttpURLConnection? = null
        try {
            conn = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "ZebIPTV-updater")
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            if (tag.isEmpty()) return null
            val page = json.optString("html_url", "https://github.com/$repo/releases")
            val notes = json.optString("body", "").trim()

            var apk: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                val apks = ArrayList<Pair<String, String>>()
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name")
                    if (name.endsWith(".apk", true) && !name.contains("debug", true))
                        apks.add(name to a.optString("browser_download_url"))
                }
                val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""
                apk = apks.firstOrNull { abi.isNotEmpty() && it.first.contains(abi, true) }?.second
                    ?: apks.firstOrNull { it.first.contains("universal", true) }?.second
                    ?: if (apks.size == 1) apks[0].second else null
            }
            return Info(tag, notes, page, apk, isNewer(tag, BuildConfig.VERSION_NAME))
        } catch (e: Exception) {
            return null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    private fun parts(s: String): List<Int> =
        Regex("\\d+").findAll(s).mapNotNull { it.value.toIntOrNull() }.toList()

    fun isNewer(remote: String, local: String): Boolean {
        val r = parts(remote)
        val l = parts(local)
        if (r.isEmpty()) return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }
}
