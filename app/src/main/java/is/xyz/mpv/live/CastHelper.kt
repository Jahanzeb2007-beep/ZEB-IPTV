package `is`.xyz.mpv.live

import `is`.xyz.mpv.R
import android.content.Context
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.mediarouter.app.MediaRouteChooserDialog
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaControlIntent

/** Declared in the manifest: use Google's default media receiver (no extra receiver app needed). */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** Sends an internet stream to a Chromecast / Google TV. The TV downloads the stream itself. */
object CastHelper {
    private var listener: SessionManagerListener<CastSession>? = null

    fun cast(activity: AppCompatActivity, url: String, title: String, onStarted: () -> Unit) {
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            Toast.makeText(activity, R.string.nazara_cast_url, Toast.LENGTH_LONG).show()
            return
        }
        try {
            val ctx = CastContext.getSharedInstance(activity)
            val sm = ctx.sessionManager
            val session = sm.currentCastSession
            if (session != null && session.isConnected) {
                load(session, url, title)
                onStarted()
                return
            }
            val selector = ctx.mergedSelector
            if (selector == null) {
                Toast.makeText(activity, R.string.nazara_cast_fail, Toast.LENGTH_LONG).show()
                return
            }
            listener?.let { sm.removeSessionManagerListener(it, CastSession::class.java) }
            val l = object : SessionManagerListener<CastSession> {
                override fun onSessionStarted(s: CastSession, sessionId: String) {
                    load(s, url, title)
                    onStarted()
                    sm.removeSessionManagerListener(this, CastSession::class.java)
                    listener = null
                }
                override fun onSessionStarting(s: CastSession) {}
                override fun onSessionStartFailed(s: CastSession, error: Int) {}
                override fun onSessionEnding(s: CastSession) {}
                override fun onSessionEnded(s: CastSession, error: Int) {}
                override fun onSessionResuming(s: CastSession, sessionId: String) {}
                override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) {}
                override fun onSessionResumeFailed(s: CastSession, error: Int) {}
                override fun onSessionSuspended(s: CastSession, reason: Int) {}
            }
            listener = l
            sm.addSessionManagerListener(l, CastSession::class.java)
            val d = MediaRouteChooserDialog(activity)
            d.routeSelector = selector
            d.show()
        } catch (e: Exception) {
            // no Google Play services, or no Cast support on this device
            Toast.makeText(activity, R.string.nazara_cast_fail, Toast.LENGTH_LONG).show()
        }
    }

    private fun load(s: CastSession, url: String, title: String) {
        val md = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE)
        md.putString(MediaMetadata.KEY_TITLE, title)
        val low = url.lowercase().substringBefore('?')
        val type = when {
            low.endsWith(".m3u8") -> "application/x-mpegURL"
            low.endsWith(".mpd") -> "application/dash+xml"
            low.endsWith(".mkv") -> "video/x-matroska"
            else -> "video/mp4"
        }
        val live = low.endsWith(".m3u8") || low.endsWith(".ts")
        val info = MediaInfo.Builder(url)
            .setStreamType(if (live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(type)
            .setMetadata(md)
            .build()
        s.remoteMediaClient?.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build())
    }
}
