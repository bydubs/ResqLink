package com.rescuecircle.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstFixTest {
    @Test fun centersOnTheFirstRealPosition() = assertTrue(FirstFix().shouldCenter(14.55, 121.05))

    @Test fun laterPositionsOnlyMoveThePin() {
        val f = FirstFix()
        assertTrue(f.shouldCenter(14.55, 121.05))
        assertFalse(f.shouldCenter(14.56, 121.06))
        assertFalse(f.shouldCenter(14.55, 121.05))
    }

    @Test fun aNoFixReadingIsIgnoredAndDoesNotUseUpTheCentering() {
        val f = FirstFix()
        assertFalse(f.shouldCenter(0.0, 0.0))
        assertTrue(f.shouldCenter(14.55, 121.05))
    }

    @Test fun aSingleZeroCoordinateIsStillARealPosition() = assertTrue(FirstFix().shouldCenter(0.0, 121.05))
}
