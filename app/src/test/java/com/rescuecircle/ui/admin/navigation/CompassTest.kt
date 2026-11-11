package com.rescuecircle.ui.admin.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class CompassTest {
    @Test fun blendTakesTheShortWayRoundTheCircle() {
        assertEquals(355.0, blendAngle(350.0, 10.0, 0.25), 1e-9)   // 350 to 10 is 20 degrees clockwise, a quarter is 5
        assertEquals(5.0, blendAngle(10.0, 350.0, 0.25), 1e-9)     // and 20 degrees back the other way
        assertEquals(90.0, blendAngle(0.0, 90.0, 1.0), 1e-9)
    }
}
