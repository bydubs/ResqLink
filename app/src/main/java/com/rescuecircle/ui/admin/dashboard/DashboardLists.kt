package com.rescuecircle.ui.admin.dashboard

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.databinding.ActivityAdminDashboardBinding
import com.rescuecircle.databinding.ItemDashboardIncidentBinding
import com.rescuecircle.model.Report

/**
 * Draws the two lists on the admin Home screen, the red SOS list and the incident rows; the screen
 * shows one at a time. Each shows about [VISIBLE_ROWS] rows and scrolls for the rest. What the rows
 * say comes from [SosRow] and [IncidentRow]; taps are handed back through the callbacks.
 */
class DashboardLists(
    private val b: ActivityAdminDashboardBinding,
    private val activity: AppCompatActivity,
    private val onSosTapped: (SosRow) -> Unit,
    private val onSosDismissed: (Report) -> Unit,
    private val onIncidentTapped: (IncidentRow) -> Unit
) {
    /**
     * The red SOS list, or the "no SOS" line when [rows] is empty. [totalCount] is how many SOS are
     * pending in all, which can be more than the rows listed.
     */
    fun showSos(rows: List<SosRow>, totalCount: Int = rows.size) {
        b.tvSosCount.text = if (totalCount == 1) "1 SOS request" else "$totalCount SOS requests"

        if (rows.isEmpty()) {
            b.sosListContainer.visibility = View.GONE
            b.tvNoSos.visibility = View.VISIBLE
            return
        }
        b.tvNoSos.visibility = View.GONE
        b.sosListContainer.visibility = View.VISIBLE
        b.sosRows.removeAllViews()

        rows.forEach { row ->
            val line = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 12, 0, 12)
            }
            val info = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(activity).apply {
                text = " ${row.userName}"
                textSize = 14f
                setTextColor(Color.parseColor("#D70404"))
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            info.addView(TextView(activity).apply {
                text = row.reason
                textSize = 14f
                setTextColor(Color.parseColor("#17202B"))
            })
            info.addView(TextView(activity).apply {
                text = row.coordsText
                textSize = 13f
                setTextColor(Color.parseColor("#90A1B9"))
            })

            line.addView(info)
            line.addView(TextView(activity).apply {
                text = row.timeText
                textSize = 10f
                setTextColor(Color.parseColor("#949494"))
                gravity = Gravity.END
            })

            // Tap row → the screen zooms the map to the SOS, marks it and opens Tracking
            if (row.lat != null && row.lon != null) line.setOnClickListener { onSosTapped(row) }

            line.addView(TextView(activity).apply {
                text = "✓"
                textSize = 16f
                setTextColor(Color.parseColor("#30D158"))
                setPadding(16, 0, 0, 0)
                setOnClickListener { onSosDismissed(row.doc) }
            })

            b.sosRows.addView(line)
            b.sosRows.addView(View(activity).apply {   // divider
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).also {
                    it.topMargin = 4
                }
                setBackgroundColor(Color.parseColor("#B8BBC0"))
            })
        }
        capSosListHeight()
    }

    /** The incident rows (the card is hidden, and the "no incidents" line shown, when there are none). */
    fun showIncidents(rows: List<IncidentRow>) {
        b.incidentListContainer.removeAllViews()
        b.incidentCard.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        b.tvNoIncidents.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        b.tvIncidentCount.text = if (rows.size == 1) "1 incident report" else "${rows.size} incident reports"
        rows.forEach { r ->
            val item = ItemDashboardIncidentBinding.inflate(activity.layoutInflater, b.incidentListContainer, false)
            item.tvUserId.text = r.heading
            item.tvAddress.text = r.where
            item.tvDept.text = r.agency
            item.tvTime.text = r.timeText
            item.root.setOnClickListener { onIncidentTapped(r) }
            b.incidentListContainer.addView(item.root)
        }
        capIncidentListHeight()
    }

    /** Shows about 3 SOS requests; with more, the list scrolls inside that height. */
    private fun capSosListHeight() {
        b.sosScroll.post {
            val lp = b.sosScroll.layoutParams
            val row = b.sosRows.getChildAt(0)
            val divider = b.sosRows.getChildAt(1)
            // Rows are added in pairs: the request, then its divider line
            val pairs = b.sosRows.childCount / 2
            lp.height = if (pairs > VISIBLE_ROWS && row != null && divider != null && row.height > 0) {
                val gap = (divider.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0
                (row.height + divider.height + gap) * VISIBLE_ROWS
            } else ViewGroup.LayoutParams.WRAP_CONTENT
            b.sosScroll.layoutParams = lp
        }
    }

    /** Shows about 3 incident rows; with more, the list scrolls inside that height. */
    private fun capIncidentListHeight() {
        b.incidentScroll.post {
            val lp = b.incidentScroll.layoutParams
            val first = b.incidentListContainer.getChildAt(0)
            lp.height = if (b.incidentListContainer.childCount > VISIBLE_ROWS && first != null && first.height > 0)
                first.height * VISIBLE_ROWS
            else ViewGroup.LayoutParams.WRAP_CONTENT
            b.incidentScroll.layoutParams = lp
        }
    }

    companion object {
        /** Rows visible at once; more scroll. */
        const val VISIBLE_ROWS = 3
    }
}
