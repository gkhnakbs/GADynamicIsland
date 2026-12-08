package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

@Immutable
data class SlotKinematics(
    val translationXPx: Float,
    val scale: Float,
    val alpha: Float
)

/**
 * Dinamik Ada'nın kamera deliğinden yatay genişleme/daralma, merkezden dışa içerik süzülmesi
 * (Center-Out Slide + Scale + Fade) ve sıvı damla (Split Metaball) kopma/birleşme matematiği.
 */
object IslandTransitionKinematics {
    const val SPLIT_MERGED_GAP_DP: Float = -36f
    const val SPLIT_DETACHED_GAP_DP: Float = 10f

    /**
     * Kamera deliği genişliği (ör. 32dp) ile Compact kapsül genişliği (172dp) arasındaki
     * yatay açılma oranını hesaplar. Elastik yay aşımını (overshoot > 1f) korur.
     */
    fun computeHorizontalExpansionProgress(
        currentWidthDp: Float,
        cutoutWidthDp: Float,
        compactWidthDp: Float = ObsidianMetrics.CompactWidth.value
    ): Float {
        val span = (compactWidthDp - cutoutWidthDp).coerceAtLeast(1f)
        return ((currentWidthDp - cutoutWidthDp) / span).coerceAtLeast(0f)
    }

    /**
     * Sol ve sağ slot içeriklerinin kamera merkezinden dışa doğru kayarak ve büyüyerek
     * (scale 0.58 -> 1.0) çıkmasını, kapanırken de tekrar kamera merkezine çekilmesini hesaplar.
     */
    fun computeSlotKinematics(
        expansionProgress: Float,
        isLeftSlot: Boolean,
        maxSlidePx: Float
    ): SlotKinematics {
        val clamped = expansionProgress.coerceIn(0f, 1f)
        val direction = if (isLeftSlot) 1f else -1f
        val translationX = (1f - clamped) * maxSlidePx * direction
        val scale = (0.58f + 0.42f * expansionProgress).coerceIn(0.45f, 1.08f)
        val alpha = ((clamped - 0.14f) / 0.72f).coerceIn(0f, 1f)
        return SlotKinematics(
            translationXPx = translationX,
            scale = scale,
            alpha = alpha
        )
    }

    /**
     * Siyah OLED kapsül gövdesinin kamera deliği üzerindeki görünürlük opaklığı:
     * - Açılırken kamera deliğinden çıktığı ilk milimetrelerde (0..10dp) hızla 1.0f olur.
     * - Kapanırken yatay daralma tamamlanana kadar 1.0f kalır, yalnızca kamera deliğinin
     *   üstüne indiği son 10dp içinde eriyerek kaybolur.
     */
    fun computeShellAlpha(
        currentWidthDp: Float,
        cutoutWidthDp: Float,
        isHiddenTarget: Boolean
    ): Float {
        val deltaDp = (currentWidthDp - cutoutWidthDp).coerceAtLeast(0f)
        return if (!isHiddenTarget) {
            (0.35f + (deltaDp / 10f) * 0.65f).coerceIn(0f, 1f)
        } else {
            (deltaDp / 10f).coerceIn(0f, 1f)
        }
    }

    /**
     * Split modundaki ikincil 36.dp damlanın ana kapsülden ayrışma oranı:
     * -36.dp (ana kapsül içinde gömülü) -> 0f, +10.dp (ayrılmış) -> 1f.
     */
    fun computeDropletDetachFraction(separationGapDp: Float): Float {
        val totalSpan = SPLIT_DETACHED_GAP_DP - SPLIT_MERGED_GAP_DP
        return ((separationGapDp - SPLIT_MERGED_GAP_DP) / totalSpan).coerceIn(0f, 1.15f)
    }

    fun computeDropletContentAlpha(separationGapDp: Float): Float {
        val fraction = computeDropletDetachFraction(separationGapDp).coerceIn(0f, 1f)
        return ((fraction - 0.25f) / 0.65f).coerceIn(0f, 1f)
    }

    fun computeDropletContentScale(separationGapDp: Float): Float {
        val fraction = computeDropletDetachFraction(separationGapDp)
        return (0.45f + 0.55f * fraction).coerceIn(0.40f, 1.08f)
    }
}

/**
 * Durum geçişlerini Composition fazını atlayarak (Modifier.layout ve Modifier.drawWithCache içinde)
 * 120Hz yay (spring) fiziğiyle ve 0 Recomposition ile çizen kök Compose bileşeni.
 *
 * Her senaryoda:
 * 1. Ekrana ilk gelişte (Hidden -> Aktif) kamera deliğinden (cutoutDeadZoneWidth) yatayda elastik yayla genişler.
 * 2. Ekrandan giderken (Aktif -> Hidden) yatayda kamera deliğine daralarak geri çekilir.
 * 3. Yeni bir durum yanına eklendiğinde veya çıktığında (Compact <-> Split) sıvı damla ana kapsülden
 *    yatayda kopar ve bittiğinde tekrar ana kapsülün içine çekilip birleşerek kaybolur.
 * 4. Durum değişimlerinde (Compact A -> Compact B) yatay kamera darbesi (rebound) ve merkezden dışa
 *    içerik süzülmesi (Center-Out Slide + Scale + Fade) uygular.
 */
@Composable
fun DynamicIslandHost(
    orchestrator: IslandEventOrchestrator,
    modifier: Modifier = Modifier,
    cutoutDeadZoneWidth: Dp = 32.dp
) {
    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()

    // Hidden durumuna geçildiğinde kapanma animasyonu kamera deliğine (cutoutDeadZoneWidth) ulaşana dek
    // son aktif görsel durumu korur:
    var lastActiveState by remember { mutableStateOf<IslandUiState?>(null) }
    if (uiState !is IslandUiState.Hidden) {
        lastActiveState = uiState
    }

    // Split -> Compact geçişinde ikincil damlanın "tak diye" yok olmaması, önce yatayda ana kapsülün
    // içine çekilip birleşmesi için Split durumunu birleşme tamamlanana kadar tutar:
    var retainedSplitState by remember { mutableStateOf<IslandUiState.Split?>(null) }
    // Expanded <-> Compact geçişlerinde her iki katmanın Frame-0'da aniden silinip takılma (jank)
    // yaratmaması ve GPU katmanında (graphicsLayer) ipeksi crossfade + ölçeklenme yapması için tutulur:
    var retainedExpandedPayload by remember { mutableStateOf< com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload?>(null) }
    var retainedCompactPayload by remember { mutableStateOf<com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload?>(null) }

    when (val s = uiState) {
        is IslandUiState.Split -> {
            retainedSplitState = s
            retainedCompactPayload = s.primary
        }
        is IslandUiState.Compact -> {
            retainedCompactPayload = s.payload
            if (retainedSplitState != null) {
                retainedSplitState = retainedSplitState!!.copy(primary = s.payload)
            }
        }
        is IslandUiState.Expanded -> {
            retainedSplitState = null
            retainedExpandedPayload = s.payload
            retainedCompactPayload = s.payload
        }
        IslandUiState.Hidden -> Unit
    }

    val context = LocalContext.current
    val deviceGeometry = rememberDeviceCutoutGeometry()
    val effectiveCutoutWidthDp = if (cutoutDeadZoneWidth != 32.dp) {
        cutoutDeadZoneWidth.value
    } else {
        deviceGeometry.widthDp
    }
    val compactWidthDp = deviceGeometry.compactWidthDp
    val compactHeightDp = deviceGeometry.compactHeightDp
    val splitWidthDp = deviceGeometry.splitWidthDp
    val expandedWidthDp = deviceGeometry.expandedWidthDp
    val callCompactWidthDp = deviceGeometry.wideCompactWidthDp
    val statusBarTopDp = deviceGeometry.statusBarClearanceDp
    val expandedTotalHeightDp = ObsidianMetrics.ExpandedHeight.value + statusBarTopDp

    // Faz Atlama (Phase-Skipping) için Animatable değerleri doğrudan kamera deliği boyutunda
    // başlar ve Composition içinde DEĞİL, yalnızca Layout ve Draw fazlarında okunur (0 Recomposition).
    val animWidthDp = remember { Animatable(effectiveCutoutWidthDp) }
    val animHeightDp = remember { Animatable(compactHeightDp) }
    val animCornerDp = remember { Animatable(50f) }
    val horizontalReboundDp = remember { Animatable(0f) }

    var wasHidden by remember { mutableStateOf(true) }
    var wasExpanded by remember { mutableStateOf(false) }
    var isFullyCollapsedInCutout by remember { mutableStateOf(uiState is IslandUiState.Hidden) }
    var lastCompactPayloadId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(
        uiState,
        effectiveCutoutWidthDp,
        compactWidthDp,
        callCompactWidthDp,
        compactHeightDp,
        splitWidthDp,
        expandedWidthDp,
        expandedTotalHeightDp
    ) {
        val isNowHidden = uiState is IslandUiState.Hidden
        val isNowExpanded = uiState is IslandUiState.Expanded
        val targetW = when (val s = uiState) {
            is IslandUiState.Compact -> {
                if (usesWideCompactWidth(s.payload)) {
                    callCompactWidthDp
                } else {
                    compactWidthDp
                }
            }
            is IslandUiState.Split -> splitWidthDp
            is IslandUiState.Expanded -> expandedWidthDp
            IslandUiState.Hidden -> effectiveCutoutWidthDp
        }
        val targetH = when (uiState) {
            is IslandUiState.Compact, is IslandUiState.Split -> compactHeightDp
            is IslandUiState.Expanded -> expandedTotalHeightDp
            IslandUiState.Hidden -> compactHeightDp
        }
        val targetCorner = if (uiState is IslandUiState.Expanded) {
            ObsidianMetrics.ExpandedCornerRadius.value
        } else {
            50f
        }

        if (!isNowHidden) {
            isFullyCollapsedInCutout = false
            if (wasHidden) {
                wasHidden = false
                // Kamera deliğinden ilk çıkışta başlangıç karesini garantiye al ve bir sonraki
                // 120Hz VSYNC karesinde yatay genişlemeyi başlat (yüzey uyanma atlamasını %100 önler).
                if (animWidthDp.value <= effectiveCutoutWidthDp + 2f || animWidthDp.value >= targetW - 1f) {
                    animWidthDp.snapTo(effectiveCutoutWidthDp)
                    animHeightDp.snapTo(compactHeightDp)
                    animCornerDp.snapTo(50f)
                }
                withFrameNanos { }
            } else if (!wasExpanded && isNowExpanded) {
                // Compact -> Expanded geçişinde WindowManager yüzey boyutlandırmasının
                // ilk kareyle senkronize olması için tek VSYNC karesi hizala:
                withFrameNanos { }
            }
            wasExpanded = isNowExpanded

            // Compact A -> Compact B durum değişimlerinde yatay kamera daralma-genişleme (rebound) darbesi
            val compactPayloadId = (uiState as? IslandUiState.Compact)?.payload?.id
            val prevId = lastCompactPayloadId
            lastCompactPayloadId = compactPayloadId
            val shouldRebound = prevId != null &&
                compactPayloadId != null &&
                prevId != compactPayloadId &&
                retainedSplitState == null &&
                retainedExpandedPayload == null &&
                abs(animWidthDp.value - compactWidthDp) < 12f

            val damping = when {
                isNowExpanded -> 0.80f
                retainedExpandedPayload != null -> 0.86f
                else -> 0.72f
            }
            val stiffness = when {
                isNowExpanded -> 340f
                retainedExpandedPayload != null -> 380f
                else -> 310f
            }

            coroutineScope {
                if (shouldRebound) {
                    launch {
                        horizontalReboundDp.animateTo(
                            targetValue = -38f,
                            animationSpec = spring(dampingRatio = 0.90f, stiffness = 780f)
                        )
                        horizontalReboundDp.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.70f, stiffness = 320f)
                        )
                    }
                } else {
                    launch { horizontalReboundDp.snapTo(0f) }
                }
                launch {
                    animWidthDp.animateTo(
                        targetValue = targetW,
                        animationSpec = spring(dampingRatio = damping, stiffness = stiffness)
                    )
                }
                launch {
                    animHeightDp.animateTo(
                        targetValue = targetH,
                        animationSpec = spring(dampingRatio = damping, stiffness = stiffness)
                    )
                }
                launch {
                    animCornerDp.animateTo(
                        targetValue = targetCorner,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 380f)
                    )
                }
            }
            if (!isNowExpanded) {
                retainedExpandedPayload = null
            }
        } else {
            wasHidden = true
            wasExpanded = false
            lastCompactPayloadId = null
            coroutineScope {
                launch { horizontalReboundDp.snapTo(0f) }
                launch {
                    animCornerDp.animateTo(
                        targetValue = 50f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 380f)
                    )
                }
                launch {
                    animHeightDp.animateTo(
                        targetValue = compactHeightDp,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f)
                    )
                }
                launch {
                    animWidthDp.animateTo(
                        targetValue = effectiveCutoutWidthDp,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f)
                    )
                }
            }
            retainedSplitState = null
            retainedExpandedPayload = null
            isFullyCollapsedInCutout = true
        }
    }

    val effectiveActiveState = if (uiState is IslandUiState.Hidden) lastActiveState else uiState
    val isHiddenTarget = uiState is IslandUiState.Hidden

    if (effectiveActiveState == null || (isHiddenTarget && isFullyCollapsedInCutout)) {
        return
    }

    val currentUiState by rememberUpdatedState(uiState)
    val activeSplitToRender = (uiState as? IslandUiState.Split) ?: retainedSplitState

    val expansionProgressProvider: () -> Float = remember(effectiveCutoutWidthDp, compactWidthDp) {
        {
            val effectiveWidthDp = (animWidthDp.value + horizontalReboundDp.value)
                .coerceAtLeast(effectiveCutoutWidthDp)
            IslandTransitionKinematics.computeHorizontalExpansionProgress(
                currentWidthDp = effectiveWidthDp,
                cutoutWidthDp = effectiveCutoutWidthDp,
                compactWidthDp = compactWidthDp
            )
        }
    }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier.fillMaxSize()
    ) {
        if (activeSplitToRender != null && effectiveActiveState !is IslandUiState.Expanded && retainedExpandedPayload == null) {
            val isSplitCurrentlyActive = uiState is IslandUiState.Split && !isHiddenTarget
            Box(
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val effectiveWidthDp = (animWidthDp.value + horizontalReboundDp.value)
                            .dp
                            .coerceAtLeast(effectiveCutoutWidthDp.dp)
                        val wPx = effectiveWidthDp.roundToPx().coerceIn(0, constraints.maxWidth)
                        val hPx = animHeightDp.value.dp.roundToPx().coerceIn(0, constraints.maxHeight)
                        val placeable = measurable.measure(Constraints.fixed(wPx, hPx))
                        layout(wPx, hPx) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .graphicsLayer {
                        alpha = IslandTransitionKinematics.computeShellAlpha(
                            currentWidthDp = animWidthDp.value,
                            cutoutWidthDp = effectiveCutoutWidthDp,
                            isHiddenTarget = isHiddenTarget
                        )
                    }
            ) {
                IslandSplitMetaballContent(
                    splitState = activeSplitToRender,
                    cutoutDeadZoneWidth = effectiveCutoutWidthDp.dp,
                    compactWidthDp = compactWidthDp.dp,
                    dropletDiameterDp = compactHeightDp.dp,
                    isSplitActive = isSplitCurrentlyActive,
                    primaryExpansionProgressProvider = expansionProgressProvider,
                    onExpandPrimary = { id -> orchestrator.expandPayload(id) },
                    onExpandSecondary = { id -> orchestrator.expandPayload(id) },
                    onSwapOrder = { orchestrator.swapSplitOrder() },
                    onMergeCollapseFinished = {
                        if (currentUiState !is IslandUiState.Split) {
                            retainedSplitState = null
                        }
                    }
                )
            }
        } else {
            val isExpanded = effectiveActiveState is IslandUiState.Expanded
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    // 1. Faz Atlama (Phase-Skipping): Boyutlandırma yalnızca Layout fazında çalışır
                    .layout { measurable, constraints ->
                        val effectiveWidthDp = (animWidthDp.value + horizontalReboundDp.value)
                            .dp
                            .coerceAtLeast(effectiveCutoutWidthDp.dp)
                        val wPx = effectiveWidthDp.roundToPx().coerceIn(0, constraints.maxWidth)
                        val hPx = animHeightDp.value.dp.roundToPx().coerceIn(0, constraints.maxHeight)
                        val placeable = measurable.measure(Constraints.fixed(wPx, hPx))
                        layout(wPx, hPx) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    // 2. Faz Atlama (Phase-Skipping): Her karede ContinuousSquircleShape ve clip=true
                    // tahsis etmek yerine yalnızca kamera deliği alfa maskesi Layer fazında uygulanır
                    .graphicsLayer {
                        alpha = IslandTransitionKinematics.computeShellAlpha(
                            currentWidthDp = animWidthDp.value,
                            cutoutWidthDp = effectiveCutoutWidthDp,
                            isHiddenTarget = isHiddenTarget
                        )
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
                            val r = animCornerDp.value.dp.toPx().coerceIn(0f, maxRadius)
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
                                    is IslandUiState.Compact -> {
                                        val alert = s.payload as? IslandPayload.TransientSystemAlert
                                        if (alert?.copyableText != null) {
                                            IslandServiceBridge.copyOtpToClipboard(context, alert)
                                        } else {
                                            orchestrator.expandPayload(s.payload.id)
                                        }
                                    }
                                    is IslandUiState.Split -> orchestrator.expandPayload(s.primary.id)
                                    is IslandUiState.Expanded -> {
                                        val alert = s.payload as? IslandPayload.TransientSystemAlert
                                        if (alert?.copyableText != null) {
                                            IslandServiceBridge.copyOtpToClipboard(context, alert)
                                        } else {
                                            orchestrator.collapseToCompact()
                                        }
                                    }
                                    IslandUiState.Hidden -> Unit
                                }
                            },
                            onLongPress = {
                                when (val s = currentUiState) {
                                    is IslandUiState.Compact -> orchestrator.expandPayload(s.payload.id)
                                    is IslandUiState.Split -> orchestrator.swapSplitOrder()
                                    is IslandUiState.Expanded -> orchestrator.collapseToCompact()
                                    else -> Unit
                                }
                            }
                        )
                    }
            ) {
                val compactPayloadToRender = (effectiveActiveState as? IslandUiState.Compact)?.payload
                    ?: retainedCompactPayload
                val expandedPayloadToRender = (effectiveActiveState as? IslandUiState.Expanded)?.payload
                    ?: retainedExpandedPayload

                // Katman A: Compact İçerik (Genişlerken ilk %28'de yumuşakça erir, daralırken son %28'de belirir)
                if (compactPayloadToRender != null) {
                    val activeCompactBoxWidthDp = if (usesWideCompactWidth(compactPayloadToRender)) {
                        callCompactWidthDp
                    } else {
                        compactWidthDp
                    }
                    val compactVerticalPadding = ((compactHeightDp.dp - 24.dp) * 0.5f)
                        .coerceIn(2.dp, ObsidianMetrics.CompactPaddingVertical)
                    Box(
                        modifier = Modifier
                            .size(
                                width = activeCompactBoxWidthDp.dp,
                                height = compactHeightDp.dp
                            )
                            .graphicsLayer {
                                val hSpan = (expandedTotalHeightDp - compactHeightDp)
                                    .coerceAtLeast(1f)
                                val expandHeightFrac = ((animHeightDp.value - compactHeightDp) / hSpan)
                                    .coerceIn(0f, 1f)
                                alpha = (1f - (expandHeightFrac / 0.28f)).coerceIn(0f, 1f)
                            }
                            .padding(
                                horizontal = ObsidianMetrics.CompactPaddingHorizontal,
                                vertical = compactVerticalPadding
                            )
                    ) {
                        IslandCompactContent(
                            payload = compactPayloadToRender,
                            cutoutDeadZoneWidth = effectiveCutoutWidthDp.dp,
                            pillHeight = compactHeightDp.dp,
                            expansionProgressProvider = expansionProgressProvider
                        )
                    }
                }

                // Katman B: Expanded İçerik (Hem açılırken hem kapanırken Frame-0'da silinmeden
                // kamera merkezinden orantılı scaleX/scaleY ve alpha ile 120Hz süzülür)
                if (expandedPayloadToRender != null) {
                    Box(
                        modifier = Modifier
                            .size(
                                width = expandedWidthDp.dp,
                                height = expandedTotalHeightDp.dp
                            )
                            .graphicsLayer {
                                val hSpan = (expandedTotalHeightDp - compactHeightDp)
                                    .coerceAtLeast(1f)
                                val expandHeightFrac = ((animHeightDp.value - compactHeightDp) / hSpan)
                                    .coerceIn(0f, 1f)
                                transformOrigin = TransformOrigin(0.5f, 0f)
                                scaleX = (animWidthDp.value / expandedWidthDp).coerceIn(0.42f, 1.05f)
                                scaleY = (0.62f + 0.38f * expandHeightFrac).coerceIn(0.58f, 1.05f)
                                alpha = ((expandHeightFrac - 0.10f) / 0.52f).coerceIn(0f, 1f)
                            }
                    ) {
                        IslandExpandedContent(
                            payload = expandedPayloadToRender,
                            orchestrator = orchestrator
                        )
                    }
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
