package com.rescuecircle.ui.admin

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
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
            setBackgroundColor(0xFF1a1a1a.toInt())
            setPadding(dp(16), dp(48), dp(16), dp(16))
        }
        root.addView(text("Statistics", 20f, bold = true))
        root.addView(text("Daily report and trends from call-back results", 12f, 0xFF888888.toInt()))

        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(8)) }
        StatsPeriod.entries.forEach { p ->
            chips.addView(text(p.label, 13f).apply {
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { period = p; render() }
                tag = p
            })
        }
        root.addView(chips)

        // Barangay filter: All, then each barangay. Hidden when the barangay map asset is missing.
        if (areas.isNotEmpty()) {
            areaChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(8)) }
            (listOf<String?>(null) + areas.map { it.name }.sorted() + Areas.OUTSIDE).forEach { a ->
                areaChips.addView(text(a ?: "All barangays", 13f).apply {
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    setOnClickListener { area = a; render() }
                    tag = a
                })
            }
            root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(areaChips) })
        }

        body =LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(text("‹ Back to reports", 13f, 0xFF888888.toInt()).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0); setOnClickListener { finish() }
        })
        setContentView(root)
        // Back from a single barangay returns to the comparison of all of them; only then does it leave.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (area != null) { area = null; render() } else finish()
            }
        })
        load()
    }

    private fun load() {
        body.removeAllViews(); body.addView(text("Loading…", 14f, 0xFF888888.toInt()))
        lifecycleScope.launch {
            try {
                sos = AdminScope.filter(this@AdminStatisticsActivity, repository.getAllSos()); reports = AdminScope.filter(this@AdminStatisticsActivity, repository.getAllReports())
                render()
            } catch (e: Exception) {
                body.removeAllViews(); body.addView(text("Failed to load statistics", 14f, 0xFFFF3B30.toInt()))
            }
        }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(14).toFloat() }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
    }

    private fun heading(s: String) = text(s, 11f, 0xFF888888.toInt(), bold = true).apply { setPadding(0, 0, 0, dp(8)) }

    private fun dot(color: Int) = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) }
    }

    /** A tile with a big number over a small caption. */
    private fun tile(value: String, caption: String, color: Int = Color.WHITE) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(14).toFloat() }
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(text(value, 26f, color, bold = true))
        addView(text(caption, 12f, 0xFF888888.toInt()))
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
            c.setBackgroundResource(if (c.tag == selected) com.rescuecircle.R.drawable.bg_filter_active else com.rescuecircle.R.drawable.bg_filter_inactive)
            c.setTextColor(if (c.tag == selected) Color.WHITE else 0xFF888888.toInt())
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
                addView(text("No SOS or reports in this period.", 14f, 0xFF888888.toInt()).apply { gravity = Gravity.CENTER })
            })
            return
        }
        if (area == null && areas.isNotEmpty()) {
            val rows = Statistics.byArea(areas, sos, reports, period)
            if (rows.isNotEmpty()) body.addView(card().apply {
                addView(heading("BY BARANGAY  ·  tap one to filter"))
                rows.forEach { (name, st) ->
                    val rate = st.falseAlarmRate?.let { " · ${pct(it)} false" }.orEmpty()
                    addView(barRow(name + rate, st.total, rows.first().second.total, if ((st.falseAlarmRate ?: 0.0) > 0.3) RED else GREEN)
                        .apply { setOnClickListener { area = name; render() } })
                }
                addView(text("By GPS location, unless an admin set the barangay.", 11f, 0xFF888888.toInt()).apply { setPadding(0, dp(6), 0, 0) })
            })
        }
        body.addView(tileRow(tile(s.total.toString(), "Received"), tile(s.sosCount.toString(), "SOS", RED), tile(s.reportCount.toString(), "Reports", AMBER)))
        body.addView(tileRow(
            tile(pct(s.falseAlarmRate), "False-alarm rate", if ((s.falseAlarmRate ?: 0.0) > 0.3) RED else Color.WHITE),
            tile(pct(s.verifiedShare), "Called back", GREEN)))

        // Call-back results: one stacked bar, then a row per outcome.
        val outcomes = listOf(
            Triple("Confirmed real", s.confirmed, GREEN), Triple("False alarm", s.falseAlarms, RED),
            Triple("No answer", s.noAnswer, AMBER), Triple("Wrong number", s.wrongNumber, 0xFF9C6ADE.toInt()),
            Triple("Not yet called", s.unverified, 0xFF666666.toInt()))
        body.addView(card().apply {
            addView(heading("CALL-BACK RESULTS"))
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
        const val CARD = 0xFF262626.toInt()
        const val TRACK = 0xFF333333.toInt()
        const val RED = 0xFFFF5A4F.toInt()
        const val GREEN = 0xFF4CAF50.toInt()
        const val AMBER = 0xFFFFB020.toInt()
    }
}
