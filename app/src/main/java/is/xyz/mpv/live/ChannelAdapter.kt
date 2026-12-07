package `is`.xyz.mpv.live

import `is`.xyz.mpv.R
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

class ChannelAdapter(
    private val onClick: (Channel) -> Unit,
    private val onLongClick: (Channel) -> Unit,
    private val isFavorite: (Channel) -> Boolean,
    private val nowText: (Channel) -> String?
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private var items: List<Channel> = emptyList()

    fun currentItems(): List<Channel> = items

    fun submit(list: List<Channel>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val avatar: TextView = v.findViewById(R.id.ch_avatar)
        val name: TextView = v.findViewById(R.id.ch_name)
        val sub: TextView = v.findViewById(R.id.ch_sub)
        val star: TextView = v.findViewById(R.id.ch_star)
        val logo: ImageView = v.findViewById(R.id.ch_logo)
        val avatarBg = GradientDrawable()
        val logoBg = GradientDrawable()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)
        val h = VH(v)
        val radius = 14f * parent.resources.displayMetrics.density
        h.avatarBg.shape = GradientDrawable.RECTANGLE
        h.avatarBg.cornerRadius = radius
        h.avatar.background = h.avatarBg
        h.logoBg.shape = GradientDrawable.RECTANGLE
        h.logoBg.cornerRadius = radius
        h.logoBg.setColor(Color.WHITE)
        h.logo.background = h.logoBg
        h.logo.outlineProvider = ViewOutlineProvider.BACKGROUND
        h.logo.clipToOutline = true
        return h
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val c = items[position]
        val ctx = holder.itemView.context
        holder.name.text = c.name
        val now = nowText(c)
        holder.sub.text = now ?: (if (c.group.isNotBlank()) c.group else hostOf(c.url))
        // "Now: ..." (TV guide) is highlighted in gold, everything else stays muted
        holder.sub.setTextColor(ContextCompat.getColor(ctx, if (now != null) R.color.nz_gold else R.color.nz_muted))
        holder.avatar.text = c.name.trim().take(1).uppercase()
        holder.avatarBg.setColor(PALETTE[(c.name.hashCode() and 0x7fffffff) % PALETTE.size])
        holder.logo.visibility = View.GONE
        holder.logo.setImageDrawable(null)
        holder.logo.tag = c.logo
        if (c.logo.startsWith("http")) LogoLoader.load(ctx, c.logo, holder.logo)
        holder.star.visibility = if (isFavorite(c)) View.VISIBLE else View.GONE
        holder.itemView.setOnClickListener { onClick(c) }
        holder.itemView.setOnLongClickListener { onLongClick(c); true }
    }

    private fun hostOf(url: String): String {
        val s = url.substringAfter("://", url)
        return s.substringBefore('/').substringBefore(':')
    }

    companion object {
        private val PALETTE = intArrayOf(
            Color.parseColor("#7C3AED"), Color.parseColor("#0D9488"), Color.parseColor("#EA580C"),
            Color.parseColor("#2563EB"), Color.parseColor("#DB2777"), Color.parseColor("#16A34A"),
            Color.parseColor("#9333EA"), Color.parseColor("#CA8A04")
        )
    }
}
