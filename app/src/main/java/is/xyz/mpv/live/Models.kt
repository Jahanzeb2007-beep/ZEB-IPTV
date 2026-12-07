package `is`.xyz.mpv.live

data class Channel(
    val name: String,
    val url: String,
    val group: String,
    val logo: String,
    val tvgId: String = "",
    /** days of catch-up (TV archive) the provider keeps for this channel; 0 = none */
    val catchupDays: Int = 0
) {
    /**
     * Xtream "timeshift" link for a programme that already aired.
     * [tz] = time zone of the provider's server (Xtream wants the start time in server time).
     * Null when this is not an Xtream live channel with an archive.
     */
    fun catchupUrl(startMs: Long, stopMs: Long, tz: String?): String? {
        if (catchupDays <= 0) return null
        val m = XT_LIVE.matchEntire(url) ?: return null
        val minutes = ((stopMs - startMs) / 60000L).toInt().coerceAtLeast(1)
        val f = java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US)
        f.timeZone = try {
            if (tz.isNullOrBlank()) java.util.TimeZone.getTimeZone("UTC") else java.util.TimeZone.getTimeZone(tz)
        } catch (e: Exception) {
            java.util.TimeZone.getTimeZone("UTC")
        }
        return m.groupValues[1] + "/timeshift/" + m.groupValues[2] + "/" + m.groupValues[3] + "/" +
            minutes + "/" + f.format(java.util.Date(startMs)) + "/" + m.groupValues[4] + ".ts"
    }

    companion object {
        private val XT_LIVE = Regex("^(https?://[^/]+)/live/([^/]+)/([^/]+)/(\\d+)\\.m3u8$")
        const val SERIES_PREFIX = "xtream-series://"
    }
}

object M3uParser {
    private val attrRegex = Regex("([\\w-]+)=\"([^\"]*)\"")

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name = ""
        var group = ""
        var logo = ""
        var tvgId = ""
        var catchup = 0
        var pending = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF")) {
                pending = true
                val attrs = HashMap<String, String>()
                for (m in attrRegex.findAll(line)) {
                    attrs[m.groupValues[1].lowercase()] = m.groupValues[2]
                }
                group = attrs["group-title"] ?: ""
                logo = attrs["tvg-logo"] ?: ""
                tvgId = attrs["tvg-id"] ?: ""
                catchup = attrs["catchup-days"]?.toIntOrNull() ?: 0
                val comma = line.lastIndexOf(',')
                name = if (comma >= 0) line.substring(comma + 1).trim() else ""
                if (name.isEmpty()) name = attrs["tvg-name"] ?: ""
            } else if (line.startsWith("#")) {
                continue
            } else if (pending) {
                if (name.isNotEmpty()) out.add(Channel(name, line, group, logo, tvgId, catchup))
                pending = false
                name = ""
                group = ""
                logo = ""
                tvgId = ""
                catchup = 0
            }
        }
        return out
    }

    /** XMLTV guide links declared in the playlist header (x-tvg-url / url-tvg). */
    fun epgUrls(text: String): List<String> {
        val first = text.lineSequence().firstOrNull { it.startsWith("#EXTM3U") } ?: return emptyList()
        val out = ArrayList<String>()
        for (m in attrRegex.findAll(first)) {
            val key = m.groupValues[1].lowercase()
            if (key == "x-tvg-url" || key == "url-tvg" || key == "tvg-url") {
                for (u in m.groupValues[2].split(',')) {
                    val t = u.trim()
                    if (t.startsWith("http://") || t.startsWith("https://")) out.add(t)
                }
            }
        }
        return out
    }
}
