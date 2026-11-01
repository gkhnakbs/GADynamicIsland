package com.gkhnakbs.gadynamicisland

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

        // Calling collapseToCompact while already Compact must NOT set EXPANDED_CARD bounds
        orchestrator.collapseToCompact()
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.uiState.value.windowProfile)
    }
}
