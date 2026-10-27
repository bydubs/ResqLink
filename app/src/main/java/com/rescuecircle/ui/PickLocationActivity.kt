package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.databinding.ActivityPickLocationBinding
import com.rescuecircle.map.MapConfig
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.PrefsManager
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.GeoPoint

/**
 * Lets the reporter pin where the incident happened: the pin stays in the middle of the screen and
 * the map moves under it. Returns the map centre as [EXTRA_LAT] / [EXTRA_LON] on confirm.
 */
class PickLocationActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        private val TAGUIG = GeoPoint(14.5580, 121.0650)   // when there is no position at all
    }

    private lateinit var b: ActivityPickLocationBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        MapConfig.apply(this)
        b = ActivityPickLocationBinding.inflate(layoutInflater)
        setContentView(b.root)

        val last = PrefsManager(this).getLastLocation()
        val start = when {
            intent.hasExtra(EXTRA_LAT) -> GeoPoint(intent.getDoubleExtra(EXTRA_LAT, 0.0), intent.getDoubleExtra(EXTRA_LON, 0.0))
            last != null -> GeoPoint(last.latitude, last.longitude)
            else -> TAGUIG
        }
        b.pickMapView.apply {
            setTileSource(MapConfig.tileSource)
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            MapConfig.addAttribution(this)
            controller.setZoom(17.0)
            controller.setCenter(start)
            addMapListener(object : MapListener {
                override fun onScroll(event: ScrollEvent?): Boolean { showAddress(); return false }
                override fun onZoom(event: ZoomEvent?): Boolean { showAddress(); return false }
            })
        }
        showAddress()

        b.btnPickBack.setOnClickListener { finish() }
        b.btnMyLocation.setOnClickListener {
            val here = PrefsManager(this).getLastLocation()
            if (here == null) showTopMessage("Your position isn't known yet")
            else b.pickMapView.controller.animateTo(GeoPoint(here.latitude, here.longitude))
        }
        b.btnUseLocation.setOnClickListener {
            val c = b.pickMapView.mapCenter
            setResult(RESULT_OK, Intent().putExtra(EXTRA_LAT, c.latitude).putExtra(EXTRA_LON, c.longitude))
            finish()
        }
    }

    private fun showAddress() {
        val c = b.pickMapView.mapCenter
        b.tvPickAddress.text = PlaceLabel.ofBundledOrCoordinates(c.latitude, c.longitude)
    }

    override fun onResume() { super.onResume(); b.pickMapView.onResume() }
    override fun onPause() { super.onPause(); b.pickMapView.onPause() }
    override fun onDestroy() { super.onDestroy(); b.pickMapView.onDetach() }
}
