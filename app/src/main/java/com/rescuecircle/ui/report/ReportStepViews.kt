package com.rescuecircle.ui.report

import android.content.Context
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.rescuecircle.R
import com.rescuecircle.model.IncidentType

/** The details step: its view, the fields to read back, and the location line to update. */
class DetailsForm(
    val view: LinearLayout,
    val victim: EditText,
    val contact: EditText,
    val description: EditText,
    val location: TextView
)

/** Builds the report form's steps from [draft], which the controls write to as the user fills them in. */
class ReportStepViews(private val context: Context, private val draft: ReportDraft) {

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    /** Step 1: one button per incident type, the chosen one shown dark. */
    fun incidentTypes(): LinearLayout {
        val view = column()
        addLabel(view, "What type of incident are you reporting?")
        IncidentType.entries.map { it.buttonLabel to it.raw }.forEach { (label, value) ->
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label; isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).also { it.bottomMargin = 10 }
                setOnClickListener {
                    draft.type = value
                    (0 until view.childCount).forEach { i ->
                        (view.getChildAt(i) as? MaterialButton)?.apply {
                            backgroundTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
                            setTextColor(0xFF161515.toInt())
                        }
                    }
                    backgroundTintList = ColorStateList.valueOf(0xFF161515.toInt())
                    setTextColor(0xFFFFFFFF.toInt())
                }
            }
            view.addView(btn)
        }
        return view
    }

    /** Step 2: a checkbox per responding department. */
    fun departments(): LinearLayout {
        val view = column()
        addLabel(view, "Select responding departments (choose all that apply):")
        listOf("PNP – Police" to "PNP", "BFP – Fire" to "BFP",
               "DOH – Medical" to "DOH", "MDRRMO – Disaster" to "MDRRMO")
            .forEach { (label, value) ->
                view.addView(CheckBox(context).apply {
                    text = label; textSize = 14f; setPadding(0, 8, 0, 8)
                    isChecked = value in draft.responders
                    setOnCheckedChangeListener { _, checked -> draft.setResponder(value, checked) }
                })
            }
        return view
    }

    /** Step 3: victim, contact, narrative and the location line, pre-filled from [draft]. */
    fun details(): DetailsForm {
        val view = column()
        addLabel(view, "Victim's Name")
        val etVictim = addEditText(view, "Enter full name")
        etVictim.setText(draft.victimName)

        addLabel(view, "Contact Number")
        val etContact = addEditText(view, "e.g. 09XXXXXXXXX")
        etContact.inputType = InputType.TYPE_CLASS_PHONE
        etContact.setText(draft.victimContact)

        addLabel(view, "Description / Narrative")
        val etDesc = EditText(context).apply {
            hint = "Describe the incident in detail..."
            textSize = 14f; minLines = 4
            gravity = Gravity.TOP
            setTextColor(0xFF333333.toInt())
            try { background = resources.getDrawable(R.drawable.bg_input, context.theme) } catch (_: Exception) {}
            setPadding(24, 20, 24, 20)
            setText(draft.description)
        }
        view.addView(etDesc)

        addLabel(view, "📍 Your Location")
        val tvLoc = TextView(context).apply {
            text = draft.locationLabel()
            textSize = 13f; setTextColor(0xFF4CAF50.toInt())
        }
        view.addView(tvLoc)
        return DetailsForm(view, etVictim, etContact, etDesc, tvLoc)
    }

    /** Step 4: the review, one row per [ReportDraft.summaryRows] entry. */
    fun summary(dateText: String): LinearLayout {
        val view = column()
        addLabel(view, "REVIEW YOUR REPORT")
        draft.summaryRows(dateText).forEach { (label, value) ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 12) }
            row.addView(TextView(context).apply {
                text = label; textSize = 13f; setTextColor(0xFF888888.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(context).apply {
                text = value; textSize = 13f; setTextColor(0xFF222222.toInt()); textAlignment = View.TEXT_ALIGNMENT_TEXT_END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.5f)
            })
            view.addView(row)
            view.addView(View(context).apply {
                setBackgroundColor(0xFFEEEEEE.toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            })
        }
        return view
    }

    private fun addLabel(parent: LinearLayout, text: String) {
        parent.addView(TextView(context).apply {
            this.text = text; textSize = 12f; setTextColor(0xFF666666.toInt())
            setPadding(0, 16, 0, 4)
        })
    }

    private fun addEditText(parent: LinearLayout, hint: String): EditText {
        val et = EditText(context).apply {
            this.hint = hint; textSize = 14f; setTextColor(0xFF333333.toInt())
            try { background = resources.getDrawable(R.drawable.bg_input, context.theme) } catch (_: Exception) {}
            setPadding(24, 20, 24, 20)
        }
        parent.addView(et)
        return et
    }
}
