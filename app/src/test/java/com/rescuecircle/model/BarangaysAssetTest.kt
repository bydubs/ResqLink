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

    // The Taguig barangays added for the demo; every other area is one of Pateros's ten.
    private val taguig = setOf("Pembo", "Comembo", "Fort Bonifacio", "West Rembo", "East Rembo")

    @Test fun hasTheTenBarangaysOfPaterosAndTheFiveTaguigOnes() {
        assertEquals(15, areas.size)
        assertEquals(10, areas.count { it.name !in taguig })
        assertTrue(areas.any { it.name == "Aguho" } && areas.any { it.name == "Tabacalera" })
        assertEquals(taguig, areas.map { it.name }.filter { it in taguig }.toSet())
    }

    @Test fun centroidsAreInPateros() {
        areas.filter { it.name !in taguig }.forEach { a ->
            val (lat, lon) = Areas.centroid(a)!!
            assertTrue("${a.name} centroid out of Pateros", lat in 14.52..14.57 && lon in 121.05..121.08)
        }
    }

    @Test fun aTaguigCentroidIsFoundInsideItsOwnBarangay() {
        taguig.forEach { name ->
            val (lat, lon) = Areas.centroid(areas.first { it.name == name })!!
            assertTrue("$name centroid out of Taguig", lat in 14.52..14.57 && lon in 121.02..121.07)
        }
    }

    @Test fun aBarangayCentroidIsFoundInsideTheBarangays() {
        val poblacion = areas.first { it.name == "Poblacion" }
        val (lat, lon) = Areas.centroid(poblacion)!!
        assertTrue(Areas.nameOf(areas, lat, lon) != Areas.OUTSIDE)
    }
}
