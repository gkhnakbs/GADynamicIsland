package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import kotlin.math.min

/**
 * Durum geçişlerini Composition fazını atlayarak (Modifier.layout ve Modifier.drawWithCache içinde)
 * 120Hz yay (spring) fiziğiyle ve 0 Recomposition ile çizen kök Compose bileşeni.
 */
@Composable
fun DynamicIslandHost(
    orchestrator: IslandEventOrchestrator,
    modifier: Modifier = Modifier,
    cutoutDeadZoneWidth: Dp = 32.dp
) {
    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()

    if (uiState is IslandUiState.Hidden) return

    val targetWidth = when (uiState) {
        is IslandUiState.Compact -> ObsidianMetrics.CompactWidth
        is IslandUiState.Split -> ObsidianMetrics.SplitTotalWidth
        is IslandUiState.Expanded -> ObsidianMetrics.ExpandedWidth
        IslandUiState.Hidden -> 0.dp
    }

    val targetHeight = when (uiState) {
        is IslandUiState.Compact, is IslandUiState.Split -> ObsidianMetrics.CompactHeight
        is IslandUiState.Expanded -> ObsidianMetrics.ExpandedHeight
        IslandUiState.Hidden -> 0.dp
    }

    val targetCorner = if (uiState is IslandUiState.Expanded) {
        ObsidianMetrics.ExpandedCornerRadius
    } else {
        50.dp
    }

    val isExpanding = uiState is IslandUiState.Expanded
    val morphSpringDamping = if (isExpanding) 0.82f else Spring.DampingRatioNoBouncy
    val morphSpringStiffness = if (isExpanding) 380f else 430f

    // Faz Atlama (Phase-Skipping) için State nesnelerinin .value değerleri
    // Composition içinde DEĞİL, doğrudan Layout ve Draw fazlarında okunur (0 Recomposition).
    val animWidthState = animateDpAsState(
        targetValue = targetWidth,
        animationSpec = spring(dampingRatio = morphSpringDamping, stiffness = morphSpringStiffness),
        label = "island_w"
    )
    val animHeightState = animateDpAsState(
        targetValue = targetHeight,
        animationSpec = spring(dampingRatio = morphSpringDamping, stiffness = morphSpringStiffness),
        label = "island_h"
    )
    val animCornerState = animateDpAsState(
        targetValue = targetCorner,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f),
        label = "island_corner"
    )

    val currentUiState by rememberUpdatedState(uiState)

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier.fillMaxSize()
    ) {
        if (uiState is IslandUiState.Split) {
            val splitState = uiState as IslandUiState.Split
            Box(
                modifier = Modifier.layout { measurable, constraints ->
                    val wPx = animWidthState.value.roundToPx().coerceIn(0, constraints.maxWidth)
                    val hPx = animHeightState.value.roundToPx().coerceIn(0, constraints.maxHeight)
                    val placeable = measurable.measure(Constraints.fixed(wPx, hPx))
                    layout(wPx, hPx) {
                        placeable.placeRelative(0, 0)
                    }
                }
            ) {
                IslandSplitMetaballContent(
                    splitState = splitState,
                    cutoutDeadZoneWidth = cutoutDeadZoneWidth,
                    onExpandPrimary = { id -> orchestrator.expandPayload(id) },
                    onExpandSecondary = { id -> orchestrator.expandPayload(id) },
                    onSwapOrder = { orchestrator.swapSplitOrder() }
                )
            }
        } else {
            val isExpanded = uiState is IslandUiState.Expanded
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    // 1. Faz Atlama (Phase-Skipping): Boyutlandırma yalnızca Layout fazında çalışır
                    .layout { measurable, constraints ->
                        val wPx = animWidthState.value.roundToPx().coerceIn(0, constraints.maxWidth)
                        val hPx = animHeightState.value.roundToPx().coerceIn(0, constraints.maxHeight)
                        val placeable = measurable.measure(Constraints.fixed(wPx, hPx))
                        layout(wPx, hPx) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    // 2. Faz Atlama (Phase-Skipping): Kırpma (Clip) yalnızca Layer/Draw fazında çalışır
                    .graphicsLayer {
                        val cornerPx = animCornerState.value.toPx()
                        shape = ContinuousSquircleShape(cornerPx)
                        clip = true
                    }
                    // 3. Faz Atlama (Phase-Skipping): OLED #000000 zemin ve 1dp iç kontur Draw fazında çizilir
                    .drawWithCache {
                        val strokeWidthPx = 1.dp.toPx()
                        val halfStrokePx = strokeWidthPx * 0.5f
                        val borderBrush = if (isExpanded) {
                            ObsidianColors.ExpandedRimBorderBrush
                        } else {
                            ObsidianColors.SubtleSurfaceBorderBrush
                        }

                        onDrawWithContent {
                            val maxRadius = min(size.width, size.height) * 0.5f
                            val r = animCornerState.value.toPx().coerceIn(0f, maxRadius)
                            val outerCorner = CornerRadius(r, r)

                            // Tam siyah OLED kamera maskeleme zemini (#000000 VoidBase)
                            drawRoundRect(
                                color = ObsidianColors.VoidBase,
                                cornerRadius = outerCorner
                            )

                            // İçerik
                            drawContent()

                            // 1dp derinlik konturu (#2A2A2E -> #121214)
                            val borderW = (size.width - strokeWidthPx).coerceAtLeast(0f)
                            val borderH = (size.height - strokeWidthPx).coerceAtLeast(0f)
                            val borderR = (r - halfStrokePx).coerceAtLeast(0f)
                            drawRoundRect(
                                brush = borderBrush,
                                topLeft = Offset(halfStrokePx, halfStrokePx),
                                size = Size(borderW, borderH),
                                cornerRadius = CornerRadius(borderR, borderR),
                                style = Stroke(width = strokeWidthPx)
                            )
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                when (val s = currentUiState) {
                                    is IslandUiState.Compact -> orchestrator.expandPayload(s.payload.id)
                                    is IslandUiState.Split -> orchestrator.expandPayload(s.primary.id)
                                    is IslandUiState.Expanded -> orchestrator.collapseToCompact()
                                    IslandUiState.Hidden -> Unit
                                }
                            },
                            onLongPress = {
                                when (currentUiState) {
                                    is IslandUiState.Split -> orchestrator.swapSplitOrder()
                                    is IslandUiState.Expanded -> orchestrator.collapseToCompact()
                                    else -> Unit
                                }
                            }
                        )
                    }
            ) {
                when (val state = uiState) {
                    is IslandUiState.Compact -> {
                        // Daraltma (Expanded -> Compact) geçişinde ikonların 180.dp kartın ortasına (y=90.dp)
                        // düşüp kaybolmaması için Compact içerik her zaman üst-merkezde 172x36.dp olarak sabitlenir.
                        Box(
                            modifier = Modifier
                                .size(
                                    width = ObsidianMetrics.CompactWidth,
                                    height = ObsidianMetrics.CompactHeight
                                )
                                .padding(
                                    horizontal = ObsidianMetrics.CompactPaddingHorizontal,
                                    vertical = ObsidianMetrics.CompactPaddingVertical
                                )
                        ) {
                            IslandCompactContent(
                                payload = state.payload,
                                cutoutDeadZoneWidth = cutoutDeadZoneWidth
                            )
                        }
                    }

                    is IslandUiState.Expanded -> {
                        Box(
                            modifier = Modifier.size(
                                width = ObsidianMetrics.ExpandedWidth,
                                height = ObsidianMetrics.ExpandedHeight
                            )
                        ) {
                            IslandExpandedContent(
                                payload = state.payload,
                                orchestrator = orchestrator
                            )
                        }
                    }

                    is IslandUiState.Split -> Unit
                    IslandUiState.Hidden -> Unit
                }
            }
        }
    }
}

/**
 * Donanım hızlandırmalı (RenderNode RoundRect Outline) kesintisiz kapsül/kart kırpma şekli.
 */
internal data class ContinuousSquircleShape(
    private val cornerRadiusPx: Float
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val maxRadius = min(size.width, size.height) * 0.5f
        val r = cornerRadiusPx.coerceIn(0f, maxRadius)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                cornerRadius = CornerRadius(r, r)
            )
        )
    }
}

/**
 * Mevcut Path nesnesini sıfırlayıp yeniden kullanarak (Zero Allocation)
 * Süper Elips / Continuous Squircle geometrisini oluşturur.
 */
internal fun populateSquirclePath(
    path: Path,
    width: Float,
    height: Float,
    cornerRadius: Float,
    offsetX: Float = 0f,
    offsetY: Float = 0f
) {
    path.reset()
    if (width <= 0f || height <= 0f) return

    val maxRadius = min(width, height) * 0.5f
    val r = cornerRadius.coerceIn(0f, maxRadius)

    if (r >= maxRadius * 0.95f) {
        path.addRoundRect(
            RoundRect(
                rect = Rect(offsetX, offsetY, offsetX + width, offsetY + height),
                cornerRadius = CornerRadius(r, r)
            )
        )
        return
    }

    val smoothing = 0.6f
    val cornerExtent = min(maxRadius, r * (1f + smoothing))
    val controlDist = r * 0.5522847f

    val left = offsetX
    val top = offsetY
    val right = offsetX + width
    val bottom = offsetY + height

    path.moveTo(left + cornerExtent, top)
    path.lineTo(right - cornerExtent, top)
    path.cubicTo(
        right - r + controlDist, top,
        right, top + r - controlDist,
        right, top + cornerExtent
    )
    path.lineTo(right, bottom - cornerExtent)
    path.cubicTo(
        right, bottom - r + controlDist,
        right - r + controlDist, bottom,
        right - cornerExtent, bottom
    )
    path.lineTo(left + cornerExtent, bottom)
    path.cubicTo(
        left + r - controlDist, bottom,
        left, bottom - r + controlDist,
        left, bottom - cornerExtent
    )
    path.lineTo(left, top + cornerExtent)
    path.cubicTo(
        left, top + r - controlDist,
        left + r - controlDist, top,
        left + cornerExtent, top
    )
    path.close()
}
