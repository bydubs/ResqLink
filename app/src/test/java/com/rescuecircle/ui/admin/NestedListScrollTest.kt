package com.rescuecircle.ui.admin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NestedListScrollTest {

    @Test fun draggingDownTakesTheDragWhileTheListCanStillScrollUp() {
        assertTrue(listShouldTakeDrag(dy = 12f, canScrollUp = true, canScrollDown = true))
        assertFalse(listShouldTakeDrag(dy = 12f, canScrollUp = false, canScrollDown = true))   // at the top
    }

    @Test fun draggingUpTakesTheDragWhileTheListCanStillScrollDown() {
        assertTrue(listShouldTakeDrag(dy = -12f, canScrollUp = true, canScrollDown = true))
        assertFalse(listShouldTakeDrag(dy = -12f, canScrollUp = true, canScrollDown = false))  // at the bottom
    }

    @Test fun aListThatCannotScrollNeverTakesTheDrag() {
        assertFalse(listShouldTakeDrag(dy = 5f, canScrollUp = false, canScrollDown = false))
        assertFalse(listShouldTakeDrag(dy = -5f, canScrollUp = false, canScrollDown = false))
        assertFalse(listShouldTakeDrag(dy = 0f, canScrollUp = false, canScrollDown = false))
    }

    @Test fun theFirstTouchClaimsTheDragIfTheListCanScrollAtAll() {
        assertTrue(listShouldTakeDrag(dy = 0f, canScrollUp = false, canScrollDown = true))
        assertTrue(listShouldTakeDrag(dy = 0f, canScrollUp = true, canScrollDown = false))
    }
}
