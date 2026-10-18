package com.rescuecircle.ui

import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rescuecircle.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RegisterActivityTest {

    private fun open() = Robolectric.buildActivity(RegisterActivity::class.java).setup().get()

    @Test fun theAdminButtonIsHiddenUntilTheLogoIsTappedThreeTimes() {
        val activity = open()
        val admin = activity.findViewById<View>(R.id.btnAdminLogin)
        val logo = activity.findViewById<View>(R.id.ivLogo)
        assertEquals(View.GONE, admin.visibility)
        logo.performClick(); logo.performClick()
        assertEquals(View.GONE, admin.visibility)
        logo.performClick()
        assertEquals(View.VISIBLE, admin.visibility)
    }

    @Test fun theNewUserButtonIsAlwaysThere() {
        assertEquals(View.VISIBLE, open().findViewById<View>(R.id.btnNewUser).visibility)
    }
}
