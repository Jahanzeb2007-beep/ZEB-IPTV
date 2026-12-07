package `is`.xyz.mpv.live

import `is`.xyz.mpv.BuildConfig
import `is`.xyz.mpv.R
import `is`.xyz.mpv.Utils
import `is`.xyz.mpv.preferences.PreferenceActivity
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** One Settings screen with: Updates, About us, Terms of use (+ the original player settings). */
class ZebSettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (root, list) = UiKit.screen(this, getString(R.string.zeb_settings_title))
        setContentView(root)
        Utils.handleInsetsAsPadding(root)

        list.addView(UiKit.text(this, getString(R.string.nazara_name), 26f, getColor(R.color.nz_text), true))
        list.addView(UiKit.text(this, getString(R.string.zeb_version, BuildConfig.VERSION_NAME), 13.5f, getColor(R.color.nz_muted)))
        list.addView(UiKit.gap(this, 18))

        list.addView(UiKit.card(this, getString(R.string.zeb_updates), getString(R.string.zeb_updates_sub)) {
            startActivity(Intent(this, UpdateActivity::class.java))
        })
        list.addView(UiKit.gap(this))
        list.addView(UiKit.card(this, getString(R.string.zeb_about), getString(R.string.zeb_about_sub)) {
            startActivity(Intent(this, InfoActivity::class.java).putExtra(InfoActivity.KIND, InfoActivity.ABOUT))
        })
        list.addView(UiKit.gap(this))
        list.addView(UiKit.card(this, getString(R.string.zeb_terms), getString(R.string.zeb_terms_sub)) {
            startActivity(Intent(this, InfoActivity::class.java).putExtra(InfoActivity.KIND, InfoActivity.TERMS))
        })
        list.addView(UiKit.gap(this))
        list.addView(UiKit.card(this, getString(R.string.nazara_menu_settings), getString(R.string.zeb_player_sub)) {
            startActivity(Intent(this, PreferenceActivity::class.java))
        })
    }
}
