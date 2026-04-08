package com.rescuecircle.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.rescuecircle.databinding.ItemMemberBinding
import com.rescuecircle.model.CircleMember

class MembersAdapter(
    private val onClick: (CircleMember) -> Unit
) : RecyclerView.Adapter<MembersAdapter.VH>() {

    private val AVATAR_COLORS = listOf(
        "#EF4444", "#F97316", "#EAB308", "#22C55E",
        "#3B82F6", "#8B5CF6", "#EC4899", "#14B8A6"
    )

    private var items: List<CircleMember> = emptyList()

    fun submitList(list: List<CircleMember>) {
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize()                         = items.size
            override fun getNewListSize()                         = list.size
            override fun areItemsTheSame(o: Int, n: Int)         = items[o].id == list[n].id
            override fun areContentsTheSame(o: Int, n: Int)      = items[o] == list[n]
        })
        items = list; diff.dispatchUpdatesTo(this)
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemMemberBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, pos: Int) = holder.bind(items[pos], pos)

    inner class VH(private val b: ItemMemberBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(m: CircleMember, idx: Int) {
            // Avatar colour + initial
            val color = AVATAR_COLORS[idx % AVATAR_COLORS.size]
            b.tvMemberInitial.text = m.name.firstOrNull()?.uppercase() ?: "?"
            b.tvMemberInitial.background?.let {
                (b.tvMemberInitial.background as? android.graphics.drawable.GradientDrawable)
                    ?.setColor(Color.parseColor(color))
            }
            // Try to tint the oval background
            try {
                val bg = b.tvMemberInitial.background.mutate()
                (bg as? android.graphics.drawable.GradientDrawable)?.setColor(Color.parseColor(color))
            } catch (_: Exception) {}

            b.tvMemberName.text = m.name

            b.tvMemberTime.text = when {
                m.lastSeen <= 0L -> "Just now"
                System.currentTimeMillis() - m.lastSeen < 60_000 -> "Just now"
                else -> {
                    val mins = (System.currentTimeMillis() - m.lastSeen) / 60_000
                    "$mins min ago"
                }
            }

            // Status dot — red if SOS, green if safe
            val dotColor = if (m.inEmergency) Color.parseColor("#EF4444") else Color.parseColor("#22C55E")
            try {
                val bg = b.viewMemberStatus.background.mutate()
                (bg as? android.graphics.drawable.GradientDrawable)?.setColor(dotColor)
            } catch (_: Exception) {}

            b.root.setOnClickListener { onClick(m) }
        }
    }
}
