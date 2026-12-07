package `is`.xyz.mpv.live

import android.content.Context
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

class Programme(val title: String, val start: Long, val stop: Long)

/** Reads XMLTV guides (.xml or .xml.gz) and keeps only "now / next" for the channels on screen. */
class EpgStore(ctx: Context) {
    private val dir = File(ctx.cacheDir, "epg").also { it.mkdirs() }

    /** Public guide used when the playlist itself does not declare one. */
    private fun own(file: String): List<String> =
        if (Sources.EPG_BASE.isBlank()) emptyList() else listOf("${Sources.EPG_BASE}/$file")

    fun defaultUrls(tabId: String): List<String> = when (tabId) {
        "us" -> listOf("https://epg.kanya.io/us/guide.xml")
        "freetv" -> own("epg_world.xml.gz") + listOf("https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/FreeTV_guide.xml.gz")
        // 1st: my daily merged guide (many sources in one file). Then epgshare01 as fallback.
        "pk" -> own("epg_pk.xml.gz") + listOf("https://epgshare01.online/epgshare01/epg_ripper_PK1.xml.gz")
        "in" -> own("epg_in.xml.gz") + listOf("https://epgshare01.online/epgshare01/epg_ripper_IN4.xml.gz")
        "curated" -> own("epg_pk.xml.gz") + own("epg_in.xml.gz") + listOf(
            "https://epgshare01.online/epgshare01/epg_ripper_PK1.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_IN4.xml.gz"
        )
        "world", "kids", "movies" -> own("epg_world.xml.gz") + own("epg_pk.xml.gz") + own("epg_in.xml.gz") + listOf(
            "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_PK1.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_IN4.xml.gz"
        )
        else -> emptyList()
    }

    /**
     * key -> next programmes. Blocking: call from a worker thread.
     * wanted    = tvg-ids of the playlist (exact match with the guide's channel id).
     * nameKeys  = normalised channel name -> key. Used when the guide's ids differ from the playlist's ids
     *             (very common: "PTVNational.pk@SD" vs "PTV.National.pk"): the guide's display-name is matched instead.
     * mergeAll  = read every guide in the list (e.g. Pakistan + India); otherwise stop at the first one that works.
     */
    fun load(
        urls: List<String>,
        wanted: Set<String>,
        nameKeys: Map<String, String> = emptyMap(),
        mergeAll: Boolean = false
    ): Map<String, List<Programme>> {
        val result = HashMap<String, ArrayList<Programme>>()
        if (wanted.isEmpty() && nameKeys.isEmpty()) return result
        for (u in urls) {
            val file = download(u) ?: continue
            try {
                parse(file, wanted, nameKeys, result)
            } catch (e: Exception) {
                // broken guide: try the next one
            }
            if (result.isNotEmpty() && !mergeAll) break
        }
        val now = System.currentTimeMillis()
        val out = HashMap<String, List<Programme>>()
        for ((k, v) in result) {
            v.sortBy { it.start }
            out[k] = v.filter { it.stop > now }.take(3)
        }
        return out
    }

    private fun download(startUrl: String): File? {
        val f = File(dir, Integer.toHexString(startUrl.hashCode()) + ".guide")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < TTL_MS && f.length() > 0) return f
        var current = startUrl
        for (hop in 0..4) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(current).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "ZebIPTV/1.0")
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code != 200) return null
                val tmp = File(dir, f.name + ".tmp")
                var total = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(16384)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) {
                                tmp.delete()
                                return null
                            }
                            out.write(buf, 0, n)
                        }
                    }
                }
                f.delete()
                return if (tmp.renameTo(f)) f else null
            } catch (e: Exception) {
                return null
            } finally {
                try { conn?.disconnect() } catch (e: Exception) { }
            }
        }
        return null
    }

    /**
     * Whole schedule of ONE channel between [from] and [to] (past programmes too, for catch-up).
     * Uses the same guides (cached on disk) as [load].
     */
    fun schedule(urls: List<String>, tvgId: String, name: String, from: Long, to: Long): List<Programme> {
        val key = if (tvgId.isNotEmpty()) tvgId else "n:" + norm(name)
        val wanted: Set<String> = if (tvgId.isNotEmpty()) setOf(tvgId) else emptySet()
        val names = HashMap<String, String>()
        val n = norm(name)
        if (n.isNotEmpty()) names[n] = key
        for (u in urls) {
            val file = download(u) ?: continue
            val res = HashMap<String, ArrayList<Programme>>()
            try {
                parse(file, wanted, names, res, from, to)
            } catch (e: Exception) {
                // try the next guide
            }
            val l = res[key]
            if (l != null && l.isNotEmpty()) {
                l.sortBy { it.start }
                return l
            }
        }
        return emptyList()
    }

    /**
     * Programme search (idea from iptvx): every programme whose title contains [query]
     * between [from] and [to], for the given channels. Blocking: call from a worker thread.
     */
    fun search(
        urls: List<String>,
        channels: List<Channel>,
        query: String,
        from: Long,
        to: Long
    ): List<Pair<Channel, Programme>> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty() || urls.isEmpty()) return emptyList()
        val wanted = HashSet<String>()
        val nameKeys = HashMap<String, String>()
        val byKey = HashMap<String, Channel>()
        for (c in channels) {
            val key = if (c.tvgId.isNotEmpty()) c.tvgId else "n:" + norm(c.name)
            if (c.tvgId.isNotEmpty()) wanted.add(c.tvgId)
            val n = norm(c.name)
            if (n.isNotEmpty()) nameKeys.putIfAbsent(n, key)
            byKey.putIfAbsent(key, c)
        }
        val result = HashMap<String, ArrayList<Programme>>()
        for (u in urls) {
            val file = download(u) ?: continue
            try {
                parse(file, wanted, nameKeys, result, from, to)
            } catch (e: Exception) {
                // broken guide: try the next one
            }
            if (result.isNotEmpty()) break
        }
        val hits = ArrayList<Pair<Channel, Programme>>()
        for ((k, list) in result) {
            val ch = byKey[k] ?: continue
            for (p in list) {
                if (p.title.lowercase(Locale.ROOT).contains(q)) hits.add(ch to p)
            }
        }
        hits.sortBy { it.second.start }
        return hits.take(200)
    }

    private fun parse(
        file: File,
        wanted: Set<String>,
        nameKeys: Map<String, String>,
        result: HashMap<String, ArrayList<Programme>>,
        from: Long = System.currentTimeMillis(),
        to: Long = from + 12L * 3600 * 1000
    ) {
        val bis = BufferedInputStream(FileInputStream(file), 65536)
        bis.mark(4)
        val b1 = bis.read()
        val b2 = bis.read()
        bis.reset()
        val ins = if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(bis, 65536) else bis
        ins.use { stream ->
            val p = Xml.newPullParser()
            p.setInput(stream, null)
            var chan: String? = null
            // guide channel id -> key of OUR channel (filled while the <channel> list is read, it comes first in XMLTV)
            val idToKey = HashMap<String, String>()
            var guideId: String? = null
            var inDisplayName = false
            var start = 0L
            var stop = 0L
            var title: String? = null
            var inTitle = false
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> {
                        val name = p.name
                        if (name == "channel") {
                            guideId = p.getAttributeValue(null, "id")
                        } else if (name == "display-name") {
                            inDisplayName = guideId != null
                        } else if (name == "programme") {
                            val c = p.getAttributeValue(null, "channel")
                            val key = when {
                                c == null -> null
                                c in wanted -> c
                                else -> idToKey[c]
                            }
                            if (key != null) {
                                chan = key
                                start = parseTime(p.getAttributeValue(null, "start"))
                                stop = parseTime(p.getAttributeValue(null, "stop"))
                                title = null
                            } else {
                                chan = null
                            }
                        } else if (name == "title") {
                            inTitle = chan != null && title == null
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inTitle) title = p.text.trim()
                        if (inDisplayName) {
                            val gid = guideId
                            val k = nameKeys[norm(p.text)]
                            if (gid != null && k != null && gid !in wanted) idToKey.putIfAbsent(gid, k)
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = p.name
                        if (name == "display-name") {
                            inDisplayName = false
                        } else if (name == "channel") {
                            guideId = null
                        } else if (name == "title") {
                            inTitle = false
                        } else if (name == "programme") {
                            val c = chan
                            val t = title
                            if (c != null && t != null && t.isNotEmpty() && stop > from && start < to) {
                                result.getOrPut(c) { ArrayList() }.add(Programme(t, start, stop))
                            }
                            chan = null
                        }
                    }
                }
                ev = p.next()
            }
        }
    }

    private fun parseTime(s: String?): Long {
        if (s == null) return 0L
        val t = s.trim()
        try {
            return SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).parse(t)?.time ?: 0L
        } catch (e: Exception) { }
        try {
            val f = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
            f.timeZone = TimeZone.getTimeZone("UTC")
            return f.parse(t.take(14))?.time ?: 0L
        } catch (e: Exception) { }
        return 0L
    }

    companion object {
        private const val TTL_MS = 6L * 60 * 60 * 1000
        private const val MAX_BYTES = 80L * 1024 * 1024

        private val NOISE = setOf("hd", "sd", "fhd", "uhd", "4k", "hevc", "backup", "live")
        private val BRACKETS = Regex("[\\(\\[].*?[\\)\\]]")
        private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

        /** Channel name -> comparable key: "PTV National (1080p)" and "PTV.National HD" both become "ptv national". */
        fun norm(name: String): String {
            val t = BRACKETS.replace(name.lowercase(Locale.ROOT), " ")
            return t.split(SPLIT).filter { it.isNotEmpty() && it !in NOISE }.joinToString(" ")
        }

        /** "Now: Title · until 21:30" or "Next: Title · 21:30"; null when unknown. */
        fun describe(list: List<Programme>?, now: Long): String? {
            if (list == null || list.isEmpty()) return null
            val tf = DateFormat.getTimeInstance(DateFormat.SHORT)
            val cur = list.firstOrNull { it.start <= now && now < it.stop }
            if (cur != null) return "Now: " + cur.title + " \u00b7 until " + tf.format(Date(cur.stop))
            val next = list.firstOrNull { it.start > now } ?: return null
            return "Next: " + next.title + " \u00b7 " + tf.format(Date(next.start))
        }
    }
}
