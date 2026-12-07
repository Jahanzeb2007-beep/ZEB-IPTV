package `is`.xyz.mpv.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Tiny logo/poster loader (memory cache + disk cache). No external library, light on RAM. */
object LogoLoader {
    private const val TARGET = 128
    private const val MAX_BYTES = 1_500_000

    private val memory = LruCache<String, Bitmap>(120)
    private val failed: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(ctx: Context, url: String, view: ImageView) {
        view.tag = url
        val hit = memory.get(url)
        if (hit != null) {
            view.setImageBitmap(hit)
            view.visibility = View.VISIBLE
            return
        }
        if (failed.contains(url)) return
        val dir = File(ctx.applicationContext.cacheDir, "logos").also { it.mkdirs() }
        pool.execute {
            val bmp = fetch(url, File(dir, Integer.toHexString(url.hashCode())))
            if (bmp == null) {
                failed.add(url)
            } else {
                memory.put(url, bmp)
                main.post {
                    if (view.tag == url) {
                        view.setImageBitmap(bmp)
                        view.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun fetch(url: String, file: File): Bitmap? {
        try {
            if (!file.exists() || file.length() == 0L) {
                if (!download(url, file)) return null
            }
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                file.delete()
                return null
            }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= TARGET && bounds.outHeight / (sample * 2) >= TARGET) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            return BitmapFactory.decodeFile(file.path, opts)
        } catch (e: Exception) {
            return null
        } catch (e: OutOfMemoryError) {
            return null
        }
    }

    private fun download(startUrl: String, file: File): Boolean {
        if (!(startUrl.startsWith("http://") || startUrl.startsWith("https://"))) return false
        var current = startUrl
        for (hop in 0..3) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(current).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 8000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "ZebIPTV/1.0")
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return false
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code != 200) return false
                var total = 0
                val tmp = File(file.path + ".tmp")
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) {
                                tmp.delete()
                                return false
                            }
                            out.write(buf, 0, n)
                        }
                    }
                }
                file.delete()
                return tmp.renameTo(file)
            } catch (e: Exception) {
                return false
            } finally {
                try { conn?.disconnect() } catch (e: Exception) { }
            }
        }
        return false
    }
}
