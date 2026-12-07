package `is`.xyz.mpv.live

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Download speed test against the nearest Netflix servers (fast.com).
 * Kotlin port of the "fast" command-line tool: get a token, ask the API for server URLs,
 * measure the ping, then download from several servers at once and count the bytes.
 * Blocking: call from a worker thread.
 */
object SpeedTest {
    class Result(val mbps: Double, val pingMs: Long)

    private class HttpError(val code: Int) : Exception("HTTP $code")

    private const val SITE = "https://fast.com/"
    private const val API = "https://api.fast.com/netflix/speedtest/v2"
    private const val FALLBACK_TOKEN = "YXNkZmFzZGxmbnNkYWZoYXNkZmhrYWxm"
    private const val CONNECTIONS = 3
    private const val DURATION_MS = 9000L
    private const val WARMUP_MS = 1500L
    private const val MAX_META_BYTES = 8 * 1024 * 1024

    private val scriptExpr = Regex("app-[a-z0-9]+\\.js")
    private val tokenExpr = Regex("token:\"([^\"]+)\"")

    /** Rough guide for IPTV: what quality this speed can carry. */
    fun verdictKey(mbps: Double): Int = when {
        mbps >= 25.0 -> 4   // 4K
        mbps >= 8.0 -> 3    // Full HD
        mbps >= 4.0 -> 2    // HD
        mbps >= 1.5 -> 1    // SD
        else -> 0           // too slow
    }

    /**
     * @param cancel set to true to stop early
     * @param onProgress called about 3 times a second with the current speed in Mbps
     * @return null when the test servers could not be reached
     */
    fun run(cancel: AtomicBoolean, onProgress: (Double) -> Unit): Result? {
        val targets = targets(CONNECTIONS) ?: return null
        val ping = latency(targets[0])
        val total = AtomicLong(0)
        val stop = AtomicBoolean(false)
        val workers = targets.map { url ->
            Thread { download(url, total, stop, cancel) }.apply {
                isDaemon = true
                start()
            }
        }

        val begin = System.currentTimeMillis()
        var baseBytes = -1L
        var baseTime = 0L
        var mbps = 0.0
        while (!cancel.get()) {
            Thread.sleep(300)
            val now = System.currentTimeMillis()
            val elapsed = now - begin
            if (elapsed >= WARMUP_MS) {
                if (baseBytes < 0) {
                    baseBytes = total.get()
                    baseTime = now
                } else {
                    val secs = (now - baseTime) / 1000.0
                    if (secs > 0) {
                        mbps = (total.get() - baseBytes) * 8.0 / secs / 1_000_000.0
                        onProgress(mbps)
                    }
                }
            }
            if (elapsed >= DURATION_MS) break
            if (workers.none { it.isAlive }) break
        }
        stop.set(true)
        if (cancel.get() || mbps <= 0.0) return null
        return Result(mbps, ping)
    }

    // ------------------------------------------------------------ servers

    private fun targets(count: Int): List<String>? {
        try {
            return targetsWith(FALLBACK_TOKEN, count)
        } catch (e: HttpError) {
            if (e.code != 401 && e.code != 403) return null
        } catch (e: Exception) {
            return null
        }
        // the built-in token was rejected: read a fresh one from the fast.com web page
        return try {
            val t = freshToken() ?: return null
            targetsWith(t, count)
        } catch (e: Exception) {
            null
        }
    }

    private fun freshToken(): String? {
        val page = get(SITE)
        val script = scriptExpr.find(page)?.value ?: return null
        val js = get(URL(URL(SITE), script).toString())
        return tokenExpr.find(js)?.groupValues?.get(1)
    }

    private fun targetsWith(token: String, count: Int): List<String> {
        val body = get("$API?https=true&token=$token&urlCount=$count")
        val arr = JSONObject(body).getJSONArray("targets")
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val u = arr.getJSONObject(i).optString("url")
            if (u.isNotEmpty()) out.add(u)
        }
        if (out.isEmpty()) throw IllegalStateException("no targets")
        return out
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "ZebIPTV/1.0")
            val code = c.responseCode
            if (code !in 200..299) throw HttpError(code)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16384)
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_META_BYTES) throw IllegalStateException("too big")
                }
            }
            return out.toString("UTF-8")
        } finally {
            try { c.disconnect() } catch (e: Exception) { }
        }
    }

    // ------------------------------------------------------------ measuring

    /** Median time of a 1-byte range request (the first one is thrown away: it opens the connection). */
    private fun latency(url: String): Long {
        fun probe(): Long {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 5000
                c.readTimeout = 5000
                c.setRequestProperty("Range", "bytes=0-0")
                val t0 = System.nanoTime()
                val code = c.responseCode
                if (code != 206 && code != 200) return -1
                c.inputStream.use { ins ->
                    val buf = ByteArray(1024)
                    while (ins.read(buf) >= 0) { /* drain */ }
                }
                return (System.nanoTime() - t0) / 1_000_000
            } finally {
                try { c.disconnect() } catch (e: Exception) { }
            }
        }
        try { probe() } catch (e: Exception) { }
        val samples = ArrayList<Long>()
        for (i in 0 until 5) {
            try {
                val v = probe()
                if (v >= 0) samples.add(v)
            } catch (e: Exception) { }
        }
        if (samples.isEmpty()) return -1
        samples.sort()
        return samples[samples.size / 2]
    }

    private fun download(url: String, total: AtomicLong, stop: AtomicBoolean, cancel: AtomicBoolean) {
        val buf = ByteArray(64 * 1024)
        while (!stop.get() && !cancel.get()) {
            var c: HttpURLConnection? = null
            try {
                c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.setRequestProperty("Accept-Encoding", "identity")
                if (c.responseCode !in 200..299) return
                val ins = c.inputStream
                while (!stop.get() && !cancel.get()) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total.addAndGet(n.toLong())
                }
            } catch (e: Exception) {
                return
            } finally {
                try { c?.disconnect() } catch (e: Exception) { }
            }
        }
    }
}
