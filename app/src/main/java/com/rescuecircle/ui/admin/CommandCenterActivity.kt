package com.rescuecircle.ui.admin

import com.rescuecircle.ui.showTopMessage
import com.rescuecircle.utils.ErrorText
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCommandCenterBinding
import com.rescuecircle.databinding.ItemCcaRequestBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.model.Agency
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenter
import com.rescuecircle.model.CommandCenterSummary
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.model.Report
import com.rescuecircle.model.latestOpenPerSender
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreCommandCenterRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.SosInbox
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/** A request nobody has acted on for [Report.EXPIRY_MS] stays listed here, tagged, since only the Command Center can route it. */
/** The row title the Command Center lists: for an SOS the sender's name first, so a text from an offline sender says who it is. */
internal fun Report.ccTitle(): String =
    if (!isSos) typeLabel
    else listOfNotNull(userName?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Unknown", ignoreCase = true) },
        description?.removeSuffix(" (offline sender)")?.takeIf { it.isNotBlank() } ?: "SOS request").joinToString(" · ")   // the name already says it is a sender; the bracket only made the row wrap

internal fun Report.ccAge(now: Long): String = ccAgo(now - timestamp) + if (isExpired(now)) " · overdue" else ""

/** "2 min ago" the way the Command Center design writes it. */
internal fun ccAgo(ageMs: Long): String = when {
    ageMs < 60_000 -> "just now"
    ageMs < 3_600_000 -> "${ageMs / 60_000} min ago"
    ageMs < 86_400_000 -> "${ageMs / 3_600_000} hr ago"
    else -> "${ageMs / 86_400_000} d ago"
}

/**
 * The Command Center's dashboard: how many are urgent, active and closed, and the requests nobody has been
 * handed yet (SOS or incident). Tapping one opens the screen for what is next for it ([CcExtras.screenFor]).
 * It sees everything; the barangay admins only see their own (see [AdminScope]).
 */
class CommandCenterActivity : AppCompatActivity() {
    private lateinit var b: ActivityCommandCenterBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private val accounts by lazy { FirestoreAccountRepository() }
    private val admins by lazy { CcAdmins(this) }
    private var sosSubscription: Subscription? = null
    private var reportsSubscription: Subscription? = null
    private var activeSosSubscription: Subscription? = null
    private var adminsSubscription: Subscription? = null
    /** Admins waiting for approval, and the ids already announced so only a new sign-up raises the top message. */
    private var pendingAdmins: List<AdminSummary> = emptyList()
    private var announcedAdmins: Set<String>? = null
    private var loadJob: Job? = null

    private var showSos = true
    /** What the Monitor last drew, so the bell lists what the dot is about. */
    private var current: CommandCenterSummary? = null
    private var allSos: List<Report> = emptyList()
    private var allReports: List<Report> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.rescuecircle.routing.graph.PlaceLabel.preload(this)   // street names come from the bundled map; load it before the first card is drawn
        // The role is read from Firestore at sign-in; a barangay admin has no business here
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        b = ActivityCommandCenterBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.swipe.onPull { load() }
        paintStatusBar(androidx.core.content.ContextCompat.getColor(this, com.rescuecircle.R.color.cca_header))

        CcNav.bind(this, b.ccNav, CcNav.Tab.MONITOR, 0xFF1D2026.toInt())
        CcMenu.bind(this, b.ccDrawer, b.btnMenu, b.menuPanel) { admins.show() }
        b.btnBell.setOnClickListener { showBell() }
        b.tvViewAll.setOnClickListener { startActivity(Intent(this, CcReportsActivity::class.java)) }
        b.tabSos.setOnClickListener { pickKind(sos = true) }
        b.tabIncident.setOnClickListener { pickKind(sos = false) }
    }

    override fun onResume() {
        super.onResume()
        // Both listeners fire once on subscribe, which loads the first time
        activeSosSubscription = repository.observeActiveSos(
            onError = { e -> Log.e("CommandCenter", "Active SOS listener error: ${e.message}") }
        ) { load() }
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.e("CommandCenter", "Reports listener error: ${e.message}") }
        ) { load() }
        adminsSubscription = accounts.observePendingAdmins(
            onError = { e -> Log.e("CommandCenter", "Admins listener error: ${e.message}") }
        ) { list ->
            val known = announcedAdmins
            val fresh = if (known == null) emptyList() else list.filter { it.id !in known }
            announcedAdmins = list.map { it.id }.toSet()
            pendingAdmins = list
            if (fresh.isNotEmpty()) showTopMessage("New admin waiting for approval: ${fresh.joinToString { it.name }}", long = true)
            render()
        }
    }

    override fun onPause() {
        super.onPause()
        sosSubscription?.cancel()
        reportsSubscription?.cancel()
        activeSosSubscription?.cancel()
        adminsSubscription?.cancel()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            delay(RELOAD_DEBOUNCE_MS)   // the listeners fire together on subscribe; only the last one loads
            try {
                allSos = repository.getAllSos()
                allReports = repository.getAllReports()
                render()
            } catch (e: Exception) {
                Log.e("CommandCenter", "Error loading: ${e.message}")
                b.tvUnassigned.text = "Couldn't load requests"
            }
        }
    }

    private fun pickKind(sos: Boolean) {
        showSos = sos
        b.tabSos.setBackgroundResource(if (sos) R.drawable.bg_cca_segment_on else 0)
        b.tabSos.setTextColor(if (sos) 0xFFF2F3F5.toInt() else ContextCompat.getColor(this, R.color.cca_text_dark))
        b.tabIncident.setBackgroundResource(if (sos) 0 else R.drawable.bg_cca_segment_on)
        b.tabIncident.setTextColor(if (sos) ContextCompat.getColor(this, R.color.cca_text_dark) else 0xFFF2F3F5.toInt())
        render()
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val summary = CommandCenterSummary(allSos, allReports, startOfToday).also { current = it }
        b.tvUrgent.text = "%02d".format(summary.urgent)
        b.tvActive.text = "%02d".format(summary.active)
        b.tvAssigned.text = "%02d".format(summary.assigned)
        b.tvClosed.text = "%02d".format(summary.closed)
        b.tvUnassigned.text = summary.heading(showSos)
        b.bellDot.visibility = if (summary.hasUnassigned || SosInbox.all(this).isNotEmpty()) View.VISIBLE else View.GONE
        val open = summary.openList(showSos)

        b.requestList.removeAllViews()
        val me = FirebaseRepository.currentUser?.uid
        open.forEach { r ->
            val row = ItemCcaRequestBinding.inflate(layoutInflater, b.requestList, false)
            row.tvAgency.text = if (r.isSos) "SOS" else Agency.codeOf(r.label ?: r.department)
            row.tvTitle.text = r.ccTitle()
            row.tvAddress.text = PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation })
            row.tvAgo.text = r.ccAge(now) + if (r.isRouted) (if (r.sentTo.isNotEmpty()) " · Sent" else " · Assigned") else ""
            row.root.setOnClickListener { startActivity(CcExtras.intent(this, CcExtras.screenFor(r, me), r)) }
            b.requestList.addView(row.root)
        }
    }

    /** The bell: every request nobody has been given yet, newest first; tapping one opens it. */
    private fun showBell() {
        val now = System.currentTimeMillis()
        val me = FirebaseRepository.currentUser?.uid
        val open = (current ?: CommandCenterSummary(allSos, allReports, 0L)).unassigned
        // Tapping a waiting admin pops up Approve and Not approve; the list drops them at once and the bell opens again
        fun done(a: AdminSummary) { pendingAdmins = pendingAdmins.filter { it.id != a.id }; render(); showBell() }
        val admins = pendingAdmins.map { a ->
            Notice("ADMIN", a.name, "Wants to join as an admin · ${a.email}", "", false) { admins.actions(a, back = { showBell() }, then = { done(a) }) }
        }
        NotificationSheet.show(this, "Notifications", SosCodeSaver.notices(this) + admins + open.map { r ->
            Notice(if (r.isSos) "SOS" else Agency.codeOf(r.label ?: r.department),
                r.ccTitle(),
                PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation }), r.ccAge(now), r.isSos || r.isExpired(now)) {
                startActivity(CcExtras.intent(this, CcExtras.screenFor(r, me), r))
            }
        })
    }
}
