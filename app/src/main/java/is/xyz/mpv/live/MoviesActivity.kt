package `is`.xyz.mpv.live

import `is`.xyz.mpv.MPVActivity
import `is`.xyz.mpv.R
import `is`.xyz.mpv.Utils
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Free movies: public-domain feature films from the Internet Archive (legal, no key needed).
 * Reuses the channel list layout and adapter.
 */
class MoviesActivity : AppCompatActivity() {
    private lateinit var adapter: PosterAdapter
    private lateinit var progress: LinearProgressIndicator
    private lateinit var status: TextView
    private lateinit var empty: TextView
    private lateinit var search: EditText
    private lateinit var chips: ChipGroup
    private lateinit var lm: LinearLayoutManager

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private val movies = ArrayList<Channel>()
    private var subject = ""
    private var query = ""
    private var page = 1
    private var loading = false
    private var exhausted = false
    private var generation = 0

    private val categories = listOf(
        "Popular" to "", "Hindi / Urdu (Open)" to "@desi", "Comedy" to "comedy", "Drama" to "drama", "Romance" to "romance",
        "Action & Adventure" to "adventure", "Crime" to "crime", "Mystery" to "mystery",
        "Thriller" to "thriller", "Horror" to "horror", "Sci-Fi" to "sci-fi",
        "Western" to "western", "War" to "war", "Musical" to "musical",
        "Film Noir" to "film noir", "Animation" to "animation",
        "Documentary" to "documentary", "Silent Film" to "silent film",
        // New in 1.8: shorts, dramas, kids, HD (all from the Internet Archive; legal / open licences only)
        "Short Films" to "@shorts", "Short Dramas" to "@shortdrama", "TV Series & Dramas" to "@series",
        "Kids Cartoons" to "@kids", "Kids Films" to "@kidsfilms", "HD Movies" to "@hd",
        // Other public collections (legal): tag starts with "@"
        "Archive: Cartoons" to "@cartoons", "Archive: Sci-Fi & Horror" to "@scifi",
        "Archive: Films collection" to "@films", "Wikimedia Commons" to "@commons"
    )

    /** Internet Archive collection used for the "@..." chips. */
    private fun archiveCollection(tag: String): String = when (tag) {
        "@cartoons" -> "classic_cartoons"
        "@scifi" -> "SciFi_Horror"
        "@films" -> "moviesandfilms"
        else -> "feature_films"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live)
        Utils.handleInsetsAsPadding(findViewById(R.id.live_root))

        val toolbar = findViewById<MaterialToolbar>(R.id.live_toolbar)
        toolbar.title = getString(R.string.nazara_movies_title)
        toolbar.setNavigationIcon(R.drawable.ic_back)
        toolbar.setNavigationOnClickListener { finish() }

        progress = findViewById(R.id.live_progress)
        status = findViewById(R.id.live_status)
        empty = findViewById(R.id.live_empty)
        search = findViewById(R.id.live_search)
        chips = findViewById(R.id.live_chips)
        status.text = getString(R.string.nazara_movies_status)

        adapter = PosterAdapter(onClick = { open(it) })
        lm = GridLayoutManager(this, PosterAdapter.spanFor(this))
        val list = findViewById<RecyclerView>(R.id.live_list)
        list.layoutManager = lm
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && lm.findLastVisibleItemPosition() >= movies.size - 9) loadPage()
            }
        })

        search.setOnEditorActionListener { _, _, _ ->
            query = search.text.toString().trim()
            reset()
            true
        }

        var first: Chip? = null
        for ((title, subj) in categories) {
            val chip = layoutInflater.inflate(R.layout.item_chip, chips, false) as Chip
            chip.id = View.generateViewId()
            chip.text = title
            chip.tag = subj
            chips.addView(chip)
            if (first == null) first = chip
        }
        chips.setOnCheckedStateChangeListener { group, ids ->
            if (ids.isNotEmpty()) {
                subject = (group.findViewById<Chip>(ids[0]).tag as? String) ?: ""
                reset()
            }
        }
        first?.isChecked = true
    }

    override fun onDestroy() {
        io.shutdownNow()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun reset() {
        generation++
        movies.clear()
        page = 1
        exhausted = false
        loading = false
        adapter.submit(emptyList())
        empty.visibility = View.GONE
        loadPage()
    }

    private fun loadPage() {
        if (loading || exhausted) return
        loading = true
        val gen = generation
        val s = subject
        val q = query
        val p = page
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        io.execute {
            val res = fetchPage(s, q, p)
            main.post {
                if (gen == generation) {
                    loading = false
                    progress.visibility = View.GONE
                    if (res == null) {
                        status.text = getString(R.string.nazara_load_failed) + " (" + lastError + ")"
                    } else {
                        if (res.isEmpty()) {
                            exhausted = true
                        } else {
                            val seen = HashSet<String>()
                            for (m in movies) seen.add(m.url)
                            for (m in res) if (seen.add(m.url)) movies.add(m)
                            page = p + 1
                            adapter.submit(ArrayList(movies))
                        }
                        status.text = getString(R.string.nazara_movies_count, movies.size)
                    }
                    empty.visibility = if (movies.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }

    /** Wikimedia Commons: free (public domain / CC) videos. Direct file URL is kept in Channel.url. */
    private fun fetchCommons(q: String, page: Int): List<Channel>? {
        val term = "filetype:video " + (if (q.isBlank()) "film" else q.replace("\"", " "))
        val url = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search" +
            "&gsrnamespace=6&gsrlimit=30&gsroffset=" + ((page - 1) * 30) +
            "&gsrsearch=" + Uri.encode(term) + "&prop=imageinfo&iiprop=url%7Cmime&iiurlwidth=300"
        val body = httpGet(url) ?: return null
        return try {
            val root = JSONObject(body)
            if (!root.has("query")) return ArrayList()
            val pages = root.getJSONObject("query").getJSONObject("pages")
            val rows = ArrayList<Pair<Int, Channel>>()
            val keys = pages.keys()
            while (keys.hasNext()) {
                val pg = pages.getJSONObject(keys.next())
                val info = pg.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val fileUrl = info.optString("url")
                if (fileUrl.isBlank()) continue
                val title = pg.optString("title").removePrefix("File:").substringBeforeLast('.')
                rows.add(Pair(pg.optInt("index"), Channel(title, fileUrl, "Wikimedia Commons", info.optString("thumburl"))))
            }
            rows.sortBy { it.first }
            rows.map { it.second }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Internet Archive search text for a chip. Only open material: the big public-domain collections, or items that
     * carry a Creative Commons licence (used for the modern short dramas / web series so nothing pirated shows up).
     */
    private fun baseQuery(subj: String): String {
        val cc = "licenseurl:(*creativecommons*)"
        return when (subj) {
            "@shorts" -> "mediatype:(movies) AND (subject:(\"short film\" OR \"short films\" OR shorts) OR title:(\"short film\")) AND " +
                "($cc OR collection:(moviesandfilms OR animationandcartoons OR prelinger OR classic_tv OR feature_films))"
            "@shortdrama" -> "mediatype:(movies) AND (subject:(\"short drama\" OR \"web series\" OR \"mini series\" OR miniseries " +
                "OR \"drama series\") OR title:(\"short drama\" OR \"web series\" OR \"mini series\")) AND $cc"
            "@series" -> "collection:(classic_tv) AND mediatype:(movies)"
            "@kids" -> "collection:(animationandcartoons OR classic_cartoons) AND mediatype:(movies)"
            "@kidsfilms" -> "collection:(animationandcartoons OR classic_cartoons OR feature_films OR moviesandfilms) AND mediatype:(movies) AND " +
                "(subject:(animation OR animated OR cartoon OR cartoons OR kids OR children OR family) OR title:(cartoon OR animated))"
            "@desi" -> "mediatype:(movies) AND (subject:(bollywood OR hindi OR urdu OR pakistani OR \"indian cinema\") OR title:(hindi OR urdu)) AND " +
                "($cc OR licenseurl:(*publicdomain*))"
            "@hd" -> "collection:(feature_films OR moviesandfilms) AND mediatype:(movies) AND format:(\"h.264 HD\")"
            else -> {
                val sb = StringBuilder("collection:(" + archiveCollection(subj) + ") AND mediatype:(movies)")
                if (subj.isNotEmpty() && !subj.startsWith("@")) sb.append(" AND subject:(\"").append(subj).append("\")")
                sb.toString()
            }
        }
    }

    /** Only items that really have a streamable video file, so taps do not end in "movie failed". */
    private val playable = " AND format:(\"h.264\" OR \"MPEG4\" OR \"512Kb MPEG4\" OR \"h.264 HD\")"

    private fun fetchPage(subj: String, q: String, page: Int): List<Channel>? {
        if (subj == "@commons") return fetchCommons(q, page)
        // 1) strict (only items with a streamable file)  2) relaxed  3) the plain collection.
        // Whenever one step finds nothing (or the server rejects the long query) the next one is tried,
        // so the list is never empty just because one filter is too tight.
        var res = fetchArchive(subj, q, page, true, false)
        if (res.isNullOrEmpty()) res = fetchArchive(subj, q, page, false, false) ?: res
        if (res.isNullOrEmpty() && q.isEmpty()) res = fetchArchive(subj, q, page, false, true) ?: res
        return res
    }

    private fun fetchArchive(subj: String, q: String, page: Int, onlyPlayable: Boolean, simple: Boolean): List<Channel>? {
        val sb = StringBuilder(
            if (simple) "collection:(" + archiveCollection(if (subj == "@scifi" || subj == "@cartoons" || subj == "@films") subj else "") + ") AND mediatype:(movies)"
            else baseQuery(subj)
        )
        if (q.isNotEmpty()) {
            val clean = q.replace("\"", " ").replace("(", " ").replace(")", " ").trim()
            if (clean.isNotEmpty()) sb.append(" AND (title:(").append(clean).append(") OR subject:(").append(clean).append("))")
        }
        if (onlyPlayable) sb.append(playable)
        val url = "https://archive.org/advancedsearch.php?q=" + Uri.encode(sb.toString()) +
            "&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=year&sort%5B%5D=downloads+desc" +
            "&rows=60&page=" + page + "&output=json"
        val body = httpGet(url) ?: return null
        return try {
            val docs = JSONObject(body).getJSONObject("response").getJSONArray("docs")
            val out = ArrayList<Channel>()
            for (i in 0 until docs.length()) {
                val d = docs.getJSONObject(i)
                val id = d.optString("identifier")
                if (id.isEmpty()) continue
                val t = d.opt("title")
                val title = if (t is JSONArray) t.optString(0) else d.optString("title")
                val year = d.optString("year")
                out.add(
                    Channel(
                        if (title.isBlank()) id else title,
                        id,
                        if (year.isNotBlank()) year else "Public domain",
                        "https://archive.org/services/img/$id"
                    )
                )
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    private fun open(c: Channel) {
        status.text = getString(R.string.nazara_preparing, c.name)
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        io.execute {
            val url = if (c.url.startsWith("http")) c.url else resolveFile(c.url)
            main.post {
                progress.visibility = View.GONE
                status.text = getString(R.string.nazara_movies_count, movies.size)
                if (url == null) {
                    Toast.makeText(this, R.string.nazara_movie_failed, Toast.LENGTH_SHORT).show()
                } else {
                    val i = Intent(this, MPVActivity::class.java)
                    i.action = Intent.ACTION_VIEW
                    i.data = Uri.parse(if (StreamProxy.useForVod(this)) StreamProxy.wrap(this, url) else url)
                    i.putExtra("title", c.name)
                    startActivity(i)
                }
            }
        }
    }

    /** Picks a streamable file (prefers the standard H.264 MP4) from the item's file list. */
    private val resolvedCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun resolveFile(id: String): String? {
        resolvedCache[id]?.let { return it }
        val body = httpGet("https://archive.org/metadata/" + Uri.encode(id)) ?: return null
        try {
            val files = JSONObject(body).getJSONArray("files")
            var hd: String? = null
            var h264: String? = null
            var anyMp4: String? = null
            var ogv: String? = null
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                val name = f.optString("name")
                val lower = name.lowercase()
                val format = f.optString("format").lowercase()
                if (lower.endsWith(".mp4")) {
                    // Archive's own HD derivative (720p and above) is labelled "h.264 HD"
                    if (hd == null && format.contains("h.264 hd")) hd = name
                    if (h264 == null && format.contains("h.264")) h264 = name
                    if (anyMp4 == null) anyMp4 = name
                } else if (lower.endsWith(".ogv") && ogv == null) {
                    ogv = name
                }
            }
            val pick = hd ?: h264 ?: anyMp4 ?: ogv ?: return null
            val link = "https://archive.org/download/" + Uri.encode(id) + "/" + Uri.encode(pick, "/")
            resolvedCache[id] = link
            return link
        } catch (e: Exception) {
            return null
        }
    }

    @Volatile private var lastError = ""

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 25000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "ZebIPTV/1.0")
            val code = conn.responseCode
            if (code != 200) { lastError = "HTTP $code"; return null }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName + (e.message?.let { ": " + it.take(60) } ?: "")
            return null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }
}
