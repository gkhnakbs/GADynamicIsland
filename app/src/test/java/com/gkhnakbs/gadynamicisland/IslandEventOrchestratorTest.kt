package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchTelemetryState
import com.gkhnakbs.gadynamicisland.core.ui.island.media.AlbumArtPaletteCache
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandEventOrchestratorTest {

    @Test
    fun `initial state is Hidden with ZERO_HIDDEN profile`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orchestrator.uiState.value.windowProfile)
    }

    @Test
    fun `single active payload produces Compact state`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)

        val state = orchestrator.uiState.value
        assertTrue(state is IslandUiState.Compact)
        assertEquals(media, (state as IslandUiState.Compact).payload)
        assertEquals(WindowBoundsProfile.COMPACT_PILL, state.windowProfile)
    }

    @Test
    fun `two active payloads produce Split state ordered by priority weight`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        val nav = IslandPayload.Navigation(id = "n1", maneuverDistance = "200 m", instruction = "Turn right")

        orchestrator.updateMedia(media)
        orchestrator.updateNavigation(nav)

        val state = orchestrator.uiState.value
        assertTrue(state is IslandUiState.Split)
        val split = state as IslandUiState.Split
        // Navigation (75) > Media (35)
        assertEquals(nav, split.primary)
        assertEquals(media, split.secondary)
        assertEquals(WindowBoundsProfile.SPLIT_METABALL, split.windowProfile)

        // Swap order
        orchestrator.swapSplitOrder()
        val swapped = orchestrator.uiState.value as IslandUiState.Split
        assertEquals(media, swapped.primary)
        assertEquals(nav, swapped.secondary)
    }

    @Test
    fun `collapseToCompact ignores calls when not Expanded`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)

        orchestrator.collapseToCompact()
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.uiState.value.windowProfile)
    }

    @Test
    fun `IslandServiceBridge clamps and resets calibration offsets`() {
        IslandServiceBridge.updateOffsetsPx(offsetX = 120, offsetY = -80)
        assertEquals(50, IslandServiceBridge.offsetXFlow.value)
        assertEquals(-30, IslandServiceBridge.offsetYFlow.value)

        IslandServiceBridge.resetOffsets()
        assertEquals(0, IslandServiceBridge.offsetXFlow.value)
        assertEquals(0, IslandServiceBridge.offsetYFlow.value)
    }

    @Test
    fun `RichNotificationParser extracts Google Maps distance instruction and ETA`() {
        val parser = RichNotificationParser()
        val nav = parser.parseNavigationPayload(
            id = "maps_1",
            title = "250 m - Atatürk Blv.",
            body = "Sağa dönün",
            subText = "14 dk • 19:45 varış",
            shortCriticalText = ""
        )
        assertEquals("250 m", nav.maneuverDistance)
        assertEquals("Sağa dönün", nav.instruction)
        assertEquals("14 dk", nav.etaText)
    }

    @Test
    fun `RichNotificationParser semantic stage engine maps Turkish delivery states`() {
        val parser = RichNotificationParser()
        assertEquals(0.25f, parser.inferSemanticDeliveryProgress("Sipariş alındı"), 0.001f)
        assertEquals(0.50f, parser.inferSemanticDeliveryProgress("Siparişiniz hazırlanıyor"), 0.001f)
        assertEquals(0.75f, parser.inferSemanticDeliveryProgress("Kurye yolda, adresinize geliyor"), 0.001f)
        assertEquals(0.95f, parser.inferSemanticDeliveryProgress("Kurye kapıda"), 0.001f)
    }

    @Test
    fun `MediaTimelineAnchor extrapolates position without polling and clamps at duration`() {
        val anchor = MediaTimelineAnchor(
            anchorPositionMs = 30_000L,
            anchorElapsedRealtimeMs = 100_000L,
            durationMs = 100_000L,
            playbackSpeed = 1.0f,
            isPlaying = true
        )

        // 15 seconds later -> 45,000ms (0.45f)
        assertEquals(45_000L, anchor.computeCurrentPositionMs(nowElapsedRealtimeMs = 115_000L))
        assertEquals(0.45f, anchor.computeProgressFraction(nowElapsedRealtimeMs = 115_000L), 0.001f)

        // Clamped at durationMs (100,000ms)
        assertEquals(100_000L, anchor.computeCurrentPositionMs(nowElapsedRealtimeMs = 250_000L))
    }

    @Test
    fun `AlbumArtPaletteCache clamps dark colors into OLED high contrast luminance range`() {
        val cache = AlbumArtPaletteCache()
        // Very dark blue (R=10, G=20, B=45)
        val darkBlueArgb = (0xFF shl 24) or (10 shl 16) or (20 shl 8) or 45
        val clamped = cache.clampColorForOledContrast(darkBlueArgb)

        val r = (clamped.red * 255f).toInt()
        val g = (clamped.green * 255f).toInt()
        val b = (clamped.blue * 255f).toInt()
        val hsl = FloatArray(3)
        AlbumArtPaletteCache.rgbToHsl(r, g, b, hsl)

        assertTrue("Saturation should be >= 0.55f, was ${hsl[1]}", hsl[1] >= 0.54f)
        assertTrue("Lightness should be in [0.58..0.75], was ${hsl[2]}", hsl[2] in 0.57f..0.76f)
    }

    @Test
    fun `TorchTelemetryState calculates strengthFraction accurately`() {
        val state = TorchTelemetryState(
            cameraId = "0",
            isAvailable = true,
            isEnabled = true,
            currentLevel = 3,
            maxLevel = 5,
            supportsStrengthControl = true
        )
        assertEquals(0.60f, state.strengthFraction, 0.001f)

        val offState = state.copy(isEnabled = false)
        assertEquals(0.0f, offState.strengthFraction, 0.001f)
    }
}
