package `is`.xyz.mpv.live

import `is`.xyz.mpv.R
import `is`.xyz.mpv.Utils
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** Shows the "About us" or the "Terms of use" text. */
class InfoActivity : AppCompatActivity() {
    companion object {
        const val KIND = "kind"
        const val ABOUT = "about"
        const val TERMS = "terms"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val about = intent.getStringExtra(KIND) != TERMS
        val (root, list) = UiKit.screen(this, getString(if (about) R.string.zeb_about else R.string.zeb_terms))
        setContentView(root)
        Utils.handleInsetsAsPadding(root)
        val body = getString(if (about) R.string.zeb_about_text else R.string.zeb_terms_text)
        val card = UiKit.card(this, getString(if (about) R.string.zeb_about else R.string.zeb_terms), "", null)
        card.addView(UiKit.text(this, body, 15f, getColor(R.color.nz_text)).apply {
            setPadding(0, UiKit.dp(this@InfoActivity, 10), 0, 0)
        })
        list.addView(card)
    }
}
