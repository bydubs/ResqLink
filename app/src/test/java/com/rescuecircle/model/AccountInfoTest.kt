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

    @Test fun theCommandCenterRoleAndAssignedBarangayComeFromTheAdminDocument() {
        val cmd = AccountInfo.admin(approved = true, role = "command_center", barangay = "")
        assertTrue(cmd.isCommandCenter); assertEquals(null, cmd.barangay)            // a blank barangay is none
        val plain = AccountInfo.admin(approved = true, role = "admin", barangay = "San Pedro")
        assertFalse(plain.isCommandCenter); assertEquals("San Pedro", plain.barangay)
        assertFalse(AccountInfo.admin(approved = true).isCommandCenter)
    }

    @Test fun anAdminSummarySaysWhereItStands() {
        assertEquals("Waiting for approval", AdminSummary("a", "Ana", "", false, false, null).status)
        assertEquals("Command Center", AdminSummary("a", "Ana", "", true, true, null).status)
        assertEquals("San Roque", AdminSummary("a", "Ana", "", true, false, "San Roque").status)
        assertEquals("No barangay yet", AdminSummary("a", "Ana", "", true, false, null).status)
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
