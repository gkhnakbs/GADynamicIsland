package com.gkhnakbs.gadynamicisland

import androidx.lifecycle.Lifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.core.OverlayLifecycleOwner
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.CallAnswerTransitionKinematics
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.extractCallerInitials
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.extractCompactCallerLabel
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.formatCallDurationTabular
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.usesWideCompactWidth
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStitchDesignSpecTest {

    @Test
    fun `extractCallerInitials formats two-word single-word phone and generic titles accurately`() {
        assertEquals("AM", extractCallerInitials("Alex Morgan"))
        assertEquals("SC", extractCallerInitials("Sarah Chen"))
        assertEquals("AY", extractCallerInitials("Ahmet Yılmaz"))
        assertEquals("Z", extractCallerInitials("Zeynep"))
        assertNull(extractCallerInitials("+90 532 123 45 67"))
        assertNull(extractCallerInitials("0532 123 45 67"))
        assertNull(extractCallerInitials("Gelen Arama"))
        assertNull(extractCallerInitials("Giden Arama"))
        assertNull(extractCallerInitials(""))
    }

    @Test
    fun `formatCallDurationTabular formats mm_ss and h_mm_ss cleanly`() {
        assertEquals("00:00", formatCallDurationTabular(0L))
        assertEquals("04:12", formatCallDurationTabular(252L))
        assertEquals("1:02:05", formatCallDurationTabular(3725L))
    }

    @Test
    fun `usesWideCompactWidth returns true for both ongoing and ringing calls and false for standard media`() {
        val ongoing = IslandPayload.IncomingCall(
            id = "call_ongoing",
            callerName = "Alex Morgan",
            appName = "Telefon",
            isOngoing = true,
            autoExpandOnArrival = false
        )
        val ringing = IslandPayload.IncomingCall(
            id = "call_ringing",
            callerName = "Sarah Chen",
            appName = "Telefon",
            isOngoing = false,
            autoExpandOnArrival = true
        )
        val media = IslandPayload.Media(
            id = "media_1",
            trackTitle = "Midnight City",
            artistName = "M83"
        )

        assertTrue(usesWideCompactWidth(ongoing))
        assertTrue(usesWideCompactWidth(ringing))
        assertFalse(usesWideCompactWidth(media))
    }

    @Test
    fun `orchestrator assigns EXPANDED_CALL_PILL and COMPACT_WIDE_PILL for calls while keeping EXPANDED_CARD for media`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        val ringingCall = IslandPayload.IncomingCall(
            id = "call_ringing_1",
            callerName = "Sarah Chen",
            appName = "Telefon",
            isOngoing = false,
            autoExpandOnArrival = true
        )
        orchestrator.updateCall(ringingCall)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)
        assertEquals(WindowBoundsProfile.EXPANDED_CALL_PILL, orchestrator.uiState.value.windowProfile)
        assertEquals(WindowBoundsProfile.EXPANDED_CALL_PILL, orchestrator.windowBoundsProfile.value)

        // Minimizing a ringing call holds EXPANDED_CALL_PILL during collapse animation then releases to COMPACT_WIDE_PILL
        orchestrator.collapseToCompact()
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertEquals(WindowBoundsProfile.EXPANDED_CALL_PILL, orchestrator.windowBoundsProfile.value)

        val deadline = System.currentTimeMillis() + IslandEventOrchestrator.COLLAPSE_WINDOW_HOLD_DELAY_MS + 1000L
        while (orchestrator.windowBoundsProfile.value != WindowBoundsProfile.COMPACT_WIDE_PILL &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(25L)
        }
        assertEquals(WindowBoundsProfile.COMPACT_WIDE_PILL, orchestrator.windowBoundsProfile.value)
        assertEquals(WindowBoundsProfile.COMPACT_WIDE_PILL, orchestrator.uiState.value.windowProfile)

        // Answered ongoing call uses COMPACT_WIDE_PILL when compact and EXPANDED_CALL_PILL when expanded
        val ongoingCall = ringingCall.copy(
            isOngoing = true,
            callStartEpochMillis = 10_000L,
            autoExpandOnArrival = false
        )
        orchestrator.updateCall(ongoingCall)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertEquals(WindowBoundsProfile.COMPACT_WIDE_PILL, orchestrator.uiState.value.windowProfile)

        orchestrator.expandPayload(ongoingCall.id)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)
        assertEquals(WindowBoundsProfile.EXPANDED_CALL_PILL, orchestrator.uiState.value.windowProfile)

        orchestrator.updateCall(null)

        // Non-call expanded payloads retain EXPANDED_CARD
        val media = IslandPayload.Media(id = "m_card", trackTitle = "Midnight City", artistName = "M83")
        orchestrator.updateMedia(media)
        orchestrator.expandPayload(media.id)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)
        assertEquals(WindowBoundsProfile.EXPANDED_CARD, orchestrator.uiState.value.windowProfile)
    }

    @Test
    fun `computeExpandedCallTotalHeightDp and concentric end-cap margins keep true semicircle across cutouts`() {
        val h32 = ObsidianMetrics.computeExpandedCallTotalHeightDp(32f)
        val h36 = ObsidianMetrics.computeExpandedCallTotalHeightDp(36f)
        val h40 = ObsidianMetrics.computeExpandedCallTotalHeightDp(40f)
        val h54 = ObsidianMetrics.computeExpandedCallTotalHeightDp(54f)

        assertEquals(72f, h32, 0.001f)
        assertEquals(72f, h36, 0.001f)
        assertEquals(72f, h40, 0.001f)
        assertEquals(78f, h54, 0.001f)
        assertTrue(ObsidianMetrics.ExpandedCallCornerRadius.value >= h32 * 0.5f)

        val halfH = h32 * 0.5f
        val startPad = halfH - ObsidianMetrics.ExpandedCallAvatarSize.value * 0.5f
        val endPad = halfH - ObsidianMetrics.ExpandedCallActionSize.value * 0.5f
        assertEquals(36f, startPad + ObsidianMetrics.ExpandedCallAvatarSize.value * 0.5f, 0.001f)
        assertEquals(36f, endPad + ObsidianMetrics.ExpandedCallActionSize.value * 0.5f, 0.001f)
    }

    @Test
    fun `IslandServiceBridge demo call actions answer toggle speaker and end call in-memory`() {
        val orchestrator = IslandServiceBridge.orchestrator
        orchestrator.clearAll()
        try {
            val demoIncoming = IslandPayload.IncomingCall(
                id = "spec_call_incoming",
                callerName = "Sarah Chen",
                appName = "Telefon",
                isOngoing = false,
                autoExpandOnArrival = true
            )
            orchestrator.updateCall(demoIncoming)
            val expandedUi = awaitUiState(orchestrator) { it is IslandUiState.Expanded }
            assertTrue("Expected Expanded state for demo incoming call, was $expandedUi", expandedUi is IslandUiState.Expanded)

            // Answer demo call -> remains Expanded in EXPANDED_CALL_PILL for Stage 1 -> Stage 2 slide transition
            IslandServiceBridge.handleDemoAnswerCall(
                call = demoIncoming,
                enableSpeakerphone = false,
                nowEpochMillis = 50_000L
            )
            val answeredUi = awaitUiState(orchestrator) {
                it is IslandUiState.Expanded && (it.payload as? IslandPayload.IncomingCall)?.isOngoing == true
            }
            assertTrue("Expected Expanded state after answering demo call, was $answeredUi", answeredUi is IslandUiState.Expanded)
            assertEquals(WindowBoundsProfile.EXPANDED_CALL_PILL, answeredUi.windowProfile)
            val answeredPayload = (answeredUi as IslandUiState.Expanded).payload as IslandPayload.IncomingCall
            assertTrue(answeredPayload.isOngoing)
            assertFalse(answeredPayload.isSpeakerphoneOn)
            assertEquals(50_000L, answeredPayload.callStartEpochMillis)

            // Toggle speaker while expanded -> updates isSpeakerphoneOn in-memory
            IslandServiceBridge.handleDemoToggleSpeakerphone(answeredPayload)
            assertTrue(orchestrator.currentCall!!.isSpeakerphoneOn)
            assertEquals("Hoparlör Açık", orchestrator.currentCall!!.statusText)

            IslandServiceBridge.handleDemoToggleSpeakerphone(orchestrator.currentCall!!)
            assertFalse(orchestrator.currentCall!!.isSpeakerphoneOn)
            assertEquals("Görüşme Aktif", orchestrator.currentCall!!.statusText)

            // Collapse after stage transition -> moves cleanly to Compact wide pill
            orchestrator.collapseToCompact()
            val collapsedUi = awaitUiState(orchestrator) { it is IslandUiState.Compact }
            assertTrue("Expected Compact state after collapse, was $collapsedUi", collapsedUi is IslandUiState.Compact)

            // Decline or end -> clears demo call
            IslandServiceBridge.handleDemoDeclineOrEndCall()
            assertNull(orchestrator.currentCall)
            val hiddenUi = awaitUiState(orchestrator) { it is IslandUiState.Hidden }
            assertEquals(IslandUiState.Hidden, hiddenUi)
        } finally {
            orchestrator.clearAll()
        }
    }

    @Test
    fun `CutoutGeometry expandedCallWidthDp leaves 10dp margins on Samsung S23 and Pixel 10 Pro XL`() {
        assertEquals(10f, ObsidianMetrics.ExpandedCallHorizontalMargin.value, 0.001f)
        val samsungGeom = IslandWindowController.computeCutoutGeometryFromMetrics(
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
        val samsungScreenDp = 1080f / 2.625f
        assertEquals(samsungScreenDp - 20f, samsungGeom.expandedCallWidthDp, 0.01f)
        assertTrue(samsungGeom.expandedCallWidthDp > samsungGeom.expandedWidthDp)

        val pixelGeom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 3.0f,
            screenWidthPx = 1344,
            statusBarInsetPx = 159,
            safeInsetTop = 159,
            hasCutoutRect = true,
            cutoutLeft = 615,
            cutoutTop = 0,
            cutoutRight = 730,
            cutoutBottom = 159,
            hasExactLensPath = true,
            pathLeft = 625f,
            pathTop = 52.5f,
            pathRight = 719f,
            pathBottom = 146.5f
        )
        val pixelScreenDp = 1344f / 3.0f
        assertEquals(pixelScreenDp - 20f, pixelGeom.expandedCallWidthDp, 0.01f)
        assertTrue(pixelGeom.expandedCallWidthDp > pixelGeom.expandedWidthDp)
    }

    @Test
    fun `CallAnswerTransitionKinematics transforms end speaker accept and text stack cleanly from 0f to 1f`() {
        val slidePx = 54f
        val shiftDownPx = 7.5f

        assertEquals(0f, CallAnswerTransitionKinematics.endButtonTranslationX(0f, slidePx), 0.001f)
        assertEquals(0f, CallAnswerTransitionKinematics.speakerAlpha(0f), 0.001f)
        assertEquals(1f, CallAnswerTransitionKinematics.acceptAlpha(0f), 0.001f)
        assertEquals(1f, CallAnswerTransitionKinematics.acceptScale(0f), 0.001f)
        assertEquals(0f, CallAnswerTransitionKinematics.durationAlpha(0f), 0.001f)
        assertEquals(0f, CallAnswerTransitionKinematics.callerNameTranslationY(0f, shiftDownPx), 0.001f)

        assertEquals(slidePx, CallAnswerTransitionKinematics.endButtonTranslationX(1f, slidePx), 0.001f)
        assertEquals(1f, CallAnswerTransitionKinematics.speakerAlpha(1f), 0.001f)
        assertEquals(1f, CallAnswerTransitionKinematics.speakerScale(1f), 0.001f)
        assertEquals(0f, CallAnswerTransitionKinematics.acceptAlpha(1f), 0.001f)
        assertEquals(1f, CallAnswerTransitionKinematics.durationAlpha(1f), 0.001f)
        assertEquals(0f, CallAnswerTransitionKinematics.durationTranslationY(1f, 6f), 0.001f)
        assertEquals(shiftDownPx, CallAnswerTransitionKinematics.callerNameTranslationY(1f, shiftDownPx), 0.001f)
    }

    @Test
    fun `extractCompactCallerLabel and OverlayLifecycleOwner critical wake override work immediately`() {
        assertEquals("Ahmet", extractCompactCallerLabel("Ahmet Yılmaz"))
        assertEquals("+90 532 123 45 67", extractCompactCallerLabel("+90 532 123 45 67"))
        assertEquals("Arama", extractCompactCallerLabel("Gelen Arama"))
        assertEquals("Arama", extractCompactCallerLabel("Incoming call"))

        // Normal içerik ekran kapalıyken ACTION_SCREEN_ON beklenene kadar CREATED'da tutulur
        assertEquals(
            Lifecycle.State.CREATED,
            OverlayLifecycleOwner.resolveEffectiveState(
                requestedState = Lifecycle.State.RESUMED,
                isScreenInteractive = false,
                criticalWakeOverride = false
            )
        )

        // Gelen çalan aramada criticalWakeOverride=true ile ACTION_SCREEN_ON beklenmeden RESUMED olur
        assertEquals(
            Lifecycle.State.RESUMED,
            OverlayLifecycleOwner.resolveEffectiveState(
                requestedState = Lifecycle.State.RESUMED,
                isScreenInteractive = false,
                criticalWakeOverride = true
            )
        )

        // Ekran açıldığında override kapalı olsa bile RESUMED olur
        assertEquals(
            Lifecycle.State.RESUMED,
            OverlayLifecycleOwner.resolveEffectiveState(
                requestedState = Lifecycle.State.RESUMED,
                isScreenInteractive = true,
                criticalWakeOverride = false
            )
        )
    }

    private fun awaitUiState(
        orchestrator: IslandEventOrchestrator,
        timeoutMs: Long = 1000L,
        predicate: (IslandUiState) -> Boolean
    ): IslandUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate(orchestrator.uiState.value) && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L)
        }
        return orchestrator.uiState.value
    }
}
