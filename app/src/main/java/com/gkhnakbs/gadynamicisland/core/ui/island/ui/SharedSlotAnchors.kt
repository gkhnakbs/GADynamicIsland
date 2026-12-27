package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchStrengthController
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload

/**
 * Zero-recomposition mutable anchor coordinates for manual graphicsLayer/layout-phase
 * shared elements (Album Art, App Icon/Avatar, Timer).
 *
 * All X coordinates are stored relative to their layer's horizontal center so that
 * morph translation and scale never skew captured positions.
 * Values are written only inside `onPlaced` (never per animation frame) and read
 * only inside `graphicsLayer` draw/placement lambdas.
 */
@Stable
class SharedSlotAnchors(
    var compactLeadingRelX: Float = 0f,
    var compactLeadingY: Float = 0f,
    var compactLeadingSizePx: Float = 0f,
    var expandedLeadingRelX: Float = 0f,
    var expandedLeadingY: Float = 0f,
    var expandedLeadingSizePx: Float = 0f,
    var compactTimerRelX: Float = 0f,
    var compactTimerY: Float = 0f,
    var compactTimerHeightPx: Float = 0f,
    var expandedTimerRelX: Float = 0f,
    var expandedTimerY: Float = 0f,
    var expandedTimerHeightPx: Float = 0f
) {
    @Volatile
    var compactLayerCoords: LayoutCoordinates? = null

    @Volatile
    var expandedLayerCoords: LayoutCoordinates? = null

    fun recordCompactLeading(slotCoords: LayoutCoordinates) {
        val root = compactLayerCoords ?: return
        if (!root.isAttached || !slotCoords.isAttached) return
        val center = root.localPositionOf(
            sourceCoordinates = slotCoords,
            relativeToSource = Offset(slotCoords.size.width * 0.5f, slotCoords.size.height * 0.5f)
        )
        compactLeadingRelX = center.x - root.size.width * 0.5f
        compactLeadingY = center.y
        compactLeadingSizePx = minOf(slotCoords.size.width, slotCoords.size.height).toFloat()
    }

    fun recordExpandedLeading(slotCoords: LayoutCoordinates) {
        val root = expandedLayerCoords ?: return
        if (!root.isAttached || !slotCoords.isAttached) return
        val center = root.localPositionOf(
            sourceCoordinates = slotCoords,
            relativeToSource = Offset(slotCoords.size.width * 0.5f, slotCoords.size.height * 0.5f)
        )
        expandedLeadingRelX = center.x - root.size.width * 0.5f
        expandedLeadingY = center.y
        expandedLeadingSizePx = minOf(slotCoords.size.width, slotCoords.size.height).toFloat()
    }

    fun recordCompactTimer(slotCoords: LayoutCoordinates) {
        val root = compactLayerCoords ?: return
        if (!root.isAttached || !slotCoords.isAttached) return
        val center = root.localPositionOf(
            sourceCoordinates = slotCoords,
            relativeToSource = Offset(slotCoords.size.width * 0.5f, slotCoords.size.height * 0.5f)
        )
        compactTimerRelX = center.x - root.size.width * 0.5f
        compactTimerY = center.y
        compactTimerHeightPx = slotCoords.size.height.toFloat().coerceAtLeast(1f)
    }

    fun recordExpandedTimer(slotCoords: LayoutCoordinates) {
        val root = expandedLayerCoords ?: return
        if (!root.isAttached || !slotCoords.isAttached) return
        val center = root.localPositionOf(
            sourceCoordinates = slotCoords,
            relativeToSource = Offset(slotCoords.size.width * 0.5f, slotCoords.size.height * 0.5f)
        )
        expandedTimerRelX = center.x - root.size.width * 0.5f
        expandedTimerY = center.y
        expandedTimerHeightPx = slotCoords.size.height.toFloat().coerceAtLeast(1f)
    }
}

/**
 * Pure payload-type eligibility check so `hideSharedLeadingSlot` NEVER flips
 * between Compact and Expanded (preserving 0 compact recompositions on morph).
 */
internal fun supportsSharedLeadingElement(payload: IslandPayload): Boolean = when (payload) {
    is IslandPayload.Media -> true
    is IslandPayload.Navigation -> true
    is IslandPayload.Delivery -> true
    is IslandPayload.IncomingCall -> true
    is IslandPayload.TransientSystemAlert ->
        payload.id != TorchStrengthController.TORCH_ALERT_ID && !isChargingTransientAlert(payload)
    is IslandPayload.Timer -> false
    is IslandPayload.NotchShelf -> false
}

internal fun supportsSharedTimerElement(payload: IslandPayload): Boolean =
    payload is IslandPayload.Timer

internal fun sharedLeadingRenderSizeDp(payload: IslandPayload): Dp = when (payload) {
    is IslandPayload.Media -> 48.dp
    is IslandPayload.IncomingCall -> 48.dp
    is IslandPayload.TransientSystemAlert -> 46.dp
    is IslandPayload.Navigation -> 28.dp
    is IslandPayload.Delivery -> 24.dp
    is IslandPayload.Timer -> 24.dp
    is IslandPayload.NotchShelf -> 24.dp
}
