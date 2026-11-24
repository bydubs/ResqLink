package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCcVerifyBinding
import com.rescuecircle.databinding.ItemCccResultBinding
import com.rescuecircle.model.Agency
import com.rescuecircle.model.Report
import com.rescuecircle.model.Verification
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Artboard 4 of the design: call the reporter, record what the call found, and label the report for an agency.
 * The admin it was assigned to uses this; so can the Command Center. A confirmed report goes on to be distributed.
 */
class CcVerifyActivity : AppCompatActivity() {
    private lateinit var b: ActivityCcVerifyBinding
    private val repository = FirestoreReportRepository()
    private var report: Report? = null
    private var number: String? = null
    private var outcome: Verification? = null   // nothing is chosen until the caller's answer is picked
    private var label: Agency? = null
    private var reason: String? = null   // why the call ended the way it did; saved as the result's note
    private val resultViews = mutableListOf<Pair<Verification, ItemCccResultBinding>>()

    companion object {
        /**
         * What the six chips ask once the caller's answer is anything but "Confirmed real": a reason of that
         * answer's own kind, in place of the agency labels. Each list has six, one per chip.
         */
        private const val OTHER = "Other"

        internal val REASONS = mapOf(
            Verification.FALSE_ALARM to (R.string.why_false_alarm to listOf("Pressed by accident", "Test or drill", "Prank", "Duplicate", "Already resolved", "Other")),
            Verification.UNREACHABLE to (R.string.why_no_answer to listOf("Rang, no pickup", "Phone off", "Out of coverage", "Line busy", "Went to voicemail", "Other")),
            Verification.WRONG_NUMBER to (R.string.why_wrong_number to listOf("Not in service", "Someone else's number", "Missing digits", "Typo in the number", "No number on file", "Other"))
        )
    }

    private val isOther get() = reasons != null && reason == OTHER

    /** The reasons to pick from for the chosen answer, or null when the chips are the agency labels. */
    private val reasons get() = REASONS[outcome]?.second

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCcVerifyBinding.inflate(layoutInflater)
        setContentView(b.root)
        window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setGravity(android.view.Gravity.BOTTOM)
        setFinishOnTouchOutside(true)
        b.btnBack.setOnClickListener { finish() }
        b.btnSave.setOnClickListener { save() }
        b.etNote.doAfterTextChanged { refresh() }
        b.btnCall.setOnClickListener { call() }

        b.root.visibility = android.view.View.INVISIBLE   // no blank name and chips while the request loads
        lifecycleScope.launch {
            val r = loadRequestOrClose() ?: return@launch
            report = r
            bind(r)
            b.root.visibility = android.view.View.VISIBLE
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bind(r: Report) {
        val me = FirebaseRepository.currentUser
        val who = me?.displayName?.takeIf { it.isNotBlank() } ?: me?.email ?: "Admin"
        val barangay = AdminScope.barangay(this)
        b.tvCaption.text = when {
            AdminScope.isCommandCenter(this) -> "Command Center · $who"
            barangay != null -> "Barangay admin · $who, $barangay"
            else -> "Barangay admin · $who"
        }
        b.tvTitle.text = if (r.isSos) "Verify SOS" else "Verify report"

        val given = r.userName?.takeIf { it.isNotBlank() } ?: r.victimName?.takeIf { it.isNotBlank() }
        val name = given ?: if (r.isSos) "Unknown" else com.rescuecircle.ui.admin.reports.ReportCardFormat.whereFrom(r)   // no name: where it is from
        val kind = if (r.isSos) "SOS" else r.typeLabel
        b.tvName.text = name
        b.tvInitials.text = if (given == null) "?" else name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
        b.tvSub.text = kind
        lifecycleScope.launch {
            number = reporterNumber(r)
            b.tvSub.text = "${number ?: "No number on file"} · $kind"
        }

        // Call-back results, two to a row with a 6 px gap
        outcome = r.verification.takeIf { it.isVerified }
        // A saved note that is not one of the listed reasons was typed under "Other"
        reason = r.verificationNote?.takeIf { reasons != null }?.let { n -> if (n in reasons.orEmpty()) n else OTHER.also { b.etNote.setText(n) } }
        Verification.outcomes.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
            }
            pair.forEachIndexed { i, v ->
                val item = ItemCccResultBinding.inflate(layoutInflater, row, false)
                item.tvLabel.text = v.displayName
                item.dot.setBackgroundResource(dotFor(v))
                (item.root.layoutParams as LinearLayout.LayoutParams).apply { if (i == 0) marginEnd = dp(3) else marginStart = dp(3) }
                item.root.setOnClickListener { if (outcome != v) reason = null; outcome = v; refresh() }   // a reason belongs to one answer
                row.addView(item.root)
                resultViews += v to item
            }
            b.resultGrid.addView(row)
        }

        // Labels: the agencies in the design's order (Fire, LGU, Medical, Disaster, Crime, Accident)
        label = r.label?.let { l -> Agency.entries.firstOrNull { it.department.equals(l, ignoreCase = true) } }
            ?: Agency.entries.firstOrNull { r.type in it.types }
        b.ddChoice.setOnClickListener { v ->
            if (outcome == null) { Toast.makeText(this, "Pick the call-back result first", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            PopupMenu(this, v).apply {
                (reasons ?: Agency.entries.map { it.department }).forEachIndexed { i, t -> menu.add(0, i, i, t) }
                setOnMenuItemClickListener { m -> val list = reasons; if (list != null) reason = list[m.itemId] else label = Agency.entries[m.itemId]; refresh(); true }
                show()
            }
        }
        refresh()
    }

    private fun dotFor(v: Verification) = when (v) {
        Verification.CONFIRMED -> R.drawable.bg_ccc_dot_ok
        Verification.FALSE_ALARM -> R.drawable.bg_ccc_dot_false
        Verification.UNREACHABLE -> R.drawable.bg_ccc_dot_none
        else -> R.drawable.bg_ccc_dot_wrong
    }

    /** The chosen result is outlined 2 px in its own colour. */
    private fun borderFor(v: Verification) = when (v) {
        Verification.CONFIRMED -> R.drawable.bg_ccc_res_ok
        Verification.FALSE_ALARM -> R.drawable.bg_ccc_res_false
        Verification.UNREACHABLE -> R.drawable.bg_ccc_res_none
        else -> R.drawable.bg_ccc_res_wrong
    }

    /** Highlights the chosen result and label, and words the button for what saving will do. */
    private fun refresh() {
        resultViews.forEach { (v, item) -> item.root.setBackgroundResource(if (v == outcome) borderFor(v) else R.drawable.bg_ccc_res_off) }
        // The chips are the agency labels, or the reasons for the chosen answer when it is anything but "Confirmed real"
        val list = reasons
        b.tvLabelHeading.setText(REASONS[outcome]?.first ?: R.string.label_this_report)
        val picked = if (list != null) reason else label?.department
        b.ddChoice.text = "${picked ?: "Choose one"}  ▾"
        b.ddChoice.setTextColor(if (picked != null) 0xFFF2F3F5.toInt() else 0xFF9AA0AB.toInt())
        // Done once the call-back result and its label (or reason) are both chosen
        b.etNote.visibility = if (isOther) android.view.View.VISIBLE else android.view.View.GONE
        val ready = outcome != null && (if (list != null) reason != null && (!isOther || b.etNote.text.isNotBlank()) else label != null)
        b.btnSave.isEnabled = ready
        b.btnSave.alpha = if (ready) 1f else 0.45f
        b.btnSave.text = if (ready) "Done" else if (list != null) if (isOther && outcome != null) "Describe it first" else "Pick a result and a reason" else "Pick a result and a label"
    }

    /** Opens the dialer on the reporter's number; the admin dials, then records the outcome here. */
    private fun call() {
        val n = number
        if (n == null) { Toast.makeText(this, "No phone number on file for this reporter", Toast.LENGTH_LONG).show(); return }
        startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null)))
    }

    /** A report's victim contact, else the reporter's profile phone, else a relayed SOS's own phone-number id. */
    private suspend fun reporterNumber(r: Report): String? {
        r.victimContact?.takeIf { it.isNotBlank() }?.let { return it }
        val uid = r.userId ?: return null
        return try { repository.getUserPhone(uid) } catch (e: Exception) { null }
            ?: uid.takeIf { id -> id.count { it.isDigit() } >= 7 && id.all { it.isDigit() || it in "+- ()" } }
    }

    private fun save() {
        val r = report ?: return
        val result = outcome ?: return
        // A reason replaces the label for every answer but "Confirmed real"; the report keeps the label it had
        val note = if (reasons != null) (if (isOther) b.etNote.text.toString().trim() else reason ?: return) else null
        val chosen = if (reasons != null) null else label ?: return
        val uid = FirebaseRepository.currentUser?.uid
        if (uid == null) { Toast.makeText(this, "Please sign in again", Toast.LENGTH_LONG).show(); return }
        b.btnSave.isEnabled = false; b.btnSave.text = "Saving…"
        lifecycleScope.launch {
            try {
                coroutineScope {
                    val verified = async { repository.setVerification(r, result, note, uid) }
                    val labelled = chosen?.let { async { repository.setLabel(r, it.department) } }
                    // Closing a false alarm touches other fields, so it runs alongside, not after
                    val closed = if (result == Verification.FALSE_ALARM) async { repository.markCompleted(r) } else null
                    verified.await(); labelled?.await(); closed?.await()
                }
                // A false alarm is closed, so nothing is left to do on its request page: the Command Center goes back to the Monitor
                if (result == Verification.FALSE_ALARM && AdminScope.isCommandCenter(this@CcVerifyActivity)) {
                    startActivity(Intent(this@CcVerifyActivity, CommandCenterActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                finish()   // otherwise back to the request page, which shows the new status and where the barangays are picked
            } catch (e: Exception) {
                Toast.makeText(this@CcVerifyActivity, ErrorText.of(e), Toast.LENGTH_LONG).show()
                b.btnSave.isEnabled = true; refresh()
            }
        }
    }
}
