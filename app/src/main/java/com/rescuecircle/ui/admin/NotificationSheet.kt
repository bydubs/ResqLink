package com.rescuecircle.ui.admin

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.rescuecircle.R

/** One line of the bell's list. */
/** [actions] are buttons under the row (the first is the green main one, e.g. Approve); each closes the sheet and runs. */
class Notice(
    val tag: String, val title: String, val place: String, val ago: String, val urgent: Boolean,
    val actions: List<Pair<String, () -> Unit>> = emptyList(), val onTap: () -> Unit
)

/** The bell's popup, dark like the rest of the admin screens; shared by the Command Center and the responder Home. */
object NotificationSheet {
    /** [back], when given, replaces the Close button with a Back button that returns to the panel this one was opened from. */
    fun show(context: Context, title: String, notices: List<Notice>, subtitle: String? = null, emptyText: String = "Nothing new", back: (() -> Unit)? = null) {
        val dp = context.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val dialog = Dialog(context)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(20), px(20), px(14))
            background = ContextCompat.getDrawable(context, R.drawable.bg_notif_sheet)
        }
        root.addView(text(context, title, 20f, Color.WHITE, bold = true))
        root.addView(text(context, subtitle ?: if (notices.isEmpty()) "You're all caught up" else "${notices.size} waiting", 12f, 0xFFB8BEC9.toInt()).apply { setPadding(0, px(2), 0, px(12)) })
        if (notices.isEmpty()) root.addView(text(context, emptyText, 14f, 0xFF8A919D.toInt()).apply { setPadding(0, px(24), 0, px(24)); gravity = Gravity.CENTER })
        notices.forEach { n ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(14), px(12), px(14), px(12))
                background = GradientDrawable().apply { setColor(0xFF30343C.toInt()); cornerRadius = px(12).toFloat() }
                setOnClickListener { dialog.dismiss(); n.onTap() }
            }
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            if (n.tag.isNotBlank()) top.addView(text(context, n.tag, 11f, Color.WHITE, bold = true).apply {
                setPadding(px(8), px(2), px(8), px(2))
                background = GradientDrawable().apply { setColor(if (n.urgent) 0xFFB80F0A.toInt() else 0xFFD99A0B.toInt()); cornerRadius = px(6).toFloat() }
            })
            top.addView(text(context, n.title, 15f, Color.WHITE, bold = true).apply { setPadding(if (n.tag.isNotBlank()) px(10) else 0, 0, px(8), 0); maxLines = 1 }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (n.ago.isNotBlank()) top.addView(text(context, n.ago, 11f, 0xFFB8BEC9.toInt()))
            row.addView(top)
            if (n.place.isNotBlank()) row.addView(text(context, n.place, 12f, 0xFFB8BEC9.toInt()).apply { setPadding(0, px(4), 0, 0); maxLines = 2 })
            if (n.actions.isNotEmpty()) row.addView(LinearLayout(context).apply {
                n.actions.forEachIndexed { i, (label, act) ->
                    addView(text(context, label, 13f, Color.WHITE, bold = true).apply {
                        gravity = Gravity.CENTER; setPadding(px(12), px(9), px(12), px(9))
                        background = GradientDrawable().apply { setColor(if (i == 0) 0xFF2E7D32.toInt() else 0xFF4A4F59.toInt()); cornerRadius = px(8).toFloat() }
                        setOnClickListener { dialog.dismiss(); act() }
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(8) })
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })
            list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(8) })
        }
        root.addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
        root.addView(text(context, if (back != null) "Back" else "Close", 14f, 0xFFB8BEC9.toInt(), bold = true).apply {
            gravity = Gravity.CENTER; setPadding(0, px(12), 0, px(4)); setOnClickListener { dialog.dismiss(); back?.invoke() }
        })
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((context.resources.displayMetrics.widthPixels - px(32)), WRAP_CONTENT)
            setGravity(Gravity.TOP)
            attributes = attributes.apply { y = px(72) }
        }
        dialog.show()
    }

    private fun text(c: Context, s: String, sp: Float, color: Int, bold: Boolean = false) =
        TextView(c).apply { text = s; textSize = sp; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
}
