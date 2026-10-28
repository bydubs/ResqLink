package com.rescuecircle.ui.admin

import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCcReportsBinding
import com.rescuecircle.databinding.ItemCcaReportBinding
import com.rescuecircle.model.Agency
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every report as the Command Center works it: New (nobody handed it on yet), Verifying (assigned to a
 * barangay admin who is calling), Assigned (sent to barangays) and Completed.
 */
class CcReportsActivity : AppCompatActivity() {
    private lateinit var b: ActivityCcReportsBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }

    private enum class Tab(val label: String, val color: Int) {
        NEW("New", R.color.cca_status_new), VERIFYING("Verifying", R.color.cca_status_verifying),
        ASSIGNED("Assigned", R.color.cca_status_assigned), COMPLETED("Completed", R.color.cca_status_done)
    }

    private var tab = Tab.NEW
    private var all: List<Report> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The role is read from Firestore at sign-in; a barangay admin has no business here
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        b = ActivityCcReportsBinding.inflate(layoutInflater)
        setContentView(b.root)
        CcNav.bind(this, b.ccNav, CcNav.Tab.REPORTS, 0xFF15171C.toInt())
        buildTabs()
    }

    private var subscriptions: List<Subscription> = emptyList()
    private var loadJob: kotlinx.coroutines.Job? = null

    /** Reloads whenever any request is added or changes, so the tabs follow what the Command Center and the admins do. */
    override fun onResume() {
        super.onResume()
        val onError = { e: Exception -> Log.e("CcReports", "Listener error: ${e.message}"); Unit }
        subscriptions = listOf(
            repository.observePendingSos(onError) { load() },
            repository.observeActiveReports(onError) { load() }
        )
    }

    override fun onPause() {
        super.onPause()
        subscriptions.forEach { it.cancel() }
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                all = repository.getAllSos() + repository.getAllReports()
                render()
            } catch (e: Exception) {
                Log.e("CcReports", "Error loading: ${e.message}")
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildTabs() {
        b.tabRow.removeAllViews()
        Tab.entries.forEach { t ->
            b.tabRow.addView(TextView(this).apply {
                text = t.label; textSize = 14f; gravity = android.view.Gravity.CENTER; maxLines = 1
                typeface = ResourcesCompat.getFont(this@CcReportsActivity, R.font.arya)
                setPadding(dp(14), 0, dp(14), 0); minHeight = dp(44); isClickable = true
                setOnClickListener { tab = t; buildTabs(); render() }
                val on = t == tab
                setBackgroundResource(if (on) R.drawable.bg_cca_tab_on else R.drawable.bg_cca_tab)
                setTextColor(if (on) 0xFF1D2026.toInt() else 0xFFF2F3F5.toInt())
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
    }

    private fun inTab(r: Report, now: Long): Boolean {
        if (r.statusOrPending == ReportStatus.COMPLETED) return tab == Tab.COMPLETED
        if (r.isExpired(now)) return false
        return when (tab) {
            Tab.NEW -> !r.isRouted && !r.verification.isVerified
            Tab.VERIFYING -> r.assignedTo != null && !r.verification.isVerified
            Tab.ASSIGNED -> r.sentTo.isNotEmpty()
            Tab.COMPLETED -> false
        }
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val me = FirebaseRepository.currentUser?.uid
        b.cardList.removeAllViews()
        all.filter { inTab(it, now) }.sortedByDescending { it.timestamp }.forEach { r ->
            val c = ItemCcaReportBinding.inflate(layoutInflater, b.cardList, false)
            val color = getColor(tab.color)
            c.tvStatus.text = tab.label; c.tvStatus.setTextColor(color)
            c.dotStatus.backgroundTintList = android.content.res.ColorStateList.valueOf(color)
            c.tvAgency.text = if (r.isSos) "SOS" else Agency.codeOf(r.label ?: r.department)
            c.tvTitle.text = if (r.isSos) r.description?.takeIf { it.isNotBlank() } ?: "SOS request" else r.typeLabel
            val place = PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation })
            // The archive card names who it was for and the barangay; the others show where it happened
            c.tvAddress.text = if (tab == Tab.COMPLETED)
                "${r.victimName?.takeIf { it.isNotBlank() } ?: r.userName?.takeIf { it.isNotBlank() } ?: "—"} · ${r.barangay?.let { "Brgy. $it" } ?: place}"
            else place
            val ago = ccAgo(now - r.timestamp)
            c.tvMeta.text = when (tab) {
                Tab.NEW -> "Unassigned · $ago"
                Tab.VERIFYING -> "${r.assignedName ?: "Admin"} · verifying"
                Tab.ASSIGNED -> "Sent to ${r.sentTo.joinToString(", ")}"
                Tab.COMPLETED -> if (r.timestamp > 0) SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()).format(Date(r.timestamp)) else "—"
            }
            c.root.setOnClickListener { startActivity(CcExtras.intent(this, CcExtras.screenFor(r, me), r)) }
            b.cardList.addView(c.root)
        }
    }
}
