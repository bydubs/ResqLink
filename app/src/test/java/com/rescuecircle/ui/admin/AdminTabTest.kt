package com.rescuecircle.ui.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdminTabTest {

    @Test fun tabsAreInBottomBarOrder() {
        assertEquals(listOf(AdminTab.HOME, AdminTab.REPORTS, AdminTab.TRACKING, AdminTab.SETTINGS),
            AdminTab.entries.toList())
    }

    @Test fun everyTabHasItsOwnScreenAndMenuId() {
        assertEquals(4, AdminTab.entries.map { it.screen }.toSet().size)
        assertEquals(4, AdminTab.entries.map { it.menuId }.toSet().size)
    }

    @Test fun fromMenuIdFindsTheTabOrNothing() {
        AdminTab.entries.forEach { assertEquals(it, AdminTab.fromMenuId(it.menuId)) }
        assertNull(AdminTab.fromMenuId(-1))
    }
}
