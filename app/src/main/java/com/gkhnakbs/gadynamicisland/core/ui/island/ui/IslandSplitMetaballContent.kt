package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import kotlin.math.roundToInt

/**
 * Split (Çoklu Görev / Bölünmüş Ada) modundaki sıvı ayrışma (Metaball) bileşeni.
 *
 * Katman 1 (Sıvı Kütle Katmanı):
 *   RenderEffect.createBlurEffect + ColorMatrixColorFilter (Alfa kanalını 18 ile çarpıp -7 eşikleme)
 *   yalnızca #000000 siyah kapsül ve 36.dp dairesel damlaya uygulanır. İki kütle birbirine
 *   yaklaşırken sıvı gibi birleşir, uzaklaşırken (10.dp boşluk) sıvı köprü koparak ayrılır.
 *
 * Katman 2 (Net İçerik Katmanı):
 *   İkonların ve metinlerin bulanıklaşmaması için üst katmanda RenderEffect olmadan
 *   tam keskinlikte çizilir ve her iki kütleyle faz-atlamalı (Phase-Skipping) senkronize hareket eder.
 */
@Composable
fun IslandSplitMetaballContent(
    splitState: IslandUiState.Split,
    cutoutDeadZoneWidth: Dp,
    onExpandPrimary: (String) -> Unit,
    onExpandSecondary: (String) -> Unit,
    onSwapOrder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

    // Damlanın ana kapsülden kopma mesafesi: -16.dp (iç içe/birleşik) -> +10.dp (ayrılmış)
    // Animatable değeri yalnızca Draw ve Layout fazlarında okunur (0 Recomposition).
    val separationGapDp = remember { Animatable(-16f) }

    LaunchedEffect(splitState.primary.id, splitState.secondary.id) {
        // İlk girişte veya görev sırası değiştiğinde (Swap) sıvı birleşip tekrar kopma fiziği
        separationGapDp.snapTo(-14f)
        separationGapDp.animateTo(
            targetValue = 10f,
            animationSpec = spring(
                dampingRatio = 0.62f,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    // Android 12+ (API 31+) GPU Metaball RenderEffect:
    // 1) Gaussian Blur ile iki siyah kütlenin alfa kenarlarını yumuşatır
    // 2) ColorMatrixColorFilter ile alfa kanalını (18 * A - 7) keskinleştirerek sıvı köprü (Metaball) oluşturur
    val metaballRenderEffect = remember(density) {
        val blurRadiusPx = with(density) { 8.5.dp.toPx() }
        val blurEffect = RenderEffect.createBlurEffect(
            blurRadiusPx,
            blurRadiusPx,
            Shader.TileMode.DECAL
        )
        // Android ColorMatrix 5. sütun ofseti [0..255] uzayında çalıştığı için -7 * 255f uygulanır
        val alphaThresholdMatrix = ColorMatrix(
            floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, 18f, -7f * 255f
            )
        )
        RenderEffect.createColorFilterEffect(
            ColorMatrixColorFilter(alphaThresholdMatrix),
            blurEffect
        ).asComposeRenderEffect()
    }

    val currentPrimaryId by rememberUpdatedState(splitState.primary.id)
    val currentSecondaryId by rememberUpdatedState(splitState.secondary.id)

    val dropletDiameterDp = ObsidianMetrics.SplitBubbleSize
    val maxGapDp = ObsidianMetrics.SplitGap

    Box(modifier = modifier.fillMaxSize()) {
        // =========================================================================
        // KATMAN 1: SİYAH SIVI KÜTLE KATMANI (Metaball Blur + Alpha Thresholding)
        // =========================================================================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    renderEffect = metaballRenderEffect
                }
                .drawWithCache {
                    val dropletDiameterPx = dropletDiameterDp.toPx()
                    val dropletRadiusPx = dropletDiameterPx * 0.5f
                    val maxGapPx = maxGapDp.toPx()
                    // Ana kapsül genişliği: toplam genişlik - (36.dp damla + 10.dp hedef boşluk)
                    val primaryPillWidthPx = (size.width - dropletDiameterPx - maxGapPx).coerceAtLeast(0f)
                    val pillHeightPx = size.height
                    val pillCornerRadius = CornerRadius(pillHeightPx * 0.5f, pillHeightPx * 0.5f)
                    val centerY = pillHeightPx * 0.5f

                    onDrawBehind {
                        val currentGapPx = separationGapDp.value.dp.toPx()

                        // 1. Sol Ana Siyah Kapsül (#000000 VoidBase OLED)
                        drawRoundRect(
                            color = ObsidianColors.VoidBase,
                            topLeft = Offset.Zero,
                            size = Size(primaryPillWidthPx, pillHeightPx),
                            cornerRadius = pillCornerRadius
                        )

                        // 2. Sağdan Kopan 36.dp Dairesel Siyah Damla (#000000 VoidBase OLED)
                        val dropletLeftX = primaryPillWidthPx + currentGapPx
                        val dropletCenterX = dropletLeftX + dropletRadiusPx
                        drawCircle(
                            color = ObsidianColors.VoidBase,
                            radius = dropletRadiusPx,
                            center = Offset(dropletCenterX, centerY)
                        )
                    }
                }
        )

        // =========================================================================
        // KATMAN 2: NET İKON, METİN, KONTUR VE DOKUNMA KATMANI (Bulanıklık Yok)
        // =========================================================================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val strokePx = 1.dp.toPx()
                    val halfStroke = strokePx * 0.5f
                    val dropletDiameterPx = dropletDiameterDp.toPx()
                    val dropletRadiusPx = dropletDiameterPx * 0.5f
                    val maxGapPx = maxGapDp.toPx()
                    val primaryPillWidthPx = (size.width - dropletDiameterPx - maxGapPx).coerceAtLeast(0f)
                    val pillHeightPx = size.height
                    val pillCorner = CornerRadius(
                        (pillHeightPx - strokePx) * 0.5f,
                        (pillHeightPx - strokePx) * 0.5f
                    )
                    val borderBrush = ObsidianColors.SubtleSurfaceBorderBrush

                    onDrawWithContent {
                        drawContent()

                        val currentGapPx = separationGapDp.value.dp.toPx()
                        // Yalnızca damla kapsülden ayrıldığında iç konturları netleştir
                        if (currentGapPx >= 2f) {
                            drawRoundRect(
                                brush = borderBrush,
                                topLeft = Offset(halfStroke, halfStroke),
                                size = Size(
                                    (primaryPillWidthPx - strokePx).coerceAtLeast(0f),
                                    (pillHeightPx - strokePx).coerceAtLeast(0f)
                                ),
                                cornerRadius = pillCorner,
                                style = Stroke(width = strokePx)
                            )

                            val dropletCenterX = primaryPillWidthPx + currentGapPx + dropletRadiusPx
                            drawCircle(
                                brush = borderBrush,
                                radius = (dropletRadiusPx - halfStroke).coerceAtLeast(0f),
                                center = Offset(dropletCenterX, pillHeightPx * 0.5f),
                                style = Stroke(width = strokePx)
                            )
                        }
                    }
                }
        ) {
            // Sol Ana Kapsül Net İçeriği
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .layout { measurable, constraints ->
                        val reserveRightPx = (dropletDiameterDp + maxGapDp).roundToPx()
                        val primaryWidthPx = (constraints.maxWidth - reserveRightPx).coerceAtLeast(0)
                        val placeable = measurable.measure(
                            Constraints.fixed(primaryWidthPx, constraints.maxHeight)
                        )
                        layout(primaryWidthPx, constraints.maxHeight) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onExpandPrimary(currentPrimaryId) },
                            onLongPress = { onSwapOrder() }
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                IslandCompactContent(
                    payload = splitState.primary,
                    cutoutDeadZoneWidth = cutoutDeadZoneWidth
                )
            }

            // Sağdaki 36.dp İkincil Damla Net İçeriği (Faz-Atlamalı Layout Konumlandırma)
            Box(
                modifier = Modifier
                    .size(dropletDiameterDp)
                    .layout { measurable, constraints ->
                        val dPx = dropletDiameterDp.roundToPx()
                        val placeable = measurable.measure(Constraints.fixed(dPx, dPx))
                        layout(dPx, dPx) {
                            val maxGapPx = maxGapDp.toPx()
                            val currentGapPx = separationGapDp.value.dp.toPx()
                            // Sağ kenardan hedef konumuna göre anlık X kayması
                            val deltaXPx = (currentGapPx - maxGapPx).roundToInt()
                            placeable.placeRelative(deltaXPx, 0)
                        }
                    }
                    .align(Alignment.CenterEnd)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onExpandSecondary(currentSecondaryId) },
                            onLongPress = { onSwapOrder() }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                IslandPayloadBadgeIcon(
                    payload = splitState.secondary,
                    size = 22.dp
                )
            }
        }
    }
}
