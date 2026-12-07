package `is`.xyz.mpv.live

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class LiveRepository(private val ctx: Context) {
    data class Loaded(
        val channels: List<Channel>,
        val offline: Boolean,
        val error: Boolean,
        val epgUrls: List<String> = emptyList(),
        /** true = came from the daily server-checked playlists/ folder, so no slow check on the phone is needed */
        val serverChecked: Boolean = false
    )

    private val dir = File(ctx.filesDir, "live").also { it.mkdirs() }
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)

    // ---- playlists (network first, then fallbacks, then the last saved copy) ----

    fun load(tab: Sources.Tab): Loaded {
        val acc = tab.xtream
        if (acc != null) return loadXtream(tab, acc)
        for (u in tab.urls) {
            val txt = fetch(u) ?: continue
            val ch = dedupe(M3uParser.parse(txt))
            if (ch.isNotEmpty()) {
                try { File(dir, "pl_${tab.id}.m3u").writeText(txt) } catch (e: Exception) { }
                val checked = Sources.CURATED_BASE.isNotBlank() && u.startsWith(Sources.CURATED_BASE)
                return Loaded(ch, false, false, M3uParser.epgUrls(txt), checked)
            }
        }
        return offline(tab)
    }

    private fun loadXtream(tab: Sources.Tab, acc: XtreamAccount): Loaded {
        val list = when {
            tab.series -> XtreamClient.series(acc)
            tab.vod -> XtreamClient.vod(acc)
            else -> XtreamClient.live(acc)
        }
        if (!list.isNullOrEmpty()) {
            val ch = dedupe(list)
            val epg = if (tab.vod || tab.series) "" else acc.xmltvUrl()
            try { File(dir, "pl_${tab.id}.m3u").writeText(XtreamClient.toM3u(ch, epg)) } catch (e: Exception) { }
            return Loaded(ch, false, false, if (epg.isEmpty()) emptyList() else listOf(epg))
        }
        return offline(tab)
    }

    /** The last saved copy of a list (used when the network fails). */
    private fun offline(tab: Sources.Tab): Loaded {
        val f = File(dir, "pl_${tab.id}.m3u")
        if (f.exists()) {
            try {
                val saved = f.readText()
                val ch = dedupe(M3uParser.parse(saved))
                if (ch.isNotEmpty()) return Loaded(ch, true, false, M3uParser.epgUrls(saved))
            } catch (e: Exception) { }
        }
        return Loaded(emptyList(), false, true)
    }

    private fun dedupe(list: List<Channel>): List<Channel> {
        val seen = HashSet<String>()
        val out = ArrayList<Channel>(list.size)
        for (c in list) if (seen.add(c.url)) out.add(c)
        return out
    }

    private fun fetch(startUrl: String): String? {
        if (startUrl.startsWith("file:")) {
            return try {
                File(Uri.parse(startUrl).path ?: return null).readText()
            } catch (e: Exception) {
                null
            }
        }
        var current = startUrl
        for (hop in 0..4) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(current).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 25000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "ZebIPTV/1.0")
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code != 200) return null
                return conn.inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                return null
            } finally {
                try { conn?.disconnect() } catch (e: Exception) { }
            }
        }
        return null
    }

    // ---- "working channels" cache so the check is not repeated every time ----

    fun readAlive(id: String): Set<String>? {
        val f = File(dir, "alive_$id.txt")
        if (!f.exists()) return null
        return try {
            val lines = f.readLines()
            val ts = lines.firstOrNull()?.toLongOrNull() ?: return null
            if (System.currentTimeMillis() - ts > ALIVE_TTL_MS) return null
            lines.drop(1).toHashSet()
        } catch (e: Exception) {
            null
        }
    }

    fun writeAlive(id: String, urls: Collection<String>) {
        try {
            File(dir, "alive_$id.txt").writeText(System.currentTimeMillis().toString() + "\n" + urls.joinToString("\n"))
        } catch (e: Exception) { }
    }

    fun clearAlive(id: String) {
        File(dir, "alive_$id.txt").delete()
    }

    // ---- favourites ----

    fun favorites(): List<Channel> {
        val set = prefs.getStringSet(KEY_FAV, emptySet()) ?: emptySet()
        val out = ArrayList<Channel>()
        for (s in set) {
            val i = s.indexOf(SEP)
            if (i > 0) out.add(Channel(s.substring(0, i), s.substring(i + 1), "", ""))
        }
        out.sortBy { it.name.lowercase() }
        return out
    }

    fun isFavorite(c: Channel): Boolean {
        val set = prefs.getStringSet(KEY_FAV, emptySet()) ?: emptySet()
        return set.any { it.endsWith(SEP + c.url) }
    }

    /** returns true if the channel is now a favourite */
    fun toggleFavorite(c: Channel): Boolean {
        val set = HashSet(prefs.getStringSet(KEY_FAV, emptySet()) ?: emptySet())
        val existing = set.firstOrNull { it.endsWith(SEP + c.url) }
        val nowFav: Boolean
        if (existing != null) {
            set.remove(existing)
            nowFav = false
        } else {
            set.add(c.name + SEP + c.url)
            nowFav = true
        }
        prefs.edit().putStringSet(KEY_FAV, set).apply()
        return nowFav
    }

    // ---- recently watched (newest first, max 30) ----

    fun recent(): List<Channel> {
        val s = prefs.getString(KEY_RECENT, "") ?: ""
        if (s.isEmpty()) return emptyList()
        val out = ArrayList<Channel>()
        for (line in s.split(REC_SEP)) {
            val p = line.split(SEP)
            if (p.size >= 2 && p[0].isNotEmpty() && p[1].isNotEmpty()) {
                out.add(Channel(p[0], p[1], "", if (p.size > 2) p[2] else ""))
            }
        }
        return out
    }

    fun addRecent(c: Channel) {
        val list = ArrayList<Channel>(recent())
        list.removeAll { it.url == c.url }
        list.add(0, c)
        while (list.size > MAX_RECENT) list.removeAt(list.size - 1)
        val text = list.joinToString(REC_SEP) { it.name + SEP + it.url + SEP + it.logo }
        prefs.edit().putString(KEY_RECENT, text).apply()
    }

    // ---- user-added playlists (links, imported files, Xtream logins) ----

    fun customTabs(): List<Sources.Tab> {
        val out = ArrayList<Sources.Tab>()
        val set = prefs.getStringSet(KEY_CUSTOM, emptySet()) ?: emptySet()
        for (url in set.sorted()) {
            val title = if (url.startsWith("file:")) localTitle(url) else hostTitle(url)
            // stable id (from the link itself) so removing one playlist never mixes up the saved copies of others
            out.add(Sources.Tab("custom_" + Integer.toHexString(url.hashCode()), title, listOf(url)))
        }
        for (a in xtreamAccounts()) {
            val h = Integer.toHexString(a.encode().hashCode())
            out.add(Sources.Tab("xt_live_$h", a.host() + " \u00b7 Live", emptyList(), a, false))
            out.add(Sources.Tab("xt_vod_$h", a.host() + " \u00b7 Movies", emptyList(), a, true))
            out.add(Sources.Tab("xt_series_$h", a.host() + " \u00b7 Series", emptyList(), a, false, true))
        }
        return out
    }

    private fun hostTitle(url: String): String {
        val host = try { Uri.parse(url).host ?: "Playlist" } catch (e: Exception) { "Playlist" }
        return host.removePrefix("www.")
    }

    private fun localTitle(url: String): String {
        val path = try { Uri.parse(url).path ?: "" } catch (e: Exception) { "" }
        val n = File(path).nameWithoutExtension
        return if (n.isBlank()) "File" else n
    }

    fun addCustom(url: String) {
        val set = HashSet(prefs.getStringSet(KEY_CUSTOM, emptySet()) ?: emptySet())
        set.add(url)
        prefs.edit().putStringSet(KEY_CUSTOM, set).apply()
    }

    fun removeCustom(url: String) {
        val set = HashSet(prefs.getStringSet(KEY_CUSTOM, emptySet()) ?: emptySet())
        set.remove(url)
        prefs.edit().putStringSet(KEY_CUSTOM, set).apply()
        if (url.startsWith("file:")) {
            try { File(Uri.parse(url).path ?: "").delete() } catch (e: Exception) { }
        }
    }

    /** Saves an M3U file picked by the user inside the app and adds it as a playlist. Returns its link. */
    fun importLocal(displayName: String, text: String): String {
        val folder = File(ctx.filesDir, "local").also { it.mkdirs() }
        val base = displayName.substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9 _.-]"), "_")
            .trim()
            .ifEmpty { "playlist" }
            .take(40)
        val f = File(folder, "$base.m3u")
        f.writeText(text)
        val url = "file://" + f.path
        addCustom(url)
        return url
    }

    fun xtreamAccounts(): List<XtreamAccount> {
        val set = prefs.getStringSet(KEY_XTREAM, emptySet()) ?: emptySet()
        return set.mapNotNull { XtreamAccount.decode(it) }.sortedBy { it.encode() }
    }

    fun addXtream(a: XtreamAccount) {
        val set = HashSet(prefs.getStringSet(KEY_XTREAM, emptySet()) ?: emptySet())
        set.add(a.encode())
        prefs.edit().putStringSet(KEY_XTREAM, set).apply()
    }

    fun removeXtream(a: XtreamAccount) {
        val set = HashSet(prefs.getStringSet(KEY_XTREAM, emptySet()) ?: emptySet())
        set.remove(a.encode())
        prefs.edit().putStringSet(KEY_XTREAM, set).apply()
        val h = Integer.toHexString(a.encode().hashCode())
        for (n in arrayOf("pl_xt_live_$h.m3u", "pl_xt_vod_$h.m3u", "pl_xt_series_$h.m3u")) File(dir, n).delete()
    }

    // ---- TV guide link of ONE playlist (optional, tried before the general one) ----

    fun epgFor(playlistUrl: String): String = prefs.getString(KEY_EPG_FOR + Integer.toHexString(playlistUrl.hashCode()), "") ?: ""

    fun setEpgFor(playlistUrl: String, epgUrl: String) {
        val k = KEY_EPG_FOR + Integer.toHexString(playlistUrl.hashCode())
        val v = epgUrl.trim()
        if (v.isEmpty()) prefs.edit().remove(k).apply() else prefs.edit().putString(k, v).apply()
    }

    // ---- backup / restore (one JSON file) ----

    /** Everything the user added: favourites, playlists, Xtream logins, guide links. Local imported files are not included. */
    fun exportJson(): String {
        val o = org.json.JSONObject()
        o.put("app", "ZebIPTV")
        o.put("version", 1)
        fun arr(key: String, skipFiles: Boolean): org.json.JSONArray {
            val a = org.json.JSONArray()
            for (s in (prefs.getStringSet(key, emptySet()) ?: emptySet())) {
                if (skipFiles && s.startsWith("file:")) continue
                a.put(s)
            }
            return a
        }
        o.put("favorites", arr(KEY_FAV, false))
        o.put("custom", arr(KEY_CUSTOM, true))
        o.put("xtream", arr(KEY_XTREAM, false))
        o.put("recent", prefs.getString(KEY_RECENT, "") ?: "")
        o.put("epg", epgCustomUrl())
        val per = org.json.JSONObject()
        for ((k, v) in prefs.all) {
            if (k.startsWith(KEY_EPG_FOR) && v is String) per.put(k, v)
        }
        o.put("epg_for", per)
        return o.toString()
    }

    /** Adds the saved items to what is already there. False if the text is not a backup. */
    fun importJson(text: String): Boolean {
        val o = try { org.json.JSONObject(text) } catch (e: Exception) { return false }
        if (o.optString("app") != "ZebIPTV") return false
        fun merge(key: String, a: org.json.JSONArray?) {
            if (a == null) return
            val set = HashSet(prefs.getStringSet(key, emptySet()) ?: emptySet())
            for (i in 0 until a.length()) {
                val s = a.optString(i, "")
                if (s.isNotEmpty()) set.add(s)
            }
            prefs.edit().putStringSet(key, set).apply()
        }
        merge(KEY_FAV, o.optJSONArray("favorites"))
        merge(KEY_CUSTOM, o.optJSONArray("custom"))
        merge(KEY_XTREAM, o.optJSONArray("xtream"))
        val rec = o.optString("recent", "")
        if (rec.isNotEmpty() && (prefs.getString(KEY_RECENT, "") ?: "").isEmpty()) {
            prefs.edit().putString(KEY_RECENT, rec).apply()
        }
        val epg = o.optString("epg", "")
        if (epg.isNotEmpty() && epgCustomUrl().isEmpty()) setEpgCustomUrl(epg)
        val per = o.optJSONObject("epg_for")
        if (per != null) {
            val ed = prefs.edit()
            val keys = per.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k.startsWith(KEY_EPG_FOR)) ed.putString(k, per.optString(k))
            }
            ed.apply()
        }
        return true
    }

    fun epgCustomUrl(): String = prefs.getString(KEY_EPG, "") ?: ""

    fun setEpgCustomUrl(url: String) {
        prefs.edit().putString(KEY_EPG, url.trim()).apply()
    }

    companion object {
        private const val KEY_EPG = "nz_epg_url"
        private const val KEY_EPG_FOR = "nz_epg_for_"
        private const val KEY_FAV = "nz_favorites"
        private const val KEY_CUSTOM = "nz_custom_playlists"
        private const val KEY_XTREAM = "nz_xtream"
        private const val KEY_RECENT = "nz_recent"
        private const val SEP = "\u0001"
        private const val REC_SEP = "\u0002"
        private const val MAX_RECENT = 30
        private const val ALIVE_TTL_MS = 6L * 60 * 60 * 1000
    }
}
