package com.rescuecircle.ui.admin

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rescuecircle.model.Verification
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class CcVerifyReasonsTest {
    private val reasons = CcVerifyActivity.REASONS

    @Test fun everyAnswerButConfirmedHasItsOwnSixDistinctReasons() {
        assertEquals(setOf(Verification.FALSE_ALARM, Verification.UNREACHABLE, Verification.WRONG_NUMBER), reasons.keys)
        reasons.values.forEach { (_, list) -> assertEquals(6, list.distinct().size) }   // one per chip
        val all = reasons.values.flatMap { it.second }.filter { it != "Other" }
        assertEquals(all.size, all.distinct().size)   // no reason is shared between two answers
    }
}
