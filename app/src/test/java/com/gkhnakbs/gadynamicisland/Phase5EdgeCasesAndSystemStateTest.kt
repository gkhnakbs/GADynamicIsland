package com.gkhnakbs.gadynamicisland

import android.content.res.Configuration
import android.view.Surface
import android.view.accessibility.AccessibilityWindowInfo
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.media.IslandMediaControllerManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandSystemStatePolicy
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProbe
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5EdgeCasesAndSystemStateTest {

    private fun newOrchestrator(showIdlePill: Boolean = true): IslandEventOrchestrator {
        return IslandEventOrchestrator(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            initialShowIdlePill = showIdlePill
        )
    }

    @Test
    fun `landscape and upside-down bottom-cutout force hide and clear stale non-ringing expansion`() {
        assertTrue(
            IslandSystemStatePolicy.shouldForceHideForDisplay(
                orientation = Configuration.ORIENTATION_LANDSCAPE,
                rotation = Surface.ROTATION_90,
                hasTopCutout = false,
                hasBottomCutout = false
            )
        )
        assertTrue(
            IslandSystemStatePolicy.shouldForceHideForDisplay(
                orientation = Configuration.ORIENTATION_PORTRAIT,
                rotation = Surface.ROTATION_270,
                hasTopCutout = false,
                hasBottomCutout = false
            )
        )
        assertTrue(
            IslandSystemStatePolicy.shouldForceHideForDisplay(
                orientation = Configuration.ORIENTATION_PORTRAIT,
                rotation = Surface.ROTATION_180,
                hasTopCutout = false,
                hasBottomCutout = true
            )
        )
        assertFalse(
            IslandSystemStatePolicy.shouldForceHideForDisplay(
                orientation = Configuration.ORIENTATION_PORTRAIT,
                rotation = Surface.ROTATION_0,
                hasTopCutout = true,
                hasBottomCutout = false
            )
        )
        assertFalse(
            IslandSystemStatePolicy.shouldForceHideForDisplay(
                orientation = Configuration.ORIENTATION_PORTRAIT,
                rotation = Surface.ROTATION_180,
                hasTopCutout = true,
                hasBottomCutout = false
            )
        )

        val orch = newOrchestrator()
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orch.updateMedia(media)
        orch.expandPayload(media.id)
        assertTrue(orch.uiState.value is IslandUiState.Expanded)

        orch.setSystemForceHidden(true)
        assertEquals(IslandUiState.Hidden, orch.uiState.value)
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orch.windowBoundsProfile.value)

        // Returning to portrait must restore Compact, NOT a stale Expanded card
        orch.setSystemForceHidden(false)
        assertTrue(orch.uiState.value is IslandUiState.Compact)
    }

    @Test
    fun `fullscreen hides normal states ignores PiP and narrow popups and allows ringing call`() {
        val displayW = 1080
        val displayH = 2340
        val density = 2.625f
        val statusBarH = 98

        // Normal portrait app + status bar -> not fullscreen
        val normalEval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = false,
            windows = listOf(
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_SYSTEM, 0, 0, displayW, statusBarH),
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_APPLICATION, 0, 0, displayW, displayH)
            )
        )
        assertFalse(normalEval.isFullscreen)
        assertFalse(normalEval.isNotificationShadeExpanded)
        assertFalse(normalEval.isImeVisible)

        // Fullscreen app (no status bar) -> fullscreen = true
        val fsEval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = false,
            windows = listOf(
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_APPLICATION, 0, 0, displayW, displayH)
            )
        )
        assertTrue(fsEval.isFullscreen)

        // PiP or narrow popup without status bar must NOT trigger fullscreen
        val pipEval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = false,
            windows = listOf(
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_APPLICATION, 0, 0, displayW, displayH, isPictureInPicture = true),
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_APPLICATION, 200, 0, 700, displayH)
            )
        )
        assertFalse(pipEval.isFullscreen)

        // Orchestrator: fullscreen hides Media/Idle, allows ringing IncomingCall to break through
        val orch = newOrchestrator()
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orch.updateMedia(media)
        orch.expandPayload(media.id)
        orch.setFullscreenHidden(true)
        assertEquals(IslandUiState.Hidden, orch.uiState.value)

        val ringing = IslandPayload.IncomingCall(
            id = "call_ring",
            callerName = "Ayşe",
            appName = "Telefon",
            isOngoing = false,
            autoExpandOnArrival = true
        )
        orch.updateCall(ringing)
        val duringFsCall = orch.uiState.value
        assertTrue(duringFsCall is IslandUiState.Expanded && duringFsCall.payload.id == ringing.id)

        // Call ends -> back to Hidden while fullscreen remains active
        orch.updateCall(null)
        assertEquals(IslandUiState.Hidden, orch.uiState.value)

        // Exit fullscreen -> Media restored as Compact (stale expansion cleared)
        orch.setFullscreenHidden(false)
        assertTrue(orch.uiState.value is IslandUiState.Compact)
    }

    @Test
    fun `lock screen hides idle pill and private payloads while allowing calls media timer and hw alerts`() {
        val orch = newOrchestrator(showIdlePill = true)
        assertEquals(IslandUiState.Idle, orch.uiState.value)

        orch.setKeyguardLocked(true)
        assertEquals(IslandUiState.Hidden, orch.uiState.value)

        // OTP & Navigation & Delivery & NotchShelf suppressed on lock screen
        val otp = IslandPayload.TransientSystemAlert(
            id = "sms_otp_1",
            title = "Banka",
            subtitle = "Kod",
            badgeText = "123456",
            copyableText = "123456",
            durationMillis = 5000L
        )
        val nav = IslandPayload.Navigation(id = "n1", maneuverDistance = "100 m", instruction = "Sağa dön")
        val delivery = IslandPayload.Delivery(id = "d1", title = "Sipariş", statusText = "Yolda", shortEtaText = "5 dk", progressFraction = 0.7f)
        val shelf = IslandPayload.NotchShelf(id = "s1", itemsCount = 1, latestLabel = "Dosya", isDragOverActive = true)
        orch.updateNavigation(nav)
        orch.updateDelivery(delivery)
        orch.updateShelf(shelf)
        orch.postTransientAlert(otp)
        assertEquals(IslandUiState.Hidden, orch.uiState.value)

        // Hardware alert (charging) allowed on lock screen
        val charge = IslandPayload.TransientSystemAlert(
            id = "hw_charge_1",
            title = "Şarj Oluyor",
            subtitle = "80%",
            badgeText = "80%",
            batteryPercent = 80,
            durationMillis = 5000L
        )
        orch.postTransientAlert(charge)
        assertTrue((orch.uiState.value as? IslandUiState.Compact)?.payload?.id == charge.id)

        // Clear hardware alert -> Media & Timer allowed on lock screen
        orch.clearTransientAlertIf { it.id == charge.id }
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        val timer = IslandPayload.Timer(id = "t1", label = "Odak", targetEpochMillis = 999999L)
        orch.updateMedia(media)
        orch.updateTimer(timer)
        assertTrue(orch.uiState.value is IslandUiState.Split)

        // IncomingCall allowed on lock screen
        val call = IslandPayload.IncomingCall(id = "c1", callerName = "Ali", appName = "Telefon", isOngoing = false, autoExpandOnArrival = true)
        orch.updateCall(call)
        assertTrue((orch.uiState.value as? IslandUiState.Expanded)?.payload?.id == call.id)

        // Non-ringing expanded card collapses when device locks
        orch.updateCall(null)
        orch.setKeyguardLocked(false)
        orch.expandPayload(media.id)
        assertTrue(orch.uiState.value is IslandUiState.Expanded)
        orch.setKeyguardLocked(true)
        assertTrue(orch.uiState.value is IslandUiState.Split)
    }

    @Test
    fun `IME ignores stub windows and collapses only non-focusable non-ringing expanded cards`() {
        val displayW = 1080
        val displayH = 2340
        val density = 2.625f
        val statusBarH = 98

        // Stub IME (< 80dp = < 210px) ignored
        val stubEval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = false,
            windows = listOf(
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_SYSTEM, 0, 0, displayW, statusBarH),
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 0, displayH - 100, displayW, displayH)
            )
        )
        assertFalse(stubEval.isImeVisible)

        // Full IME (>= 80dp) detected
        val fullImeEval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = false,
            windows = listOf(
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_SYSTEM, 0, 0, displayW, statusBarH),
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 0, displayH - 800, displayW, displayH)
            )
        )
        assertTrue(fullImeEval.isImeVisible)

        val orch = newOrchestrator()
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orch.updateMedia(media)
        orch.expandPayload(media.id, requiresKeyboardFocus = false)
        orch.setImeVisible(true)
        assertTrue(orch.uiState.value is IslandUiState.Compact)

        // Focusable expanded card stays expanded
        orch.setImeVisible(false)
        orch.expandPayload(media.id, requiresKeyboardFocus = true)
        orch.setImeVisible(true)
        assertTrue(orch.uiState.value is IslandUiState.Expanded)

        // Ringing call stays expanded on IME appear
        orch.setImeVisible(false)
        val ringing = IslandPayload.IncomingCall(id = "c1", callerName = "Ali", appName = "Telefon", isOngoing = false, autoExpandOnArrival = true)
        orch.updateCall(ringing)
        orch.setImeVisible(true)
        assertTrue((orch.uiState.value as? IslandUiState.Expanded)?.payload?.id == ringing.id)

        // Compact OTP stays visible while IME is open
        orch.updateCall(null)
        val otp = IslandPayload.TransientSystemAlert(
            id = "sms_otp_2",
            title = "Banka",
            subtitle = "Kod",
            badgeText = "991122",
            copyableText = "991122",
            durationMillis = 5000L
        )
        orch.postTransientAlert(otp)
        assertTrue((orch.uiState.value as? IslandUiState.Compact)?.payload?.id == otp.id)
    }

    @Test
    fun `notification shade hides normal and ongoing calls allows ringing call and avoids lockscreen conflict`() {
        val displayW = 1080
        val displayH = 2340
        val density = 2.625f
        val statusBarH = 98

        // Unlocked full-screen TYPE_SYSTEM overlay -> notification shade expanded
        val shadeEval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = false,
            windows = listOf(
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_SYSTEM, 0, 0, displayW, displayH)
            )
        )
        assertTrue(shadeEval.isNotificationShadeExpanded)
        assertFalse(shadeEval.isFullscreen)

        // Locked with same full-screen TYPE_SYSTEM overlay -> NOT shade expanded
        val lockedEval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = true,
            windows = listOf(
                WindowBoundsProbe(AccessibilityWindowInfo.TYPE_SYSTEM, 0, 0, displayW, displayH)
            )
        )
        assertFalse(lockedEval.isNotificationShadeExpanded)
        assertFalse(lockedEval.isFullscreen)

        val orch = newOrchestrator()
        val ongoing = IslandPayload.IncomingCall(id = "c_on", callerName = "Ali", appName = "Telefon", isOngoing = true, autoExpandOnArrival = false)
        orch.updateCall(ongoing)
        orch.setNotificationShadeExpanded(true)
        assertEquals(IslandUiState.Hidden, orch.uiState.value)

        val ringing = IslandPayload.IncomingCall(id = "c_ring", callerName = "Veli", appName = "Telefon", isOngoing = false, autoExpandOnArrival = true)
        orch.updateCall(ringing)
        assertTrue((orch.uiState.value as? IslandUiState.Expanded)?.payload?.id == ringing.id)

        orch.setNotificationShadeExpanded(false)
        assertTrue((orch.uiState.value as? IslandUiState.Expanded)?.payload?.id == ringing.id)
    }

    @Test
    fun `priority arbitration companion switching over preemptors and split swap reset work cleanly`() {
        val orch = newOrchestrator()
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        val nav = IslandPayload.Navigation(id = "n1", maneuverDistance = "100 m", instruction = "Sağa dön")
        val ongoingCall = IslandPayload.IncomingCall(id = "c_on", callerName = "Ali", appName = "Telefon", isOngoing = true, autoExpandOnArrival = false)

        // Ongoing call expanded + Media companion -> "Geç" switches to Media with ongoingCall as companion
        orch.updateMedia(media)
        orch.updateCall(ongoingCall)
        orch.expandPayload(ongoingCall.id)
        val expCall = orch.uiState.value as IslandUiState.Expanded
        assertEquals(ongoingCall.id, expCall.payload.id)
        assertEquals(media.id, expCall.companionPayload?.id)

        assertTrue(orch.switchToCompanionAndSwapOrder())
        val expMedia = orch.uiState.value as IslandUiState.Expanded
        assertEquals(media.id, expMedia.payload.id)
        assertEquals(ongoingCall.id, expMedia.companionPayload?.id)

        // Toggling back returns to ongoingCall
        assertTrue(orch.switchToCompanionAndSwapOrder())
        assertEquals(ongoingCall.id, (orch.uiState.value as IslandUiState.Expanded).payload.id)

        // Transient alert expanded + Media companion -> "Geç" switches to Media
        orch.updateCall(null)
        val charge = IslandPayload.TransientSystemAlert(
            id = "hw_charge_99",
            title = "Şarj",
            subtitle = "90%",
            badgeText = "90%",
            batteryPercent = 90,
            durationMillis = 5000L
        )
        orch.postTransientAlert(charge)
        orch.expandPayload(charge.id)
        assertTrue(orch.switchToCompanionAndSwapOrder())
        assertEquals(media.id, (orch.uiState.value as IslandUiState.Expanded).payload.id)
        orch.clearTransientAlertIf { it.id == charge.id }

        // Split swap resets when fewer than 2 regular tasks remain
        orch.collapseToCompact()
        orch.updateNavigation(nav)
        assertEquals(nav.id, (orch.uiState.value as IslandUiState.Split).primary.id)
        orch.swapSplitOrder()
        assertEquals(media.id, (orch.uiState.value as IslandUiState.Split).primary.id)
        orch.updateNavigation(null)
        orch.updateNavigation(nav)
        assertEquals(nav.id, (orch.uiState.value as IslandUiState.Split).primary.id)

        // Ringing call clears stale expanded card
        orch.expandPayload(media.id)
        val ringing = IslandPayload.IncomingCall(id = "c_ring2", callerName = "Ayşe", appName = "Telefon", isOngoing = false, autoExpandOnArrival = true)
        orch.updateCall(ringing)
        assertEquals(ringing.id, (orch.uiState.value as IslandUiState.Expanded).payload.id)
        orch.updateCall(null)
        assertTrue(orch.uiState.value is IslandUiState.Split)
    }

    @Test
    fun `rapid bursts respect transient urgency dedup media jitter and end deterministically`() {
        val orch = newOrchestrator()
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orch.updateMedia(media)
        orch.expandPayload(media.id)

        // Hint never clobbers an expanded card
        val hint = IslandPayload.TransientSystemAlert(
            id = "hint_long_press_expand",
            title = "İpucu",
            subtitle = "Basılı tutun",
            badgeText = "İpucu",
            durationMillis = 2000L
        )
        orch.postTransientAlert(hint)
        assertEquals(media.id, (orch.uiState.value as IslandUiState.Expanded).payload.id)

        // High urgency OTP accepted, lower urgency standard alert rejected
        val otp = IslandPayload.TransientSystemAlert(
            id = "sms_otp_10",
            title = "Banka",
            subtitle = "Kod",
            badgeText = "554433",
            copyableText = "554433",
            durationMillis = 5000L
        )
        val generic = IslandPayload.TransientSystemAlert(
            id = "gen_1",
            title = "Info",
            subtitle = "Msg",
            badgeText = "Info",
            durationMillis = 2000L
        )
        orch.postTransientAlert(otp)
        assertEquals(otp.id, (orch.uiState.value as IslandUiState.Compact).payload.id)
        orch.postTransientAlert(generic)
        assertEquals(otp.id, (orch.uiState.value as IslandUiState.Compact).payload.id)

        // Equal urgency charge alert replaces OTP and clears stale OTP expansion
        orch.expandPayload(otp.id)
        val charge = IslandPayload.TransientSystemAlert(
            id = "hw_charge_10",
            title = "Şarj",
            subtitle = "50%",
            badgeText = "50%",
            batteryPercent = 50,
            durationMillis = 5000L
        )
        orch.postTransientAlert(charge)
        assertTrue(orch.uiState.value is IslandUiState.Compact)
        assertEquals(charge.id, (orch.uiState.value as IslandUiState.Compact).payload.id)

        // Media burst dedup ignores jitter <= 500ms, accepts > 500ms or metadata change
        val mBase = IslandPayload.Media(
            id = "m_dedup",
            trackTitle = "Track",
            artistName = "Artist",
            isPlaying = true,
            anchorPositionMs = 10_000L,
            timelineAnchorRealtimeMs = 100_000L,
            durationMs = 180_000L
        )
        val mSmallJitter = mBase.copy(anchorPositionMs = 11_200L, timelineAnchorRealtimeMs = 101_000L) // +200ms drift
        val mSeek = mBase.copy(anchorPositionMs = 15_000L, timelineAnchorRealtimeMs = 101_000L)
        assertTrue(IslandMediaControllerManager.isEffectivelySameMediaPayload(mBase, mSmallJitter))
        assertFalse(IslandMediaControllerManager.isEffectivelySameMediaPayload(mBase, mSeek))
        assertFalse(IslandMediaControllerManager.isEffectivelySameMediaPayload(null, mBase))

        // 100-iteration interleaved burst ends deterministically
        orch.clearAll()
        val nav = IslandPayload.Navigation(id = "n_burst", maneuverDistance = "50 m", instruction = "Düz")
        val timer = IslandPayload.Timer(id = "t_burst", label = "Odak", targetEpochMillis = 999999L)
        repeat(100) { i ->
            when (i % 5) {
                0 -> orch.updateMedia(media.copy(anchorPositionMs = i * 1000L))
                1 -> orch.updateNavigation(if (i % 2 == 0) nav else null)
                2 -> orch.updateTimer(if (i % 3 == 0) timer else null)
                3 -> orch.setImeVisible(i % 2 == 0)
                else -> orch.setNotificationShadeExpanded(i % 4 == 0)
            }
        }
        orch.setImeVisible(false)
        orch.setNotificationShadeExpanded(false)
        orch.updateNavigation(null)
        orch.updateTimer(null)
        val finalState = orch.uiState.value
        assertNotNull(finalState)
        assertTrue("Expected Compact media after burst settle, got $finalState", finalState is IslandUiState.Compact)
        assertEquals(media.id, (finalState as IslandUiState.Compact).payload.id)
        assertNull(orch.currentCall)
    }

    @Test
    fun `zero-jump window width keeps centered lens exact and widens only for off-center cutout`() {
        assertEquals(600, IslandWindowController.resolveZeroJumpWindowWidthPx(contentWidthPx = 600, cutoutCenterX = 0, screenWidthPx = 1080))
        assertEquals(680, IslandWindowController.resolveZeroJumpWindowWidthPx(contentWidthPx = 600, cutoutCenterX = 40, screenWidthPx = 1080))
        assertEquals(1080, IslandWindowController.resolveZeroJumpWindowWidthPx(contentWidthPx = 1000, cutoutCenterX = 120, screenWidthPx = 1080))
    }
}
