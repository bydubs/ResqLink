package com.rescuecircle.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SosInboxTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val now = System.currentTimeMillis()
    private fun code(name: String, minutesAgo: Int) = SosCode.Decoded(name, 14.5642, 121.0508, now - minutesAgo * 60_000L)

    @Test fun theSameSosTextedTwiceIsOneEntryAndNewestComesFirst() {
        SosInbox.remove(context, code("AMIE", 5)); SosInbox.remove(context, code("BYRON", 1))
        SosInbox.add(context, code("AMIE", 5)); SosInbox.add(context, code("AMIE", 5)); SosInbox.add(context, code("BYRON", 1))
        assertEquals(listOf("BYRON", "AMIE"), SosInbox.all(context).map { it.name })
    }

    @Test fun removingOneKeepsTheOthersAndOldOnesAreDropped() {
        SosInbox.add(context, code("AMIE", 5)); SosInbox.add(context, code("OLD", 25 * 60))
        assertEquals(listOf("AMIE"), SosInbox.all(context).map { it.name })
        SosInbox.remove(context, code("AMIE", 5))
        assertEquals(emptyList<String>(), SosInbox.all(context).map { it.name })
    }
}
