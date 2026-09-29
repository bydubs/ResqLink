package com.rescuecircle.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.google.android.gms.location.*
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityReportIncidentBinding
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.utils.AppScope
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.OfflineQueueManager
import com.rescuecircle.utils.PrefsManager
import com.rescuecircle.utils.SmsHelper
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.launch

class ReportIncidentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReportIncidentBinding
    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var prefs: PrefsManager
    private lateinit var locationCallback: LocationCallback

    private var currentStep = 1
    private val totalSteps = 4

    // Form data
    private var selectedType = ""
    private var selectedDepartment = ""
    private val selectedResponders = mutableSetOf<String>()
    private var descriptionText = ""
    private var victimName = ""
    private var victimContact = ""
    private var userLat = 0.0
    private var userLon = 0.0
    private var locationAcquired = false

    // Step views
    private lateinit var step1View: LinearLayout
    private lateinit var step2View: LinearLayout
    private lateinit var step3View: LinearLayout
    private lateinit var step4View: LinearLayout
    private var step3LocText: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReportIncidentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)

        binding.btnBack.setOnClickListener {
            if (currentStep > 1) showStep(currentStep - 1) else finish()
        }

        buildAllStepViews()
        showStep(1)
        startLocationFetch()
    }

    // ─── Build step views ─────────────────────────────────────────────────────

    private fun buildAllStepViews() {
        step1View = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        step2View = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        step3View = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        step4View = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildStep1(); buildStep2(); buildStep3()
    }

    private fun buildStep1() {
        step1View.removeAllViews()
        addLabel(step1View, "What type of incident are you reporting?")
        IncidentType.entries.map { it.buttonLabel to it.raw }
            .forEach { (label, value) ->
                val btn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = label; isAllCaps = false
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT).also { it.bottomMargin = 10 }
                    setOnClickListener {
                        selectedType = value
                        (0 until step1View.childCount).forEach { i ->
                            (step1View.getChildAt(i) as? MaterialButton)?.apply {
                                backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
                                setTextColor(0xFF161515.toInt())
                            }
                        }
                        backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF161515.toInt())
                        setTextColor(0xFFFFFFFF.toInt())
                    }
                }
                step1View.addView(btn)
            }
    }

    private fun buildStep2() {
        step2View.removeAllViews()
        addLabel(step2View, "Select responding departments (choose all that apply):")
        listOf("PNP – Police" to "PNP", "BFP – Fire" to "BFP",
               "DOH – Medical" to "DOH", "MDRRMO – Disaster" to "MDRRMO")
            .forEach { (label, value) ->
                val cb = CheckBox(this).apply {
                    text = label; textSize = 14f; setPadding(0, 8, 0, 8)
                    isChecked = value in selectedResponders
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedResponders.add(value) else selectedResponders.remove(value)
                        if (selectedResponders.isNotEmpty()) selectedDepartment = selectedResponders.first()
                    }
                }
                step2View.addView(cb)
            }
    }

    private fun buildStep3() {
        step3View.removeAllViews()
        addLabel(step3View, "Victim's Name")
        val etVictim = addEditText(step3View, "Enter full name")
        etVictim.setText(victimName)

        addLabel(step3View, "Contact Number")
        val etContact = addEditText(step3View, "e.g. 09XXXXXXXXX")
        etContact.inputType = android.text.InputType.TYPE_CLASS_PHONE
        etContact.setText(victimContact)

        addLabel(step3View, "Description / Narrative")
        val etDesc = EditText(this).apply {
            hint = "Describe the incident in detail..."
            textSize = 14f; minLines = 4
            gravity = android.view.Gravity.TOP
            setTextColor(0xFF333333.toInt())
            try { background = resources.getDrawable(R.drawable.bg_input, theme) } catch (_: Exception) {}
            setPadding(24, 20, 24, 20)
            setText(descriptionText)
        }
        step3View.addView(etDesc)

        addLabel(step3View, "📍 Your Location")
        val tvLoc = TextView(this).apply {
            text = if (locationAcquired) "Lat: ${"%.5f".format(userLat)}, Lon: ${"%.5f".format(userLon)}" else "Acquiring GPS…"
            textSize = 13f; setTextColor(0xFF4CAF50.toInt())
        }
        step3View.addView(tvLoc)
        step3LocText = tvLoc

        step3View.tag = Triple(etVictim, etContact, etDesc)
    }

    // ─── Helper view builders ─────────────────────────────────────────────────

    private fun addLabel(parent: LinearLayout, text: String) {
        parent.addView(TextView(this).apply {
            this.text = text; textSize = 12f; setTextColor(0xFF666666.toInt())
            setPadding(0, 16, 0, 4)
        })
    }

    private fun addEditText(parent: LinearLayout, hint: String): EditText {
        val et = EditText(this).apply {
            this.hint = hint; textSize = 14f; setTextColor(0xFF333333.toInt())
            try { background = resources.getDrawable(R.drawable.bg_input, theme) } catch (_: Exception) {}
            setPadding(24, 20, 24, 20)
        }
        parent.addView(et)
        return et
    }

    // ─── Step navigation ──────────────────────────────────────────────────────

    private fun showStep(step: Int) {
        currentStep = step
        binding.contentArea.removeAllViews()

        val stepTitles = listOf("Incident Info", "Select Responders", "Incident Details", "Review & Submit")
        binding.tvStepLabel.text = "Step $step of $totalSteps"
        binding.tvStepTitle.text = stepTitles[step - 1]
        updateProgressBar(step)

        val nextLabels = listOf("Responders →", "Details →", "Review →", "Submit Report")
        binding.btnNext.text = nextLabels[step - 1]
        binding.tvSubmitNote.visibility = if (step == totalSteps) View.VISIBLE else View.GONE

        listOf(binding.tvStep1, binding.tvStep2, binding.tvStep3, binding.tvStep4)
            .forEachIndexed { i, tv ->
                tv.setTextColor(if (i + 1 <= step) 0xFFDF1D20.toInt() else 0xFF444444.toInt())
            }

        val view: View = when (step) {
            1 -> step1View
            2 -> step2View
            3 -> {
                buildStep3()
                step3LocText?.text = if (locationAcquired) "Lat: ${"%.5f".format(userLat)}, Lon: ${"%.5f".format(userLon)}" else "Acquiring GPS…"
                step3View
            }
            4 -> { buildSummary(); step4View }
            else -> step1View
        }
        binding.contentArea.addView(view)
        binding.btnNext.setOnClickListener { onNextClicked() }
    }

    private fun updateProgressBar(step: Int) {
        listOf(binding.bar1, binding.bar2, binding.bar3, binding.bar4).forEachIndexed { i, bar ->
            bar.setBackgroundColor(if (i < step) 0xFFDF1D20.toInt() else 0xFF2a2a2a.toInt())
        }
        listOf(binding.dot1, binding.dot2, binding.dot3).forEachIndexed { i, dot ->
            dot.setBackgroundResource(if (i + 1 < step) R.drawable.bg_circle_red else R.drawable.bg_circle_gray)
        }
    }

    private fun onNextClicked() {
        when (currentStep) {
            1 -> {
                if (selectedType.isEmpty()) { Toast.makeText(this, "Please select an incident type", Toast.LENGTH_SHORT).show(); return }
                showStep(2)
            }
            2 -> {
                if (selectedResponders.isEmpty()) { Toast.makeText(this, "Please select at least one department", Toast.LENGTH_SHORT).show(); return }
                showStep(3)
            }
            3 -> {
                @Suppress("UNCHECKED_CAST")
                val triple = step3View.tag as? Triple<EditText, EditText, EditText>
                victimName      = triple?.first?.text?.toString()?.trim() ?: ""
                victimContact   = triple?.second?.text?.toString()?.trim() ?: ""
                descriptionText = triple?.third?.text?.toString()?.trim() ?: ""
                if (descriptionText.isEmpty()) { Toast.makeText(this, "Please provide a description", Toast.LENGTH_SHORT).show(); return }
                showStep(4)
            }
            4 -> submitReport()
        }
    }

    // ─── Step 4: Summary ──────────────────────────────────────────────────────

    private fun buildSummary() {
        step4View.removeAllViews()
        addLabel(step4View, "REVIEW YOUR REPORT")
        val dateStr = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date())
        val rows = listOf(
            "Type"        to IncidentType.displayNameOf(selectedType),
            "Responders"  to selectedResponders.joinToString(", ").ifEmpty { "—" },
            "Victim"      to victimName.ifEmpty { "—" },
            "Contact"     to victimContact.ifEmpty { "—" },
            "Description" to descriptionText.ifEmpty { "—" },
            "Location"    to if (locationAcquired) "${"%.5f".format(userLat)}, ${"%.5f".format(userLon)}" else "Unknown",
            "Time"        to dateStr
        )
        rows.forEach { (label, value) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 12) }
            row.addView(TextView(this).apply {
                text = label; textSize = 13f; setTextColor(0xFF888888.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply {
                text = value; textSize = 13f; setTextColor(0xFF222222.toInt()); textAlignment = View.TEXT_ALIGNMENT_TEXT_END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.5f)
            })
            step4View.addView(row)
            step4View.addView(View(this).apply {
                setBackgroundColor(0xFFEEEEEE.toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            })
        }
    }

    // ─── Submit to Firestore (or queue offline) ───────────────────────────────

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val nw = cm.activeNetwork ?: return false
        val cap = cm.getNetworkCapabilities(nw) ?: return false
        return cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
               cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
               cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun submitReport() {
        // Firestore rules require the report's userId to be the signed-in user
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            Toast.makeText(this, "Please sign in again to submit a report", Toast.LENGTH_LONG).show()
            return
        }

        binding.btnNext.isEnabled = false
        binding.btnNext.text = "Submitting…"

        // No fresh GPS fix yet: fall back to the last known position so the report can still be
        // shown on the admin map instead of landing at 0,0.
        val fallback = if (locationAcquired) null else prefs.getLastLocation()
        val reportLat = fallback?.latitude ?: userLat
        val reportLon = fallback?.longitude ?: userLon
        val hasPosition = locationAcquired || fallback != null

        val report = OfflineQueueManager.OfflineReport(
            userId        = uid,
            userName      = prefs.getDisplayName().take(100),   // limits match firestore.rules
            type          = selectedType,
            department    = selectedDepartment.take(100),
            responders    = selectedResponders.toList().take(10),
            victimName    = victimName.take(100),
            victimContact = victimContact.take(50),
            description   = descriptionText.take(1000),
            latitude      = reportLat,
            longitude     = reportLon,
            address       = if (hasPosition) SmsHelper.formatCoords(reportLat, reportLon) else "Unknown",
            status        = ReportStatus.PENDING.raw,
            timestamp     = System.currentTimeMillis()
        )

        if (!isNetworkAvailable()) {
            // ── OFFLINE path: save locally + send SMS ──────────────────────────
            OfflineQueueManager.queueReport(this, report)

            // Send SMS summary to emergency contact as fallback notification
            val emergencyPhone = prefs.getEmergencyNumber()
            if (emergencyPhone.isNotBlank()) {
                SmsHelper.sendReportSms(
                    context     = this,
                    phone       = emergencyPhone,
                    displayName = report.userName,
                    type        = report.type,
                    description = report.description,
                    lat         = report.latitude,
                    lon         = report.longitude,
                    victimName  = report.victimName
                )
            }

            Toast.makeText(
                this,
                "📵 No internet — report saved offline.\nWill auto-sync when connected.\nSMS sent to emergency contact.",
                Toast.LENGTH_LONG
            ).show()
            finish()
            return
        }

        // ── ONLINE path: write directly to Firestore ───────────────────────────
        lifecycleScope.launch {
            try {
                FirebaseRepository.submitReport(report)
                // Also flush any older offline items that haven't synced yet
                // (AppScope: must keep running after this screen closes)
                AppScope.launch {
                    try { FirebaseRepository.flushOfflineQueue(applicationContext) }
                    catch (_: Exception) { /* keep in queue for next attempt */ }
                }
                Toast.makeText(this@ReportIncidentActivity, "✅ Incident reported successfully!", Toast.LENGTH_LONG).show()
                finish()
            } catch (e: Exception) {
                // Network present but Firestore failed — show error, do NOT queue offline
                binding.btnNext.isEnabled = true
                binding.btnNext.text = "Submit Report"
                Toast.makeText(this@ReportIncidentActivity, "⚠️ Server error — please try again.\n${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ─── Location fetch ───────────────────────────────────────────────────────

    @Suppress("MissingPermission")
    private fun startLocationFetch() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3_000L)
            .setMaxUpdates(10)
            .build()
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                if (loc.accuracy <= 30f || !locationAcquired) {
                    userLat = loc.latitude; userLon = loc.longitude
                    locationAcquired = true
                    step3LocText?.text = "Lat: ${"%.5f".format(userLat)}, Lon: ${"%.5f".format(userLon)}"
                }
                if (loc.accuracy <= 15f) fusedClient.removeLocationUpdates(this)
            }
        }
        fusedClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::locationCallback.isInitialized) fusedClient.removeLocationUpdates(locationCallback)
    }
}
