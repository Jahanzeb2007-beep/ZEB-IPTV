package `is`.xyz.mpv.live

import `is`.xyz.mpv.R
import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar

/** Tiny helpers so the Settings / Update / Info screens share one look (dark, rounded cards). */
internal object UiKit {
    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    /** Returns the root; [content] is the vertical list inside a ScrollView below the toolbar. */
    fun screen(c: android.app.Activity, title: String): Pair<LinearLayout, LinearLayout> {
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_live_root)
        }
        val bar = MaterialToolbar(c).apply {
            this.title = title
            setTitleTextAppearance(c, R.style.TextAppearance_Nazara_Brand)
            setNavigationIcon(R.drawable.ic_back)
            setNavigationIconTint(c.getColor(R.color.nz_text))
            setNavigationOnClickListener { c.finish() }
        }
        root.addView(bar, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 56)))
        val content = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 24))
        }
        val scroll = ScrollView(c).apply { isFillViewport = true; addView(content) }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root to content
    }

    fun text(c: Context, s: CharSequence, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }

    /** A tappable card with a title and a smaller line under it. */
    fun card(c: Context, title: String, sub: String, onClick: (() -> Unit)?): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16))
            addView(text(c, title, 17f, c.getColor(R.color.nz_text), true))
            if (sub.isNotEmpty()) {
                addView(text(c, sub, 13.5f, c.getColor(R.color.nz_muted)).apply {
                    setPadding(0, dp(c, 4), 0, 0)
                })
            }
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }

    fun gap(c: Context, h: Int = 12): View =
        View(c).apply { layoutParams = LinearLayout.LayoutParams(1, dp(c, h)) }
}
