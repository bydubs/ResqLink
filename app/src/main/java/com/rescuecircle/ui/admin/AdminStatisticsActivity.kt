package com.rescuecircle.ui.admin

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.model.Report
import com.rescuecircle.model.Statistics
import com.rescuecircle.model.StatsPeriod
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.ui.admin.reports.StatisticsFormat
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

    private lateinit var chips: LinearLayout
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
        root.addView(text("Daily report and trends from call-back results", 12f, 0xFF666666.toInt()))

        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(8)) }
        StatsPeriod.entries.forEach { p ->
            chips.addView(text(p.label, 13f).apply {
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { period = p; render() }
                tag = p
            })
        }
        root.addView(chips)

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(text("‹ Back to reports", 13f, 0xFF888888.toInt()).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0); setOnClickListener { finish() }
        })
        setContentView(root)
        load()
    }

    private fun load() {
        body.removeAllViews(); body.addView(text("Loading…", 14f, 0xFF888888.toInt()))
        lifecycleScope.launch {
            try {
                sos = repository.getAllSos(); reports = repository.getAllReports()
                render()
            } catch (e: Exception) {
                body.removeAllViews(); body.addView(text("Failed to load statistics", 14f, 0xFFFF3B30.toInt()))
            }
        }
    }

    private fun render() {
        for (i in 0 until chips.childCount) {
            val c = chips.getChildAt(i) as TextView
            c.setBackgroundResource(if (c.tag == period) com.rescuecircle.R.drawable.bg_filter_active else com.rescuecircle.R.drawable.bg_filter_inactive)
            c.setTextColor(if (c.tag == period) Color.WHITE else 0xFF888888.toInt())
        }
        body.removeAllViews()
        for (section in StatisticsFormat.sections(Statistics.from(sos, reports, period))) {
            body.addView(text(section.title, 11f, 0xFF555555.toInt(), bold = true).apply { setPadding(0, dp(16), 0, dp(4)) })
            section.lines.forEach { body.addView(text(it, 14f, 0xFFDDDDDD.toInt()).apply { setPadding(0, dp(2), 0, dp(2)) }) }
        }
        body.visibility = View.VISIBLE
    }
}
