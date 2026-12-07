package `is`.xyz.mpv.live

import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** An Xtream Codes login (server + username + password). */
data class XtreamAccount(val base: String, val user: String, val pass: String) {
    fun encode(): String = base + SEP + user + SEP + pass

    fun host(): String = try {
        Uri.parse(base).host ?: base
    } catch (e: Exception) {
        base
    }

    fun xmltvUrl(): String = base + "/xmltv.php?username=" + Uri.encode(user) + "&password=" + Uri.encode(pass)

    fun apiUrl(action: String): String =
        base + "/player_api.php?username=" + Uri.encode(user) + "&password=" + Uri.encode(pass) + "&action=" + action

    companion object {
        const val SEP = "\u0001"

        fun decode(s: String): XtreamAccount? {
            val p = s.split(SEP)
            if (p.size != 3 || p[0].isEmpty() || p[1].isEmpty() || p[2].isEmpty()) return null
            return XtreamAccount(p[0], p[1], p[2])
        }

        /**
         * Accepts a plain server address, or a full link such as
         * http://host:8080/get.php?username=U&password=P&type=m3u_plus (user/pass are then read from it).
         */
        fun fromInput(server: String, user: String, pass: String): XtreamAccount? {
            var s = server.trim()
            if (s.isEmpty()) return null
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
            var u = user.trim()
            var p = pass.trim()
            val uri = try {
                Uri.parse(s)
            } catch (e: Exception) {
                return null
            }
            if (u.isEmpty()) u = uri.getQueryParameter("username") ?: ""
            if (p.isEmpty()) p = uri.getQueryParameter("password") ?: ""
            val host = uri.host ?: return null
            val port = if (uri.port > 0) ":" + uri.port else ""
            val scheme = uri.scheme ?: "http"
            if (u.isEmpty() || p.isEmpty()) return null
            return XtreamAccount("$scheme://$host$port", u, p)
        }
    }
}

/**
 * Light Xtream Codes client. It reads the (sometimes huge) JSON as a stream, so it
 * never keeps the whole answer in memory. That matters on phones with 3 GB RAM.
 */
object XtreamClient {
    private const val UA = "ZebIPTV/1.0"
    private const val MAX_VOD = 4000

    private fun <T> withReader(url: String, block: (JsonReader) -> T): T? {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            if (conn.responseCode != 200) return null
            val reader = JsonReader(InputStreamReader(conn.inputStream, "UTF-8"))
            return reader.use { block(it) }
        } catch (e: Exception) {
            return null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    private fun JsonReader.str(): String {
        return when (peek()) {
            JsonToken.NULL -> {
                nextNull()
                ""
            }
            JsonToken.STRING, JsonToken.NUMBER -> nextString()
            JsonToken.BOOLEAN -> nextBoolean().toString()
            else -> {
                skipValue()
                ""
            }
        }
    }

    private fun categories(acc: XtreamAccount, action: String): Map<String, String> {
        val res = withReader(acc.apiUrl(action)) { r ->
            val m = HashMap<String, String>()
            if (r.peek() != JsonToken.BEGIN_ARRAY) {
                r.skipValue()
            } else {
                r.beginArray()
                while (r.hasNext()) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) {
                        r.skipValue()
                        continue
                    }
                    r.beginObject()
                    var id = ""
                    var name = ""
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "category_id" -> id = r.str()
                            "category_name" -> name = r.str()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (id.isNotEmpty()) m[id] = name
                }
            }
            m
        }
        return res ?: HashMap()
    }

    /** Live channels. Null = the server did not answer. */
    fun live(acc: XtreamAccount): List<Channel>? {
        val cats = categories(acc, "get_live_categories")
        return withReader(acc.apiUrl("get_live_streams")) { r ->
            val out = ArrayList<Channel>()
            if (r.peek() != JsonToken.BEGIN_ARRAY) {
                r.skipValue()
            } else {
                r.beginArray()
                while (r.hasNext()) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) {
                        r.skipValue()
                        continue
                    }
                    r.beginObject()
                    var id = ""
                    var name = ""
                    var icon = ""
                    var epg = ""
                    var cat = ""
                    var arch = 0
                    var archDays = 0
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "stream_id" -> id = r.str()
                            "name" -> name = r.str()
                            "stream_icon" -> icon = r.str()
                            "epg_channel_id" -> epg = r.str()
                            "category_id" -> cat = r.str()
                            "tv_archive" -> arch = r.str().toIntOrNull() ?: 0
                            "tv_archive_duration" -> archDays = r.str().toIntOrNull() ?: 0
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (id.isNotEmpty() && name.isNotBlank()) {
                        val url = acc.base + "/live/" + Uri.encode(acc.user) + "/" + Uri.encode(acc.pass) + "/" + id + ".m3u8"
                        val days = if (arch == 1) (if (archDays > 0) archDays else 1) else 0
                        out.add(Channel(name.trim(), url, cats[cat] ?: "", icon, epg, days))
                    }
                }
            }
            out
        }
    }

    /** Movies (VOD), capped so a huge catalogue cannot fill the memory. */
    fun vod(acc: XtreamAccount): List<Channel>? {
        val cats = categories(acc, "get_vod_categories")
        return withReader(acc.apiUrl("get_vod_streams")) { r ->
            val out = ArrayList<Channel>()
            if (r.peek() != JsonToken.BEGIN_ARRAY) {
                r.skipValue()
            } else {
                r.beginArray()
                while (r.hasNext() && out.size < MAX_VOD) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) {
                        r.skipValue()
                        continue
                    }
                    r.beginObject()
                    var id = ""
                    var name = ""
                    var icon = ""
                    var cat = ""
                    var ext = ""
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "stream_id" -> id = r.str()
                            "name" -> name = r.str()
                            "stream_icon" -> icon = r.str()
                            "category_id" -> cat = r.str()
                            "container_extension" -> ext = r.str()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (id.isNotEmpty() && name.isNotBlank()) {
                        if (ext.isEmpty()) ext = "mp4"
                        val url = acc.base + "/movie/" + Uri.encode(acc.user) + "/" + Uri.encode(acc.pass) + "/" + id + "." + ext
                        out.add(Channel(name.trim(), url, cats[cat] ?: "", icon, ""))
                    }
                }
            }
            out
        }
    }

    /** TV series of an Xtream login (one entry per series, the url is "xtream-series://ID"). */
    fun series(acc: XtreamAccount): List<Channel>? {
        val cats = categories(acc, "get_series_categories")
        return withReader(acc.apiUrl("get_series")) { r ->
            val out = ArrayList<Channel>()
            if (r.peek() != JsonToken.BEGIN_ARRAY) {
                r.skipValue()
            } else {
                r.beginArray()
                while (r.hasNext() && out.size < MAX_VOD) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) {
                        r.skipValue()
                        continue
                    }
                    r.beginObject()
                    var id = ""
                    var name = ""
                    var cover = ""
                    var cat = ""
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "series_id" -> id = r.str()
                            "name" -> name = r.str()
                            "cover" -> cover = r.str()
                            "category_id" -> cat = r.str()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (id.isNotEmpty() && name.isNotBlank()) {
                        out.add(Channel(name.trim(), Channel.SERIES_PREFIX + id, cats[cat] ?: "", cover, ""))
                    }
                }
            }
            out
        }
    }

    data class Episode(val season: String, val num: String, val title: String, val url: String)

    /** Episodes of one series. Null = the server did not answer. */
    fun seriesEpisodes(acc: XtreamAccount, seriesId: String): List<Episode>? {
        return withReader(acc.apiUrl("get_series_info") + "&series_id=" + Uri.encode(seriesId)) { r ->
            val out = ArrayList<Episode>()
            if (r.peek() != JsonToken.BEGIN_OBJECT) {
                r.skipValue()
            } else {
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() == "episodes") readEpisodes(r, acc, out) else r.skipValue()
                }
                r.endObject()
            }
            out
        }
    }

    private fun readEpisodes(r: JsonReader, acc: XtreamAccount, out: ArrayList<Episode>) {
        when (r.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                r.beginObject()
                while (r.hasNext()) {
                    val season = r.nextName()
                    readSeason(r, acc, season, out)
                }
                r.endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                // some panels send the seasons as a plain list
                r.beginArray()
                var i = 1
                while (r.hasNext()) {
                    readSeason(r, acc, i.toString(), out)
                    i++
                }
                r.endArray()
            }
            else -> r.skipValue()
        }
    }

    private fun readSeason(r: JsonReader, acc: XtreamAccount, season: String, out: ArrayList<Episode>) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) {
            r.skipValue()
            return
        }
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) {
                r.skipValue()
                continue
            }
            r.beginObject()
            var id = ""
            var num = ""
            var title = ""
            var ext = ""
            while (r.hasNext()) {
                when (r.nextName()) {
                    "id" -> id = r.str()
                    "episode_num" -> num = r.str()
                    "title" -> title = r.str()
                    "container_extension" -> ext = r.str()
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (id.isNotEmpty() && out.size < 3000) {
                if (ext.isEmpty()) ext = "mp4"
                val url = acc.base + "/series/" + Uri.encode(acc.user) + "/" + Uri.encode(acc.pass) + "/" + id + "." + ext
                out.add(Episode(season, num, title.trim(), url))
            }
        }
        r.endArray()
    }

    /** Time zone of the provider's server (needed to ask for catch-up at the right time). Null if unknown. */
    fun serverTimezone(base: String, userEnc: String, passEnc: String): String? {
        return withReader<String?>("$base/player_api.php?username=$userEnc&password=$passEnc") { r ->
            var tz: String? = null
            if (r.peek() != JsonToken.BEGIN_OBJECT) {
                r.skipValue()
            } else {
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() == "server_info" && r.peek() == JsonToken.BEGIN_OBJECT) {
                        r.beginObject()
                        while (r.hasNext()) {
                            if (r.nextName() == "timezone") tz = r.str() else r.skipValue()
                        }
                        r.endObject()
                    } else {
                        r.skipValue()
                    }
                }
                r.endObject()
            }
            tz
        }
    }

    private fun clean(s: String): String = s.replace('"', '\'').replace('\n', ' ').replace('\r', ' ')

    /** Turns a channel list back into M3U text so the normal offline copy / parser can be reused. */
    fun toM3u(list: List<Channel>, epgUrl: String): String {
        val sb = StringBuilder(list.size * 160 + 64)
        sb.append("#EXTM3U")
        if (epgUrl.isNotEmpty()) sb.append(" x-tvg-url=\"").append(clean(epgUrl)).append("\"")
        sb.append('\n')
        for (c in list) {
            sb.append("#EXTINF:-1 tvg-id=\"").append(clean(c.tvgId))
            if (c.catchupDays > 0) sb.append("\" catchup-days=\"").append(c.catchupDays)
            sb.append("\" tvg-logo=\"").append(clean(c.logo))
                .append("\" group-title=\"").append(clean(c.group))
                .append("\",").append(clean(c.name).replace(',', ';'))
                .append('\n').append(c.url).append('\n')
        }
        return sb.toString()
    }
}
