package com.rescuecircle.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rescuecircle.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HotlinesActivityTest {

    private fun dialled(rowId: Int): String? {
        val activity = Robolectric.buildActivity(HotlinesActivity::class.java).setup().get()
        activity.findViewById<android.view.View>(rowId).performClick()
        val started = shadowOf(activity).nextStartedActivity ?: return null
        assertEquals(Intent.ACTION_DIAL, started.action)
        return started.data?.toString()
    }

    @Test fun theEmergencyCardDials911() = assertEquals("tel:911", dialled(R.id.card911))

    @Test fun theNationalPoliceRowDials117() = assertEquals("tel:117", dialled(R.id.rowPolice))

    @Test fun theFireRowDials160() = assertEquals("tel:160", dialled(R.id.rowFire))

    @Test fun theRedCrossAndMentalHealthRowsDialToo() {
        assertEquals("tel:143", dialled(R.id.rowRedCross))
        assertEquals("tel:1800-1888-1553", dialled(R.id.rowMentalHealth))
    }

    @Test fun theBackButtonClosesTheScreen() {
        val activity = Robolectric.buildActivity(HotlinesActivity::class.java).setup().get()
        activity.findViewById<android.view.View>(R.id.btnBack).performClick()
        assertTrue(activity.isFinishing)
    }
}
