package com.rescuecircle.ui.admin

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCommandCenterBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenter
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.model.Report
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreCommandCenterRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.utils.AgeText
import kotlinx.coroutines.launch

/**
 * The Command Center's screen: how every barangay is doing, the reports still to confirm and distribute
 * to a barangay, and the admins (approve them, assign each one's barangay). It sees everything; the
 * barangay admins only see their own (see [AdminScope]).
 */
class CommandCenterActivity : AppCompatActivity() {
    private lateinit var b: ActivityCommandCenterBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private val accounts by lazy { FirestoreAccountRepository() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The role is read from Firestore at sign-in; a barangay admin has no business here
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        b = ActivityCommandCenterBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        load()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun load() {
        b.ccBody.removeAllViews(); b.ccBody.addView(label("Loading…", 14f))
        lifecycleScope.launch {
            try {
                render(repository.getAllSos(), repository.getAllReports(), accounts.admins())
            } catch (e: Exception) {
                b.ccBody.removeAllViews(); b.ccBody.addView(label("Failed to load: ${e.message}", 14f))
            }
        }
    }

    private fun render(sos: List<Report>, reports: List<Report>, admins: List<AdminSummary>) {
        val now = System.currentTimeMillis()
        val areas = CoverageArea.barangays(this).sortedBy { it.name }
        val all = (sos + reports).filterNot { it.isExpired(now) }
        val active = all.filter { it.status?.isActive == true }
        b.ccBody.removeAllViews()

        // 1. The whole picture
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Received" to all.size, "Active now" to active.size, "SOS" to all.count { it.isSos }).forEachIndexed { i, (name, n) ->
            tiles.addView(tile(name, n.toString()), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (i > 0) marginStart = dp(8) })
        }
        b.ccBody.addView(tiles)

        // 2. Each barangay: how many, how many still open, and who answers for it
        val byArea = all.groupBy { Areas.barangayOf(areas, it) ?: Areas.OUTSIDE }
        val biggest = byArea.values.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
        val card = card("BY BARANGAY")
        (areas.map { it.name } + Areas.OUTSIDE).forEach { name ->
            val list = byArea[name].orEmpty()
            val open = list.count { it.status?.isActive == true }
            val people = admins.filter { it.barangay.equals(name, ignoreCase = true) }.joinToString { it.name }
            card.addView(row(name, "${list.size}  ·  $open open"))
            card.addView(bar(list.size.toFloat() / biggest, if (open > 0) 0xFFB80000.toInt() else 0xFF4CAF50.toInt()))
            if (name != Areas.OUTSIDE) card.addView(label(if (people.isEmpty()) "No admin yet" else people, 10f, muted = true))
        }
        b.ccBody.addView(card)

        // 3. To confirm and distribute: open reports nobody has called about yet
        val queue = active.filter { !it.verification.isVerified }.sortedByDescending { it.timestamp }.take(10)
        val toDo = card("TO CONFIRM AND DISTRIBUTE")
        if (queue.isEmpty()) toDo.addView(label("Nothing waiting.", 12f, muted = true))
        queue.forEach { r ->
            val where = Areas.barangayOf(areas, r) ?: "No location"
            val line = row("${if (r.isSos) "SOS" else r.typeLabel} · $where", AgeText.short(now - r.timestamp))
            line.setOnClickListener { pickBarangayForReport(r, areas) }
            toDo.addView(line)
        }
        if (queue.isNotEmpty()) toDo.addView(label("Tap a report to set its barangay.", 10f, muted = true))
        b.ccBody.addView(toDo)

        // 4. Admins
        val staff = card("ADMINS")
        if (admins.isEmpty()) staff.addView(label("No admins yet.", 12f, muted = true))
        admins.forEach { a -> staff.addView(row(a.name, a.status).also { it.setOnClickListener { adminActions(a, areas) } }) }
        b.ccBody.addView(staff)
    }

    // ── The report's barangay (distribute) ────────────────────────────────────

    /** Sets the barangay of [r] by hand; the first entry hands it back to the GPS position. */
    private fun pickBarangayForReport(r: Report, areas: List<AreaBorder>) {
        val names = listOf("Use the GPS position") + areas.map { it.name }
        var picked = areas.indexOfFirst { it.name == r.barangay } + 1
        AlertDialog.Builder(this).setTitle("Barangay for this report")
            .setSingleChoiceItems(names.toTypedArray(), picked) { _, which -> picked = which }
            .setPositiveButton("Save") { _, _ ->
                lifecycleScope.launch {
                    try {
                        repository.setBarangay(r, areas.getOrNull(picked - 1)?.name)
                        load()
                    } catch (e: Exception) {
                        Toast.makeText(this@CommandCenterActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ── Admins: approve, assign a barangay ────────────────────────────────────

    private fun adminActions(a: AdminSummary, areas: List<AreaBorder>) {
        val actions = buildList { if (!a.approved) add("Approve"); if (a.approved && !a.isCommandCenter) add("Assign barangay") }
        if (actions.isEmpty()) { Toast.makeText(this, "${a.name} is a Command Center: nothing to change", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(a.name).setItems(actions.toTypedArray()) { _, i ->
            if (actions[i] == "Approve") approve(a) else pickBarangayFor(a, areas)
        }.setNegativeButton("Close", null).show()
    }

    private fun approve(a: AdminSummary) {
        lifecycleScope.launch {
            try {
                accounts.approveAdmin(a.id)
                Toast.makeText(this@CommandCenterActivity, "Approved ${a.name}", Toast.LENGTH_SHORT).show()
                load()
            } catch (e: Exception) {
                Toast.makeText(this@CommandCenterActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** One of the 10 barangays, or none (that admin then sees every report). */
    private fun pickBarangayFor(a: AdminSummary, areas: List<AreaBorder>) {
        if (areas.isEmpty()) { Toast.makeText(this, "Barangay map missing", Toast.LENGTH_LONG).show(); return }
        val names = listOf("No barangay (sees every report)") + areas.map { it.name }
        var picked = areas.indexOfFirst { it.name == a.barangay } + 1   // 0 = none
        AlertDialog.Builder(this).setTitle("Barangay for ${a.name}")
            .setSingleChoiceItems(names.toTypedArray(), picked) { _, which -> picked = which }
            .setPositiveButton("Save") { _, _ -> assign(a, areas.getOrNull(picked - 1)) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Sets the barangay on the admin's account and keeps its station (used for "nearest station") in step. */
    private fun assign(a: AdminSummary, area: AreaBorder?) {
        lifecycleScope.launch {
            try {
                accounts.assignBarangay(a.id, area?.name)
                val centers = FirestoreCommandCenterRepository()
                if (area == null) centers.remove(a.id)
                else Areas.centroid(area)?.let { (lat, lon) ->
                    centers.save(CommandCenter(a.id, CommandCenters.barangayCenterName(area.name), "", lat, lon, a.name))
                }
                Toast.makeText(this@CommandCenterActivity, "Saved for ${a.name}", Toast.LENGTH_SHORT).show()
                load()
            } catch (e: Exception) {
                Toast.makeText(this@CommandCenterActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ── Small view builders (this screen is built in code, like Statistics) ───

    private fun label(text: String, size: Float, muted: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size
        setTextColor(if (muted) 0xFF8A93A8.toInt() else Color.WHITE); setPadding(0, dp(4), 0, dp(4))
    }

    private fun tile(name: String, value: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundResource(R.drawable.bg_aset_card); setPadding(dp(8), dp(14), dp(8), dp(14))
        addView(TextView(context).apply { text = value; textSize = 28f; setTextColor(Color.WHITE) })
        addView(TextView(context).apply { text = name; textSize = 11f; setTextColor(0xFF8A93A8.toInt()) })
    }

    private fun card(title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_aset_card); setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) }
        addView(TextView(context).apply {
            text = title; textSize = 11f; letterSpacing = 0.08f; setTextColor(0xFF8A93A8.toInt()); setPadding(0, 0, 0, dp(6))
        })
    }

    private fun row(left: String, right: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(7), 0, dp(3))
        isClickable = true
        addView(TextView(context).apply { text = left; textSize = 13f; setTextColor(Color.WHITE) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(context).apply { text = right; textSize = 12f; setTextColor(0xFFC9CFDB.toInt()); setTypeface(null, Typeface.BOLD) })
    }

    /** A thin bar [fraction] of the way across, in [color] over a grey track. */
    private fun bar(fraction: Float, color: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0x33FFFFFF)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(5))
        addView(View(context).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, fraction.coerceIn(0f, 1f)))
        addView(View(context), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, (1f - fraction).coerceIn(0f, 1f)))
    }
}
