package `is`.xyz.mpv.live

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Small HTTP proxy that lives inside the app and listens on 127.0.0.1 only.
 *
 * Ideas taken from two uploaded projects:
 *  - node-video-proxy: the proxy makes the request for the player (own User-Agent / Referer, redirects
 *    followed), so streams that answer "403 Forbidden" to the player can work, and the upstream
 *    headers (Content-Type, Content-Length, Content-Range) are passed on so seeking keeps working.
 *  - video-proxy-server (Rust): HTTP Range support, HLS playlist rewriting (segments and keys also go
 *    through the proxy) and a disk cache of byte ranges for movies (files are stored in 1 MB blocks,
 *    so a movie you already watched replays from the phone and seeking inside cached parts is instant).
 *
 * Safety: every request must carry a random per-run token (other apps cannot use the proxy),
 * only http/https targets are allowed and loopback targets are refused.
 */
object StreamProxy {
    const val KEY_LIVE = "zeb_proxy_live"
    const val KEY_VOD = "zeb_proxy_vod"

    private const val UA =
        "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val BLOCK = 1 shl 20
    private const val MAX_CACHE = 500L * 1024 * 1024

    private val token = UUID.randomUUID().toString().replace("-", "")
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    private val vodExt = Regex("\\.(mp4|mkv|avi|mov|m4v|webm|flv|wmv)$")
    private val uriAttr = Regex("URI=\"([^\"]*)\"")
    private val rangeExpr = Regex("bytes=(\\d*)-(\\d*)")

    @Volatile
    private var server: ServerSocket? = null
    @Volatile
    private var cacheDir: File? = null

    // ------------------------------------------------------------ public API

    fun useForLive(ctx: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(ctx).getBoolean(KEY_LIVE, false)

    fun useForVod(ctx: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(ctx).getBoolean(KEY_VOD, false)

    /** Address to give the player instead of [url]. Non-http links are returned unchanged. */
    fun wrap(ctx: Context, url: String): String {
        if (!(url.startsWith("http://") || url.startsWith("https://"))) return url
        return try {
            val port = start(ctx)
            "http://127.0.0.1:$port/p?k=$token&u=" + URLEncoder.encode(url, "UTF-8")
        } catch (e: Exception) {
            url
        }
    }

    fun cacheSize(ctx: Context): Long =
        File(ctx.applicationContext.cacheDir, "proxy").listFiles()?.sumOf { it.length() } ?: 0L

    fun clearCache(ctx: Context) {
        File(ctx.applicationContext.cacheDir, "proxy").listFiles()?.forEach { it.delete() }
    }

    // ------------------------------------------------------------ server

    @Synchronized
    private fun start(ctx: Context): Int {
        server?.let { if (!it.isClosed) return it.localPort }
        val dir = File(ctx.applicationContext.cacheDir, "proxy")
        dir.mkdirs()
        cacheDir = dir
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = s
        pool.execute { acceptLoop(s) }
        pool.execute { trimCache(dir) }
        return s.localPort
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            try {
                val c = s.accept()
                pool.execute {
                    try {
                        handle(c)
                    } catch (e: Exception) {
                        // client went away or upstream failed: nothing to do
                    } finally {
                        try { c.close() } catch (e: Exception) { }
                    }
                }
            } catch (e: IOException) {
                break
            }
        }
        if (server === s) server = null
    }

    private fun handle(c: Socket) {
        c.soTimeout = 30000
        val ins = BufferedInputStream(c.getInputStream())
        val out = BufferedOutputStream(c.getOutputStream(), 32768)
        val first = readLine(ins) ?: return
        val parts = first.split(" ")
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        var range: String? = null
        while (true) {
            val l = readLine(ins) ?: break
            if (l.isEmpty()) break
            if (l.startsWith("range:", ignoreCase = true)) range = l.substring(6).trim()
        }
        val uri = Uri.parse("http://localhost" + parts[1])
        if (uri.path != "/p" || uri.getQueryParameter("k") != token) {
            status(out, 403, "Forbidden")
            return
        }
        if (method != "GET" && method != "HEAD") {
            status(out, 405, "Method Not Allowed")
            return
        }
        val target = uri.getQueryParameter("u")
        if (target == null || !allowed(target)) {
            status(out, 400, "Bad Request")
            return
        }
        if (method == "GET" && vodExt.containsMatchIn(target.substringBefore('?').lowercase())) {
            if (serveCached(out, target, range)) return
        }
        serveDirect(out, method, target, range)
    }

    private fun allowed(u: String): Boolean = try {
        val url = URL(u)
        val host = url.host.lowercase()
        (url.protocol == "http" || url.protocol == "https") &&
            host.isNotEmpty() && host != "localhost" && !host.startsWith("127.") &&
            host != "0.0.0.0" && host != "[::1]"
    } catch (e: Exception) {
        false
    }

    // ------------------------------------------------------------ upstream

    private class Up(val conn: HttpURLConnection, val url: String, val code: Int)

    private fun originOf(u: String): String {
        val x = URL(u)
        return x.protocol + "://" + x.host + (if (x.port > 0) ":" + x.port else "") + "/"
    }

    /** Opens [start] and follows redirects (also http -> https, which HttpURLConnection does not do). */
    private fun openFollow(start: String, range: String?, method: String = "GET"): Up? {
        var cur = start
        for (hop in 0..5) {
            val c = try {
                URL(cur).openConnection() as HttpURLConnection
            } catch (e: Exception) {
                return null
            }
            try {
                c.connectTimeout = 10000
                c.readTimeout = 30000
                c.instanceFollowRedirects = false
                c.requestMethod = method
                c.setRequestProperty("User-Agent", UA)
                c.setRequestProperty("Accept", "*/*")
                c.setRequestProperty("Accept-Encoding", "identity")
                c.setRequestProperty("Referer", originOf(cur))
                if (range != null) c.setRequestProperty("Range", range)
                val code = c.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc == null) return null
                    cur = URL(URL(cur), loc).toString()
                    continue
                }
                return Up(c, cur, code)
            } catch (e: Exception) {
                try { c.disconnect() } catch (x: Exception) { }
                return null
            }
        }
        return null
    }

    // ------------------------------------------------------------ plain pass-through

    private fun serveDirect(out: OutputStream, method: String, target: String, range: String?) {
        val up = openFollow(target, range, method)
        if (up == null) {
            status(out, 502, "Bad Gateway")
            return
        }
        val c = up.conn
        try {
            val type = c.contentType ?: ""
            val path = up.url.substringBefore('?').lowercase()
            val isPlaylist = up.code in 200..299 &&
                (path.endsWith(".m3u8") || type.lowercase().contains("mpegurl"))
            if (isPlaylist) {
                val text = if (method == "GET") c.inputStream.use { readText(it, 4_000_000) } else ""
                val body = rewriteHls(text, up.url).toByteArray(Charsets.UTF_8)
                head(
                    out, 200, "OK",
                    listOf("Content-Type" to "application/vnd.apple.mpegurl", "Content-Length" to body.size.toString())
                )
                if (method == "GET") out.write(body)
                out.flush()
                return
            }
            val h = ArrayList<Pair<String, String>>()
            if (type.isNotEmpty()) h.add("Content-Type" to type)
            c.getHeaderField("Content-Length")?.let { h.add("Content-Length" to it) }
            c.getHeaderField("Content-Range")?.let { h.add("Content-Range" to it) }
            c.getHeaderField("Accept-Ranges")?.let { h.add("Accept-Ranges" to it) }
            head(out, up.code, c.responseMessage ?: "OK", h)
            if (method == "HEAD") return
            val stream = (if (up.code >= 400) c.errorStream else c.inputStream) ?: return
            val buf = ByteArray(32768)
            try {
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    out.flush() // flush every chunk: live TV must not wait for a full buffer
                }
            } catch (e: IOException) {
                // player closed the connection (channel change / seek)
            }
        } finally {
            try { c.disconnect() } catch (e: Exception) { }
        }
    }

    // ------------------------------------------------------------ HLS

    /** Every segment, key and sub-playlist link is sent back through the proxy, so they get the same headers. */
    private fun rewriteHls(text: String, base: String): String {
        val sb = StringBuilder(text.length + 256)
        for (raw in text.lineSequence()) {
            val line = raw.trimEnd()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                sb.append(uriAttr.replace(line) { m ->
                    val ref = m.groupValues[1]
                    if (ref.startsWith("data:")) m.value else "URI=\"" + proxied(absolute(base, ref)) + "\""
                })
            } else {
                sb.append(proxied(absolute(base, line)))
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    private fun absolute(base: String, ref: String): String =
        try { URL(URL(base), ref).toString() } catch (e: Exception) { ref }

    private fun proxied(u: String): String {
        val s = server ?: return u
        return "http://127.0.0.1:${s.localPort}/p?k=$token&u=" + URLEncoder.encode(u, "UTF-8")
    }

    // ------------------------------------------------------------ movie cache (1 MB blocks)

    private class Meta(val length: Long, val type: String)

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun loadMeta(dir: File, key: String, target: String): Meta? {
        val f = File(dir, "$key.meta")
        if (f.exists()) {
            try {
                val l = f.readText().split("\n")
                val len = l[0].toLong()
                if (len > 0) return Meta(len, l.getOrElse(1) { "video/mp4" })
            } catch (e: Exception) { }
        }
        val up = openFollow(target, "bytes=0-0") ?: return null
        try {
            if (up.code != 206) return null // server ignores Range: it cannot be cached by blocks
            val cr = up.conn.getHeaderField("Content-Range") ?: return null // "bytes 0-0/123456"
            val total = cr.substringAfter('/').trim().toLongOrNull() ?: return null
            if (total <= 0) return null
            val type = up.conn.contentType ?: "video/mp4"
            try { f.writeText("$total\n$type") } catch (e: Exception) { }
            return Meta(total, type)
        } finally {
            try { up.conn.disconnect() } catch (e: Exception) { }
        }
    }

    /** One block from disk, or downloaded and saved. Null when it cannot be had. */
    private fun block(dir: File, key: String, target: String, bi: Long, total: Long): ByteArray? {
        val begin = bi * BLOCK
        val size = minOf(BLOCK.toLong(), total - begin).toInt()
        if (size <= 0) return null
        val f = File(dir, "$key.$bi")
        if (f.exists() && f.length() == size.toLong()) {
            try {
                f.setLastModified(System.currentTimeMillis())
                return f.readBytes()
            } catch (e: Exception) { }
        }
        val up = openFollow(target, "bytes=$begin-${begin + size - 1}") ?: return null
        try {
            if (up.code != 206) return null
            val buf = ByteArray(size)
            var got = 0
            val ins = up.conn.inputStream
            while (got < size) {
                val n = ins.read(buf, got, size - got)
                if (n < 0) break
                got += n
            }
            if (got != size) return null
            try {
                val tmp = File(dir, f.name + "." + System.nanoTime() + ".tmp")
                tmp.writeBytes(buf)
                if (!tmp.renameTo(f)) tmp.delete()
            } catch (e: Exception) { }
            return buf
        } catch (e: Exception) {
            return null
        } finally {
            try { up.conn.disconnect() } catch (e: Exception) { }
        }
    }

    /** @return false when this request cannot be served from the cache (nothing was written yet). */
    private fun serveCached(out: OutputStream, target: String, rangeHeader: String?): Boolean {
        val dir = cacheDir ?: return false
        val key = sha1(target.substringBefore('?')) // signed-URL parameters must not change the identity
        val meta = loadMeta(dir, key, target) ?: return false
        val total = meta.length
        var start = 0L
        var end = total - 1
        var partial = false
        if (rangeHeader != null) {
            val m = rangeExpr.matchEntire(rangeHeader.trim()) ?: return false
            val a = m.groupValues[1]
            val b = m.groupValues[2]
            if (a.isEmpty() && b.isEmpty()) return false
            if (a.isEmpty()) {
                start = (total - b.toLong()).coerceAtLeast(0L)
            } else {
                start = a.toLong()
                if (b.isNotEmpty()) end = minOf(b.toLong(), total - 1)
            }
            partial = true
        }
        if (start >= total || start > end) {
            head(out, 416, "Range Not Satisfiable", listOf("Content-Range" to "bytes */$total", "Content-Length" to "0"))
            return true
        }
        val firstBlock = block(dir, key, target, start / BLOCK, total) ?: return false
        val h = ArrayList<Pair<String, String>>()
        h.add("Content-Type" to meta.type)
        h.add("Accept-Ranges" to "bytes")
        h.add("Content-Length" to (end - start + 1).toString())
        if (partial) h.add("Content-Range" to "bytes $start-$end/$total")
        head(out, if (partial) 206 else 200, if (partial) "Partial Content" else "OK", h)

        var pos = start
        var ready: ByteArray? = firstBlock
        try {
            while (pos <= end) {
                val bi = pos / BLOCK
                val bytes = ready ?: block(dir, key, target, bi, total) ?: break
                ready = null
                val off = (pos - bi * BLOCK).toInt()
                val n = minOf((bytes.size - off).toLong(), end - pos + 1).toInt()
                if (n <= 0) break
                out.write(bytes, off, n)
                pos += n
            }
            out.flush()
        } catch (e: IOException) {
            // player closed the connection
        }
        return true
    }

    private fun trimCache(dir: File) {
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_CACHE) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_CACHE * 8 / 10) break
            total -= f.length()
            f.delete()
        }
    }

    // ------------------------------------------------------------ tiny HTTP helpers

    private fun readLine(ins: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = ins.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == 10) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(b.toChar())
        }
    }

    private fun readText(ins: InputStream, limit: Int): String {
        val bos = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            bos.write(buf, 0, n)
            if (bos.size() > limit) break
        }
        return bos.toString("UTF-8")
    }

    private fun head(out: OutputStream, code: Int, msg: String, headers: List<Pair<String, String>>) {
        val sb = StringBuilder("HTTP/1.1 $code $msg\r\n")
        for ((k, v) in headers) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun status(out: OutputStream, code: Int, msg: String) =
        head(out, code, msg, listOf("Content-Length" to "0"))
}
