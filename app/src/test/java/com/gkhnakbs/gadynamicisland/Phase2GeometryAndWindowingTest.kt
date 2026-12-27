package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2GeometryAndWindowingTest {

    @Test
    fun `attached renderer holds bounds past 450ms and shrinks immediately on onVisualTransitionSettled`() {
        val orchestrator = IslandEventOrchestrator(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            initialShowIdlePill = false
        )
        orchestrator.setRendererAttached(true)

        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)
        orchestrator.expandPayload(media.id)
        assertEquals(WindowBoundsProfile.EXPANDED_CARD, orchestrator.windowBoundsProfile.value)

        // Collapse mid-flight: bounds MUST stay EXPANDED_CARD beyond the old 450ms blind timer
        orchestrator.collapseToCompact()
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        Thread.sleep(600L)
        assertEquals(
            "Attached renderer must NOT shrink blindly at 450ms while spring is still running",
            WindowBoundsProfile.EXPANDED_CARD,
            orchestrator.windowBoundsProfile.value
        )

        // Spring settles -> immediate shrink to COMPACT_PILL
        orchestrator.onVisualTransitionSettled()
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.windowBoundsProfile.value)

        // Clear all -> holds COMPACT_PILL until settled -> ZERO_HIDDEN
        orchestrator.clearAll()
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.windowBoundsProfile.value)
        orchestrator.onVisualTransitionSettled()
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orchestrator.windowBoundsProfile.value)
    }

    @Test
    fun `idle pill state obeys toggle fullscreen and landscape force-hide independently`() {
        val orchestrator = IslandEventOrchestrator(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            initialShowIdlePill = true
        )
        assertEquals(IslandUiState.Idle, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.IDLE_PILL, orchestrator.windowBoundsProfile.value)

        // Fullscreen hides immediately to ZERO_HIDDEN
        orchestrator.setFullscreenHidden(true)
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orchestrator.windowBoundsProfile.value)

        // Landscape toggling on/off must not leak out of fullscreen
        orchestrator.setSystemForceHidden(true)
        orchestrator.setSystemForceHidden(false)
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)

        // Exiting fullscreen restores Idle
        orchestrator.setFullscreenHidden(false)
        assertEquals(IslandUiState.Idle, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.IDLE_PILL, orchestrator.windowBoundsProfile.value)

        // User hides Idle pill -> holds IDLE_PILL for exit shrink, releases to ZERO_HIDDEN on settle
        orchestrator.setIdlePillEnabled(false)
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.IDLE_PILL, orchestrator.windowBoundsProfile.value)
        orchestrator.onVisualTransitionSettled()
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orchestrator.windowBoundsProfile.value)
    }

    @Test
    fun `geometry tokens match 4dp grid concentric rule and zero-jump window width`() {
        assertEquals(126f, ObsidianMetrics.IdleBaseWidth.value, 0.001f)
        assertEquals(37f, ObsidianMetrics.IdleBaseHeight.value, 0.001f)
        assertEquals(37f, ObsidianMetrics.SplitBubbleSize.value, 0.001f)
        assertEquals(8f, ObsidianMetrics.SplitGap.value, 0.001f)
        assertEquals(11f, ObsidianMetrics.ExpandedHorizontalMargin.value, 0.001f)
        assertEquals(44f, ObsidianMetrics.ExpandedCornerRadius.value, 0.001f)

        // Concentric rule: inner radius = outer radius - padding
        assertEquals(
            28f,
            ObsidianMetrics.concentricInnerRadius(
                ObsidianMetrics.ExpandedCornerRadius,
                ObsidianMetrics.ExpandedPerimeterPadding
            ).value,
            0.001f
        )

        // Centered camera adds 0 extra window width
        assertEquals(
            600,
            IslandWindowController.resolveZeroJumpWindowWidthPx(
                contentWidthPx = 600,
                cutoutCenterX = 0,
                screenWidthPx = 1080
            )
        )
        // Off-center cutout expands symmetrically and clamps to screenWidthPx
        assertEquals(
            760,
            IslandWindowController.resolveZeroJumpWindowWidthPx(
                contentWidthPx = 600,
                cutoutCenterX = 80,
                screenWidthPx = 1080
            )
        )
        assertEquals(
            1080,
            IslandWindowController.resolveZeroJumpWindowWidthPx(
                contentWidthPx = 600,
                cutoutCenterX = 320,
                screenWidthPx = 1080
            )
        )

        // Samsung S23 geometry check
        val s23 = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 2.625f,
            screenWidthPx = 1080,
            statusBarInsetPx = 98,
            safeInsetTop = 98,
            hasCutoutRect = true,
            cutoutLeft = 510,
            cutoutTop = 0,
            cutoutRight = 570,
            cutoutBottom = 98
        )
        val screenDp = 1080f / 2.625f
        assertEquals(screenDp - 22f, s23.expandedWidthDp, 0.01f)
        assertTrue("Idle width (${s23.idleWidthDp}) must stay compact around cutout", s23.idleWidthDp in 96f..136f)
        assertTrue("Compact width (${s23.compactWidthDp}) must leave room for status icons", s23.compactWidthDp in 176f..236f)
    }
}
