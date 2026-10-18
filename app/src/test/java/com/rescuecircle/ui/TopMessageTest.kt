package com.rescuecircle.ui

import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class TopMessageTest {

    @Test fun showTopMessageShowsTheTextInASnackbarWithAnOkAction() {
        val activity = Robolectric.buildActivity(HotlinesActivity::class.java).setup().get()
        activity.showTopMessage("Could not open dialer")
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()   // the snackbar is attached on the looper
        val content = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
        fun texts(v: android.view.View, out: MutableList<String>) {
            if (v is TextView) out.add(v.text.toString())
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        }
        val all = mutableListOf<String>().also { texts(content.rootView, it) }
        assertTrue("saw $all", "Could not open dialer" in all)
        assertEquals(true, "OK" in all)
    }
}
