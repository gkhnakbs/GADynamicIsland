package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandAccessibilitySemantics
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandGestureKinematics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Phase4GesturesHapticsAccessibilityTest {

    @Test
    fun `applyRubberBand is exact 1to1 inside limit and strictly bounded with monotonic damping past limit`() {
        val limit = 44f
        val maxOver = 16f

        // Exact 1:1 inside linearLimit
        assertEquals(0f, IslandGestureKinematics.applyRubberBand(0f, limit, maxOver), 0.001f)
        assertEquals(20f, IslandGestureKinematics.applyRubberBand(20f, limit, maxOver), 0.001f)
        assertEquals(-44f, IslandGestureKinematics.applyRubberBand(-44f, limit, maxOver), 0.001f)

        // Past limit: monotonic, damped, strictly less than limit + maxOver
        val y1 = IslandGestureKinematics.applyRubberBand(60f, limit, maxOver)
        val y2 = IslandGestureKinematics.applyRubberBand(120f, limit, maxOver)
        val y3 = IslandGestureKinematics.applyRubberBand(500f, limit, maxOver)
        assertTrue(y1 > limit && y1 < limit + maxOver)
        assertTrue(y2 > y1 && y2 < limit + maxOver)
        assertTrue(y3 > y2 && y3 < limit + maxOver)

        // Symmetric for negative values
        assertEquals(-y2, IslandGestureKinematics.applyRubberBand(-120f, limit, maxOver), 0.001f)

        // Zero maxOvershoot clamps cleanly at linearLimit
        assertEquals(limit, IslandGestureKinematics.applyRubberBand(100f, limit, 0f), 0.001f)
        assertEquals(-limit, IslandGestureKinematics.applyRubberBand(-100f, limit, 0f), 0.001f)
    }

    @Test
    fun `collapseUp and horizontalDismiss respect distance fling velocity min drag and sign agreement`() {
        // Collapse up
        assertTrue(IslandGestureKinematics.shouldTriggerCollapseUp(rawDeltaYDp = -40f, velocityYDpPerSec = 0f))
        assertTrue(IslandGestureKinematics.shouldTriggerCollapseUp(rawDeltaYDp = -15f, velocityYDpPerSec = -700f))
        assertFalse(IslandGestureKinematics.shouldTriggerCollapseUp(rawDeltaYDp = -8f, velocityYDpPerSec = -900f))
        assertFalse(IslandGestureKinematics.shouldTriggerCollapseUp(rawDeltaYDp = -20f, velocityYDpPerSec = -300f))
        assertFalse(IslandGestureKinematics.shouldTriggerCollapseUp(rawDeltaYDp = 45f, velocityYDpPerSec = 800f))

        // Horizontal dismiss
        assertTrue(IslandGestureKinematics.shouldTriggerHorizontalDismiss(rawDeltaXDp = 56f, velocityXDpPerSec = 0f))
        assertTrue(IslandGestureKinematics.shouldTriggerHorizontalDismiss(rawDeltaXDp = -60f, velocityXDpPerSec = 0f))
        assertTrue(IslandGestureKinematics.shouldTriggerHorizontalDismiss(rawDeltaXDp = 24f, velocityXDpPerSec = 800f))
        assertTrue(IslandGestureKinematics.shouldTriggerHorizontalDismiss(rawDeltaXDp = -24f, velocityXDpPerSec = -800f))
        // Opposite sign velocity rejects fling
        assertFalse(IslandGestureKinematics.shouldTriggerHorizontalDismiss(rawDeltaXDp = 24f, velocityXDpPerSec = -900f))
        // Too little drag rejects fling
        assertFalse(IslandGestureKinematics.shouldTriggerHorizontalDismiss(rawDeltaXDp = 10f, velocityXDpPerSec = 1000f))
    }

    @Test
    fun `ThresholdHapticLatch fires once on rising edge and re-arms only below 70 percent hysteresis`() {
        val latch = IslandGestureKinematics.ThresholdHapticLatch()
        val threshold = 100f

        assertFalse(latch.evaluate(50f, threshold))
        assertTrue(latch.evaluate(100f, threshold))
        // Held above or slightly below threshold must NOT re-fire
        assertFalse(latch.evaluate(120f, threshold))
        assertFalse(latch.evaluate(75f, threshold))
        assertFalse(latch.evaluate(105f, threshold))

        // Dropping below 70% re-arms
        assertFalse(latch.evaluate(69f, threshold))
        assertTrue(latch.evaluate(102f, threshold))

        // Explicit reset re-arms
        latch.reset()
        assertTrue(latch.evaluate(100f, threshold))
    }

    @Test
    fun `velocity handoff helpers convert and clamp velocities to dp per sec`() {
        assertEquals(
            -500f,
            IslandGestureKinematics.computeDragCollapseVelocityDpPerSec(-1500f, density = 3f),
            0.001f
        )
        assertEquals(
            -2400f,
            IslandGestureKinematics.computeDragCollapseVelocityDpPerSec(-10_000f, density = 2f),
            0.001f
        )
        assertEquals(
            0f,
            IslandGestureKinematics.computeDragCollapseVelocityDpPerSec(500f, density = 2f),
            0.001f
        )

        val dismissVel = IslandGestureKinematics.computeDragDismissWidthVelocityDpPerSec(3000f, density = 3f, isRestore = false)
        assertEquals(-1000f, dismissVel, 0.001f)
        val restoreVel = IslandGestureKinematics.computeDragDismissWidthVelocityDpPerSec(-100f, density = 3f, isRestore = true)
        assertEquals(300f, restoreVel, 0.001f)

        // Non-finite (NaN / Infinity) guards
        assertEquals(0f, IslandGestureKinematics.computeDragCollapseVelocityDpPerSec(Float.NaN, 2.625f), 0.001f)
        assertEquals(0f, IslandGestureKinematics.computeDragCollapseVelocityDpPerSec(Float.NEGATIVE_INFINITY, 2.625f), 0.001f)
        assertEquals(0f, IslandGestureKinematics.computeDragCollapseVelocityDpPerSec(Float.POSITIVE_INFINITY, 2.625f), 0.001f)
        assertEquals(-300f, IslandGestureKinematics.computeDragDismissWidthVelocityDpPerSec(Float.NaN, 2.625f, isRestore = false), 0.001f)
        assertEquals(300f, IslandGestureKinematics.computeDragDismissWidthVelocityDpPerSec(Float.POSITIVE_INFINITY, 2.625f, isRestore = true), 0.001f)
    }

    @Test
    fun `orchestrator supports dismiss restore split promotion companion switching and dead-id pruning`() {
        val orchestrator = IslandEventOrchestrator(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            initialShowIdlePill = true
        )
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        val nav = IslandPayload.Navigation(id = "n1", maneuverDistance = "100 m", instruction = "Sağa dön")

        // Single activity dismiss -> Idle (restorable) -> restore -> Compact
        orchestrator.updateMedia(media)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertFalse(orchestrator.canRestoreDismissedPayload())

        assertTrue(orchestrator.dismissActivePayload())
        assertEquals(IslandUiState.Idle, orchestrator.uiState.value)
        assertTrue(orchestrator.canRestoreDismissedPayload())
        assertTrue(orchestrator.canRestoreDismissed.value)

        assertTrue(orchestrator.restoreLastDismissedPayload())
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertFalse(orchestrator.canRestoreDismissedPayload())

        // Split mode: dismiss primary (Nav) -> promotes secondary (Media) to Compact -> restore -> Split again
        orchestrator.updateNavigation(nav)
        assertTrue(orchestrator.uiState.value is IslandUiState.Split)
        assertTrue(orchestrator.dismissActivePayload())
        val afterPrimaryDismiss = orchestrator.uiState.value
        assertTrue(afterPrimaryDismiss is IslandUiState.Compact && afterPrimaryDismiss.payload.id == media.id)
        assertTrue(orchestrator.canRestoreDismissedPayload())

        assertTrue(orchestrator.restoreLastDismissedPayload())
        assertTrue(orchestrator.uiState.value is IslandUiState.Split)

        // Expanded companionPayload populated iff 2+ activities live; switchToCompanionAndSwapOrder switches & swaps
        orchestrator.expandPayload(nav.id)
        val expandedNav = orchestrator.uiState.value as IslandUiState.Expanded
        assertNotNull(expandedNav.companionPayload)
        assertEquals(media.id, expandedNav.companionPayload!!.id)

        assertTrue(orchestrator.switchToCompanionAndSwapOrder())
        val expandedMedia = orchestrator.uiState.value as IslandUiState.Expanded
        assertEquals(media.id, expandedMedia.payload.id)
        assertEquals(nav.id, expandedMedia.companionPayload?.id)

        // Collapsing now places Media as Split primary because order was swapped
        orchestrator.collapseToCompact()
        val swappedSplit = orchestrator.uiState.value as IslandUiState.Split
        assertEquals(media.id, swappedSplit.primary.id)
        assertEquals(nav.id, swappedSplit.secondary.id)

        // Dismiss Nav then remove Nav -> dismissed ID pruned, cannot restore dead activity
        orchestrator.dismissPayload(nav.id)
        assertTrue(orchestrator.canRestoreDismissedPayload())
        orchestrator.updateNavigation(null)
        assertFalse(orchestrator.canRestoreDismissedPayload())
        assertFalse(orchestrator.restoreLastDismissedPayload())

        // Single expanded activity has null companionPayload
        orchestrator.expandPayload(media.id)
        assertNull((orchestrator.uiState.value as IslandUiState.Expanded).companionPayload)
    }

    @Test
    fun `IslandAccessibilitySemantics builds non-blank Turkish descriptions for all states and payloads`() {
        val payloads = listOf(
            IslandPayload.Media(id = "m", trackTitle = "Starboy", artistName = "Weeknd", isPlaying = true),
            IslandPayload.Navigation(id = "n", maneuverDistance = "200 m", instruction = "Sağa dön", etaText = "5 dk"),
            IslandPayload.IncomingCall(id = "c", callerName = "Ali", appName = "Telefon", isOngoing = false),
            IslandPayload.Timer(id = "t", label = "Odak", targetEpochMillis = 1000L, isPaused = false),
            IslandPayload.Delivery(id = "d", title = "Sipariş", statusText = "Yolda", shortEtaText = "10 dk", progressFraction = 0.5f),
            IslandPayload.TransientSystemAlert(id = "otp", title = "Banka", subtitle = "Kod", badgeText = "1234", copyableText = "1234"),
            IslandPayload.TransientSystemAlert(id = "hw_charge_1", title = "Şarj Oluyor", subtitle = "80%", badgeText = "80%", batteryPercent = 80),
            IslandPayload.TransientSystemAlert(id = "hw_torch_strength", title = "Fener", subtitle = "Açık", badgeText = "%60"),
            IslandPayload.TransientSystemAlert(id = "gen", title = "Sessiz", subtitle = "Mod", badgeText = "Sessiz"),
            IslandPayload.NotchShelf(id = "s", itemsCount = 2, latestLabel = "Dosya")
        )
        for (p in payloads) {
            val desc = IslandAccessibilitySemantics.describePayload(p)
            assertTrue("Empty description for $p", desc.isNotBlank())
            val chip = IslandAccessibilitySemantics.describeCompanionChip(p)
            assertTrue("Empty companion chip desc for $p", chip.isNotBlank())
        }

        val (idleContent, idleStateRestorable) = IslandAccessibilitySemantics.describeState(IslandUiState.Idle, canRestoreDismissed = true)
        assertTrue(idleContent.isNotBlank() && idleStateRestorable.contains("geri getir"))
        val (_, hiddenState) = IslandAccessibilitySemantics.describeState(IslandUiState.Hidden, canRestoreDismissed = false)
        assertEquals("Gizli", hiddenState)
        val (splitDesc, _) = IslandAccessibilitySemantics.describeState(
            IslandUiState.Split(payloads[0], payloads[1]),
            canRestoreDismissed = false
        )
        assertTrue(splitDesc.contains("Starboy") && splitDesc.contains("200 m"))
    }

    @Test
    fun `computeWindowSizePx enforces minimum 48dp touch height and clamps buffered widths to screen`() {
        val density = 2.625f
        val screenW = 1080
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = density,
            screenWidthPx = screenW,
            statusBarInsetPx = 98,
            safeInsetTop = 98,
            hasCutoutRect = true,
            cutoutLeft = 510,
            cutoutTop = 0,
            cutoutRight = 570,
            cutoutBottom = 98
        )
        val minTouchPx = (48f * density).toInt()
        val interactiveProfiles = listOf(
            WindowBoundsProfile.IDLE_PILL,
            WindowBoundsProfile.COMPACT_PILL,
            WindowBoundsProfile.COMPACT_WIDE_PILL,
            WindowBoundsProfile.SPLIT_METABALL
        )
        for (profile in interactiveProfiles) {
            val (w, h) = IslandWindowController.computeWindowSizePx(profile, geom, density, screenW)
            assertTrue("Width must be positive and <= screenW for $profile (was $w)", w in 1..screenW)
            assertTrue("Height must be >= 48dp ($minTouchPx px) for $profile (was $h)", h >= minTouchPx)
        }
        val (expW, _) = IslandWindowController.computeWindowSizePx(WindowBoundsProfile.EXPANDED_CARD, geom, density, screenW)
        assertTrue("Expanded buffered width must clamp to <= screenW (was $expW)", expW <= screenW)
        assertTrue("Expanded buffered width must exceed unbuffered card width", abs(expW - screenW) <= (25f * density).toInt())
    }
}
