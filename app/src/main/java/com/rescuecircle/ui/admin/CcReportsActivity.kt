package com.rescuecircle.ui.admin

import android.os.Bundle
import android.util.Log
import android.view.View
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
import com.rescuecircle.model.latestOpenPerSender
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.Verification
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.delay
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
    /** On the Completed tab, narrows the list to one call-back result; null shows all of them. */
    private var result: Verification? = null
    /** How many cards are drawn; the rest wait behind "Show more", so a long archive does not freeze the tab. */
    private var limit = PAGE
    private val dateFormat = SimpleDateFormat("MMMM d, yyyy", Locale.getDefault())
    private var all: List<Report> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.rescuecircle.routing.graph.PlaceLabel.preload(this)   // street names come from the bundled map; load it before the first card is drawn
        // The role is read from Firestore at sign-in; a barangay admin has no business here
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        b = ActivityCcReportsBinding.inflate(layoutInflater)
        setContentView(b.root)
        CcNav.bind(this, b.ccNav, CcNav.Tab.REPORTS, 0xFF15171C.toInt())
        paintStatusBar(0xFF1D2026.toInt())   // the top of this screen's background
        CcMenu.bind(this, b.ccDrawer, b.btnMenu, b.menuPanel) { CcAdmins(this).show() }
        buildTabs()
    }

    private var subscriptions: List<Subscription> = emptyList()
    private var loadJob: kotlinx.coroutines.Job? = null

    /** Reloads whenever any request is added or changes, so the tabs follow what the Command Center and the admins do. */
    override fun onResume() {
        super.onResume()
        val onError = { e: Exception -> Log.e("CcReports", "Listener error: ${e.message}"); Unit }
        subscriptions = listOf(
            repository.observeActiveSos(onError) { load() },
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
            delay(RELOAD_DEBOUNCE_MS)   // the listeners fire together on subscribe; only the last one loads
            try {
                all = (repository.getAllSos() + repository.getAllReports()).latestOpenPerSender()   // one row per sender while open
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
                setOnClickListener { tab = t; limit = PAGE; buildTabs(); render(); fadeList() }
                val on = t == tab
                setBackgroundResource(if (on) R.drawable.bg_cca_tab_on else R.drawable.bg_cca_tab)
                setTextColor(if (on) 0xFF1D2026.toInt() else 0xFFF2F3F5.toInt())
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        showPill(tab == Tab.COMPLETED)   // the filter belongs to Completed
        b.tvResultPill.text = result?.displayName ?: getString(R.string.all_results)
        b.resultPill.setOnClickListener { showResultMenu() }
    }

    private var pillShown = false

    /** The pill slides in from the burger's side and fades, and goes the same way, instead of snapping. */
    private fun showPill(show: Boolean) {
        if (show == pillShown) return
        pillShown = show
        val pill = b.resultPill
        pill.animate().cancel()
        val away = dp(16).toFloat()
        if (show) {
            pill.alpha = 0f; pill.translationX = away; pill.visibility = View.VISIBLE
            pill.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        } else {
            pill.animate().alpha(0f).translationX(away).setDuration(160).withEndAction { if (!pillShown) pill.visibility = View.GONE }.start()
        }
    }

    /** The cards fade in when a tab or result is picked; reloads from the server do not call this, so they never flash. */
    private fun fadeList() {
        b.cardList.animate().cancel()
        b.cardList.alpha = 0f
        b.cardList.animate().alpha(1f).setDuration(180).start()
    }

    /** The result filter's dropdown, the same card as the admin Reports screen's: a title and a line for each result. */
    private fun showResultMenu() {
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.bg_archive_menu); setPadding(0, dp(8), 0, dp(8))
        }
        val popup = android.widget.PopupWindow(menu, dp(210), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = dp(8).toFloat(); setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        fun item(title: String, blurb: String?, pick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8))
            addView(TextView(context).apply { text = title; textSize = 16f; setTextColor(0xFFFFFFFF.toInt()) })
            if (blurb != null) addView(TextView(context).apply { text = blurb; textSize = 12f; setTextColor(0xFF7C8696.toInt()) })
            setOnClickListener {
                pick(); limit = PAGE; buildTabs(); render(); fadeList()
                menu.animate().alpha(0f).scaleY(0.9f).setDuration(100).withEndAction { popup.dismiss() }.start()   // closes with a fade too
            }
        }
        menu.addView(item(getString(R.string.all_results), null) { result = null })
        Verification.outcomes.forEach { v -> menu.addView(item(v.displayName, v.blurb) { result = v }) }
        popup.showAsDropDown(b.resultPill, b.resultPill.width - dp(210), dp(4))   // right edges line up
        // It opens downward from the pill's corner, not all at once
        menu.pivotX = dp(210).toFloat(); menu.pivotY = 0f
        menu.alpha = 0f; menu.scaleX = 0.92f; menu.scaleY = 0.85f
        menu.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun inTab(r: Report): Boolean {
        if (r.statusOrPending == ReportStatus.COMPLETED) return tab == Tab.COMPLETED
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
        val rows = all.filter { inTab(it) && (tab != Tab.COMPLETED || result == null || it.verification == result) }.sortedByDescending { it.timestamp }
        if (rows.isEmpty()) b.cardList.addView(TextView(this).apply {
            text = "Nothing on the list"; textSize = 14f; gravity = android.view.Gravity.CENTER
            typeface = ResourcesCompat.getFont(this@CcReportsActivity, R.font.arya)
            setTextColor(0xFFAAB0BB.toInt()); setPadding(0, dp(40), 0, 0)
        })
        rows.take(limit).forEach { r ->
            val c = ItemCcaReportBinding.inflate(layoutInflater, b.cardList, false)
            val color = getColor(tab.color)
            c.tvStatus.text = tab.label; c.tvStatus.setTextColor(color)
            c.dotStatus.backgroundTintList = android.content.res.ColorStateList.valueOf(color)
            c.tvAgency.text = if (r.isSos) "SOS" else Agency.codeOf(r.label ?: r.department)
            c.tvTitle.text = if (r.isSos) r.description?.takeIf { it.isNotBlank() } ?: "SOS request" else r.typeLabel
            val place = { PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation }) }
            // The archive card names who it was for and the barangay; the others show where it happened
            c.tvAddress.text = if (tab == Tab.COMPLETED)
                listOfNotNull(r.victimName?.takeIf { it.isNotBlank() } ?: r.userName?.takeIf { it.isNotBlank() }, r.barangay?.let { "Brgy. $it" } ?: place()).joinToString(" · ")
            else place()
            val ago = r.ccAge(now)
            c.tvMeta.text = when (tab) {
                Tab.NEW -> "Unassigned · $ago"
                Tab.VERIFYING -> "${r.assignedName ?: "Admin"} · verifying"
                Tab.ASSIGNED -> "Sent to ${r.sentTo.joinToString(", ")}"
                Tab.COMPLETED -> if (r.timestamp > 0) dateFormat.format(Date(r.timestamp)) else "—"
            }
            c.root.setOnClickListener { startActivity(CcExtras.intent(this, CcExtras.screenFor(r, me), r)) }
            b.cardList.addView(c.root)
        }
        if (rows.size > limit) b.cardList.addView(TextView(this).apply {
            text = "Show more (${rows.size - limit})"; textSize = 14f; gravity = android.view.Gravity.CENTER
            typeface = ResourcesCompat.getFont(this@CcReportsActivity, R.font.arya)
            setTextColor(0xFFF2F3F5.toInt()); minHeight = dp(48); isClickable = true
            setOnClickListener { limit += PAGE; render() }
        })
    }

    private companion object { const val PAGE = 25 }
}
