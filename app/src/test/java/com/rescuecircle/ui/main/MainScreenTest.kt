package com.rescuecircle.ui.main

import com.rescuecircle.model.SosStatus
import com.rescuecircle.model.SyncStatus
import com.rescuecircle.ui.main.StatusCard.Icon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenTest {

    private fun sync(sos: Int = 0, reports: Int = 0, online: Boolean = true, failed: Boolean = false, retry: Long? = null) =
        SyncStatus(sos, reports, online, failed, retry)

    // ── StatusCard ──────────────────────────────────────────────────────────

    @Test fun allClearByDefault() {
        val c = StatusCard.from(sync(), emergencyMode = false, responder = null)
        assertEquals(StatusCard.GREEN, c.colorArgb); assertEquals("All Clear", c.headline); assertEquals(Icon.CHECK, c.icon)
        assertEquals("Last updated: just now", c.subtitle)
    }

    @Test fun emergencyModeShowsSosActive() {
        val c = StatusCard.from(sync(), emergencyMode = true, responder = null)
        assertEquals(StatusCard.RED, c.colorArgb); assertEquals("SOS Active", c.headline); assertEquals(Icon.ALERT, c.icon)
        assertEquals("Emergency mode is ON — stay safe", c.subtitle)
    }

    @Test fun anSosNotYetSentIsAmberAndSaysSoEvenInEmergencyMode() {
        val c = StatusCard.from(sync(sos = 1, online = false), emergencyMode = true, responder = null)
        assertEquals(StatusCard.AMBER, c.colorArgb)
        assertEquals("SOS Not Sent Yet", c.headline)
        assertTrue(c.subtitle.contains("will send when you're online"))
    }

    @Test fun anSosBeingUploadedSaysSending() {
        assertEquals("Sending SOS…", StatusCard.from(sync(sos = 1), true, null).headline)
    }

    @Test fun aResponderOnTheWayBeatsEverythingElse() {
        val c = StatusCard.from(sync(sos = 1, online = false), emergencyMode = true, responder = StatusCard.Responder("BFP Unit 3", "14.5995, 120.9842"))
        assertEquals(StatusCard.BLUE, c.colorArgb); assertEquals("Incoming Responder", c.headline); assertEquals(Icon.DIRECTIONS, c.icon)
        assertEquals("BFP Unit 3 · 14.5995, 120.9842", c.subtitle)
    }

    @Test fun aResponderWithNoPositionShowsJustTheName() {
        assertEquals("BFP Unit 3", StatusCard.from(sync(), true, StatusCard.Responder("BFP Unit 3", "")).subtitle)
    }

    @Test fun aWaitingReportIsMentionedButDoesNotChangeTheCard() {
        val c = StatusCard.from(sync(reports = 2, online = false), emergencyMode = false, responder = null)
        assertEquals(StatusCard.GREEN, c.colorArgb); assertEquals("All Clear", c.headline)
        assertTrue(c.subtitle, c.subtitle.startsWith("2 reports waiting"))
    }

    @Test fun aWaitingReportDoesNotHideEmergencyMode() {
        assertEquals("SOS Active", StatusCard.from(sync(reports = 1), emergencyMode = true, responder = null).headline)
    }

    // ── SosStatusReaction ───────────────────────────────────────────────────

    @Test fun aResponderIsShownWithTheirPosition() {
        val a = SosStatusReaction.of(SosStatus.Responding("Unit 3", 14.5995, 120.9842), false)
        a as SosStatusReaction.Action.ShowResponder
        assertEquals("Unit 3", a.responder.name); assertEquals("14.5995, 120.9842", a.responder.location)
    }

    @Test fun aResponderWithoutAPositionHasNoLocationText() {
        val a = SosStatusReaction.of(SosStatus.Responding("Unit 3", null, null), false) as SosStatusReaction.Action.ShowResponder
        assertEquals("", a.responder.location)
    }

    @Test fun aPendingRequestTurnsEmergencyModeOn() {
        assertTrue(SosStatusReaction.of(SosStatus.Pending, false) is SosStatusReaction.Action.EmergencyOn)
    }

    @Test fun nothingOpenOnTheServerClearsEverythingWhenNothingIsQueued() {
        assertTrue(SosStatusReaction.of(SosStatus.AllClear, hasPendingSos = false) is SosStatusReaction.Action.AllClear)
    }

    @Test fun nothingOpenOnTheServerDoesNotClearAnSosStillInTheOfflineQueue() {
        assertTrue(SosStatusReaction.of(SosStatus.AllClear, hasPendingSos = true) is SosStatusReaction.Action.KeepPending)
    }

    // ── SosTrail ────────────────────────────────────────────────────────────

    @Test fun trailStartsAtThePressPoint() {
        val t = SosTrail()
        assertFalse(t.active)
        t.start(14.5, 121.0)
        assertTrue(t.active); assertEquals(listOf(14.5 to 121.0), t.points)
    }

    @Test fun smallMovementsAreNotRecorded() {
        val t = SosTrail(minMoveM = 10.0); t.start(14.5, 121.0)
        assertFalse(t.add(14.50005, 121.0))                      // ~5.6 m
        assertEquals(1, t.points.size)
    }

    @Test fun movementOfTenMetresOrMoreExtendsTheTrail() {
        val t = SosTrail(10.0); t.start(14.5, 121.0)
        assertTrue(t.add(14.5002, 121.0))                        // ~22 m
        assertTrue(t.add(14.5004, 121.0))
        assertEquals(3, t.points.size)
    }

    @Test fun aFixJumpingByNoMoreThanItsOwnErrorIsNotWalking() {
        val t = SosTrail(10.0); t.start(14.5, 121.0)
        assertFalse(t.add(14.5002, 121.0, 25f))                  // ~22 m on a ±25 m fix: noise, not a step
        assertTrue(t.add(14.5004, 121.0, 25f))                   // ~44 m: further than the error, so it is a step
    }

    @Test fun movementIsMeasuredFromTheLastRecordedPoint() {
        val t = SosTrail(10.0); t.start(14.5, 121.0)
        assertFalse(t.add(14.50007, 121.0))                      // ~7.8 m from the start
        assertTrue(t.add(14.50013, 121.0))                       // ~14.5 m from the start: now recorded
    }

    @Test fun nothingIsRecordedBeforeAnSosStartsOrAfterItClears() {
        val t = SosTrail()
        assertFalse(t.add(14.5, 121.0))
        t.start(14.5, 121.0); t.clear()
        assertFalse(t.active); assertFalse(t.add(14.6, 121.0))
    }

    @Test fun aJumpOfTheFixBreaksTheLineInsteadOfJoiningAcrossIt() {
        val t = SosTrail(10.0, 200.0); t.start(14.5, 121.0)
        t.add(14.5002, 121.0); t.add(14.5004, 121.0)            // walking, ~22 m steps
        t.add(14.52, 121.0)                                     // a ~2 km jump
        t.add(14.5202, 121.0)
        assertEquals(listOf(3, 2), t.segments.map { it.size })
        assertEquals(5, t.points.size)                          // nothing is thrown away
    }

    @Test fun aNewSosForgetsTheOldTrail() {
        val t = SosTrail(); t.start(14.5, 121.0); t.add(14.51, 121.0)
        t.start(14.6, 121.1)
        assertEquals(listOf(14.6 to 121.1), t.points)
    }

    // ── MyMarkerStyle ───────────────────────────────────────────────────────

    @Test fun markerStyleFollowsTheSourceOfThePosition() {
        assertEquals(1.0f, MyMarkerStyle.of("GPS+Network", 8.4f, "Juan").alpha, 0f)
        assertEquals("You ⭐ GPS+Network (±8m) — Juan", MyMarkerStyle.of("GPS+Network", 8.4f, "Juan").title)
        assertEquals(0.95f, MyMarkerStyle.of("GPS-Offline", 5f, "Juan").alpha, 0f)
        assertEquals(0.8f, MyMarkerStyle.of("Network", 40f, "Juan").alpha, 0f)
        assertEquals("You (±12m) — Juan", MyMarkerStyle.of("", 12f, "Juan").title)
        assertEquals(0.6f, MyMarkerStyle.of("whatever", 12f, "Juan").alpha, 0f)
    }

    // ── PermissionPlan ──────────────────────────────────────────────────────

    @Test fun locationAndSmsAreAlwaysRequired() {
        val r = PermissionPlan.required(28)
        assertEquals(setOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.SEND_SMS", "android.permission.RECEIVE_SMS"), r.toSet())
    }

    @Test fun notificationsAreRequiredFromAndroid13() {
        assertFalse("android.permission.POST_NOTIFICATIONS" in PermissionPlan.required(32))
        assertTrue("android.permission.POST_NOTIFICATIONS" in PermissionPlan.required(33))
    }

    @Test fun onlyWhatIsMissingIsAskedFor() {
        val granted = setOf("android.permission.ACCESS_FINE_LOCATION")
        assertEquals(listOf("android.permission.SEND_SMS", "android.permission.RECEIVE_SMS"),
            PermissionPlan.missing(30) { it in granted })
        assertTrue(PermissionPlan.missing(30) { true }.isEmpty())
    }

    @Test fun backgroundLocationIsAskedForFromAndroid10WhenNotYetGranted() {
        assertFalse(PermissionPlan.needsBackgroundLocation(28, false))
        assertTrue(PermissionPlan.needsBackgroundLocation(29, false))
        assertFalse(PermissionPlan.needsBackgroundLocation(34, true))
    }

    // ── SosHold ─────────────────────────────────────────────────────────────

    @Test fun whileAnSosWaitsThePinStaysAtThePressPointAndTheCircleWidensWithTheWalk() {
        val spot = 14.5 to 121.0
        val moved = SosHold.pin(spot, 14.50027, 121.0, 8f, hold = true)        // ~30 m north
        assertEquals(14.5, moved.lat, 0.0); assertEquals(121.0, moved.lon, 0.0)
        assertEquals(30.0, moved.radiusM, 1.5)
        assertEquals(10.0, SosHold.pin(spot, 14.50003, 121.0, 10f, hold = true).radiusM, 0.0)   // barely moved: its own accuracy
    }

    @Test fun otherwiseThePinFollowsTheLiveFix() {
        val p = SosHold.pin(14.5 to 121.0, 14.6, 121.1, 12f, hold = false)
        assertEquals(14.6, p.lat, 0.0); assertEquals(12.0, p.radiusM, 0.0)
        assertEquals(14.6, SosHold.pin(null, 14.6, 121.1, 12f, hold = true).lat, 0.0)   // no SOS point to hold
    }

    @Test fun theDotGlidesOverAStepButJumpsOverAFirstFixOrALongJump() {
        assertTrue(Glide.shouldGlide(8.0))
        assertFalse(Glide.shouldGlide(0.0))      // already there
        assertFalse(Glide.shouldGlide(400.0))    // a fix that was lost and found: do not slide across the map
    }

    @Test fun aResponderOnSceneAndAResolvedSosGetTheirOwnCards() {
        val sync = SyncStatus(1, 0, online = false)
        val here = StatusCard.from(sync, true, StatusCard.Responder("Byron", "", com.rescuecircle.utils.ResponderText.Stage.ARRIVED))
        assertEquals("Responder On Scene", here.headline); assertEquals("Byron is at your location", here.subtitle)
        val done = StatusCard.from(sync, true, StatusCard.Responder("Byron", "", com.rescuecircle.utils.ResponderText.Stage.DONE))
        assertEquals("SOS Resolved", done.headline); assertEquals(StatusCard.GREEN, done.colorArgb)
        assertTrue(done.subtitle.startsWith("Completed by Byron"))
        val unnamed = StatusCard.from(sync, true, StatusCard.Responder(StatusCard.A_RESPONDER, "", com.rescuecircle.utils.ResponderText.Stage.DONE))
        assertTrue(unnamed.subtitle.startsWith("Completed ·"))
    }
}
