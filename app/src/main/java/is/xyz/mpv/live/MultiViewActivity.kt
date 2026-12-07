package `is`.xyz.mpv.live

import `is`.xyz.mpv.R
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Gravity
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Two channels at the same time. The big player (libmpv) can only run once per app, so this screen uses Android's
 * own light video decoder for both tiles. It plays what Android can play (HLS / MP4 / most MPEG-TS), which is
 * fine for a 3 GB phone: two decoders at once, sound only from the selected tile.
 */
class MultiViewActivity : AppCompatActivity() {
    private lateinit var names: Array<String>
    private lateinit var urls: Array<String>
    private lateinit var root: LinearLayout
    private val videos = arrayOfNulls<VideoView>(2)
    private val labels = arrayOfNulls<TextView>(2)
    private val players = arrayOfNulls<MediaPlayer>(2)
    private var audioTile = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        names = intent.getStringArrayExtra("names") ?: emptyArray()
        urls = intent.getStringArrayExtra("urls") ?: emptyArray()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        root = LinearLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.orientation = orientationFor(resources.configuration)
        for (i in 0..1) root.addView(tile(i), LinearLayout.LayoutParams(0, 0, 1f).also { lp ->
            if (root.orientation == LinearLayout.VERTICAL) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            } else {
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            }
        })
        setContentView(root)
        WindowInsetsControllerCompat(window, root).hide(WindowInsetsCompat.Type.systemBars())

        if (urls.isEmpty()) {
            labels[0]?.text = getString(R.string.nazara_mv_none)
        } else {
            play(0, 0)
            if (urls.size > 1) play(1, 1)
        }
    }

    private fun orientationFor(c: Configuration) =
        if (c.orientation == Configuration.ORIENTATION_LANDSCAPE) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val o = orientationFor(newConfig)
        root.orientation = o
        for (i in 0 until root.childCount) {
            val lp = root.getChildAt(i).layoutParams as LinearLayout.LayoutParams
            lp.width = if (o == LinearLayout.VERTICAL) ViewGroup.LayoutParams.MATCH_PARENT else 0
            lp.height = if (o == LinearLayout.VERTICAL) 0 else ViewGroup.LayoutParams.MATCH_PARENT
            lp.weight = 1f
            root.getChildAt(i).layoutParams = lp
        }
    }

    private fun tile(i: Int): View {
        val f = FrameLayout(this)
        f.setPadding(2, 2, 2, 2)
        f.isFocusable = true
        f.isClickable = true
        val v = VideoView(this)
        f.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        videos[i] = v
        val label = TextView(this)
        label.setTextColor(Color.WHITE)
        label.setBackgroundColor(0x99000000.toInt())
        label.setPadding(16, 8, 16, 8)
        label.textSize = 13f
        label.text = getString(R.string.nazara_mv_pick)
        f.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        labels[i] = label
        val sound = TextView(this)
        sound.setTextColor(Color.WHITE)
        sound.setBackgroundColor(0x99000000.toInt())
        sound.setPadding(20, 10, 20, 10)
        sound.textSize = 18f
        sound.text = "\uD83D\uDD0A"
        sound.isClickable = true
        sound.isFocusable = true
        sound.setOnClickListener { setAudio(i) }
        f.addView(sound, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        f.setOnClickListener { choose(i) }
        return f
    }

    private fun choose(tile: Int) {
        if (names.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_mv_pick)
            .setItems(names) { _, which -> play(tile, which) }
            .show()
    }

    private fun play(tile: Int, index: Int) {
        val v = videos[tile] ?: return
        if (index !in urls.indices) return
        labels[tile]?.text = names[index]
        players[tile] = null
        v.stopPlayback()
        v.setOnPreparedListener { mp ->
            players[tile] = mp
            val vol = if (tile == audioTile) 1f else 0f
            mp.setVolume(vol, vol)
            v.start()
        }
        v.setOnErrorListener { _, _, _ ->
            labels[tile]?.text = names[index] + " \u26A0"
            true
        }
        v.setVideoURI(Uri.parse(urls[index]))
    }

    private fun setAudio(tile: Int) {
        audioTile = tile
        for (i in 0..1) {
            val vol = if (i == tile) 1f else 0f
            try { players[i]?.setVolume(vol, vol) } catch (e: Exception) { }
        }
    }

    override fun onPause() {
        videos.forEach { it?.pause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        videos.forEach { try { it?.start() } catch (e: Exception) { } }
    }

    override fun onDestroy() {
        videos.forEach { it?.stopPlayback() }
        super.onDestroy()
    }
}
