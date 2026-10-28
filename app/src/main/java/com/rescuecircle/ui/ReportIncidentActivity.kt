package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import com.rescuecircle.utils.PhotoCodec
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityReportIncidentBinding
import com.rescuecircle.model.Agency
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.ui.report.ReportDraft
import com.rescuecircle.ui.report.ReportLocationFetcher
import com.rescuecircle.ui.report.ReportSubmitter
import com.rescuecircle.utils.PrefsManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The incident report, on one page: who, what they need (an agency), where and when, what happened.
 * The entered data and its rules are in [ReportDraft], sending in [ReportSubmitter] and GPS in
 * [ReportLocationFetcher].
 */
class ReportIncidentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReportIncidentBinding
    private lateinit var submitter: ReportSubmitter
    private lateinit var location: ReportLocationFetcher

    private val draft = ReportDraft()
    private val cards = mutableMapOf<Agency, View>()

    /** The pin the reporter drops on the map replaces the GPS position, and GPS stops updating it. */
    private val pickLocation = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data ?: return@registerForActivityResult
        if (r.resultCode != RESULT_OK) return@registerForActivityResult
        location.stop()
        draft.setLocation(data.getDoubleExtra(PickLocationActivity.EXTRA_LAT, 0.0), data.getDoubleExtra(PickLocationActivity.EXTRA_LON, 0.0))
        binding.tvLocation.text = draft.locationLabel()
    }

    /** The cards in the order the design shows them, with the icon each wears. */
    private val choices = listOf(
        Agency.ACCIDENT to "🚗", Agency.LGU to "🏛️", Agency.MEDICAL to "🏥",
        Agency.FIRE to "🔥", Agency.CRIME to "🛡️", Agency.DISASTER to "⛈️"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        binding = ActivityReportIncidentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        submitter = ReportSubmitter(this, PrefsManager(this))
        location = ReportLocationFetcher(this)

        binding.btnBack.setOnClickListener { finish() }
        val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@registerForActivityResult
            val photo = PhotoCodec.encode(contentResolver, uri)
            if (photo == null) { showTopMessage("Couldn't use that photo"); return@registerForActivityResult }
            draft.photo = photo
            binding.ivPhoto.setImageBitmap(PhotoCodec.decode(photo)); binding.ivPhoto.visibility = View.VISIBLE
            binding.btnPhoto.text = "Change photo"
        }
        binding.btnPhoto.setOnClickListener { pickPhoto.launch("image/*") }
        choices.forEachIndexed { i, (agency, icon) ->
            val row = if (i < 3) binding.agencyRow1 else binding.agencyRow2
            row.addView(agencyCard(row, agency, icon))
        }

        binding.tvWhen.text = "Now · " + SimpleDateFormat("MMM d, yyyy, h:mm a", Locale.getDefault()).format(Date())
        binding.tvLocation.text = draft.locationLabel()
        binding.btnGps.setOnClickListener {
            pickLocation.launch(Intent(this, PickLocationActivity::class.java).apply {
                if (draft.locationAcquired) putExtra(PickLocationActivity.EXTRA_LAT, draft.lat).putExtra(PickLocationActivity.EXTRA_LON, draft.lon)
            })
        }
        startLocation()

        binding.etDescription.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { binding.tvCount.text = "${s?.length ?: 0}/500" }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        binding.btnSend.setOnClickListener { send() }
    }

    private fun agencyCard(parent: ViewGroup, agency: Agency, icon: String): View {
        val card = layoutInflater.inflate(R.layout.item_report_agency, parent, false)
        card.findViewById<TextView>(R.id.tvIcon).text = icon
        card.findViewById<TextView>(R.id.tvName).text = agency.department
        card.findViewById<TextView>(R.id.tvBlurb).text = agency.blurb
        card.setOnClickListener {
            draft.pick(agency)
            cards.forEach { (a, v) -> v.setBackgroundResource(if (a == agency) R.drawable.bg_report_option_selected else R.drawable.bg_report_option) }
        }
        cards[agency] = card
        return card
    }

    /** Follows the phone's GPS; the line shows each position as it arrives. */
    private fun startLocation() {
        location.start { lat, lon, accuracyM ->
            draft.setLocation(lat, lon, accuracyM)
            binding.tvLocation.text = draft.locationLabel()
        }
    }

    private fun send() {
        draft.problem()?.let { showTopMessage(it); return }
        draft.victimName = binding.etVictim.text.toString().trim()
        draft.description = binding.etDescription.text.toString().trim()
        submitter.submit(draft, binding.btnSend)
    }

    override fun onDestroy() {
        super.onDestroy()
        location.stop()
    }
}
