package com.rescuecircle.ui

import com.rescuecircle.routing.graph.PlaceLabel
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityReportIncidentBinding
import com.rescuecircle.ui.report.DetailsForm
import com.rescuecircle.ui.report.ReportDraft
import com.rescuecircle.ui.report.ReportLocationFetcher
import com.rescuecircle.ui.report.ReportStepViews
import com.rescuecircle.ui.report.ReportSubmitter
import com.rescuecircle.utils.PrefsManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The four-step incident report: type, departments, details, review. This class only moves
 * between steps; the entered data and its rules are in [ReportDraft], the step screens in
 * [ReportStepViews], sending in [ReportSubmitter] and GPS in [ReportLocationFetcher].
 */
class ReportIncidentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReportIncidentBinding
    private lateinit var submitter: ReportSubmitter
    private lateinit var steps: ReportStepViews
    private lateinit var location: ReportLocationFetcher

    private val draft = ReportDraft()
    private var currentStep = 1
    private val totalSteps = 4

    private lateinit var typeStep: LinearLayout
    private lateinit var departmentStep: LinearLayout
    private var detailsForm: DetailsForm? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        binding = ActivityReportIncidentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val prefs = PrefsManager(this)
        submitter = ReportSubmitter(this, prefs)
        steps = ReportStepViews(this, draft)
        location = ReportLocationFetcher(this)

        binding.btnBack.setOnClickListener {
            if (currentStep > 1) showStep(currentStep - 1) else finish()
        }

        typeStep = steps.incidentTypes()
        departmentStep = steps.departments()
        showStep(1)
        location.start { lat, lon, accuracyM ->
            draft.setLocation(lat, lon, accuracyM)
            detailsForm?.location?.text = draft.locationLabel()
        }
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
            1 -> typeStep
            2 -> departmentStep
            3 -> steps.details().also { detailsForm = it }.view
            4 -> steps.summary(SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date()))
            else -> typeStep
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
        if (currentStep == 3) {
            detailsForm?.let {
                draft.victimName    = it.victim.text.toString().trim()
                draft.victimContact = it.contact.text.toString().trim()
                draft.description   = it.description.text.toString().trim()
            }
        }
        draft.problemWithStep(currentStep)?.let { showTopMessage(it); return }
        if (currentStep < totalSteps) showStep(currentStep + 1) else submitter.submit(draft, binding.btnNext)
    }

    override fun onDestroy() {
        super.onDestroy()
        location.stop()
    }
}
