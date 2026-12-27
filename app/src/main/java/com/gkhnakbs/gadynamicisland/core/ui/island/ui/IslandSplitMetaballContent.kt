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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import kotlin.math.roundToInt

/**
 * Split (Çoklu Görev / Bölünmüş Ada) modundaki sıvı ayrışma ve birleşme (Metaball Detach & Merge) bileşeni.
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
internal fun isMetaballBridgeActive(
    separationGapDp: Float,
    isAnimating: Boolean,
    detachedGapDp: Float = IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP
): Boolean = isAnimating || separationGapDp < detachedGapDp - 0.5f

@Composable
fun IslandSplitMetaballContent(
    splitState: IslandUiState.Split,
    cutoutDeadZoneWidth: Dp,
    onExpandPrimary: (String) -> Unit,
    onExpandSecondary: (String) -> Unit,
    onSwapOrder: () -> Unit,
    modifier: Modifier = Modifier,
    compactWidthDp: Dp = ObsidianMetrics.CompactWidth,
    dropletDiameterDp: Dp = ObsidianMetrics.SplitBubbleSize,
    isSplitActive: Boolean = true,
    primaryExpansionProgressProvider: () -> Float = { 1f },
    separationGapStateProvider: ((Float) -> Unit)? = null,
    onMergeCollapseFinished: () -> Unit = {}
) {
    SideEffect {
        if (IslandDiagnostics.isEnabled) {
            IslandDiagnostics.splitRecompositions.incrementAndGet()
        }
    }
    val density = LocalDensity.current
    val motionConfig by IslandMotionTuning.config.collectAsStateWithLifecycle()
    val currentOnMergeCollapseFinished by rememberUpdatedState(onMergeCollapseFinished)
    val currentGapObserver by rememberUpdatedState(separationGapStateProvider)
    val mergedGapDp = -dropletDiameterDp.value

    // Damlanın ana kapsülden kopma mesafesi:
    // -dropletDiameterDp (tamamen ana kapsülün sağ ucunun içinde gömülü) <-> +10.dp (ayrılmış)
    // Animatable değeri yalnızca Draw ve Layout fazlarında okunur (0 Recomposition).
    val separationGapDp = remember { Animatable(mergedGapDp) }
    var lastPairKey by remember { mutableStateOf("") }

    LaunchedEffect(isSplitActive, splitState.primary.id, splitState.secondary.id, mergedGapDp) {
        IslandDiagnostics.isSplitMorphRunning.value = true
        var morphCompleted = false
        try {
            if (isSplitActive) {
                val pairKey = "${splitState.primary.id}|${splitState.secondary.id}"
                if (lastPairKey.isNotEmpty() && lastPairKey != pairKey && separationGapDp.value > -20f) {
                    // Görev sırası değiştiğinde (Swap) veya ikincil görev değiştiğinde
                    // önce ana kapsülün içine doğru yatayda çekilip sıvı birleşme yapar
                    separationGapDp.animateTo(
                        targetValue = mergedGapDp * 0.78f,
                        animationSpec = spring(
                            dampingRatio = 0.88f,
                            stiffness = motionConfig.effectiveStiffness(520f)
                        )
                    ) {
                        currentGapObserver?.invoke(value)
                    }
                }
                lastPairKey = pairKey
                // Ana kapsülün sağ kenarından yatayda sıvı köprüyle süzülerek kopma (iOS Elastik Yay)
                separationGapDp.animateTo(
                    targetValue = IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP,
                    animationSpec = spring(
                        dampingRatio = 0.68f,
                        stiffness = motionConfig.effectiveStiffness(340f)
                    )
                ) {
                    currentGapObserver?.invoke(value)
                }
            } else {
                // İkincil durum sonlandığında (Split -> Compact / Hidden):
                // Damla aniden silinmez, yatayda sola doğru ana kapsülün içine çekilip birleşerek kaybolur
                separationGapDp.animateTo(
                    targetValue = mergedGapDp,
                    animationSpec = spring(
                        dampingRatio = 0.86f,
                        stiffness = motionConfig.effectiveStiffness(420f)
                    )
                ) {
                    currentGapObserver?.invoke(value)
                }
                currentOnMergeCollapseFinished()
            }
            morphCompleted = true
        } finally {
            if (morphCompleted) {
                IslandDiagnostics.isSplitMorphRunning.value = false
                IslandDiagnostics.splitMorphCompletedSeq.value += 1L
            }
        }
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
    val currentIsSplitActive by rememberUpdatedState(isSplitActive)
    val currentOnExpandPrimary by rememberUpdatedState(onExpandPrimary)
    val currentOnExpandSecondary by rememberUpdatedState(onExpandSecondary)
    val currentOnSwapOrder by rememberUpdatedState(onSwapOrder)

    Box(modifier = modifier.fillMaxSize()) {
        // =========================================================================
        // KATMAN 1: SİYAH SIVI KÜTLE KATMANI (Metaball Blur + Alpha Thresholding)
        // =========================================================================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val bridgeActive = isMetaballBridgeActive(
                        separationGapDp = separationGapDp.value,
                        isAnimating = separationGapDp.isRunning
                    )
                    compositingStrategy = if (bridgeActive) {
                        CompositingStrategy.Offscreen
                    } else {
                        CompositingStrategy.Auto
                    }
                    renderEffect = if (bridgeActive) metaballRenderEffect else null
                }
                .drawWithCache {
                    val compactWidthPx = compactWidthDp.toPx()
                    val dropletDiameterPx = dropletDiameterDp.toPx()
                    val dropletRadiusPx = dropletDiameterPx * 0.5f
                    // Sol ana kapsül genişliği her zaman en fazla 172.dp (CompactWidth) olur;
                    // Compact -> Split geçişinin ilk karesinde 126.dp'ye çökme hatasını tamamen önler.
                    val primaryPillWidthPx = size.width.coerceAtMost(compactWidthPx).coerceAtLeast(0f)
                    val pillHeightPx = size.height.coerceAtMost(dropletDiameterPx)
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

                        // 2. Sağdan Kopan / Geri Yutulan 36.dp Dairesel Siyah Damla (#000000 VoidBase OLED)
                        val dropletLeftX = (primaryPillWidthPx + currentGapPx)
                            .coerceAtLeast(0f)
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
                    val compactWidthPx = compactWidthDp.toPx()
                    val dropletDiameterPx = dropletDiameterDp.toPx()
                    val dropletRadiusPx = dropletDiameterPx * 0.5f
                    val primaryPillWidthPx = size.width.coerceAtMost(compactWidthPx).coerceAtLeast(0f)
                    val pillHeightPx = size.height.coerceAtMost(dropletDiameterPx)
                    val pillCorner = CornerRadius(
                        (pillHeightPx - strokePx) * 0.5f,
                        (pillHeightPx - strokePx) * 0.5f
                    )
                    val borderBrush = ObsidianColors.SubtleSurfaceBorderBrush

                    onDrawWithContent {
                        drawContent()

                        val currentGapPx = separationGapDp.value.dp.toPx()
                        // Ana kapsül konturu her zaman çizilir; damla konturu ise ayrıştığında netleşir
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

                        if (currentGapPx >= 1.5f) {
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
            // Sol Ana Kapsül Net İçeriği (172.dp sabit hedef genişlik)
            val compactVerticalPadding = ((dropletDiameterDp - 24.dp) * 0.5f)
                .coerceIn(2.dp, ObsidianMetrics.CompactPaddingVertical)
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .layout { measurable, constraints ->
                        val targetPrimaryPx = compactWidthDp.roundToPx()
                        val primaryWidthPx = constraints.maxWidth.coerceAtMost(targetPrimaryPx).coerceAtLeast(0)
                        val placeable = measurable.measure(
                            Constraints.fixed(primaryWidthPx, constraints.maxHeight)
                        )
                        layout(primaryWidthPx, constraints.maxHeight) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { currentOnExpandPrimary(currentPrimaryId) },
                            onLongPress = { currentOnSwapOrder() }
                        )
                    }
                    .padding(
                        horizontal = ObsidianMetrics.CompactPaddingHorizontal,
                        vertical = compactVerticalPadding
                    ),
                contentAlignment = Alignment.Center
            ) {
                IslandCompactContent(
                    payload = splitState.primary,
                    cutoutDeadZoneWidth = cutoutDeadZoneWidth,
                    pillHeight = dropletDiameterDp,
                    expansionProgressProvider = primaryExpansionProgressProvider
                )
            }

            // Sağdaki İkincil Damla Net İçeriği (Faz-Atlamalı Layout + Scale/Fade Konumlandırma)
            val secondaryIconSize = (dropletDiameterDp - 12.dp).coerceIn(18.dp, 26.dp)
            Box(
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val dPx = dropletDiameterDp.roundToPx()
                        val placeable = measurable.measure(Constraints.fixed(dPx, dPx))
                        val primaryPx = constraints.maxWidth.coerceAtMost(compactWidthDp.roundToPx())
                        val currentGapPx = separationGapDp.value.dp.toPx()
                        val dropletLeftX = (primaryPx + currentGapPx).roundToInt().coerceAtLeast(0)
                        val topY = ((constraints.maxHeight - dPx) / 2).coerceAtLeast(0)
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.placeRelative(dropletLeftX, topY)
                        }
                    }
                    .graphicsLayer {
                        val gapDp = separationGapDp.value
                        val scale = IslandTransitionKinematics.computeDropletContentScale(gapDp)
                        scaleX = scale
                        scaleY = scale
                        alpha = IslandTransitionKinematics.computeDropletContentAlpha(gapDp)
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                if (currentIsSplitActive) {
                                    currentOnExpandSecondary(currentSecondaryId)
                                }
                            },
                            onLongPress = {
                                if (currentIsSplitActive) {
                                    currentOnSwapOrder()
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                IslandPayloadBadgeIcon(
                    payload = splitState.secondary,
                    size = secondaryIconSize
                )
            }
        }
    }
}
