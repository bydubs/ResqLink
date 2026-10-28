package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountInfoTest {

    @Test fun approvedAdmin() {
        val info = AccountInfo.admin(approved = true)
        assertTrue(info.isAdmin); assertTrue(info.adminApproved); assertFalse(info.hasUserProfile)
    }

    @Test fun pendingAdmin() {
        val info = AccountInfo.admin(approved = false)
        assertTrue(info.isAdmin); assertFalse(info.adminApproved)
    }

    @Test fun onlyAnUnapprovedAdminIsAwaitingApproval() {
        assertTrue(AccountInfo.admin(approved = false).awaitingApproval)
        assertFalse(AccountInfo.admin(approved = true).awaitingApproval)
        assertFalse(AccountInfo.user(hasProfile = true, hasFullName = true).awaitingApproval)
    }

    @Test fun aCommandCenterAccountIsItsOwnKindButSignsInAsAnAdmin() {
        val cmd = AccountInfo.commandCenter(approved = true)
        assertTrue(cmd.isCommandCenter); assertTrue(cmd.isAdmin); assertTrue(cmd.adminApproved)
        assertTrue(AccountInfo.commandCenter(approved = false).awaitingApproval)
        assertFalse(AccountInfo.admin(approved = true).isCommandCenter)
    }

    @Test fun theAssignedBarangayComesFromTheAdminDocument() {
        assertEquals("San Pedro", AccountInfo.admin(approved = true, barangay = "San Pedro").barangay)
        assertEquals(null, AccountInfo.admin(approved = true, barangay = "").barangay)   // a blank barangay is none
    }

    @Test fun anAdminSummarySaysWhereItStands() {
        assertEquals("Waiting for approval", AdminSummary("a", "Ana", "", false, null).status)
        assertEquals("San Roque", AdminSummary("a", "Ana", "", true, "San Roque").status)
        assertEquals("No barangay yet", AdminSummary("a", "Ana", "", true, null).status)
    }

    @Test fun userWithCompletedProfile() {
        val info = AccountInfo.user(hasProfile = true, hasFullName = true)
        assertFalse(info.isAdmin); assertTrue(info.hasUserProfile); assertTrue(info.hasFullName)
    }

    @Test fun userWithoutProfileNeverHasAFullName() {
        assertEquals(AccountInfo(false, false, false, false), AccountInfo.user(hasProfile = false, hasFullName = true))
    }

    @Test fun userWithProfileButNoFullName() {
        val info = AccountInfo.user(hasProfile = true, hasFullName = false)
        assertTrue(info.hasUserProfile); assertFalse(info.hasFullName)
    }
}
