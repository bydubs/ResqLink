package com.rescuecircle.ui

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.map.MapConfig
import com.rescuecircle.map.NetworkRules
import com.rescuecircle.map.OfflineMapState
import com.rescuecircle.map.OfflineMapState.Phase
import com.rescuecircle.map.OfflineRegion
import com.rescuecircle.map.TileCache
import com.rescuecircle.service.TileDownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Save the map of [OfflineRegion.NAME] on the phone so it still shows with no signal.
 * Used by both the user and the admin side (each opens it from its own Settings).
 */
class OfflineMapActivity : AppCompatActivity() {

    private lateinit var tvSaved: TextView
    private lateinit var tvStatus: TextView
    private lateinit var progress: ProgressBar
    private lateinit var radios: Map<OfflineRegion.Detail, RadioButton>
    private lateinit var wifiSwitch: Switch
    private lateinit var btnDownload: Button
    private lateinit var btnStop: Button
    private lateinit var btnDelete: Button

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = refresh()
    }

    private companion object {
        const val BODY_GRAY = 0xFFD9D9D9.toInt()
        const val HEADER_NAVY = 0xFF17202B.toInt()
        const val BUTTON_SLATE = 0xFF2F3741.toInt()
        const val SOS_RED = 0xFFD70404.toInt()
        const val LABEL = 0xFF686868.toInt()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(content: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = content; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
    }

    /** The dark header the Settings and Profile screens have: app label, title, and a back button. */
    private fun header() = FrameLayout(this).apply {
        setBackgroundColor(HEADER_NAVY)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(27), 0, dp(80), 0)
            addView(text("RESQLINK", 10f, 0xFF718080.toInt(), bold = true).apply { letterSpacing = 0.18f })
            addView(text("Offline map", 24f, Color.WHITE, bold = true))
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_back); setColorFilter(Color.WHITE)
            setBackgroundResource(R.drawable.bg_user_back)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = "Back"
            setOnClickListener { finish() }
        }, FrameLayout.LayoutParams(dp(48), dp(36), Gravity.END or Gravity.TOP).apply { topMargin = dp(22); marginEnd = dp(24) })
    }

    /** A flat, rounded button; [outline] draws a border in [textColor] instead of a fill. */
    private fun flatButton(fill: Int, textColor: Int, outline: Boolean = false) = Button(this).apply {
        isAllCaps = false; textSize = 16f; setTextColor(textColor); setTypeface(null, android.graphics.Typeface.BOLD)
        background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat(); setColor(fill)
            if (outline) setStroke(dp(1), textColor)
        }
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(10) }
    }

    /** Buttons here have a plain background, so show "disabled" with transparency. */
    private fun Button.enable(on: Boolean) { isEnabled = on; alpha = if (on) 1f else 0.4f }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapConfig.apply(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(25), dp(24), dp(25), dp(24))
        }
        root.addView(text("Save ${OfflineRegion.NAME} on this phone so the map still shows with no signal. " +
            "Routes and your position work offline either way.", 13f, LABEL).apply { setPadding(0, 0, 0, dp(16)) })

        // Detail level
        val group = RadioGroup(this)
        radios = OfflineRegion.Detail.values().associateWith { d ->
            RadioButton(this).apply {
                id = android.view.View.generateViewId()
                text = optionLabel(d); textSize = 14f; setTextColor(Color.BLACK)
                group.addView(this)
            }
        }
        root.addView(group)

        wifiSwitch = Switch(this).apply {
            text = "Download on Wi-Fi only"; textSize = 14f; setTextColor(Color.BLACK)
            isChecked = OfflineMapState.wifiOnly(this@OfflineMapActivity)
            setOnCheckedChangeListener { _, on -> OfflineMapState.setWifiOnly(this@OfflineMapActivity, on) }
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(wifiSwitch)

        tvStatus = text("", 14f, Color.BLACK, bold = true).apply { setPadding(0, dp(8), 0, dp(6)) }
        root.addView(tvStatus)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        root.addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        tvSaved = text("", 12f, LABEL).apply { setPadding(0, dp(6), 0, dp(16)) }
        root.addView(tvSaved)

        btnDownload = flatButton(HEADER_NAVY, Color.WHITE).apply { setOnClickListener { onDownloadClicked() } }
        btnStop = flatButton(BUTTON_SLATE, Color.WHITE).apply { text = "Stop"; setOnClickListener { TileDownloadService.stop(this@OfflineMapActivity) } }
        btnDelete = flatButton(Color.TRANSPARENT, SOS_RED, outline = true).apply { text = "Delete saved map"; setOnClickListener { confirmDelete() } }
        listOf(btnDownload, btnStop, btnDelete).forEach { root.addView(it) }

        radios[OfflineMapState.preferredDetail(this)]?.isChecked = true
        group.setOnCheckedChangeListener { _, checkedId ->
            radios.entries.firstOrNull { it.value.id == checkedId }?.let {
                OfflineMapState.setPreferredDetail(this, it.key); refresh()
            }
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BODY_GRAY)
            addView(header(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(113)))
            addView(ScrollView(this@OfflineMapActivity).apply { addView(root) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        })
    }

    override fun onResume() {
        super.onResume()
        ContextCompat.registerReceiver(this, receiver, IntentFilter(TileDownloadService.ACTION_PROGRESS),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
    }

    private fun optionLabel(d: OfflineRegion.Detail): String {
        val tiles = OfflineRegion.tileCount(d)
        val mb = OfflineRegion.estimatedBytes(d) / 1_000_000
        val minutes = (tiles * 0.5 / 60).toInt().coerceAtLeast(1)       // 2 tiles a second
        return "${d.label} — %,d tiles · about $mb MB · about $minutes min".format(Locale.US, tiles)
    }

    private fun selected(): OfflineRegion.Detail =
        radios.entries.firstOrNull { it.value.isChecked }?.key ?: OfflineRegion.Detail.STANDARD

    private fun refresh() {
        val running = OfflineMapState.running
        val p = OfflineMapState.progress
        val phase = OfflineMapState.phase
        val partial = phase == Phase.PAUSED_OFFLINE || phase == Phase.CANCELLED || phase == Phase.STOPPED_REFUSED

        tvStatus.text = when (phase) {
            Phase.DOWNLOADING -> "Downloading… %,d of %,d tiles (%d%%)".format(Locale.US, p.done, p.total, (p.fraction * 100).toInt())
            Phase.PAUSED_OFFLINE -> "Paused — waiting for a connection. Tap Resume to carry on."
            Phase.STOPPED_REFUSED -> "Stopped — the map server asked us to stop. Try again later."
            Phase.CANCELLED -> "Stopped. Tap Resume to carry on."
            Phase.DONE -> "Done — the map is saved on this phone."
            Phase.IDLE -> OfflineMapState.lastCompleted(this)?.let { (d, at) ->
                "Last saved: ${d.label} detail, " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))
            } ?: "Not saved yet."
        }
        progress.progress = if (phase == Phase.DOWNLOADING || partial) (p.fraction * 1000).toInt() else 0
        btnDownload.text = if (partial) "Resume" else "Download ${selected().label.lowercase()} map"
        btnDownload.enable(!running)
        btnStop.enable(running)
        radios.values.forEach { it.isEnabled = !running }
        wifiSwitch.isEnabled = !running

        lifecycleScope.launch {
            val (tiles, bytes) = withContext(Dispatchers.IO) {
                val c = TileCache(); try { c.stats() } finally { c.close() }
            }
            tvSaved.text = if (tiles > 0) "On this phone: %,d map tiles (%.1f MB), including places you've viewed".format(Locale.US, tiles, bytes / 1_000_000.0)
                           else "No map tiles saved from the internet yet."
            btnDelete.enable(tiles > 0 && !OfflineMapState.running)
        }
    }

    private fun onDownloadClicked() {
        val wifiOnly = wifiSwitch.isChecked
        if (!NetworkRules.connectionAllowed(this, wifiOnly)) {
            showTopMessage(
                if (wifiOnly) "Connect to Wi-Fi first, or turn off “Wi-Fi only”." else "No internet connection.",
                long = true)
            return
        }
        val detail = selected()
        // Honest about what this does to the map server (see the tile usage policy)
        AlertDialog.Builder(this)
            .setTitle("Download ${OfflineRegion.NAME}?")
            .setMessage(optionLabel(detail) + "\n\nThe map comes from openstreetmap.org, whose servers discourage " +
                "bulk downloads. This one goes slowly (2 tiles a second) and stops straight away if the server asks it to.")
            .setPositiveButton("Download") { _, _ ->
                TileDownloadService.start(this, detail, wifiOnly)
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setTitle("Delete saved map?")
            .setMessage("Removes the map tiles saved from the internet on this phone. The small built-in map of Taguig stays.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        val c = TileCache(); try { c.clear() } finally { c.close() }
                    }
                    OfflineMapState.clearCompleted(this@OfflineMapActivity)
                    OfflineMapState.phase = Phase.IDLE
                    refresh()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
