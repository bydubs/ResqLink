package com.rescuecircle.model

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rescuecircle.map.CoverageArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BarangaysAssetTest {
    private val areas get() = CoverageArea.barangays(ApplicationProvider.getApplicationContext())

    @Test fun hasTheTenBarangaysOfPateros() {
        assertEquals(10, areas.size)
        assertTrue(areas.any { it.name == "Aguho" } && areas.any { it.name == "Tabacalera" })
    }

    @Test fun centroidsAreInPateros() {
        areas.forEach { a ->
            val (lat, lon) = Areas.centroid(a)!!
            assertTrue("${a.name} centroid out of Pateros", lat in 14.52..14.57 && lon in 121.05..121.08)
        }
    }

    @Test fun aBarangayCentroidIsFoundInsideTheBarangays() {
        val poblacion = areas.first { it.name == "Poblacion" }
        val (lat, lon) = Areas.centroid(poblacion)!!
        assertTrue(Areas.nameOf(areas, lat, lon) != Areas.OUTSIDE)
    }
}
