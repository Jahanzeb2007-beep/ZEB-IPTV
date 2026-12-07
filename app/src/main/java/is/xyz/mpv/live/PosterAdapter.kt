package `is`.xyz.mpv.live

import `is`.xyz.mpv.R
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Netflix-style poster grid used by the Free Movies screen. Light on RAM: small cached bitmaps only. */
class PosterAdapter(
    private val onClick: (Channel) -> Unit
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    private var items: List<Channel> = emptyList()

    fun submit(list: List<Channel>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val frame: FrameLayout = v.findViewById(R.id.poster_frame)
        val letter: TextView = v.findViewById(R.id.poster_letter)
        val img: ImageView = v.findViewById(R.id.poster_img)
        val title: TextView = v.findViewById(R.id.poster_title)
        val sub: TextView = v.findViewById(R.id.poster_sub)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        val holder = VH(v)
        // poster ratio 2:3, computed from the screen width so no extra layout library is needed
        val dm = parent.resources.displayMetrics
        val span = spanFor(parent.context)
        val cellW = (dm.widthPixels - 16f * dm.density) / span - 10f * dm.density
        val lp = holder.frame.layoutParams
        lp.height = (cellW * 1.5f).toInt()
        holder.frame.layoutParams = lp
        return holder
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val c = items[position]
        val ctx = holder.itemView.context
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.RECTANGLE
        bg.cornerRadius = 12f * ctx.resources.displayMetrics.density
        bg.setColor(Color.parseColor(PALETTE[(c.name.hashCode() and 0x7fffffff) % PALETTE.size]))
        holder.frame.background = bg
        holder.frame.outlineProvider = ViewOutlineProvider.BACKGROUND
        holder.frame.clipToOutline = true
        holder.letter.text = c.name.trim().take(1).uppercase()
        holder.img.visibility = View.GONE
        holder.img.setImageDrawable(null)
        holder.img.tag = c.logo
        if (c.logo.startsWith("http")) LogoLoader.load(ctx, c.logo, holder.img)
        holder.title.text = c.name
        holder.sub.text = c.group
        holder.itemView.setOnClickListener { onClick(c) }
    }

    companion object {
        private val PALETTE = arrayOf(
            "#7C3AED", "#0D9488", "#EA580C", "#2563EB",
            "#DB2777", "#16A34A", "#9333EA", "#CA8A04"
        )

        /** 3 columns on phones, more on wide screens / landscape. */
        fun spanFor(ctx: Context): Int {
            val dp = ctx.resources.configuration.screenWidthDp
            return (dp / 115).coerceIn(3, 6)
        }
    }
}
