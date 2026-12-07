package `is`.xyz.mpv.live

import `is`.xyz.mpv.BuildConfig
import `is`.xyz.mpv.R
import `is`.xyz.mpv.Utils
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import java.text.DateFormat
import java.util.Date

/** "Updates" screen: current version, check now, download, and the auto-check switch. */
class UpdateActivity : AppCompatActivity() {
    private lateinit var statusTitle: android.widget.TextView
    private lateinit var statusSub: android.widget.TextView
    private lateinit var notes: android.widget.TextView
    private lateinit var checkBtn: MaterialButton
    private lateinit var downloadBtn: MaterialButton
    private var info: Updater.Info? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val (root, list) = UiKit.screen(this, getString(R.string.zeb_updates))
        setContentView(root)
        Utils.handleInsetsAsPadding(root)

        // status card
        val card = UiKit.card(this, getString(R.string.zeb_version, BuildConfig.VERSION_NAME), "", null)
        statusTitle = UiKit.text(this, getString(R.string.zeb_update_idle), 17f, getColor(R.color.nz_gold), true)
        statusTitle.setPadding(0, UiKit.dp(this, 12), 0, 0)
        statusSub = UiKit.text(this, lastCheckedText(prefs.getLong(Updater.PREF_LAST, 0)), 13.5f, getColor(R.color.nz_muted))
        notes = UiKit.text(this, "", 14f, getColor(R.color.nz_text))
        notes.setPadding(0, UiKit.dp(this, 10), 0, 0)
        card.addView(statusTitle)
        card.addView(statusSub)
        card.addView(notes)
        list.addView(card)
        list.addView(UiKit.gap(this))

        checkBtn = MaterialButton(this).apply {
            text = getString(R.string.zeb_check_now)
            setOnClickListener { check(prefs) }
        }
        downloadBtn = MaterialButton(this).apply {
            text = getString(R.string.zeb_download_update)
            visibility = android.view.View.GONE
            setOnClickListener { openDownload() }
        }
        list.addView(checkBtn)
        list.addView(UiKit.gap(this, 8))
        list.addView(downloadBtn)
        list.addView(UiKit.gap(this, 16))

        // auto-check switch
        val sw = MaterialSwitch(this).apply {
            text = getString(R.string.zeb_auto_update)
            setTextColor(getColor(R.color.nz_text))
            isChecked = prefs.getBoolean(Updater.PREF_AUTO, true)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Updater.PREF_AUTO, on).apply() }
        }
        val swCard = UiKit.card(this, "", getString(R.string.zeb_auto_update_sub), null)
        swCard.removeViewAt(0)
        swCard.addView(sw, 0)
        list.addView(swCard)

        check(prefs)
    }

    private fun lastCheckedText(t: Long): String =
        if (t <= 0) "" else getString(R.string.zeb_last_checked,
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t)))

    private fun check(prefs: android.content.SharedPreferences) {
        checkBtn.isEnabled = false
        statusTitle.text = getString(R.string.zeb_checking)
        Thread {
            val r = Updater.fetch()
            if (r != null) prefs.edit().putLong(Updater.PREF_LAST, System.currentTimeMillis()).apply()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                checkBtn.isEnabled = true
                info = r
                when {
                    r == null -> {
                        statusTitle.text = getString(R.string.zeb_update_failed)
                        notes.text = ""
                        downloadBtn.visibility = android.view.View.GONE
                    }
                    r.newer -> {
                        statusTitle.text = getString(R.string.zeb_update_available, r.tag)
                        notes.text = r.notes.take(1200)
                        downloadBtn.visibility = android.view.View.VISIBLE
                    }
                    else -> {
                        statusTitle.text = getString(R.string.zeb_up_to_date)
                        notes.text = ""
                        downloadBtn.visibility = android.view.View.GONE
                    }
                }
                statusSub.text = lastCheckedText(prefs.getLong(Updater.PREF_LAST, 0))
            }
        }.start()
    }

    private fun openDownload() {
        val i = info ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(i.apkUrl ?: i.pageUrl)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.zeb_no_browser, Toast.LENGTH_LONG).show()
        }
    }
}
