package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.Areas
import com.rescuecircle.model.Report
import com.rescuecircle.model.Statistics
import com.rescuecircle.model.StatsPeriod
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.ui.admin.reports.StatisticsFormat
import com.rescuecircle.ui.admin.reports.StatisticsFormat.pct
import kotlinx.coroutines.launch

/**
 * Admin statistics: real vs. false alarm vs. unverified, from the call-back results. The Today
 * chip is the daily report. Built in code, like OfflineMapActivity, so it needs no layout file.
 */
class AdminStatisticsActivity : AppCompatActivity() {
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var period = StatsPeriod.TODAY
    private var sos: List<Report> = emptyList()
    private var reports: List<Report> = emptyList()
    /** The barangay (or [Areas.OUTSIDE]) being looked at; null is all of them. */
    private var area: String? = null
    private val areas by lazy { CoverageArea.barangays(this) }

    private lateinit var chips: LinearLayout
    /** "Showing the statistics of Brgy. Aguho · Accident", for an admin with a barangay or an agency. */
    private lateinit var scopeLine: TextView
    /** The row of barangay chips; hidden for an admin who only sees their own barangay. */
    private lateinit var areaRow: HorizontalScrollView
    private lateinit var areaChips: LinearLayout
    private lateinit var body: LinearLayout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_auth)
            setPadding(dp(16), dp(20), dp(16), dp(8))
        }
        // Header: a tiny caption, the title, and the back arrow (which also steps out of a single barangay)
        root.addView(FrameLayout(this).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(64), 0)
                addView(text("DAILY REPORT AND TRENDS FROM CALL-BACK RESULTS", 9f, MUTED).apply { letterSpacing = 0.1f })
                addView(text("Statistics", 24f, bold = true))
            })
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_back); setColorFilter(Color.WHITE)
                setBackgroundResource(R.drawable.bg_user_back)
                setPadding(dp(9), dp(9), dp(9), dp(9))
                contentDescription = "Back"
                setOnClickListener { onBackPressedDispatcher.onBackPressed() }
            }, FrameLayout.LayoutParams(dp(48), dp(36), Gravity.END or Gravity.TOP))
        })
        root.addView(View(this).apply { setBackgroundColor(0x33FFFFFF) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(12) })

        // For an admin the Command Center gave a barangay (and an agency): which statistics these are
        scopeLine = text("", 12f, 0xFFC9CFDB.toInt(), bold = true).apply { visibility = View.GONE; setPadding(0, dp(10), 0, 0) }
        root.addView(scopeLine)

        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        StatsPeriod.entries.forEach { p ->
            chips.addView(chip(p.label).apply { setOnClickListener { period = p; render() }; tag = p })
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; setPadding(0, dp(12), 0, dp(8)); addView(chips)
        })

        // Barangay filter: All, then each barangay. Hidden when the barangay map asset is missing.
        if (areas.isNotEmpty()) {
            areaChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            (listOf<String?>(null) + areas.map { it.name }.sorted() + Areas.OUTSIDE).forEach { a ->
                areaChips.addView(chip(a ?: "All barangays").apply { setOnClickListener { area = a; render() }; tag = a })
            }
            areaRow = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; setPadding(0, 0, 0, dp(8)); addView(areaChips)
                // The saved role is known before the refresh below, so a barangay admin never sees the chips flash
                if (AdminScope.barangay(this@AdminStatisticsActivity) != null) visibility = View.GONE
            }
            root.addView(areaRow)
        }

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        paintStatusBar(0xFF1A202B.toInt())   // the top of the screen's background
        // Back from a single barangay returns to the comparison of all of them; only then does it leave.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (area != null) { area = null; render() } else finish()
            }
        })
        load()
    }

    private fun load() {
        body.removeAllViews(); body.addView(text("Loading…", 14f, MUTED))
        lifecycleScope.launch {
            try {
                AdminScope.refresh(this@AdminStatisticsActivity, force = true)
                // A barangay admin sees their own barangay only: no other barangay to pick, none to compare with
                val scoped = AdminScope.barangay(this@AdminStatisticsActivity) != null
                if (scoped) area = null
                val parts = listOfNotNull(AdminScope.barangay(this@AdminStatisticsActivity)?.let { "Brgy. $it" },
                    AdminScope.agency(this@AdminStatisticsActivity)?.department)
                val who = AdminScope.name(this@AdminStatisticsActivity)?.let { "$it\n" }.orEmpty()
                scopeLine.text = "${who}Showing the statistics of ${parts.joinToString(" · ")}"
                scopeLine.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
                if (::areaRow.isInitialized) areaRow.visibility = if (scoped) View.GONE else View.VISIBLE
                sos = AdminScope.filter(this@AdminStatisticsActivity, repository.getAllSos()); reports = AdminScope.filter(this@AdminStatisticsActivity, repository.getAllReports())
                render()
            } catch (e: Exception) {
                body.removeAllViews(); body.addView(text("Couldn't load statistics. ${ErrorText.of(e)}", 14f, 0xFFFF3B30.toInt()))
            }
        }
    }

    /** A pill for the time-range and barangay rows; [styleChips] colours it. */
    private fun chip(label: String) = text(label, 12f).apply {
        setPadding(dp(14), dp(6), dp(14), dp(6))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_stat_card)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
    }

    private fun heading(s: String) = text(s, 11f, MUTED, bold = true).apply { letterSpacing = 0.06f; setPadding(0, 0, 0, dp(8)) }

    private fun dot(color: Int) = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) }
    }

    /** A tile with a big number over a small caption. */
    private fun tile(value: String, caption: String, color: Int = Color.WHITE) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_stat_card)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(text(value, 26f, color, bold = true))
        addView(text(caption, 12f, MUTED))
    }

    private fun tileRow(vararg tiles: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        tiles.forEachIndexed { i, t ->
            addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(10) })
        }
    }

    /** A label, a proportional bar and the count. */
    private fun barRow(label: String, count: Int, max: Int, color: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        addView(LinearLayout(context).apply {
            addView(text(label, 14f, 0xFFDDDDDD.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
            addView(text(count.toString(), 14f, Color.WHITE, bold = true))
        })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply { setColor(TRACK); cornerRadius = dp(4).toFloat() }
            val w = if (max > 0) count.toFloat() / max else 0f
            addView(View(context).apply {
                background = GradientDrawable().apply { setColor(color); cornerRadius = dp(4).toFloat() }
            }, LinearLayout.LayoutParams(0, dp(8), w))
            addView(View(context), LinearLayout.LayoutParams(0, dp(8), 1f - w))
            layoutParams = LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(4) }
        })
    }

    /** Highlights the chip whose tag is [selected]. */
    private fun styleChips(row: LinearLayout, selected: Any?) {
        for (i in 0 until row.childCount) {
            val c = row.getChildAt(i) as TextView
            c.setBackgroundResource(if (c.tag == selected) R.drawable.bg_stat_chip_on else R.drawable.bg_stat_chip)
            c.setTextColor(if (c.tag == selected) Color.WHITE else 0xFFD5D9E0.toInt())
        }
    }

    private fun render() {
        styleChips(chips, period)
        if (areas.isNotEmpty()) styleChips(areaChips, area)
        body.removeAllViews()
        val s = Statistics.from(
            sos.filter { Areas.matches(areas, area, it) }, reports.filter { Areas.matches(areas, area, it) }, period)
        if (s.total == 0) {
            body.addView(card().apply {
                addView(text("No SOS or reports in this period.", 14f, MUTED).apply { gravity = Gravity.CENTER })
            })
            return
        }
        if (area == null && areas.isNotEmpty() && AdminScope.barangay(this) == null) {
            val rows = Statistics.byArea(areas, sos, reports, period)
            if (rows.isNotEmpty()) body.addView(card().apply {
                addView(heading("BY BARANGAY / TAP TO FILTER"))
                rows.forEach { (name, st) ->
                    val rate = st.falseAlarmRate?.let { " · ${pct(it)} false" }.orEmpty()
                    addView(barRow(name + rate, st.total, rows.first().second.total, if ((st.falseAlarmRate ?: 0.0) > 0.3) RED else GREEN)
                        .apply { setOnClickListener { area = name; render() } })
                }
                addView(text("By GPS location, unless an admin set the barangay.", 11f, MUTED).apply { setPadding(0, dp(6), 0, 0) })
            })
        }
        body.addView(tileRow(tile(s.total.toString(), "Received"), tile(s.sosCount.toString(), "SOS", RED), tile(s.reportCount.toString(), "Reports", GREEN)))
        body.addView(tileRow(
            tile(pct(s.falseAlarmRate), "False alarm", if ((s.falseAlarmRate ?: 0.0) > 0.3) RED else Color.WHITE),
            tile(pct(s.verifiedShare), "Called back", Color.WHITE)))

        // Call-back results: one stacked bar, then a row per outcome.
        val outcomes = listOf(
            Triple("Confirmed real", s.confirmed, GREEN), Triple("False alarm", s.falseAlarms, RED),
            Triple("No answer", s.noAnswer, AMBER), Triple("Wrong number", s.wrongNumber, 0xFF9C6ADE.toInt()),
            Triple("Not yet called", s.unverified, 0xFF666666.toInt()))
        body.addView(card().apply {
            addView(heading("CALL BACK RESULTS"))
            addView(LinearLayout(context).apply {
                background = GradientDrawable().apply { setColor(TRACK); cornerRadius = dp(6).toFloat() }
                clipToOutline = true
                outcomes.filter { it.second > 0 }.forEach { (_, n, col) ->
                    addView(View(context).apply { setBackgroundColor(col) }, LinearLayout.LayoutParams(0, dp(14), n.toFloat()))
                }
                layoutParams = LinearLayout.LayoutParams(-1, dp(14)).apply { bottomMargin = dp(10) }
            })
            outcomes.forEach { (label, n, col) ->
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(5), 0, dp(5))
                    addView(dot(col))
                    addView(text(label, 14f, 0xFFDDDDDD.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text(n.toString(), 14f, Color.WHITE, bold = true))
                })
            }
        })

        if (s.byType.isNotEmpty()) {
            val max = s.byType.maxOf { it.second }
            body.addView(card().apply {
                addView(heading("BY INCIDENT TYPE"))
                s.byType.forEach { (t, n) -> addView(barRow("${t.emoji} ${t.displayName}", n, max, RED)) }
            })
        }
        s.busiestHour?.let { h ->
            body.addView(card().apply {
                addView(heading("BUSIEST HOUR"))
                addView(text(StatisticsFormat.hourLabel(h), 20f, Color.WHITE, bold = true))
            })
        }
        if (s.flaggedUsers.isNotEmpty()) {
            body.addView(card().apply {
                addView(heading("REPEAT FALSE ALARMS"))
                s.flaggedUsers.forEach { u ->
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(5), 0, dp(5))
                        addView(text(u.name, 14f, 0xFFDDDDDD.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(text("${u.falseAlarms} false alarms", 12f, RED, bold = true).apply {
                            background = GradientDrawable().apply { setColor(0x33DF1D20); cornerRadius = dp(10).toFloat() }
                            setPadding(dp(10), dp(3), dp(10), dp(3))
                        })
                    })
                }
            })
        }
        body.addView(View(this), LinearLayout.LayoutParams(-1, dp(8)))
    }

    private companion object {
        const val MUTED = 0xFF9AA3B2.toInt()
        const val TRACK = 0x55FFFFFF
        const val RED = 0xFFFF5A4F.toInt()
        const val GREEN = 0xFF4CAF50.toInt()
        const val AMBER = 0xFFFFB020.toInt()
    }
}
