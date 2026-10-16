package com.rescuecircle.ui.admin.reports

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.RecyclerView
import com.rescuecircle.R
import com.rescuecircle.model.Report
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The Reports list: one card per report, with a checkbox and a highlight while selecting. */
class ReportCardAdapter(
    private val items: List<Report>,
    private val selection: ReportSelection,
    private val adminDepartment: () -> String,
    private val onClick: (Report) -> Unit,
    private val onLongClick: (Report) -> Unit
) : RecyclerView.Adapter<ReportCardAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val cbSelect   = view.findViewById<CheckBox>(R.id.cbSelect)
        val tvTitle    = view.findViewById<TextView>(R.id.tvCardTitle)
        val tvBadge    = view.findViewById<TextView>(R.id.tvCardBadge)
        val tvSubtitle = view.findViewById<TextView>(R.id.tvCardSubtitle)
        val tvDesc     = view.findViewById<TextView>(R.id.tvCardDesc)
        val tvDept     = view.findViewById<TextView>(R.id.tvCardDept)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_report_card, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        val r = items[pos]
        val dateText = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(r.timestamp))
        val card = ReportCardFormat.card(r, dateText, adminDepartment())

        h.cbSelect.visibility = if (selection.active) View.VISIBLE else View.GONE
        h.cbSelect.isChecked  = selection.isSelected(r.id)
        (h.itemView as CardView).setCardBackgroundColor(
            if (selection.isSelected(r.id)) 0xFF3a1a1a.toInt() else 0xFF252525.toInt()
        )

        h.tvTitle.text    = card.title
        h.tvSubtitle.text = card.subtitle
        h.tvDesc.text     = card.description
        h.tvDept.text     = card.department
        h.tvBadge.text    = card.badge
        h.tvBadge.setTextColor(card.badgeColor)

        h.itemView.setOnClickListener      { onClick(r) }
        h.itemView.setOnLongClickListener  { onLongClick(r); true }
    }
}
