package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandChoreographyKinematics
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.MotionTuningConfig
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.supportsSharedLeadingElement
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.supportsSharedTimerElement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3MotionAndChoreographyTest {

    @Test
    fun `MotionTuningConfig uses Phase 3 spec defaults and scales durations cleanly in 0_1x mode`() {
        val cfg = MotionTuningConfig()
        assertEquals(0.75f, cfg.expandDamping, 0.001f)
        assertEquals(250f, cfg.expandStiffness, 0.001f)
        assertEquals(0.90f, cfg.collapseDamping, 0.001f)
        assertEquals(320f, cfg.collapseStiffness, 0.001f)
        assertEquals(0.85f, cfg.compactDamping, 0.001f)
        assertEquals(320f, cfg.compactStiffness, 0.001f)
        assertEquals(24, cfg.widthLeadDelayMs)
        assertEquals(100, cfg.outgoingFadeDurationMs)
        assertEquals(0.30f, cfg.incomingRevealStartFraction, 0.001f)
        assertEquals(0f, cfg.incomingBlurMaxDp, 0.001f)

        assertEquals(100, cfg.effectiveDurationMs(100))
        assertEquals(24L, cfg.effectiveLeadDelayMs())

        val slow = cfg.copy(slowMotionEnabled = true)
        assertEquals(1000, slow.effectiveDurationMs(100))
        assertEquals(240L, slow.effectiveLeadDelayMs())
        assertEquals(2.5f, slow.effectiveStiffness(250f), 0.001f)
    }

    @Test
    fun `isReduceMotionScale respects system remove animations setting`() {
        assertTrue(MotionTuningConfig.isReduceMotionScale(0f))
        assertTrue(MotionTuningConfig.isReduceMotionScale(-1f))
        assertFalse(MotionTuningConfig.isReduceMotionScale(0.5f))
        assertFalse(MotionTuningConfig.isReduceMotionScale(1.0f))
    }

    @Test
    fun `incoming choreography starts at 30 percent with uniform scale 0_9 to 1 and blur 8 to 0`() {
        assertEquals(0f, IslandChoreographyKinematics.computeIncomingProgress(0f), 0.001f)
        assertEquals(0f, IslandChoreographyKinematics.computeIncomingProgress(0.29f), 0.001f)
        assertTrue(IslandChoreographyKinematics.computeIncomingProgress(0.31f) > 0f)
        assertEquals(1f, IslandChoreographyKinematics.computeIncomingProgress(1f), 0.001f)

        assertEquals(0.90f, IslandChoreographyKinematics.computeIncomingScale(0f), 0.001f)
        assertEquals(0.95f, IslandChoreographyKinematics.computeIncomingScale(0.5f), 0.001f)
        assertEquals(1.00f, IslandChoreographyKinematics.computeIncomingScale(1f), 0.001f)

        assertEquals(0f, IslandChoreographyKinematics.computeIncomingBlurDp(0f), 0.001f)
        assertEquals(8f, IslandChoreographyKinematics.computeIncomingBlurDp(0.001f), 0.05f)
        assertEquals(2f, IslandChoreographyKinematics.computeIncomingBlurDp(0.275f), 0.01f)
        assertEquals(0f, IslandChoreographyKinematics.computeIncomingBlurDp(0.55f), 0.001f)
        assertEquals(0f, IslandChoreographyKinematics.computeIncomingBlurDp(1f), 0.001f)
    }

    @Test
    fun `resolveQuantizedBlurStep clears below threshold and bounds to step count`() {
        assertEquals(0, IslandChoreographyKinematics.resolveQuantizedBlurStep(0f, 8f))
        assertEquals(0, IslandChoreographyKinematics.resolveQuantizedBlurStep(0.75f, 8f))
        assertEquals(1, IslandChoreographyKinematics.resolveQuantizedBlurStep(2.0f, 8f))
        assertEquals(2, IslandChoreographyKinematics.resolveQuantizedBlurStep(4.0f, 8f))
        assertEquals(4, IslandChoreographyKinematics.resolveQuantizedBlurStep(8.0f, 8f))
        assertEquals(4, IslandChoreographyKinematics.resolveQuantizedBlurStep(20.0f, 8f))
        assertEquals(0, IslandChoreographyKinematics.resolveQuantizedBlurStep(4.0f, 0f))
    }

    @Test
    fun `expand morph progress interpolates cleanly from compact to expanded`() {
        assertEquals(
            0f,
            IslandChoreographyKinematics.computeExpandMorphProgress(
                currentWidthDp = 228f,
                currentHeightDp = 37f,
                compactWidthDp = 228f,
                compactHeightDp = 37f,
                expandedWidthDp = 368f,
                expandedHeightDp = 200f
            ),
            0.001f
        )
        assertEquals(
            1f,
            IslandChoreographyKinematics.computeExpandMorphProgress(
                currentWidthDp = 368f,
                currentHeightDp = 200f,
                compactWidthDp = 228f,
                compactHeightDp = 37f,
                expandedWidthDp = 368f,
                expandedHeightDp = 200f
            ),
            0.001f
        )
        val mid = IslandChoreographyKinematics.computeExpandMorphProgress(
            currentWidthDp = 298f,
            currentHeightDp = 118.5f,
            compactWidthDp = 228f,
            compactHeightDp = 37f,
            expandedWidthDp = 368f,
            expandedHeightDp = 200f
        )
        assertEquals(0.5f, mid, 0.01f)
    }

    @Test
    fun `shared timer arc drops below camera cutout before crossing horizontally`() {
        val samplePoints = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        for (p in samplePoints) {
            val xT = IslandChoreographyKinematics.computeTimerArcFractionX(p)
            val yT = IslandChoreographyKinematics.computeTimerArcFractionY(p)
            assertTrue("xT in 0..1 at p=$p", xT in 0f..1f)
            assertTrue("yT in 0..1 at p=$p", yT in 0f..1f)
            if (p > 0f && p < 1f) {
                assertTrue("Vertical drop leads horizontal crossing at p=$p (yT=$yT > xT=$xT)", yT > xT)
            }
        }
        assertEquals(0.25f, IslandChoreographyKinematics.computeTimerArcFractionX(0.5f), 0.001f)
        assertEquals(0.75f, IslandChoreographyKinematics.computeTimerArcFractionY(0.5f), 0.001f)
    }

    @Test
    fun `shared element eligibility matches payload types without torch or charge alerts`() {
        val media = IslandPayload.Media(id = "m1", trackTitle = "T", artistName = "A")
        val nav = IslandPayload.Navigation(id = "n1", maneuverDistance = "100 m", instruction = "Right")
        val delivery = IslandPayload.Delivery(id = "d1", title = "Order", statusText = "On way", shortEtaText = "5m", progressFraction = 0.5f)
        val call = IslandPayload.IncomingCall(id = "c1", callerName = "Ali", appName = "Phone")
        val timer = IslandPayload.Timer(id = "t1", label = "Focus", targetEpochMillis = 1000L)
        val charge = IslandPayload.TransientSystemAlert(
            id = "${IslandPayload.TransientSystemAlert.CHARGING_ALERT_ID_PREFIX}1",
            title = "Charging",
            subtitle = "80%",
            badgeText = "80%"
        )
        val otp = IslandPayload.TransientSystemAlert(id = "otp_1", title = "Bank", subtitle = "Code", badgeText = "1234", copyableText = "1234")
        val shelf = IslandPayload.NotchShelf(id = "s1", itemsCount = 1, latestLabel = "File")

        assertTrue(supportsSharedLeadingElement(media))
        assertTrue(supportsSharedLeadingElement(nav))
        assertTrue(supportsSharedLeadingElement(delivery))
        assertTrue(supportsSharedLeadingElement(call))
        assertTrue(supportsSharedLeadingElement(otp))
        assertFalse(supportsSharedLeadingElement(charge))
        assertFalse(supportsSharedLeadingElement(timer))
        assertFalse(supportsSharedLeadingElement(shelf))

        assertTrue(supportsSharedTimerElement(timer))
        assertFalse(supportsSharedTimerElement(media))
    }

    @Test
    fun `orchestrator restores state cleanly across rapid interrupt fullscreen and landscape`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val orch = IslandEventOrchestrator(scope = scope, initialShowIdlePill = true)
        assertTrue(orch.uiState.value is IslandUiState.Idle)

        // Fullscreen hide & return
        orch.setFullscreenHidden(true)
        assertTrue(orch.uiState.value is IslandUiState.Hidden)
        orch.setFullscreenHidden(false)
        assertTrue(orch.uiState.value is IslandUiState.Idle)

        // Landscape hide & return
        orch.setSystemForceHidden(true)
        assertTrue(orch.uiState.value is IslandUiState.Hidden)
        orch.setSystemForceHidden(false)
        assertTrue(orch.uiState.value is IslandUiState.Idle)

        // Rapid expand -> collapse -> expand -> collapse with active media
        val media = IslandPayload.Media(id = "m_int", trackTitle = "Song", artistName = "Artist")
        orch.updateMedia(media)
        assertTrue(orch.uiState.value is IslandUiState.Compact)

        orch.expandPayload(media.id)
        assertTrue(orch.uiState.value is IslandUiState.Expanded)
        orch.collapseToCompact()
        assertTrue(orch.uiState.value is IslandUiState.Compact)
        orch.expandPayload(media.id)
        assertTrue(orch.uiState.value is IslandUiState.Expanded)
        orch.collapseToCompact()
        assertTrue(orch.uiState.value is IslandUiState.Compact)

        // Fullscreen while Compact -> exit fullscreen restores Compact Media
        orch.setFullscreenHidden(true)
        assertTrue(orch.uiState.value is IslandUiState.Hidden)
        orch.setFullscreenHidden(false)
        val restored = orch.uiState.value
        assertTrue(restored is IslandUiState.Compact && restored.payload.id == media.id)
    }

    @Test
    fun `shouldBypassSettledExpandedChoreography blocks Frame-0 flash until geometry settles`() {
        // Frame 0: state switched to Expanded, animateTo not running yet, geometry still Compact (228x37)
        assertFalse(
            IslandChoreographyKinematics.shouldBypassSettledExpandedChoreography(
                isExpanded = true,
                isMorphActive = false,
                currentWidthDp = 228f,
                currentHeightDp = 37f,
                expandedWidthDp = 389f,
                expandedHeightDp = 218f,
                currentOffsetXPx = 0f
            )
        )

        // Mid-morph: animating even if close to target
        assertFalse(
            IslandChoreographyKinematics.shouldBypassSettledExpandedChoreography(
                isExpanded = true,
                isMorphActive = true,
                currentWidthDp = 389f,
                currentHeightDp = 218f,
                expandedWidthDp = 389f,
                expandedHeightDp = 218f,
                currentOffsetXPx = 0f
            )
        )

        // Settled cleanly at Expanded target
        assertTrue(
            IslandChoreographyKinematics.shouldBypassSettledExpandedChoreography(
                isExpanded = true,
                isMorphActive = false,
                currentWidthDp = 389f,
                currentHeightDp = 218f,
                expandedWidthDp = 389f,
                expandedHeightDp = 218f,
                currentOffsetXPx = 0f
            )
        )
    }

    @Test
    fun `shouldBypassMorphClipPath keeps clipping active on Frame-0 and retained mismatches`() {
        // Frame 0 of expand/collapse: not running yet, geometry not settled at target
        assertFalse(
            IslandChoreographyKinematics.shouldBypassMorphClipPath(
                morphRunning = false,
                isHiddenTarget = false,
                showSplitLayer = false,
                isGeometrySettled = false,
                hasRetainedExpandedMismatch = false
            )
        )

        // Retained expanded payload mismatch during collapse
        assertFalse(
            IslandChoreographyKinematics.shouldBypassMorphClipPath(
                morphRunning = false,
                isHiddenTarget = false,
                showSplitLayer = false,
                isGeometrySettled = true,
                hasRetainedExpandedMismatch = true
            )
        )

        // Settled cleanly with no morph, hidden, split, or mismatch
        assertTrue(
            IslandChoreographyKinematics.shouldBypassMorphClipPath(
                morphRunning = false,
                isHiddenTarget = false,
                showSplitLayer = false,
                isGeometrySettled = true,
                hasRetainedExpandedMismatch = false
            )
        )
    }

    @Test
    fun `computeAxisFraction clamps bounds and isolates width lead from height`() {
        assertEquals(0f, IslandChoreographyKinematics.computeAxisFraction(228f, 228f, 389f), 0.001f)
        assertEquals(0f, IslandChoreographyKinematics.computeAxisFraction(180f, 228f, 389f), 0.001f)
        assertEquals(1f, IslandChoreographyKinematics.computeAxisFraction(389f, 228f, 389f), 0.001f)
        assertEquals(1f, IslandChoreographyKinematics.computeAxisFraction(420f, 228f, 389f), 0.001f)

        // During 24ms width-lead, width advances while height remains 0
        val wFrac = IslandChoreographyKinematics.computeAxisFraction(260f, 228f, 389f)
        val hFrac = IslandChoreographyKinematics.computeAxisFraction(37f, 37f, 218f)
        assertTrue("Expected width fraction > 0 during width lead, got $wFrac", wFrac > 0f)
        assertEquals(0f, hFrac, 0.001f)
    }
}
