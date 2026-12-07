package `is`.xyz.mpv.live

import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object ChannelChecker {
    private const val UA = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"

    /** True when the stream answers with real data (not an error page). Runs on a worker thread. */
    fun isAlive(startUrl: String): Boolean {
        if (!(startUrl.startsWith("http://") || startUrl.startsWith("https://"))) return false
        var current = startUrl
        for (hop in 0..4) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(current).openConnection() as HttpURLConnection
                conn.connectTimeout = 4000
                conn.readTimeout = 5000
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Range", "bytes=0-2047")
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return false
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code < 200 || code > 299) return false

                val type = (conn.contentType ?: "").lowercase()
                val ins = conn.inputStream
                val buf = ByteArray(2048)
                var total = 0
                while (total < 512) {
                    val n = ins.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                if (total <= 0) return false
                val head = String(buf, 0, total, Charsets.ISO_8859_1).trimStart()
                val isPlaylist = head.startsWith("#EXTM3U")
                if (type.contains("text/html") && !isPlaylist) return false
                val path = current.substringBefore('?').lowercase()
                if (path.endsWith(".m3u8") && !isPlaylist) return false
                return true
            } catch (e: Exception) {
                return false
            } finally {
                try { conn?.disconnect() } catch (e: Exception) { }
            }
        }
        return false
    }
}

class CheckJob(
    private val list: List<Channel>,
    private val listener: Listener,
    private val threads: Int = THREADS
) {
    interface Listener {
        fun onAlive(c: Channel)
        fun onProgress(done: Int, total: Int)
        fun onFinished()
    }

    private val main = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    private val done = AtomicInteger(0)
    private var pool: ExecutorService? = null

    fun start() {
        val total = list.size
        if (total == 0) {
            main.post { listener.onFinished() }
            return
        }
        val p = Executors.newFixedThreadPool(threads)
        pool = p
        for (c in list) {
            p.execute {
                if (!cancelled.get()) {
                    val ok = ChannelChecker.isAlive(c.url)
                    if (ok) main.post { if (!cancelled.get()) listener.onAlive(c) }
                }
                val d = done.incrementAndGet()
                if (d % 5 == 0 && d != total) main.post { if (!cancelled.get()) listener.onProgress(d, total) }
                if (d == total) main.post {
                    if (!cancelled.get()) {
                        listener.onProgress(total, total)
                        listener.onFinished()
                    }
                }
            }
        }
        p.shutdown()
    }

    fun cancel() {
        cancelled.set(true)
        pool?.shutdownNow()
    }

    companion object {
        // Kept low on purpose so weak phones and slow networks are not overloaded.
        const val THREADS = 16
    }
}
