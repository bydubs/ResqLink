package com.rescuecircle.ui.admin.reports

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.rescuecircle.R
import com.rescuecircle.model.Agency
import com.rescuecircle.model.IncidentType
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
        val tvDate     = view.findViewById<TextView>(R.id.tvCardDate)
        val dotStatus  = view.findViewById<View>(R.id.dotStatus)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_report_card, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        val r = items[pos]
        val dateText = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(r.timestamp))
        val card = ReportCardFormat.card(r, dateText, adminDepartment())
        val selected = selection.isSelected(r.id)

        h.cbSelect.visibility = if (selection.active) View.VISIBLE else View.GONE
        h.cbSelect.isChecked  = selected
        h.itemView.setBackgroundResource(if (selected) R.drawable.bg_archive_card_selected else R.drawable.bg_archive_card)

        // Status first (an SOS says SOS or Resolved), then the agency tag, what it is, who reported it
        val status = if (r.isSos) card.badge else r.statusOrPending.displayName
        h.tvBadge.text = status
        h.tvBadge.setTextColor(card.badgeColor)
        h.dotStatus.background.mutate().setTint(card.badgeColor)
        h.tvDept.text = if (r.isSos) "SOS" else agencyTag(r)
        h.tvTitle.text = if (r.isSos) "SOS request" else incidentTitle(r)
        h.tvSubtitle.text = card.title.removePrefix("SOS: ")
        h.tvDesc.text = card.description
        h.tvDate.text = if (r.timestamp > 0) SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()).format(Date(r.timestamp)) else "—"
        if (r.verification.isVerified) h.tvDate.text = "${h.tvDate.text} · ${r.verification.displayName}"

        h.itemView.setOnClickListener      { onClick(r) }
        h.itemView.setOnLongClickListener  { onLongClick(r); true }
    }

    /** Every agency the report was sent to ("PNP · BFP"), else its department. */
    private fun agencyTag(r: Report): String =
        r.responders.map { Agency.codeOf(it) }.distinct().takeIf { it.isNotEmpty() }?.joinToString(" · ")
            ?: Agency.codeOf(r.department)

    /** "Fire incident", "Medical incident"; the road accident and untyped ones just say so. */
    private fun incidentTitle(r: Report) = when (r.type) {
        IncidentType.ACCIDENT, IncidentType.OTHER, null -> r.typeLabel
        else -> "${r.typeLabel} incident"
    }
}
