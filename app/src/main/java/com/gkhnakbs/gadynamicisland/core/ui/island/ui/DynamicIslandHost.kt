package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import kotlin.math.min

/**
 * Durum geçişlerini Composition fazını atlayarak (Modifier.layout ve Modifier.drawWithCache içinde)
 * 120Hz yay (spring) fiziğiyle ve 0 Recomposition ile çizen kök Compose bileşeni.
 */
@Composable
fun DynamicIslandHost(
    orchestrator: IslandEventOrchestrator,
    cutoutDeadZoneWidth: Dp = 32.dp,
    modifier: Modifier = Modifier
) {
    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()

    if (uiState is IslandUiState.Hidden) return

    val targetWidth = when (uiState) {
        is IslandUiState.Compact -> 168.dp
        is IslandUiState.Split -> 228.dp
        is IslandUiState.Expanded -> 364.dp
        IslandUiState.Hidden -> 0.dp
    }

    val targetHeight = when (uiState) {
        is IslandUiState.Compact, is IslandUiState.Split -> 36.dp
        is IslandUiState.Expanded -> 176.dp
        IslandUiState.Hidden -> 0.dp
    }

    val targetCorner = if (uiState is IslandUiState.Expanded) 38.dp else 50.dp

    // Faz Atlama (Phase-Skipping) için State nesnelerinin .value değerleri
    // Composition içinde DEĞİL, doğrudan Layout ve Draw fazlarında okunur (0 Recomposition).
    val animWidthState = animateDpAsState(
        targetValue = targetWidth,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
        label = "island_w"
    )
    val animHeightState = animateDpAsState(
        targetValue = targetHeight,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
        label = "island_h"
    )
    val animCornerState = animateDpAsState(
        targetValue = targetCorner,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "island_corner"
    )

    val currentUiState by rememberUpdatedState(uiState)

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier.fillMaxSize()
    ) {
        if (uiState is IslandUiState.Split) {
            val splitState = uiState as IslandUiState.Split
            SplitMetaballContainer(
                splitState = splitState,
                animWidthState = { animWidthState.value },
                animHeightState = { animHeightState.value },
                cutoutDeadZoneWidth = cutoutDeadZoneWidth,
                onExpandPrimary = { orchestrator.expandPayload(splitState.primary.id) },
                onExpandSecondary = { orchestrator.expandPayload(splitState.secondary.id) },
                onSwapOrder = { orchestrator.swapSplitOrder() }
            )
        } else {
            Box(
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
                        val borderBrush = Brush.verticalGradient(
                            colors = listOf(Color(0xFF2A2A2E), Color(0xFF121214))
                        )
                        val outerPath = Path()
                        val borderPath = Path()
                        var cachedW = -1f
                        var cachedH = -1f
                        var cachedCorner = -1f

                        onDrawWithContent {
                            val cornerPx = animCornerState.value.toPx()
                            if (size.width != cachedW || size.height != cachedH || cornerPx != cachedCorner) {
                                cachedW = size.width
                                cachedH = size.height
                                cachedCorner = cornerPx
                                populateSquirclePath(
                                    path = outerPath,
                                    width = size.width,
                                    height = size.height,
                                    cornerRadius = cornerPx
                                )
                                populateSquirclePath(
                                    path = borderPath,
                                    width = (size.width - strokeWidthPx).coerceAtLeast(0f),
                                    height = (size.height - strokeWidthPx).coerceAtLeast(0f),
                                    cornerRadius = (cornerPx - strokeWidthPx * 0.5f).coerceAtLeast(0f),
                                    offsetX = strokeWidthPx * 0.5f,
                                    offsetY = strokeWidthPx * 0.5f
                                )
                            }

                            // Tam siyah OLED kamera maskeleme zemini (#000000)
                            drawPath(path = outerPath, color = Color.Black)

                            // İçerik
                            drawContent()

                            // 1dp derinlik konturu (#2A2A2E -> #121214)
                            drawPath(
                                path = borderPath,
                                brush = borderBrush,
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
                                    is IslandUiState.Expanded -> Unit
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
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                when (val state = uiState) {
                    is IslandUiState.Compact -> {
                        CompactPillContent(
                            payload = state.payload,
                            cutoutDeadZoneWidth = cutoutDeadZoneWidth
                        )
                    }
                    is IslandUiState.Expanded -> {
                        ExpandedCardSkeletonContent(
                            payload = state.payload,
                            onCollapse = { orchestrator.collapseToCompact() },
                            onDismiss = { orchestrator.dismissPayload(state.payload.id) }
                        )
                    }
                    is IslandUiState.Split -> Unit
                    IslandUiState.Hidden -> Unit
                }
            }
        }
    }
}

@Composable
private fun CompactPillContent(
    payload: IslandPayload,
    cutoutDeadZoneWidth: Dp
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Sol Slot (İkon / Albüm Kapağı / Durum Noktası)
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AccentBadgeDot(color = payload.accentColor)
                Text(
                    text = payload.compactLeftLabel(),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Kamera Deliği Ölü Bölgesi (Physical Cutout Dead-Zone)
        Spacer(modifier = Modifier.width(cutoutDeadZoneWidth))

        // Sağ Slot (Mesafe / Dalga / Sayaç / Durum)
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = payload.compactRightLabel(),
                color = payload.accentColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SplitMetaballContainer(
    splitState: IslandUiState.Split,
    animWidthState: () -> Dp,
    animHeightState: () -> Dp,
    cutoutDeadZoneWidth: Dp,
    onExpandPrimary: () -> Unit,
    onExpandSecondary: () -> Unit,
    onSwapOrder: () -> Unit
) {
    val borderBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF2A2A2E), Color(0xFF121214))
    )
    Row(
        modifier = Modifier
            .layout { measurable, constraints ->
                val wPx = animWidthState().roundToPx().coerceIn(0, constraints.maxWidth)
                val hPx = animHeightState().roundToPx().coerceIn(0, constraints.maxHeight)
                val placeable = measurable.measure(Constraints.fixed(wPx, hPx))
                layout(wPx, hPx) {
                    placeable.placeRelative(0, 0)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Sol Ana Kapsül
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(50))
                .background(Color.Black)
                .drawWithCache {
                    val strokePx = 1.dp.toPx()
                    onDrawWithContent {
                        drawContent()
                        drawRoundRect(
                            brush = borderBrush,
                            topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
                            size = Size(size.width - strokePx, size.height - strokePx),
                            cornerRadius = CornerRadius(size.height * 0.5f, size.height * 0.5f),
                            style = Stroke(width = strokePx)
                        )
                    }
                }
                .pointerInput(splitState.primary.id) {
                    detectTapGestures(
                        onTap = { onExpandPrimary() },
                        onLongPress = { onSwapOrder() }
                    )
                }
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            CompactPillContent(
                payload = splitState.primary,
                cutoutDeadZoneWidth = cutoutDeadZoneWidth
            )
        }

        // Sağdan Kopan Dairesel Damla (Secondary Bubble)
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.Black)
                .drawWithCache {
                    val strokePx = 1.dp.toPx()
                    onDrawWithContent {
                        drawContent()
                        drawCircle(
                            brush = borderBrush,
                            radius = (size.minDimension - strokePx) * 0.5f,
                            style = Stroke(width = strokePx)
                        )
                    }
                }
                .pointerInput(splitState.secondary.id) {
                    detectTapGestures(
                        onTap = { onExpandSecondary() },
                        onLongPress = { onSwapOrder() }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            AccentBadgeDot(color = splitState.secondary.accentColor, sizeDp = 12.dp)
        }
    }
}

@Composable
private fun ExpandedCardSkeletonContent(
    payload: IslandPayload,
    onCollapse: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Başlık Satırı (Kamera deliği etrafından kaçınarak yerleşir)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AccentBadgeDot(color = payload.accentColor, sizeDp = 10.dp)
                Text(
                    text = payload.expandedCategoryTitle(),
                    color = payload.accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = payload.compactRightLabel(),
                color = Color(0xFFAEAEB2),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // Orta Ana İçerik
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = payload.expandedHeadline(),
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = payload.expandedSubline(),
                color = Color(0xFF8E8E93),
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Alt Etkileşim Çubuğu
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1C1C1E))
                    .pointerInput(Unit) { detectTapGestures(onTap = { onCollapse() }) }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Küçült",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(payload.accentColor.copy(alpha = 0.2f))
                    .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Kapat",
                    color = payload.accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun AccentBadgeDot(
    color: Color,
    sizeDp: Dp = 8.dp
) {
    Canvas(modifier = Modifier.size(sizeDp)) {
        drawCircle(color = color)
    }
}

private fun IslandPayload.compactLeftLabel(): String = when (this) {
    is IslandPayload.IncomingCall -> callerName
    is IslandPayload.TransientSystemAlert -> title
    is IslandPayload.Navigation -> maneuverDistance
    is IslandPayload.Timer -> label
    is IslandPayload.Delivery -> title
    is IslandPayload.Media -> trackTitle
    is IslandPayload.NotchShelf -> "Sepet ($itemsCount)"
}

private fun IslandPayload.compactRightLabel(): String = when (this) {
    is IslandPayload.IncomingCall -> "Arama"
    is IslandPayload.TransientSystemAlert -> badgeText
    is IslandPayload.Navigation -> etaText ?: "Rota"
    is IslandPayload.Timer -> if (isPaused) "Duraklatıldı" else "Sayaç"
    is IslandPayload.Delivery -> shortEtaText
    is IslandPayload.Media -> if (isPlaying) "♫" else "Durdu"
    is IslandPayload.NotchShelf -> latestLabel
}

private fun IslandPayload.expandedCategoryTitle(): String = when (this) {
    is IslandPayload.IncomingCall -> appName
    is IslandPayload.TransientSystemAlert -> "Sistem Uyarısı"
    is IslandPayload.Navigation -> "Navigasyon"
    is IslandPayload.Timer -> "Zamanlayıcı"
    is IslandPayload.Delivery -> "Canlı Teslimat"
    is IslandPayload.Media -> packageName.ifEmpty { "Medya Oynatıcı" }
    is IslandPayload.NotchShelf -> "Notch Shelf"
}

private fun IslandPayload.expandedHeadline(): String = when (this) {
    is IslandPayload.IncomingCall -> callerName
    is IslandPayload.TransientSystemAlert -> title
    is IslandPayload.Navigation -> "$maneuverDistance • $instruction"
    is IslandPayload.Timer -> label
    is IslandPayload.Delivery -> title
    is IslandPayload.Media -> trackTitle
    is IslandPayload.NotchShelf -> "$itemsCount Öğe Hazır"
}

private fun IslandPayload.expandedSubline(): String = when (this) {
    is IslandPayload.IncomingCall -> "Gelen arama..."
    is IslandPayload.TransientSystemAlert -> subtitle
    is IslandPayload.Navigation -> etaText?.let { "Tahmini varış: $it" } ?: "Rota devam ediyor"
    is IslandPayload.Timer -> if (isPaused) "Duraklatıldı" else "Geri sayım aktif"
    is IslandPayload.Delivery -> "$statusText • ${(progressFraction * 100).toInt()}%"
    is IslandPayload.Media -> artistName
    is IslandPayload.NotchShelf -> latestLabel
}

/**
 * iOS tarzı Continuous Squircle (Süper Elips) eğrilerini üreten sıfır-tahsisli Shape.
 */
internal class ContinuousSquircleShape(
    private val cornerRadiusPx: Float
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val path = Path()
        populateSquirclePath(
            path = path,
            width = size.width,
            height = size.height,
            cornerRadius = cornerRadiusPx
        )
        return Outline.Generic(path)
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

    // Kapsül (Pill) modunda yarıçap maksimuma ulaştığında RoundRect en hızlı GPU yoludur;
    // Kart (Expanded) modunda sürekli eğrilik (smoothing) için kübik Bezier kontrol noktaları kullanılır.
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
    // Üst kenar ve sağ-üst squircle köşesi
    path.lineTo(right - cornerExtent, top)
    path.cubicTo(
        right - r + controlDist, top,
        right, top + r - controlDist,
        right, top + cornerExtent
    )
    // Sağ kenar ve sağ-alt squircle köşesi
    path.lineTo(right, bottom - cornerExtent)
    path.cubicTo(
        right, bottom - r + controlDist,
        right - r + controlDist, bottom,
        right - cornerExtent, bottom
    )
    // Alt kenar ve sol-alt squircle köşesi
    path.lineTo(left + cornerExtent, bottom)
    path.cubicTo(
        left + r - controlDist, bottom,
        left, bottom - r + controlDist,
        left, bottom - cornerExtent
    )
    // Sol kenar ve sol-üst squircle köşesi
    path.lineTo(left, top + cornerExtent)
    path.cubicTo(
        left, top + r - controlDist,
        left + r - controlDist, top,
        left + cornerExtent, top
    )
    path.close()
}
