package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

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
    const val SPLIT_MERGED_GAP_DP: Float = -37f
    val SPLIT_DETACHED_GAP_DP: Float = ObsidianMetrics.SplitGap.value

    /**
     * Kamera deliği genişliği (ör. 32dp) ile Compact kapsül genişliği arasındaki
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
     * Split modundaki ikincil damlanın ana kapsülden ayrışma oranı:
     * -37.dp (ana kapsül içinde gömülü) -> 0f, +8.dp (ayrılmış) -> 1f.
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
 * Pure, unit-testable content choreography and shared-element arc math (Phase 3).
 * - Incoming content starts at ~30% of the morph: alpha 0->1, uniform scale 0.9->1, blur 8->0.
 * - Text never stretches (strictly uniform scaleX == scaleY) and never reflows.
 * - Timer shared element follows a cutout-avoiding arc: drops below camera first on expand,
 *   rises last on collapse.
 */
object IslandChoreographyKinematics {
    const val DEFAULT_REVEAL_START: Float = 0.30f
    const val DEFAULT_INCOMING_MIN_SCALE: Float = 0.90f
    const val DEFAULT_MAX_BLUR_DP: Float = 8f
    const val DEFAULT_BLUR_CLEAR_FRACTION: Float = 0.55f

    fun computeExpandMorphProgress(
        currentWidthDp: Float,
        currentHeightDp: Float,
        compactWidthDp: Float,
        compactHeightDp: Float,
        expandedWidthDp: Float,
        expandedHeightDp: Float
    ): Float {
        val wSpan = (expandedWidthDp - compactWidthDp).coerceAtLeast(1f)
        val hSpan = (expandedHeightDp - compactHeightDp).coerceAtLeast(1f)
        val wFrac = ((currentWidthDp - compactWidthDp) / wSpan).coerceIn(0f, 1f)
        val hFrac = ((currentHeightDp - compactHeightDp) / hSpan).coerceIn(0f, 1f)
        return (0.40f * wFrac + 0.60f * hFrac).coerceIn(0f, 1f)
    }

    fun computeIncomingProgress(
        morphProgress: Float,
        revealStart: Float = DEFAULT_REVEAL_START
    ): Float {
        val safeStart = revealStart.coerceIn(0f, 0.95f)
        val denom = (1f - safeStart).coerceAtLeast(0.01f)
        return ((morphProgress - safeStart) / denom).coerceIn(0f, 1f)
    }

    fun computeIncomingScale(incomingProgress: Float): Float {
        return DEFAULT_INCOMING_MIN_SCALE + (1f - DEFAULT_INCOMING_MIN_SCALE) * incomingProgress.coerceIn(0f, 1f)
    }

    /**
     * Quadratic ease-out focus sweep: blurs from maxBlurDp (8dp) to 0dp across
     * incomingProgress in 0..0.55 (morph 30% -> 68.5%) so the slow spring tail runs
     * completely blur-free with zero offscreen FBO overhead.
     */
    fun computeIncomingBlurDp(
        incomingProgress: Float,
        maxBlurDp: Float = DEFAULT_MAX_BLUR_DP
    ): Float {
        if (incomingProgress <= 0f || incomingProgress >= DEFAULT_BLUR_CLEAR_FRACTION || maxBlurDp <= 0f) return 0f
        val t = 1f - (incomingProgress / DEFAULT_BLUR_CLEAR_FRACTION)
        return maxBlurDp * t * t
    }

    /** Horizontal progress for shared timer: delayed so it clears the cutout before crossing. */
    fun computeTimerArcFractionX(morphProgress: Float): Float {
        val p = morphProgress.coerceIn(0f, 1f)
        return p * p
    }

    /** Vertical progress for shared timer: drops below cutout quickly on expand, rises last on collapse. */
    fun computeTimerArcFractionY(morphProgress: Float): Float {
        val p = morphProgress.coerceIn(0f, 1f)
        val inv = 1f - p
        return 1f - inv * inv
    }

    /**
     * Quantizes continuous blur (dp) into discrete pre-allocated RenderEffect slots
     * (0 = no blur / settled / fallback, 1..stepCount = increasing blur radius).
     */
    fun resolveQuantizedBlurStep(
        blurDp: Float,
        maxBlurDp: Float = DEFAULT_MAX_BLUR_DP,
        stepCount: Int = 4
    ): Int {
        if (blurDp < 0.8f || maxBlurDp <= 0f || stepCount <= 0) return 0
        return ((blurDp / maxBlurDp) * stepCount).roundToInt().coerceIn(1, stepCount)
    }

    fun computeAxisFraction(
        currentDp: Float,
        compactDp: Float,
        expandedDp: Float
    ): Float {
        val span = (expandedDp - compactDp).coerceAtLeast(1f)
        return ((currentDp - compactDp) / span).coerceIn(0f, 1f)
    }

    fun isGeometrySettledAtTarget(
        currentWidthDp: Float,
        currentHeightDp: Float,
        targetWidthDp: Float,
        targetHeightDp: Float,
        horizontalReboundDp: Float = 0f,
        currentOffsetXPx: Float = 0f,
        targetOffsetXPx: Float = 0f,
        epsilonDp: Float = 0.5f
    ): Boolean {
        return abs(currentWidthDp - targetWidthDp) < epsilonDp &&
            abs(currentHeightDp - targetHeightDp) < epsilonDp &&
            abs(horizontalReboundDp) < epsilonDp &&
            abs(currentOffsetXPx - targetOffsetXPx) < epsilonDp
    }

    fun shouldBypassSettledExpandedChoreography(
        isExpanded: Boolean,
        isMorphActive: Boolean,
        currentWidthDp: Float,
        currentHeightDp: Float,
        expandedWidthDp: Float,
        expandedHeightDp: Float,
        currentOffsetXPx: Float
    ): Boolean {
        return isExpanded && !isMorphActive && isGeometrySettledAtTarget(
            currentWidthDp = currentWidthDp,
            currentHeightDp = currentHeightDp,
            targetWidthDp = expandedWidthDp,
            targetHeightDp = expandedHeightDp,
            currentOffsetXPx = currentOffsetXPx,
            targetOffsetXPx = 0f
        )
    }

    fun shouldBypassMorphClipPath(
        morphRunning: Boolean,
        isHiddenTarget: Boolean,
        showSplitLayer: Boolean,
        isGeometrySettled: Boolean,
        hasRetainedExpandedMismatch: Boolean
    ): Boolean {
        return !morphRunning &&
            isGeometrySettled &&
            !hasRetainedExpandedMismatch &&
            !isHiddenTarget &&
            !showSplitLayer
    }
}

/**
 * Phase 2: ALL states (Hidden, Idle, Compact, Split, Expanded) rendered as ONE continuous
 * black (#000000) squircle physical object growing out of the camera cutout.
 *
 * - Zero container swap on Compact <-> Split (single persistent tree + IslandCompactContent).
 * - Zero shell alpha fade-in (opaque #000000 shape morphs width/height/radius/offset).
 * - Zero-allocation cached squircle Path (rebuilt only when geometry changes; capsule fast-path).
 * - Zero WindowManager X jump (off-center cutouts animate horizontally inside .layout {}).
 * - Zero border & zero shadow on the Idle pill; zero frames/wakeups while idle.
 * - Transition-only Offscreen metaball RenderEffect during Split detach/merge only.
 * - Reports exact spring settle via orchestrator.onVisualTransitionSettled() (fixes hide stall).
 */
@Composable
fun DynamicIslandHost(
    orchestrator: IslandEventOrchestrator,
    modifier: Modifier = Modifier,
    cutoutDeadZoneWidth: Dp = 32.dp
) {
    SideEffect {
        if (IslandDiagnostics.isEnabled) {
            IslandDiagnostics.hostRecompositions.incrementAndGet()
        }
    }
    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()
    val boundsProfile by orchestrator.windowBoundsProfile.collectAsStateWithLifecycle()
    val canRestoreDismissed by orchestrator.canRestoreDismissed.collectAsStateWithLifecycle()

    // Retained visual references prevent Frame-0 pops while morphing out
    var lastActiveState by remember { mutableStateOf<IslandUiState?>(null) }
    if (uiState !is IslandUiState.Hidden) {
        lastActiveState = uiState
    }

    var retainedSplitState by remember { mutableStateOf<IslandUiState.Split?>(null) }
    var retainedExpandedPayload by remember { mutableStateOf<IslandPayload?>(null) }
    var retainedCompactPayload by remember { mutableStateOf<IslandPayload?>(null) }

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
        IslandUiState.Idle, IslandUiState.Hidden -> Unit
    }

    // Updated via SideEffect (zero recompositions) and consumed via snapshotFlow in leaf animations
    val compactActiveState = remember { mutableStateOf(false) }
    SideEffect {
        compactActiveState.value = uiState is IslandUiState.Compact || uiState is IslandUiState.Split
    }

    val context = LocalContext.current
    val density = LocalDensity.current
    val hostView = LocalView.current
    val deviceGeometry = rememberDeviceCutoutGeometry()
    val motionConfig by IslandMotionTuning.config.collectAsStateWithLifecycle()
    val reduceMotionEnabled by IslandMotionTuning.reduceMotionEnabled.collectAsStateWithLifecycle()
    val motionScope = rememberCoroutineScope()

    // Pre-allocated quantized incoming blur steps (index 0 = null / no blur; 1..4 = 2, 4, 6, 8 dp).
    // Guarded by API 31+ with null fallback so older/unsupported devices skip blur cleanly.
    val incomingBlurSteps = remember(density, motionConfig.incomingBlurMaxDp) {
        val stepCount = 4
        val maxBlur = motionConfig.incomingBlurMaxDp.coerceAtLeast(0f)
        Array<androidx.compose.ui.graphics.RenderEffect?>(stepCount + 1) { idx ->
            if (idx == 0 || maxBlur <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                null
            } else {
                val rDp = (maxBlur * idx) / stepCount
                val rPx = with(density) { rDp.dp.toPx() }.coerceAtLeast(0.5f)
                runCatching {
                    RenderEffect.createBlurEffect(rPx, rPx, Shader.TileMode.DECAL)
                        .asComposeRenderEffect()
                }.getOrNull()
            }
        }
    }

    LaunchedEffect(motionConfig.slowMotionEnabled) {
        orchestrator.setSlowMotionActive(motionConfig.slowMotionEnabled)
    }

    val metaballRenderEffect = remember(density) {
        val blurRadiusPx = with(density) { 8.5.dp.toPx() }
        val blurEffect = RenderEffect.createBlurEffect(
            blurRadiusPx,
            blurRadiusPx,
            Shader.TileMode.DECAL
        )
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

    BoxWithConstraints(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier.fillMaxSize()
    ) {
        val containerMaxWidthDp = if (maxWidth.value > 0f && maxWidth.value.isFinite()) {
            maxWidth.value
        } else {
            deviceGeometry.expandedCallWidthDp
        }
        val effectiveCutoutWidthDp = if (cutoutDeadZoneWidth != 32.dp) {
            cutoutDeadZoneWidth.value
        } else {
            deviceGeometry.widthDp
        }
        val idleWidthDp = deviceGeometry.idleWidthDp
        val compactWidthDp = deviceGeometry.compactWidthDp * motionConfig.compactWidthScale
        val compactHeightDp = deviceGeometry.compactHeightDp
        val splitWidthDp = deviceGeometry.splitWidthDp
        // Keep target expanded widths decoupled from BoxWithConstraints.maxWidth so shrinking
        // the WindowManager bounds on settle never re-triggers the spring LaunchedEffect!
        val expandedWidthDp = deviceGeometry.expandedWidthDp
        val callCompactWidthDp = deviceGeometry.wideCompactWidthDp
        val statusBarTopDp = deviceGeometry.statusBarClearanceDp
        val standardExpandedTotalHeightDp =
            (ObsidianMetrics.ExpandedHeight.value + statusBarTopDp) * motionConfig.expandedHeightScale
        val callExpandedTotalHeightDp = ObsidianMetrics.computeExpandedCallTotalHeightDp(compactHeightDp)
        val callExpandedWidthDp = deviceGeometry.expandedCallWidthDp
        val chargeExpandedTotalHeightDp = ObsidianMetrics.computeExpandedChargeTotalHeightDp(compactHeightDp)

        val mergedGapDp = -compactHeightDp
        val animWidthDp = remember {
            Animatable(
                when (uiState) {
                    IslandUiState.Idle -> idleWidthDp
                    IslandUiState.Hidden -> effectiveCutoutWidthDp
                    else -> compactWidthDp
                }
            )
        }
        val animHeightDp = remember { Animatable(compactHeightDp) }
        val animCornerDp = remember { Animatable(50f) }
        val horizontalReboundDp = remember { Animatable(0f) }
        val animOffsetXPx = remember { Animatable(deviceGeometry.centerX.toFloat()) }
        val separationGapDp = remember { Animatable(mergedGapDp) }

        // Phase 4: Zero-recomposition tactile gesture animatables (press 1.03 + 1:1 rubber-band drag)
        val pressScale = remember { Animatable(1f) }
        val dragOffsetXPx = remember { Animatable(0f) }
        val dragOffsetYPx = remember { Animatable(0f) }
        val liveDragXPx = remember { mutableFloatStateOf(0f) }
        val liveDragYPx = remember { mutableFloatStateOf(0f) }
        val isDraggingGesture = remember { mutableStateOf(false) }
        val pressJobRef = remember { arrayOfNulls<Job>(1) }
        val dragReleaseJobRef = remember { arrayOfNulls<Job>(1) }
        val hapticLatch = remember { IslandGestureKinematics.ThresholdHapticLatch() }

        // Outgoing fast-fade (~100 ms) visibility gates for interruptible content choreography
        val compactVisibilityGate = remember {
            Animatable(if (uiState is IslandUiState.Expanded || uiState is IslandUiState.Hidden) 0f else 1f)
        }
        val expandedVisibilityGate = remember {
            Animatable(if (uiState is IslandUiState.Expanded) 1f else 0f)
        }
        val visibilityGateJobRef = remember { arrayOfNulls<Job>(1) }

        var wasHidden by remember { mutableStateOf(uiState is IslandUiState.Hidden) }
        var wasExpanded by remember { mutableStateOf(uiState is IslandUiState.Expanded) }
        var isFullyCollapsedInCutout by remember { mutableStateOf(uiState is IslandUiState.Hidden) }
        var lastCompactPayloadId by remember { mutableStateOf<String?>(null) }
        var lastSplitPairKey by remember { mutableStateOf("") }

        // Persistent zero-recomposition shared-element slot anchors initialized with metric fallbacks
        val sharedAnchors = remember(density, compactWidthDp, compactHeightDp, expandedWidthDp, statusBarTopDp) {
            val cW = with(density) { compactWidthDp.dp.toPx() }
            val cH = with(density) { compactHeightDp.dp.toPx() }
            val eW = with(density) { expandedWidthDp.dp.toPx() }
            val topPad = with(density) { statusBarTopDp.dp.toPx() }
            val padH = with(density) { ObsidianMetrics.CompactPaddingHorizontal.toPx() }
            val expPadH = with(density) { 16.dp.toPx() }
            SharedSlotAnchors(
                compactLeadingRelX = -cW * 0.5f + padH + with(density) { 12.dp.toPx() },
                compactLeadingY = cH * 0.5f,
                compactLeadingSizePx = with(density) { 24.dp.toPx() },
                expandedLeadingRelX = -eW * 0.5f + expPadH + with(density) { 24.dp.toPx() },
                expandedLeadingY = topPad + with(density) { 24.dp.toPx() },
                expandedLeadingSizePx = with(density) { 48.dp.toPx() },
                compactTimerRelX = cW * 0.5f - padH - with(density) { 20.dp.toPx() },
                compactTimerY = cH * 0.5f,
                compactTimerHeightPx = with(density) { 18.dp.toPx() },
                expandedTimerRelX = -eW * 0.5f + expPadH + with(density) { 56.dp.toPx() },
                expandedTimerY = topPad + with(density) { 46.dp.toPx() },
                expandedTimerHeightPx = with(density) { 36.dp.toPx() }
            )
        }

        // Transition-only shared-element state: unmounts Layer C the instant the morph settles so
        // steady Expanded Media/Timer RenderNode trees remain 100% identical to Phase 2.
        val sharedOverlayActiveState = remember { mutableStateOf(false) }
        var mountSharedOverlayLayer by remember { mutableStateOf(false) }

        // Persistent velocity trackers preserved across mid-flight interruptions
        // Indices: 0=width, 1=height, 2=corner, 3=offsetX, 4=rebound, 5=splitGap
        val liveVelocities = remember { FloatArray(6) }
        val hostMorphJobRef = remember { arrayOfNulls<Job>(1) }
        val splitMorphJobRef = remember { arrayOfNulls<Job>(1) }

        // Interruptible outgoing fast-fade (~100 ms) gates synced to target state
        val isExpandedTargetForGate = uiState is IslandUiState.Expanded
        val isHiddenTargetForGate = uiState is IslandUiState.Hidden
        val isIdleTargetForGate = uiState is IslandUiState.Idle
        LaunchedEffect(isExpandedTargetForGate, isHiddenTargetForGate, isIdleTargetForGate, reduceMotionEnabled) {
            visibilityGateJobRef[0]?.cancel()
            val fadeMs = motionConfig.effectiveDurationMs(motionConfig.outgoingFadeDurationMs)
            visibilityGateJobRef[0] = motionScope.launch {
                if (reduceMotionEnabled) {
                    compactVisibilityGate.snapTo(if (!isExpandedTargetForGate && !isHiddenTargetForGate && !isIdleTargetForGate) 1f else 0f)
                    expandedVisibilityGate.snapTo(if (isExpandedTargetForGate) 1f else 0f)
                    return@launch
                }
                when {
                    isExpandedTargetForGate -> {
                        coroutineScope {
                            launch {
                                compactVisibilityGate.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(durationMillis = fadeMs, easing = FastOutLinearInEasing)
                                )
                            }
                            launch {
                                if (expandedVisibilityGate.value < 0.05f) {
                                    expandedVisibilityGate.snapTo(1f)
                                } else {
                                    expandedVisibilityGate.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(durationMillis = fadeMs)
                                    )
                                }
                            }
                        }
                    }
                    isHiddenTargetForGate || isIdleTargetForGate -> {
                        coroutineScope {
                            launch {
                                compactVisibilityGate.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(durationMillis = fadeMs, easing = FastOutLinearInEasing)
                                )
                            }
                            launch {
                                expandedVisibilityGate.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(durationMillis = fadeMs, easing = FastOutLinearInEasing)
                                )
                            }
                        }
                    }
                    else -> {
                        coroutineScope {
                            launch {
                                expandedVisibilityGate.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(durationMillis = fadeMs, easing = FastOutLinearInEasing)
                                )
                            }
                            launch {
                                if (compactVisibilityGate.value < 0.05f) {
                                    compactVisibilityGate.snapTo(1f)
                                } else {
                                    compactVisibilityGate.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(durationMillis = fadeMs)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Instant force-hide guard (landscape / fullscreen / WM already zeroed): prevent stalled exit state
        val isForceHiddenZero = uiState is IslandUiState.Hidden && boundsProfile == WindowBoundsProfile.ZERO_HIDDEN
        LaunchedEffect(isForceHiddenZero) {
            if (isForceHiddenZero) {
                hostMorphJobRef[0]?.cancel()
                splitMorphJobRef[0]?.cancel()
                visibilityGateJobRef[0]?.cancel()
                pressJobRef[0]?.cancel()
                dragReleaseJobRef[0]?.cancel()
                hapticLatch.reset()
                liveVelocities.fill(0f)
                pressScale.snapTo(1f)
                dragOffsetXPx.snapTo(0f)
                dragOffsetYPx.snapTo(0f)
                liveDragXPx.floatValue = 0f
                liveDragYPx.floatValue = 0f
                isDraggingGesture.value = false
                animWidthDp.snapTo(effectiveCutoutWidthDp)
                animHeightDp.snapTo(compactHeightDp)
                animCornerDp.snapTo(50f)
                horizontalReboundDp.snapTo(0f)
                separationGapDp.snapTo(mergedGapDp)
                animOffsetXPx.snapTo(deviceGeometry.centerX.toFloat())
                compactVisibilityGate.snapTo(0f)
                expandedVisibilityGate.snapTo(0f)
                sharedOverlayActiveState.value = false
                mountSharedOverlayLayer = false
                retainedSplitState = null
                retainedExpandedPayload = null
                retainedCompactPayload = null
                lastSplitPairKey = ""
                wasHidden = true
                wasExpanded = false
                isFullyCollapsedInCutout = true
                IslandDiagnostics.isHostMorphRunning.value = false
                IslandDiagnostics.isSplitMorphRunning.value = false
            }
        }

        // Stable morph key ignores windowProfile floor release emitted by onVisualTransitionSettled()
        val hostMorphTargetKey = when (val s = uiState) {
            IslandUiState.Hidden -> "Hidden"
            IslandUiState.Idle -> "Idle"
            is IslandUiState.Compact -> "Compact:${s.payload.id}:${usesWideCompactWidth(s.payload)}"
            is IslandUiState.Split -> "Split:${s.primary.id}"
            is IslandUiState.Expanded -> {
                val kind = when (s.payload) {
                    is IslandPayload.IncomingCall -> "Call"
                    is IslandPayload.TransientSystemAlert -> if (isChargingTransientAlert(s.payload)) "Charge" else "Alert"
                    else -> "Std"
                }
                "Expanded:${s.payload.id}:$kind"
            }
        }

        // Single unified velocity-preserving spring driver for Idle / Compact / Split primary pill / Expanded / Hidden
        LaunchedEffect(
            hostMorphTargetKey,
            effectiveCutoutWidthDp,
            idleWidthDp,
            compactWidthDp,
            callCompactWidthDp,
            compactHeightDp,
            splitWidthDp,
            expandedWidthDp,
            standardExpandedTotalHeightDp,
            callExpandedTotalHeightDp,
            callExpandedWidthDp,
            chargeExpandedTotalHeightDp,
            deviceGeometry.centerX,
            reduceMotionEnabled
        ) {
            val isNowHidden = uiState is IslandUiState.Hidden
            val isNowIdle = uiState is IslandUiState.Idle
            val isNowExpanded = uiState is IslandUiState.Expanded
            val isCallExpandedTarget = (uiState as? IslandUiState.Expanded)?.payload is IslandPayload.IncomingCall
            val isChargeExpandedTarget =
                ((uiState as? IslandUiState.Expanded)?.payload as? IslandPayload.TransientSystemAlert)
                    ?.let(::isChargingTransientAlert) == true

            // Primary shell width stays compactWidthDp during Split; the droplet separates from its right edge.
            val targetW = when (val s = uiState) {
                is IslandUiState.Compact -> {
                    if (usesWideCompactWidth(s.payload)) callCompactWidthDp else compactWidthDp
                }
                is IslandUiState.Split -> compactWidthDp
                is IslandUiState.Expanded -> if (isCallExpandedTarget) callExpandedWidthDp else expandedWidthDp
                IslandUiState.Idle -> idleWidthDp
                IslandUiState.Hidden -> effectiveCutoutWidthDp
            }
            val targetH = when (uiState) {
                is IslandUiState.Expanded -> when {
                    isCallExpandedTarget -> callExpandedTotalHeightDp
                    isChargeExpandedTarget -> chargeExpandedTotalHeightDp
                    else -> standardExpandedTotalHeightDp
                }
                else -> compactHeightDp
            }
            val targetCorner = when {
                uiState is IslandUiState.Expanded && isCallExpandedTarget ->
                    ObsidianMetrics.ExpandedCallCornerRadius.value
                uiState is IslandUiState.Expanded && isChargeExpandedTarget ->
                    ObsidianMetrics.ExpandedChargeCornerRadius.value
                uiState is IslandUiState.Expanded ->
                    ObsidianMetrics.ExpandedCornerRadius.value
                else -> 50f
            }
            val targetOffsetXPx = if (isNowExpanded) 0f else deviceGeometry.centerX.toFloat()

            // Capture current velocity & running status BEFORE cancelling the prior job
            // (Animatable cancellation resets .velocity to 0f internally).
            val wasInFlight = animWidthDp.isRunning || animHeightDp.isRunning || animCornerDp.isRunning ||
                hostMorphJobRef[0]?.isActive == true
            val initWVel = if (animWidthDp.isRunning) animWidthDp.velocity else liveVelocities[0]
            val initHVel = if (animHeightDp.isRunning) animHeightDp.velocity else liveVelocities[1]
            val initCVel = if (animCornerDp.isRunning) animCornerDp.velocity else liveVelocities[2]
            val initXVel = if (animOffsetXPx.isRunning) animOffsetXPx.velocity else liveVelocities[3]
            val initRVel = if (horizontalReboundDp.isRunning) horizontalReboundDp.velocity else liveVelocities[4]
            hostMorphJobRef[0]?.cancel()

            if (reduceMotionEnabled) {
                liveVelocities.fill(0f)
                sharedOverlayActiveState.value = false
                mountSharedOverlayLayer = false
                hostMorphJobRef[0] = motionScope.launch {
                    animWidthDp.snapTo(targetW)
                    animHeightDp.snapTo(targetH)
                    animCornerDp.snapTo(targetCorner)
                    horizontalReboundDp.snapTo(0f)
                    animOffsetXPx.snapTo(targetOffsetXPx)
                    if (isNowHidden) {
                        wasHidden = true
                        wasExpanded = false
                        lastCompactPayloadId = null
                        retainedSplitState = null
                        retainedExpandedPayload = null
                        retainedCompactPayload = null
                        isFullyCollapsedInCutout = true
                    } else {
                        wasHidden = false
                        wasExpanded = isNowExpanded
                        isFullyCollapsedInCutout = false
                        if (!isNowExpanded) retainedExpandedPayload = null
                        if (isNowIdle) retainedCompactPayload = null
                    }
                    IslandDiagnostics.isHostMorphRunning.value = false
                    IslandDiagnostics.hostMorphCompletedSeq.value += 1L
                    if (retainedSplitState == null || isNowHidden) {
                        orchestrator.onVisualTransitionSettled()
                    }
                }
                return@LaunchedEffect
            }

            if (!isNowHidden) {
                isFullyCollapsedInCutout = false
                val prevWasHidden = wasHidden
                val prevWasExpanded = wasExpanded
                if (prevWasHidden) {
                    wasHidden = false
                }
                wasExpanded = isNowExpanded

                val compactPayloadId = (uiState as? IslandUiState.Compact)?.payload?.id
                val prevId = lastCompactPayloadId
                lastCompactPayloadId = compactPayloadId
                val shouldRebound = prevId != null &&
                    compactPayloadId != null &&
                    prevId != compactPayloadId &&
                    retainedSplitState == null &&
                    retainedExpandedPayload == null &&
                    abs(animWidthDp.value - compactWidthDp) < 12f

                val isHeightExpanding = targetH > animHeightDp.value + 4f
                val isHeightCollapsing = targetH < animHeightDp.value - 4f
                val damping = when {
                    isCallExpandedTarget -> 0.82f
                    isNowExpanded -> motionConfig.expandDamping
                    retainedExpandedPayload != null || isNowIdle || isHeightCollapsing -> motionConfig.collapseDamping
                    else -> motionConfig.compactDamping
                }
                val baseStiffness = when {
                    isCallExpandedTarget -> 460f
                    isNowExpanded -> motionConfig.expandStiffness
                    retainedExpandedPayload != null || isNowIdle || isHeightCollapsing -> motionConfig.collapseStiffness
                    else -> motionConfig.compactStiffness
                }
                val stiffness = motionConfig.effectiveStiffness(baseStiffness)
                val leadDelayMs = motionConfig.effectiveLeadDelayMs()
                val applyLeadDelay = !wasInFlight && leadDelayMs > 0L
                val isSharedElementMorph = !isNowIdle && !prevWasHidden &&
                    (isHeightExpanding || isHeightCollapsing || mountSharedOverlayLayer) &&
                    ((uiState as? IslandUiState.Expanded)?.payload
                        ?: retainedExpandedPayload
                        ?: (uiState as? IslandUiState.Compact)?.payload)
                        ?.let { supportsSharedLeadingElement(it) || supportsSharedTimerElement(it) } == true
                if (isSharedElementMorph) {
                    sharedOverlayActiveState.value = true
                    mountSharedOverlayLayer = true
                }

                IslandDiagnostics.isHostMorphRunning.value = true
                hostMorphJobRef[0] = motionScope.launch {
                    if (prevWasHidden && !wasInFlight && animWidthDp.value <= effectiveCutoutWidthDp + 2f && !isNowIdle) {
                        animWidthDp.snapTo(effectiveCutoutWidthDp)
                        animHeightDp.snapTo(compactHeightDp)
                        animCornerDp.snapTo(50f)
                        if (!isCallExpandedTarget) {
                            withFrameNanos { }
                        }
                    } else if (!wasInFlight && !prevWasExpanded && isNowExpanded) {
                        withFrameNanos { }
                    }

                    var morphCompleted = false
                    try {
                        coroutineScope {
                            if (shouldRebound) {
                                launch {
                                    val r1 = horizontalReboundDp.animateTo(
                                        targetValue = -38f,
                                        animationSpec = spring(
                                            dampingRatio = 0.90f,
                                            stiffness = motionConfig.effectiveStiffness(780f)
                                        ),
                                        initialVelocity = initRVel
                                    ) {
                                        liveVelocities[4] = velocity
                                    }
                                    val r2 = horizontalReboundDp.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(
                                            dampingRatio = 0.70f,
                                            stiffness = motionConfig.effectiveStiffness(320f)
                                        ),
                                        initialVelocity = r1.endState.velocity
                                    ) {
                                        liveVelocities[4] = velocity
                                    }
                                    if (r2.endReason == AnimationEndReason.Finished) liveVelocities[4] = 0f
                                }
                            } else if (abs(horizontalReboundDp.value) > 0.5f || abs(initRVel) > 1f) {
                                launch {
                                    val r = horizontalReboundDp.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(
                                            dampingRatio = 0.85f,
                                            stiffness = motionConfig.effectiveStiffness(360f)
                                        ),
                                        initialVelocity = initRVel
                                    ) {
                                        liveVelocities[4] = velocity
                                    }
                                    if (r.endReason == AnimationEndReason.Finished) liveVelocities[4] = 0f
                                }
                            } else {
                                liveVelocities[4] = 0f
                            }

                            // Width-leads-height on expand (24ms), mirrored height-leads-width on collapse.
                            // On mid-flight interruptions (wasInFlight == true), both axes retarget immediately.
                            launch {
                                if (applyLeadDelay && isHeightCollapsing) {
                                    delay(leadDelayMs)
                                }
                                val r = animWidthDp.animateTo(
                                    targetValue = targetW,
                                    animationSpec = spring(dampingRatio = damping, stiffness = stiffness),
                                    initialVelocity = initWVel
                                ) {
                                    liveVelocities[0] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[0] = 0f
                            }
                            launch {
                                if (applyLeadDelay && isHeightExpanding) {
                                    delay(leadDelayMs)
                                }
                                val r = animHeightDp.animateTo(
                                    targetValue = targetH,
                                    animationSpec = spring(dampingRatio = damping, stiffness = stiffness),
                                    initialVelocity = initHVel
                                ) {
                                    liveVelocities[1] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[1] = 0f
                            }
                            launch {
                                val r = animCornerDp.animateTo(
                                    targetValue = targetCorner,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = motionConfig.effectiveStiffness(380f)
                                    ),
                                    initialVelocity = initCVel
                                ) {
                                    liveVelocities[2] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[2] = 0f
                            }
                            launch {
                                val r = animOffsetXPx.animateTo(
                                    targetValue = targetOffsetXPx,
                                    animationSpec = spring(dampingRatio = damping, stiffness = stiffness),
                                    initialVelocity = initXVel
                                ) {
                                    liveVelocities[3] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[3] = 0f
                            }
                        }
                        morphCompleted = true
                    } finally {
                        if (morphCompleted) {
                            if (!isNowExpanded) {
                                retainedExpandedPayload = null
                            }
                            if (isNowIdle) {
                                retainedCompactPayload = null
                            }
                            sharedOverlayActiveState.value = false
                            mountSharedOverlayLayer = false
                            IslandDiagnostics.isHostMorphRunning.value = false
                            IslandDiagnostics.hostMorphCompletedSeq.value += 1L
                            if (retainedSplitState == null) {
                                orchestrator.onVisualTransitionSettled()
                            }
                        }
                    }
                }
            } else {
                wasHidden = true
                wasExpanded = false
                lastCompactPayloadId = null
                val collapseDamping = motionConfig.collapseDamping
                val collapseStiffness = motionConfig.effectiveStiffness(motionConfig.collapseStiffness)
                val isHeightCollapsing = compactHeightDp < animHeightDp.value - 4f
                val leadDelayMs = motionConfig.effectiveLeadDelayMs()
                val applyLeadDelay = !wasInFlight && isHeightCollapsing && leadDelayMs > 0L

                IslandDiagnostics.isHostMorphRunning.value = true
                hostMorphJobRef[0] = motionScope.launch {
                    var morphCompleted = false
                    try {
                        coroutineScope {
                            if (abs(horizontalReboundDp.value) > 0.5f || abs(initRVel) > 1f) {
                                launch {
                                    val r = horizontalReboundDp.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(
                                            dampingRatio = collapseDamping,
                                            stiffness = collapseStiffness
                                        ),
                                        initialVelocity = initRVel
                                    ) {
                                        liveVelocities[4] = velocity
                                    }
                                    if (r.endReason == AnimationEndReason.Finished) liveVelocities[4] = 0f
                                }
                            } else {
                                liveVelocities[4] = 0f
                            }
                            launch {
                                val r = animCornerDp.animateTo(
                                    targetValue = 50f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = motionConfig.effectiveStiffness(380f)
                                    ),
                                    initialVelocity = initCVel
                                ) {
                                    liveVelocities[2] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[2] = 0f
                            }
                            launch {
                                val r = animHeightDp.animateTo(
                                    targetValue = compactHeightDp,
                                    animationSpec = spring(
                                        dampingRatio = collapseDamping,
                                        stiffness = collapseStiffness
                                    ),
                                    initialVelocity = initHVel
                                ) {
                                    liveVelocities[1] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[1] = 0f
                            }
                            launch {
                                if (applyLeadDelay) {
                                    delay(leadDelayMs)
                                }
                                val r = animWidthDp.animateTo(
                                    targetValue = effectiveCutoutWidthDp,
                                    animationSpec = spring(
                                        dampingRatio = collapseDamping,
                                        stiffness = collapseStiffness
                                    ),
                                    initialVelocity = initWVel
                                ) {
                                    liveVelocities[0] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[0] = 0f
                            }
                            launch {
                                val r = animOffsetXPx.animateTo(
                                    targetValue = deviceGeometry.centerX.toFloat(),
                                    animationSpec = spring(
                                        dampingRatio = collapseDamping,
                                        stiffness = collapseStiffness
                                    ),
                                    initialVelocity = initXVel
                                ) {
                                    liveVelocities[3] = velocity
                                }
                                if (r.endReason == AnimationEndReason.Finished) liveVelocities[3] = 0f
                            }
                        }
                        morphCompleted = true
                    } finally {
                        if (morphCompleted) {
                            retainedSplitState = null
                            retainedExpandedPayload = null
                            retainedCompactPayload = null
                            isFullyCollapsedInCutout = true
                            sharedOverlayActiveState.value = false
                            mountSharedOverlayLayer = false
                            IslandDiagnostics.isHostMorphRunning.value = false
                            IslandDiagnostics.hostMorphCompletedSeq.value += 1L
                            orchestrator.onVisualTransitionSettled()
                        }
                    }
                }
            }
        }

        // Single unified velocity-preserving liquid droplet driver inside the same host (no Split subtree swap!)
        val activeSplitToRender = (uiState as? IslandUiState.Split) ?: retainedSplitState
        val isSplitCurrentlyActive = uiState is IslandUiState.Split
        val splitPairKey = activeSplitToRender?.let { "${it.primary.id}|${it.secondary.id}" } ?: ""

        LaunchedEffect(isSplitCurrentlyActive, splitPairKey, mergedGapDp, reduceMotionEnabled) {
            val initGapVel = if (separationGapDp.isRunning) separationGapDp.velocity else liveVelocities[5]
            splitMorphJobRef[0]?.cancel()

            if (activeSplitToRender == null) {
                liveVelocities[5] = 0f
                if (separationGapDp.value != mergedGapDp) {
                    separationGapDp.snapTo(mergedGapDp)
                }
                return@LaunchedEffect
            }

            if (reduceMotionEnabled) {
                liveVelocities[5] = 0f
                splitMorphJobRef[0] = motionScope.launch {
                    if (isSplitCurrentlyActive) {
                        lastSplitPairKey = splitPairKey
                        separationGapDp.snapTo(IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP)
                    } else {
                        separationGapDp.snapTo(mergedGapDp)
                        lastSplitPairKey = ""
                        if (uiState !is IslandUiState.Split) {
                            retainedSplitState = null
                            orchestrator.onVisualTransitionSettled()
                        }
                    }
                    IslandDiagnostics.isSplitMorphRunning.value = false
                    IslandDiagnostics.splitMorphCompletedSeq.value += 1L
                }
                return@LaunchedEffect
            }

            IslandDiagnostics.isSplitMorphRunning.value = true
            splitMorphJobRef[0] = motionScope.launch {
                var morphCompleted = false
                try {
                    if (isSplitCurrentlyActive) {
                        val isPairSwap = lastSplitPairKey.isNotEmpty() && lastSplitPairKey != splitPairKey && separationGapDp.value > -20f
                        lastSplitPairKey = splitPairKey
                        val detachStartVel = if (isPairSwap) {
                            val rSwap = separationGapDp.animateTo(
                                targetValue = mergedGapDp * 0.78f,
                                animationSpec = spring(
                                    dampingRatio = 0.88f,
                                    stiffness = motionConfig.effectiveStiffness(520f)
                                ),
                                initialVelocity = initGapVel
                            ) {
                                liveVelocities[5] = velocity
                            }
                            rSwap.endState.velocity
                        } else {
                            initGapVel
                        }
                        val rDetach = separationGapDp.animateTo(
                            targetValue = IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP,
                            animationSpec = spring(
                                dampingRatio = 0.68f,
                                stiffness = motionConfig.effectiveStiffness(340f)
                            ),
                            initialVelocity = detachStartVel
                        ) {
                            liveVelocities[5] = velocity
                        }
                        if (rDetach.endReason == AnimationEndReason.Finished) liveVelocities[5] = 0f
                    } else {
                        val rMerge = separationGapDp.animateTo(
                            targetValue = mergedGapDp,
                            animationSpec = spring(
                                dampingRatio = 0.86f,
                                stiffness = motionConfig.effectiveStiffness(420f)
                            ),
                            initialVelocity = initGapVel
                        ) {
                            liveVelocities[5] = velocity
                        }
                        if (rMerge.endReason == AnimationEndReason.Finished) liveVelocities[5] = 0f
                        lastSplitPairKey = ""
                        if (uiState !is IslandUiState.Split) {
                            retainedSplitState = null
                            orchestrator.onVisualTransitionSettled()
                        }
                    }
                    morphCompleted = true
                } finally {
                    if (morphCompleted) {
                        IslandDiagnostics.isSplitMorphRunning.value = false
                        IslandDiagnostics.splitMorphCompletedSeq.value += 1L
                    }
                }
            }
        }

        val effectiveActiveState = if (uiState is IslandUiState.Hidden) lastActiveState else uiState
        val isHiddenTarget = uiState is IslandUiState.Hidden
        val isIdleVisual = effectiveActiveState is IslandUiState.Idle

        if (effectiveActiveState == null || (isHiddenTarget && isFullyCollapsedInCutout)) {
            return@BoxWithConstraints
        }

        val currentUiState by rememberUpdatedState(uiState)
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

        val isExpanded = effectiveActiveState is IslandUiState.Expanded
        val isCallExpanded = effectiveActiveState is IslandUiState.Expanded &&
            effectiveActiveState.payload is IslandPayload.IncomingCall
        val isChargeExpanded = effectiveActiveState is IslandUiState.Expanded &&
            (effectiveActiveState.payload as? IslandPayload.TransientSystemAlert)
                ?.let(::isChargingTransientAlert) == true
        val borderBrush = remember(isExpanded, isCallExpanded, isChargeExpanded) {
            when {
                isCallExpanded -> ObsidianColors.CallExpandedRimBorderBrush
                isChargeExpanded -> ObsidianColors.ChargingExpandedRimBorderBrush
                isExpanded -> ObsidianColors.ExpandedRimBorderBrush
                else -> ObsidianColors.SubtleSurfaceBorderBrush
            }
        }
        val showSplitLayer = activeSplitToRender != null && !isExpanded && retainedExpandedPayload == null
        val currentReduceMotion by rememberUpdatedState(reduceMotionEnabled)
        val currentMotionConfig by rememberUpdatedState(motionConfig)
        val currentShowSplitLayer by rememberUpdatedState(showSplitLayer)
        val currentCompactHeightDp by rememberUpdatedState(compactHeightDp)
        val currentHostView by rememberUpdatedState(hostView)
        val currentContext by rememberUpdatedState(context)

        val (islandContentDesc, islandStateDesc) = remember(uiState, canRestoreDismissed) {
            IslandAccessibilitySemantics.describeState(uiState, canRestoreDismissed)
        }
        val islandSemanticsModifier = Modifier.semantics {
            contentDescription = islandContentDesc
            stateDescription = islandStateDesc
            if (uiState !is IslandUiState.Idle && uiState !is IslandUiState.Hidden) {
                val isRingingCall = (uiState as? IslandUiState.Expanded)?.payload
                    ?.let { it is IslandPayload.IncomingCall && !it.isOngoing } == true
                liveRegion = if (isRingingCall) LiveRegionMode.Assertive else LiveRegionMode.Polite
            }
            val actions = mutableListOf<CustomAccessibilityAction>()
            when (val s = uiState) {
                IslandUiState.Idle -> {
                    if (canRestoreDismissed) {
                        actions.add(
                            CustomAccessibilityAction("Gizlenen etkinliği geri getir") {
                                if (orchestrator.restoreLastDismissedPayload()) {
                                    IslandHaptics.performDismissThresholdTick(hostView)
                                    true
                                } else {
                                    false
                                }
                            }
                        )
                    }
                }
                is IslandUiState.Compact -> {
                    actions.add(
                        CustomAccessibilityAction("Genişlet") {
                            IslandHaptics.performExpandThresholdTick(hostView)
                            IslandServiceBridge.markLongPressHintSeen(context)
                            orchestrator.expandPayload(s.payload.id)
                            true
                        }
                    )
                    actions.add(
                        CustomAccessibilityAction("Uygulamayı aç") {
                            IslandServiceBridge.dispatchOpenPayloadSourceApp(context, s.payload)
                        }
                    )
                    actions.add(
                        CustomAccessibilityAction("Gizle") {
                            if (orchestrator.dismissActivePayload()) {
                                IslandHaptics.performDismissThresholdTick(hostView)
                                true
                            } else {
                                false
                            }
                        }
                    )
                }
                is IslandUiState.Split -> {
                    actions.add(
                        CustomAccessibilityAction("Genişlet") {
                            IslandHaptics.performExpandThresholdTick(hostView)
                            IslandServiceBridge.markLongPressHintSeen(context)
                            orchestrator.expandPayload(s.primary.id)
                            true
                        }
                    )
                    actions.add(
                        CustomAccessibilityAction("Uygulamayı aç") {
                            IslandServiceBridge.dispatchOpenPayloadSourceApp(context, s.primary)
                        }
                    )
                    actions.add(
                        CustomAccessibilityAction("Sırayı değiştir") {
                            orchestrator.swapSplitOrder()
                            true
                        }
                    )
                    actions.add(
                        CustomAccessibilityAction("Gizle") {
                            if (orchestrator.dismissActivePayload()) {
                                IslandHaptics.performDismissThresholdTick(hostView)
                                true
                            } else {
                                false
                            }
                        }
                    )
                }
                is IslandUiState.Expanded -> {
                    actions.add(
                        CustomAccessibilityAction("Daralt") {
                            orchestrator.collapseToCompact()
                            true
                        }
                    )
                    if (s.companionPayload != null) {
                        actions.add(
                            CustomAccessibilityAction("Diğer etkinliğe geç") {
                                orchestrator.switchToCompanionAndSwapOrder()
                            }
                        )
                    }
                    actions.add(
                        CustomAccessibilityAction("Gizle") {
                            if (orchestrator.dismissActivePayload()) {
                                IslandHaptics.performDismissThresholdTick(hostView)
                                true
                            } else {
                                false
                            }
                        }
                    )
                }
                IslandUiState.Hidden -> Unit
            }
            if (actions.isNotEmpty()) {
                customActions = actions
            }
        }

        // Single continuous root Box hosting:
        //  1) Black #000000 squircle mass (+ transition-only metaball droplet when Split)
        //  2) Crisp content layer (single persistent IslandCompactContent + Expanded overlay + Split droplet icon)
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .then(islandSemanticsModifier)
                .pointerInput(Unit) {
                    val minTouchPx = IslandGestureKinematics.MIN_TOUCH_TARGET_DP.dp.toPx()
                    val dismissThresholdPx = IslandGestureKinematics.DISMISS_HORIZONTAL_THRESHOLD_DP.dp.toPx()
                    val expandVerticalLinearPx = 44.dp.toPx()
                    val expandVerticalMaxOverPx = 16.dp.toPx()
                    val expandDownMaxOverPx = 12.dp.toPx()
                    val compactVertMaxOverPx = 8.dp.toPx()
                    val expandedHorizLinearPx = 6.dp.toPx()
                    val expandedHorizMaxOverPx = 8.dp.toPx()
                    val compactHorizLinearPx = 8.dp.toPx()
                    val compactHorizMaxOverPx = 8.dp.toPx()
                    val idleHorizLinearPx = 6.dp.toPx()
                    val idleHorizMaxOverPx = 6.dp.toPx()
                    val touchSlop = viewConfiguration.touchSlop
                    val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis

                    fun releasePressScale() {
                        pressJobRef[0]?.cancel()
                        pressJobRef[0] = motionScope.launch {
                            if (currentReduceMotion) {
                                pressScale.snapTo(1f)
                            } else {
                                pressScale.animateTo(
                                    targetValue = 1f,
                                    animationSpec = spring(
                                        dampingRatio = IslandGestureKinematics.TOUCH_RELEASE_SPRING_DAMPING,
                                        stiffness = currentMotionConfig.effectiveStiffness(
                                            IslandGestureKinematics.TOUCH_RELEASE_SPRING_STIFFNESS
                                        )
                                    )
                                )
                            }
                        }
                    }

                    fun snapBackDrag(initialVelXPx: Float = 0f, initialVelYPx: Float = 0f) {
                        val startX = if (isDraggingGesture.value) liveDragXPx.floatValue else dragOffsetXPx.value
                        val startY = if (isDraggingGesture.value) liveDragYPx.floatValue else dragOffsetYPx.value
                        dragReleaseJobRef[0]?.cancel()
                        dragReleaseJobRef[0] = motionScope.launch {
                            dragOffsetXPx.snapTo(startX)
                            dragOffsetYPx.snapTo(startY)
                            isDraggingGesture.value = false
                            liveDragXPx.floatValue = 0f
                            liveDragYPx.floatValue = 0f
                            if (currentReduceMotion) {
                                dragOffsetXPx.snapTo(0f)
                                dragOffsetYPx.snapTo(0f)
                                return@launch
                            }
                            val k = currentMotionConfig.effectiveStiffness(
                                IslandGestureKinematics.DRAG_SNAPBACK_STIFFNESS
                            )
                            coroutineScope {
                                if (abs(startX) > 0.1f || abs(initialVelXPx) > 1f) {
                                    launch {
                                        dragOffsetXPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = IslandGestureKinematics.DRAG_SNAPBACK_DAMPING,
                                                stiffness = k
                                            ),
                                            initialVelocity = initialVelXPx
                                        )
                                    }
                                }
                                if (abs(startY) > 0.1f || abs(initialVelYPx) > 1f) {
                                    launch {
                                        dragOffsetYPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = IslandGestureKinematics.DRAG_SNAPBACK_DAMPING,
                                                stiffness = k
                                            ),
                                            initialVelocity = initialVelYPx
                                        )
                                    }
                                }
                            }
                        }
                    }

                    fun settleDragFast(clearX: Boolean, clearY: Boolean) {
                        val startX = if (isDraggingGesture.value) liveDragXPx.floatValue else dragOffsetXPx.value
                        val startY = if (isDraggingGesture.value) liveDragYPx.floatValue else dragOffsetYPx.value
                        dragReleaseJobRef[0]?.cancel()
                        dragReleaseJobRef[0] = motionScope.launch {
                            dragOffsetXPx.snapTo(startX)
                            dragOffsetYPx.snapTo(startY)
                            isDraggingGesture.value = false
                            liveDragXPx.floatValue = 0f
                            liveDragYPx.floatValue = 0f
                            if (currentReduceMotion) {
                                if (clearX) dragOffsetXPx.snapTo(0f)
                                if (clearY) dragOffsetYPx.snapTo(0f)
                                return@launch
                            }
                            coroutineScope {
                                if (clearX && abs(startX) > 0.1f) {
                                    launch {
                                        dragOffsetXPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = 0.95f,
                                                stiffness = currentMotionConfig.effectiveStiffness(520f)
                                            )
                                        )
                                    }
                                }
                                if (clearY && abs(startY) > 0.1f) {
                                    launch {
                                        dragOffsetYPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = 0.95f,
                                                stiffness = currentMotionConfig.effectiveStiffness(480f)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downPos = down.position
                            val downConsumedByChild = down.isConsumed
                            val stateAtDown = currentUiState
                            if (stateAtDown is IslandUiState.Hidden) continue

                            val wPx = (animWidthDp.value + horizontalReboundDp.value)
                                .dp.toPx().coerceIn(0f, size.width.toFloat())
                            val hPx = animHeightDp.value.dp.toPx().coerceIn(0f, size.height.toFloat())
                            val hitHeightPx = maxOf(hPx, minTouchPx)
                            val offsetX = animOffsetXPx.value
                            val splitVisible = currentShowSplitLayer && stateAtDown is IslandUiState.Split
                            val dropletPx = currentCompactHeightDp.dp.toPx()
                            val gapPx = separationGapDp.value.dp.toPx()
                            val pillLeftX = if (splitVisible) {
                                val totalW = (wPx + (gapPx + dropletPx).coerceAtLeast(0f))
                                    .coerceAtMost(size.width.toFloat())
                                (((size.width - totalW) * 0.5f) + offsetX)
                                    .coerceIn(0f, (size.width - wPx).coerceAtLeast(0f))
                            } else {
                                (((size.width - wPx) * 0.5f) + offsetX)
                                    .coerceIn(0f, (size.width - wPx).coerceAtLeast(0f))
                            }

                            // Check secondary droplet hit region first (>=48dp centered on 37dp droplet)
                            val dropletHit = if (splitVisible) {
                                val dropletLeftX = (pillLeftX + wPx + gapPx).coerceAtLeast(pillLeftX)
                                val dropletCenterX = dropletLeftX + dropletPx * 0.5f
                                val halfHit = maxOf(dropletPx, minTouchPx) * 0.5f
                                downPos.x in (dropletCenterX - halfHit)..(dropletCenterX + halfHit) &&
                                    downPos.y in 0f..maxOf(dropletPx, minTouchPx)
                            } else {
                                false
                            }
                            val primaryHit = !dropletHit &&
                                downPos.x in pillLeftX..(pillLeftX + wPx) &&
                                downPos.y in 0f..hitHeightPx

                            val hitRegion = when {
                                dropletHit -> 2 // SECONDARY_DROPLET
                                primaryHit -> 1 // PRIMARY
                                else -> 0       // OUTSIDE
                            }

                            if (hitRegion == 0) {
                                if (stateAtDown is IslandUiState.Expanded && !downConsumedByChild) {
                                    // Wait for clean up on transparent side gutter to collapse
                                    var rawDist = 0f
                                    var cleanUp = false
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) {
                                            cleanUp = !ch.isConsumed
                                            break
                                        }
                                        rawDist = maxOf(
                                            rawDist,
                                            hypot(ch.position.x - downPos.x, ch.position.y - downPos.y)
                                        )
                                    }
                                    if (cleanUp && rawDist < touchSlop) {
                                        orchestrator.collapseToCompact(fromOutsideTouch = true)
                                    }
                                }
                                continue
                            }

                            // Retarget mid-flight drag release immediately on touch-down
                            dragReleaseJobRef[0]?.cancel()
                            hapticLatch.reset()
                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)

                            // Immediate 1-frame 1.03 touch-down feedback
                            if (!downConsumedByChild) {
                                pressJobRef[0]?.cancel()
                                pressJobRef[0] = motionScope.launch {
                                    if (currentReduceMotion) {
                                        pressScale.snapTo(IslandGestureKinematics.TOUCH_DOWN_SCALE)
                                    } else {
                                        pressScale.snapTo(IslandGestureKinematics.TOUCH_DOWN_FIRST_FRAME_SCALE)
                                        pressScale.animateTo(
                                            targetValue = IslandGestureKinematics.TOUCH_DOWN_SCALE,
                                            animationSpec = spring(
                                                dampingRatio = IslandGestureKinematics.TOUCH_DOWN_SPRING_DAMPING,
                                                stiffness = currentMotionConfig.effectiveStiffness(
                                                    IslandGestureKinematics.TOUCH_DOWN_SPRING_STIFFNESS
                                                )
                                            )
                                        )
                                    }
                                }
                            }

                            var longPressTriggered = false
                            var abortedForChild = false
                            var lockedAxis = 0 // 0=NONE, 1=HORIZONTAL, 2=VERTICAL
                            var rawDx = 0f
                            var rawDy = 0f
                            var wasCleanUp = false

                            val longPressJob: Job? = if (
                                !downConsumedByChild &&
                                (stateAtDown is IslandUiState.Compact || stateAtDown is IslandUiState.Split)
                            ) {
                                motionScope.launch {
                                    delay(longPressTimeoutMs)
                                    longPressTriggered = true
                                    IslandHaptics.performExpandThresholdTick(currentHostView)
                                    IslandServiceBridge.markLongPressHintSeen(currentContext)
                                    releasePressScale()
                                    when (val live = currentUiState) {
                                        is IslandUiState.Compact -> orchestrator.expandPayload(live.payload.id)
                                        is IslandUiState.Split -> {
                                            val expandId = if (hitRegion == 2) live.secondary.id else live.primary.id
                                            orchestrator.expandPayload(expandId)
                                        }
                                        else -> Unit
                                    }
                                }
                            } else {
                                null
                            }

                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                velocityTracker.addPosition(ch.uptimeMillis, ch.position)

                                if (ch.isConsumed && lockedAxis == 0) {
                                    abortedForChild = true
                                    longPressJob?.cancel()
                                    break
                                }
                                if (!ch.pressed) {
                                    wasCleanUp = true
                                    break
                                }
                                if (longPressTriggered) {
                                    ch.consume()
                                    continue
                                }

                                rawDx = ch.position.x - downPos.x
                                rawDy = ch.position.y - downPos.y

                                if (lockedAxis == 0) {
                                    if (hypot(rawDx, rawDy) > touchSlop) {
                                        longPressJob?.cancel()
                                        val wantHorizontal = abs(rawDx) > abs(rawDy) * 1.15f
                                        if (downConsumedByChild && wantHorizontal) {
                                            abortedForChild = true
                                            break
                                        }
                                        lockedAxis = if (wantHorizontal) 1 else 2
                                    } else {
                                        continue
                                    }
                                }

                                val liveState = currentUiState
                                if (lockedAxis == 2) {
                                    ch.consume()
                                    val rubberY = if (liveState is IslandUiState.Expanded) {
                                        if (rawDy < 0f) {
                                            IslandGestureKinematics.applyRubberBand(
                                                rawOffsetPx = rawDy,
                                                linearLimitPx = expandVerticalLinearPx,
                                                maxOvershootPx = expandVerticalMaxOverPx
                                            )
                                        } else {
                                            IslandGestureKinematics.applyRubberBand(
                                                rawOffsetPx = rawDy,
                                                linearLimitPx = 0f,
                                                maxOvershootPx = expandDownMaxOverPx,
                                                coefficient = 0.42f
                                            )
                                        }
                                    } else {
                                        IslandGestureKinematics.applyRubberBand(
                                            rawOffsetPx = rawDy,
                                            linearLimitPx = 0f,
                                            maxOvershootPx = compactVertMaxOverPx,
                                            coefficient = 0.35f
                                        )
                                    }
                                    isDraggingGesture.value = true
                                    liveDragYPx.floatValue = rubberY
                                } else if (lockedAxis == 1) {
                                    ch.consume()
                                    val (linPx, overPx) = when (liveState) {
                                        is IslandUiState.Expanded -> expandedHorizLinearPx to expandedHorizMaxOverPx
                                        is IslandUiState.Idle -> idleHorizLinearPx to idleHorizMaxOverPx
                                        else -> compactHorizLinearPx to compactHorizMaxOverPx
                                    }
                                    val rubberX = IslandGestureKinematics.applyRubberBand(
                                        rawOffsetPx = rawDx,
                                        linearLimitPx = linPx,
                                        maxOvershootPx = overPx
                                    )
                                    isDraggingGesture.value = true
                                    liveDragXPx.floatValue = rubberX

                                    val canTriggerHaptic = liveState !is IslandUiState.Idle ||
                                        orchestrator.canRestoreDismissedPayload()
                                    if (canTriggerHaptic && hapticLatch.evaluate(abs(rawDx), dismissThresholdPx)) {
                                        IslandHaptics.performDismissThresholdTick(currentHostView)
                                    }
                                }
                            }

                            longPressJob?.cancel()
                            releasePressScale()

                            if (abortedForChild) {
                                snapBackDrag()
                                continue
                            }

                            val vel = velocityTracker.calculateVelocity()
                            val densityVal = density.density.coerceAtLeast(1f)
                            val liveStateAtRelease = currentUiState

                            if (lockedAxis == 2 && wasCleanUp) {
                                val triggeredCollapse = liveStateAtRelease is IslandUiState.Expanded &&
                                    IslandGestureKinematics.shouldTriggerCollapseUp(
                                        rawDeltaYDp = rawDy / densityVal,
                                        velocityYDpPerSec = vel.y / densityVal
                                    )
                                if (triggeredCollapse) {
                                    liveVelocities[1] = IslandGestureKinematics.computeDragCollapseVelocityDpPerSec(
                                        velocityYPxPerSec = vel.y,
                                        density = densityVal
                                    )
                                    orchestrator.collapseToCompact()
                                    settleDragFast(clearX = false, clearY = true)
                                } else {
                                    snapBackDrag(initialVelYPx = vel.y)
                                }
                            } else if (lockedAxis == 1 && wasCleanUp) {
                                val triggeredHorizontal = IslandGestureKinematics.shouldTriggerHorizontalDismiss(
                                    rawDeltaXDp = rawDx / densityVal,
                                    velocityXDpPerSec = vel.x / densityVal
                                )
                                if (triggeredHorizontal && liveStateAtRelease is IslandUiState.Idle) {
                                    if (orchestrator.canRestoreDismissedPayload()) {
                                        if (hapticLatch.evaluate(dismissThresholdPx, dismissThresholdPx)) {
                                            IslandHaptics.performDismissThresholdTick(currentHostView)
                                        }
                                        liveVelocities[0] = IslandGestureKinematics.computeDragDismissWidthVelocityDpPerSec(
                                            velocityXPxPerSec = vel.x,
                                            density = densityVal,
                                            isRestore = true
                                        )
                                        orchestrator.restoreLastDismissedPayload()
                                    }
                                    settleDragFast(clearX = true, clearY = false)
                                } else if (triggeredHorizontal && liveStateAtRelease !is IslandUiState.Idle && liveStateAtRelease !is IslandUiState.Hidden) {
                                    if (hapticLatch.evaluate(dismissThresholdPx, dismissThresholdPx)) {
                                        IslandHaptics.performDismissThresholdTick(currentHostView)
                                    }
                                    liveVelocities[0] = IslandGestureKinematics.computeDragDismissWidthVelocityDpPerSec(
                                        velocityXPxPerSec = vel.x,
                                        density = densityVal,
                                        isRestore = false
                                    )
                                    if (liveStateAtRelease is IslandUiState.Split && hitRegion == 2) {
                                        orchestrator.dismissPayload(liveStateAtRelease.secondary.id)
                                    } else {
                                        orchestrator.dismissActivePayload()
                                    }
                                    settleDragFast(clearX = true, clearY = false)
                                } else {
                                    snapBackDrag(initialVelXPx = vel.x)
                                }
                            } else if (lockedAxis != 0) {
                                // Cancelled mid-drag
                                snapBackDrag()
                            } else if (!longPressTriggered && !downConsumedByChild && wasCleanUp) {
                                // Clean tap (confirmed iOS mapping: Tap -> open source app)
                                val locked = orchestrator.isKeyguardLocked
                                when (liveStateAtRelease) {
                                    IslandUiState.Idle, IslandUiState.Hidden -> Unit
                                    is IslandUiState.Compact -> {
                                        if (locked && liveStateAtRelease.payload !is IslandPayload.IncomingCall) {
                                            // Avoid launching background apps behind Keyguard
                                        } else {
                                            val opened = IslandServiceBridge.dispatchOpenPayloadSourceApp(
                                                context = currentContext,
                                                payload = liveStateAtRelease.payload
                                            )
                                            if (!opened && !locked) {
                                                IslandServiceBridge.maybeShowOneTimeLongPressHint(currentContext)
                                            }
                                        }
                                    }
                                    is IslandUiState.Split -> {
                                        val target = if (hitRegion == 2) {
                                            liveStateAtRelease.secondary
                                        } else {
                                            liveStateAtRelease.primary
                                        }
                                        if (locked && target !is IslandPayload.IncomingCall) {
                                            // Avoid launching background apps behind Keyguard
                                        } else {
                                            val opened = IslandServiceBridge.dispatchOpenPayloadSourceApp(
                                                context = currentContext,
                                                payload = target
                                            )
                                            if (!opened && !locked) {
                                                IslandServiceBridge.maybeShowOneTimeLongPressHint(currentContext)
                                            }
                                        }
                                    }
                                    is IslandUiState.Expanded -> {
                                        if (locked && liveStateAtRelease.payload !is IslandPayload.IncomingCall) {
                                            // Avoid launching background apps behind Keyguard
                                        } else {
                                            val opened = IslandServiceBridge.dispatchOpenPayloadSourceApp(
                                                context = currentContext,
                                                payload = liveStateAtRelease.payload
                                            )
                                            if (!opened && liveStateAtRelease.payload is IslandPayload.TransientSystemAlert) {
                                                orchestrator.collapseToCompact()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    val ps = pressScale.value
                    val dx = if (isDraggingGesture.value) liveDragXPx.floatValue else dragOffsetXPx.value
                    val dy = if (isDraggingGesture.value) liveDragYPx.floatValue else dragOffsetYPx.value
                    if (ps == 1f && dx == 0f && dy == 0f) {
                        scaleX = 1f
                        scaleY = 1f
                        translationX = 0f
                        translationY = 0f
                        return@graphicsLayer
                    }
                    val pivotX = if (size.width > 0f) {
                        ((size.width * 0.5f + animOffsetXPx.value) / size.width).coerceIn(0f, 1f)
                    } else {
                        0.5f
                    }
                    transformOrigin = TransformOrigin(pivotX, 0f)
                    scaleX = ps
                    scaleY = ps
                    translationX = dx
                    translationY = dy
                }
        ) {
            // LAYER 1: Single continuous #000000 squircle mass (alpha = 1f always; metaball Offscreen only in transition)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val bridgeActive = showSplitLayer && isMetaballBridgeActive(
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
                        val shellPath = Path()
                        var lastW = -1f
                        var lastH = -1f
                        var lastR = -1f
                        val dropletDiameterPx = compactHeightDp.dp.toPx()
                        val dropletRadiusPx = dropletDiameterPx * 0.5f

                        onDrawBehind {
                            val primaryWPx = (animWidthDp.value + horizontalReboundDp.value)
                                .dp.toPx().coerceIn(0f, size.width)
                            val primaryHPx = animHeightDp.value.dp.toPx().coerceIn(0f, size.height)
                            val maxRadius = min(primaryWPx, primaryHPx) * 0.5f
                            val r = animCornerDp.value.dp.toPx().coerceIn(0f, maxRadius)
                            val offsetX = animOffsetXPx.value

                            if (showSplitLayer) {
                                val gapPx = separationGapDp.value.dp.toPx()
                                val totalW = (primaryWPx + (gapPx + dropletDiameterPx).coerceAtLeast(0f))
                                    .coerceAtMost(size.width)
                                val pillLeftX = ((size.width - totalW) * 0.5f + offsetX)
                                    .coerceIn(0f, (size.width - primaryWPx).coerceAtLeast(0f))
                                drawRoundRect(
                                    color = ObsidianColors.VoidBase,
                                    topLeft = Offset(pillLeftX, 0f),
                                    size = Size(primaryWPx, primaryHPx),
                                    cornerRadius = CornerRadius(r, r)
                                )
                                val dropletLeftX = (pillLeftX + primaryWPx + gapPx)
                                    .coerceAtLeast(pillLeftX)
                                drawCircle(
                                    color = ObsidianColors.VoidBase,
                                    radius = dropletRadiusPx,
                                    center = Offset(dropletLeftX + dropletRadiusPx, dropletRadiusPx)
                                )
                            } else {
                                val pillLeftX = ((size.width - primaryWPx) * 0.5f + offsetX)
                                    .coerceIn(0f, (size.width - primaryWPx).coerceAtLeast(0f))
                                if (r >= maxRadius * 0.95f) {
                                    // Capsule fast-path (zero Path rebuild/tessellation overhead)
                                    drawRoundRect(
                                        color = ObsidianColors.VoidBase,
                                        topLeft = Offset(pillLeftX, 0f),
                                        size = Size(primaryWPx, primaryHPx),
                                        cornerRadius = CornerRadius(r, r)
                                    )
                                } else {
                                    if (primaryWPx != lastW || primaryHPx != lastH || r != lastR) {
                                        lastW = primaryWPx
                                        lastH = primaryHPx
                                        lastR = r
                                        populateSquirclePath(
                                            path = shellPath,
                                            width = primaryWPx,
                                            height = primaryHPx,
                                            cornerRadius = r,
                                            offsetX = 0f,
                                            offsetY = 0f
                                        )
                                    }
                                    drawContext.canvas.save()
                                    drawContext.canvas.translate(pillLeftX, 0f)
                                    drawPath(
                                        path = shellPath,
                                        color = ObsidianColors.VoidBase
                                    )
                                    drawContext.canvas.restore()
                                }
                            }
                        }
                    }
            )

            // LAYER 2: Crisp border (skipped when Idle), gestures, and persistent content
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val strokeWidthPx = 1.dp.toPx()
                        val halfStrokePx = strokeWidthPx * 0.5f
                        val stroke = Stroke(width = strokeWidthPx)
                        val borderPath = Path()
                        var lastBW = -1f
                        var lastBH = -1f
                        var lastBR = -1f
                        val dropletDiameterPx = compactHeightDp.dp.toPx()
                        val dropletRadiusPx = dropletDiameterPx * 0.5f

                        onDrawWithContent {
                            drawContent()

                            // Phase 2 visual rule: zero borders on the idle island
                            if (isIdleVisual) return@onDrawWithContent

                            val primaryWPx = (animWidthDp.value + horizontalReboundDp.value)
                                .dp.toPx().coerceIn(0f, size.width)
                            val primaryHPx = animHeightDp.value.dp.toPx().coerceIn(0f, size.height)
                            val maxRadius = min(primaryWPx, primaryHPx) * 0.5f
                            val r = animCornerDp.value.dp.toPx().coerceIn(0f, maxRadius)
                            val borderW = (primaryWPx - strokeWidthPx).coerceAtLeast(0f)
                            val borderH = (primaryHPx - strokeWidthPx).coerceAtLeast(0f)
                            val borderR = (r - halfStrokePx).coerceAtLeast(0f)
                            val offsetX = animOffsetXPx.value

                            if (showSplitLayer) {
                                val gapPx = separationGapDp.value.dp.toPx()
                                val totalW = (primaryWPx + (gapPx + dropletDiameterPx).coerceAtLeast(0f))
                                    .coerceAtMost(size.width)
                                val pillLeftX = ((size.width - totalW) * 0.5f + offsetX)
                                    .coerceIn(0f, (size.width - primaryWPx).coerceAtLeast(0f))
                                drawRoundRect(
                                    brush = borderBrush,
                                    topLeft = Offset(pillLeftX + halfStrokePx, halfStrokePx),
                                    size = Size(borderW, borderH),
                                    cornerRadius = CornerRadius(borderR, borderR),
                                    style = stroke
                                )
                                if (gapPx >= 1.5f) {
                                    val dropletCenterX = pillLeftX + primaryWPx + gapPx + dropletRadiusPx
                                    drawCircle(
                                        brush = borderBrush,
                                        radius = (dropletRadiusPx - halfStrokePx).coerceAtLeast(0f),
                                        center = Offset(dropletCenterX, dropletRadiusPx),
                                        style = stroke
                                    )
                                }
                            } else {
                                val pillLeftX = ((size.width - primaryWPx) * 0.5f + offsetX)
                                    .coerceIn(0f, (size.width - primaryWPx).coerceAtLeast(0f))
                                if (r >= maxRadius * 0.95f) {
                                    drawRoundRect(
                                        brush = borderBrush,
                                        topLeft = Offset(pillLeftX + halfStrokePx, halfStrokePx),
                                        size = Size(borderW, borderH),
                                        cornerRadius = CornerRadius(borderR, borderR),
                                        style = stroke
                                    )
                                } else {
                                    if (borderW != lastBW || borderH != lastBH || borderR != lastBR) {
                                        lastBW = borderW
                                        lastBH = borderH
                                        lastBR = borderR
                                        populateSquirclePath(
                                            path = borderPath,
                                            width = borderW,
                                            height = borderH,
                                            cornerRadius = borderR,
                                            offsetX = halfStrokePx,
                                            offsetY = halfStrokePx
                                        )
                                    }
                                    drawContext.canvas.save()
                                    drawContext.canvas.translate(pillLeftX, 0f)
                                    drawPath(
                                        path = borderPath,
                                        brush = borderBrush,
                                        style = stroke
                                    )
                                    drawContext.canvas.restore()
                                }
                            }
                        }
                    }
            ) {
                val compactPayloadToRender = (effectiveActiveState as? IslandUiState.Compact)?.payload
                    ?: (effectiveActiveState as? IslandUiState.Split)?.primary
                    ?: retainedCompactPayload
                val expandedPayloadToRender = (effectiveActiveState as? IslandUiState.Expanded)?.payload
                    ?: retainedExpandedPayload
                val activeExpandedWidthDp = if (expandedPayloadToRender is IslandPayload.IncomingCall) {
                    callExpandedWidthDp
                } else {
                    expandedWidthDp
                }
                val isChargeExpandedRender = (expandedPayloadToRender as? IslandPayload.TransientSystemAlert)
                    ?.let(::isChargingTransientAlert) == true
                val activeExpandedHeightDp = when {
                    expandedPayloadToRender is IslandPayload.IncomingCall -> callExpandedTotalHeightDp
                    isChargeExpandedRender -> chargeExpandedTotalHeightDp
                    else -> standardExpandedTotalHeightDp
                }
                val revealStart = motionConfig.incomingRevealStartFraction

                // Zero-measure content container: clips to squircle path strictly during morphs
                // (skipped when settled to avoid extra stencil passes) and keeps Layer A/B at fixed
                // intrinsic sizes so text never stretches or reflows during animation.
                // Also hosts the unified Phase 4 gesture loop (tap, long-press, 1:1 rubber-band drag,
                // velocity handoff, rising-edge crisp tick haptics, and >=48dp hit regions).
                Box(
                    contentAlignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val clipShellPath = Path()
                            var lastCW = -1f
                            var lastCH = -1f
                            var lastCR = -1f
                            val dropletDiameterPx = compactHeightDp.dp.toPx()

                            onDrawWithContent {
                                val morphRunning = animWidthDp.isRunning ||
                                    animHeightDp.isRunning ||
                                    animCornerDp.isRunning ||
                                    horizontalReboundDp.isRunning ||
                                    separationGapDp.isRunning ||
                                    animOffsetXPx.isRunning
                                val expectedTargetW = when (val s = currentUiState) {
                                    is IslandUiState.Compact -> if (usesWideCompactWidth(s.payload)) callCompactWidthDp else compactWidthDp
                                    is IslandUiState.Split -> compactWidthDp
                                    is IslandUiState.Expanded -> activeExpandedWidthDp
                                    IslandUiState.Idle -> idleWidthDp
                                    IslandUiState.Hidden -> effectiveCutoutWidthDp
                                }
                                val expectedTargetH = if (currentUiState is IslandUiState.Expanded) {
                                    activeExpandedHeightDp
                                } else {
                                    compactHeightDp
                                }
                                val expectedTargetOffsetXPx = if (currentUiState is IslandUiState.Expanded) {
                                    0f
                                } else {
                                    deviceGeometry.centerX.toFloat()
                                }
                                val isGeometrySettled = IslandChoreographyKinematics.isGeometrySettledAtTarget(
                                    currentWidthDp = animWidthDp.value,
                                    currentHeightDp = animHeightDp.value,
                                    targetWidthDp = expectedTargetW,
                                    targetHeightDp = expectedTargetH,
                                    horizontalReboundDp = horizontalReboundDp.value,
                                    currentOffsetXPx = animOffsetXPx.value,
                                    targetOffsetXPx = expectedTargetOffsetXPx
                                )
                                val hasRetainedExpandedMismatch = (!isExpanded && retainedExpandedPayload != null)
                                if (IslandChoreographyKinematics.shouldBypassMorphClipPath(
                                        morphRunning = morphRunning,
                                        isHiddenTarget = isHiddenTarget,
                                        showSplitLayer = showSplitLayer,
                                        isGeometrySettled = isGeometrySettled,
                                        hasRetainedExpandedMismatch = hasRetainedExpandedMismatch
                                    )
                                ) {
                                    // Settled state fast-path: skip clipPath stencil overhead
                                    drawContent()
                                    return@onDrawWithContent
                                }
                                val primaryWPx = (animWidthDp.value + horizontalReboundDp.value)
                                    .dp.toPx().coerceIn(0f, size.width)
                                val primaryHPx = animHeightDp.value.dp.toPx().coerceIn(0f, size.height)
                                val maxRadius = min(primaryWPx, primaryHPx) * 0.5f
                                val r = animCornerDp.value.dp.toPx().coerceIn(0f, maxRadius)
                                val offsetX = animOffsetXPx.value
                                val pillLeftX = if (showSplitLayer) {
                                    val gapPx = separationGapDp.value.dp.toPx()
                                    val totalW = (primaryWPx + (gapPx + dropletDiameterPx).coerceAtLeast(0f))
                                        .coerceAtMost(size.width)
                                    (((size.width - totalW) * 0.5f) + offsetX)
                                        .coerceIn(0f, (size.width - primaryWPx).coerceAtLeast(0f))
                                } else {
                                    (((size.width - primaryWPx) * 0.5f) + offsetX)
                                        .coerceIn(0f, (size.width - primaryWPx).coerceAtLeast(0f))
                                }
                                if (primaryWPx != lastCW || primaryHPx != lastCH || r != lastCR) {
                                    lastCW = primaryWPx
                                    lastCH = primaryHPx
                                    lastCR = r
                                    populateSquirclePath(
                                        path = clipShellPath,
                                        width = primaryWPx,
                                        height = primaryHPx,
                                        cornerRadius = r,
                                        offsetX = 0f,
                                        offsetY = 0f
                                    )
                                }
                                drawContext.canvas.save()
                                drawContext.canvas.translate(pillLeftX, 0f)
                                clipPath(clipShellPath) {
                                    drawContext.canvas.translate(-pillLeftX, 0f)
                                    this@onDrawWithContent.drawContent()
                                    drawContext.canvas.translate(pillLeftX, 0f)
                                }
                                drawContext.canvas.restore()
                            }
                        }
                ) {
                    // Layer A: Compact content (stays mounted across Compact <-> Split <-> Expanded; 0 recomps on expand/collapse!)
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
                                    val shiftPx = if (showSplitLayer) {
                                        val dropletPx = compactHeightDp.dp.toPx()
                                        val gapPx = separationGapDp.value.dp.toPx()
                                        val primaryWPx = (animWidthDp.value + horizontalReboundDp.value).dp.toPx()
                                        val totalW = primaryWPx + (gapPx + dropletPx).coerceAtLeast(0f)
                                        animOffsetXPx.value - (totalW - primaryWPx) * 0.5f
                                    } else {
                                        animOffsetXPx.value
                                    }
                                    translationX = shiftPx
                                    transformOrigin = TransformOrigin(0.5f, 0f)
                                    val morphP = IslandChoreographyKinematics.computeExpandMorphProgress(
                                        currentWidthDp = animWidthDp.value,
                                        currentHeightDp = animHeightDp.value,
                                        compactWidthDp = activeCompactBoxWidthDp,
                                        compactHeightDp = compactHeightDp,
                                        expandedWidthDp = activeExpandedWidthDp,
                                        expandedHeightDp = activeExpandedHeightDp
                                    )
                                    when {
                                        isExpanded -> {
                                            // Outgoing compact fades fast (~100 ms), no stretch, no blur
                                            alpha = compactVisibilityGate.value
                                            scaleX = 1f
                                            scaleY = 1f
                                            renderEffect = null
                                        }
                                        retainedExpandedPayload != null -> {
                                            // Incoming compact on collapse starts at ~30% of morph, uniform 0.9->1, blur 8->0
                                            val inFrac = IslandChoreographyKinematics.computeIncomingProgress(
                                                morphProgress = 1f - morphP,
                                                revealStart = revealStart
                                            )
                                            val s = IslandChoreographyKinematics.computeIncomingScale(inFrac)
                                            scaleX = s
                                            scaleY = s
                                            alpha = min(compactVisibilityGate.value, inFrac)
                                            val isMorphActive = animWidthDp.isRunning || animHeightDp.isRunning
                                            renderEffect = if (isMorphActive && !reduceMotionEnabled) {
                                                val blurDp = IslandChoreographyKinematics.computeIncomingBlurDp(
                                                    incomingProgress = inFrac,
                                                    maxBlurDp = motionConfig.incomingBlurMaxDp
                                                )
                                                val step = IslandChoreographyKinematics.resolveQuantizedBlurStep(
                                                    blurDp = blurDp,
                                                    maxBlurDp = motionConfig.incomingBlurMaxDp
                                                )
                                                incomingBlurSteps[step]
                                            } else {
                                                null
                                            }
                                        }
                                        else -> {
                                            scaleX = 1f
                                            scaleY = 1f
                                            alpha = compactVisibilityGate.value
                                            renderEffect = null
                                        }
                                    }
                                }
                                .onPlaced { coords -> sharedAnchors.compactLayerCoords = coords }
                                .padding(
                                    horizontal = ObsidianMetrics.CompactPaddingHorizontal,
                                    vertical = compactVerticalPadding
                                )
                        ) {
                            IslandCompactContent(
                                payload = compactPayloadToRender,
                                cutoutDeadZoneWidth = effectiveCutoutWidthDp.dp,
                                pillHeight = compactHeightDp.dp,
                                expansionProgressProvider = expansionProgressProvider,
                                isActive = true,
                                isActiveState = compactActiveState,
                                sharedOverlayActiveState = sharedOverlayActiveState,
                                sharedAnchors = sharedAnchors
                            )
                        }
                    }

                    // Layer B: Expanded content (fixed intrinsic size -> zero reflow, strictly uniform scale 0.9->1)
                    if (expandedPayloadToRender != null) {
                        Box(
                            modifier = Modifier
                                .size(
                                    width = activeExpandedWidthDp.dp,
                                    height = activeExpandedHeightDp.dp
                                )
                                .graphicsLayer {
                                    val isMorphActive = animWidthDp.isRunning ||
                                        animHeightDp.isRunning ||
                                        animCornerDp.isRunning ||
                                        animOffsetXPx.isRunning
                                    if (IslandChoreographyKinematics.shouldBypassSettledExpandedChoreography(
                                            isExpanded = isExpanded,
                                            isMorphActive = isMorphActive,
                                            currentWidthDp = animWidthDp.value,
                                            currentHeightDp = animHeightDp.value,
                                            expandedWidthDp = activeExpandedWidthDp,
                                            expandedHeightDp = activeExpandedHeightDp,
                                            currentOffsetXPx = animOffsetXPx.value
                                        )
                                    ) {
                                        // Settled Expanded fast-path: zero math, zero blur
                                        translationX = 0f
                                        scaleX = 1f
                                        scaleY = 1f
                                        alpha = 1f
                                        renderEffect = null
                                        return@graphicsLayer
                                    }
                                    translationX = animOffsetXPx.value
                                    transformOrigin = TransformOrigin(0.5f, 0f)
                                    val baseCompactW = if (compactPayloadToRender != null && usesWideCompactWidth(compactPayloadToRender)) {
                                        callCompactWidthDp
                                    } else {
                                        compactWidthDp
                                    }
                                    val morphP = IslandChoreographyKinematics.computeExpandMorphProgress(
                                        currentWidthDp = animWidthDp.value,
                                        currentHeightDp = animHeightDp.value,
                                        compactWidthDp = baseCompactW,
                                        compactHeightDp = compactHeightDp,
                                        expandedWidthDp = activeExpandedWidthDp,
                                        expandedHeightDp = activeExpandedHeightDp
                                    )
                                    if (isExpanded) {
                                        // Incoming expanded starts at ~30% of morph: alpha 0->1, uniform scale 0.9->1, blur 8->0
                                        val inFrac = IslandChoreographyKinematics.computeIncomingProgress(
                                            morphProgress = morphP,
                                            revealStart = revealStart
                                        )
                                        val s = IslandChoreographyKinematics.computeIncomingScale(inFrac)
                                        scaleX = s
                                        scaleY = s
                                        alpha = min(expandedVisibilityGate.value, inFrac)
                                        renderEffect = if (isMorphActive && !reduceMotionEnabled) {
                                            val blurDp = IslandChoreographyKinematics.computeIncomingBlurDp(
                                                incomingProgress = inFrac,
                                                maxBlurDp = motionConfig.incomingBlurMaxDp
                                            )
                                            val step = IslandChoreographyKinematics.resolveQuantizedBlurStep(
                                                blurDp = blurDp,
                                                maxBlurDp = motionConfig.incomingBlurMaxDp
                                            )
                                            incomingBlurSteps[step]
                                        } else {
                                            null
                                        }
                                    } else {
                                        // Outgoing expanded fades fast (~100 ms), zero distortion, zero blur
                                        scaleX = 1f
                                        scaleY = 1f
                                        alpha = expandedVisibilityGate.value
                                        renderEffect = null
                                    }
                                }
                                .onPlaced { coords -> sharedAnchors.expandedLayerCoords = coords }
                        ) {
                            IslandExpandedContent(
                                payload = expandedPayloadToRender,
                                orchestrator = orchestrator,
                                sharedOverlayActiveState = sharedOverlayActiveState,
                                sharedAnchors = sharedAnchors,
                                companionPayload = (effectiveActiveState as? IslandUiState.Expanded)?.companionPayload
                            )
                        }
                    }

                    // Layer C: Single Shared Element Layer (Album Art, App Icon/Avatar, Timer)
                    // Rendered ONCE inside the clipped container, unblurred, interpolated strictly in graphicsLayer.
                    val sharedCandidatePayload = (if (isExpanded) expandedPayloadToRender else compactPayloadToRender)
                        ?: expandedPayloadToRender
                        ?: compactPayloadToRender
                    if (mountSharedOverlayLayer && sharedCandidatePayload != null && !isIdleVisual && !reduceMotionEnabled) {
                        val containerWidthPx = this@BoxWithConstraints.constraints.maxWidth.toFloat()
                        val baseCompactW = if (usesWideCompactWidth(sharedCandidatePayload)) {
                            callCompactWidthDp
                        } else {
                            compactWidthDp
                        }
                        if (supportsSharedLeadingElement(sharedCandidatePayload)) {
                            val renderSizeDp = sharedLeadingRenderSizeDp(sharedCandidatePayload)
                            val renderSizePx = with(density) { renderSizeDp.toPx() }.coerceAtLeast(1f)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .size(renderSizeDp)
                                    .graphicsLayer {
                                        val containerCenterX = containerWidthPx * 0.5f
                                        val pillShiftX = if (showSplitLayer) {
                                            val dropletPx = compactHeightDp.dp.toPx()
                                            val gapPx = separationGapDp.value.dp.toPx()
                                            val primaryWPx = (animWidthDp.value + horizontalReboundDp.value).dp.toPx()
                                            val totalW = primaryWPx + (gapPx + dropletPx).coerceAtLeast(0f)
                                            animOffsetXPx.value - (totalW - primaryWPx) * 0.5f
                                        } else {
                                            animOffsetXPx.value
                                        }
                                        val wFrac = IslandChoreographyKinematics.computeAxisFraction(
                                            currentDp = animWidthDp.value,
                                            compactDp = baseCompactW,
                                            expandedDp = activeExpandedWidthDp
                                        )
                                        val hFrac = IslandChoreographyKinematics.computeAxisFraction(
                                            currentDp = animHeightDp.value,
                                            compactDp = compactHeightDp,
                                            expandedDp = activeExpandedHeightDp
                                        )
                                        val morphP = (0.40f * wFrac + 0.60f * hFrac).coerceIn(0f, 1f)
                                        val cx = containerCenterX + pillShiftX +
                                            sharedAnchors.compactLeadingRelX +
                                            (sharedAnchors.expandedLeadingRelX - sharedAnchors.compactLeadingRelX) * wFrac
                                        val cy = sharedAnchors.compactLeadingY +
                                            (sharedAnchors.expandedLeadingY - sharedAnchors.compactLeadingY) * hFrac
                                        val targetSizePx = sharedAnchors.compactLeadingSizePx +
                                            (sharedAnchors.expandedLeadingSizePx - sharedAnchors.compactLeadingSizePx) * hFrac
                                        val morphScale = (targetSizePx / renderSizePx).coerceIn(0.32f, 1.35f)
                                        val enterFrac = expansionProgressProvider().coerceIn(0f, 1f)
                                        val enterScale = if (morphP < 0.05f) (0.58f + 0.42f * enterFrac) else 1f
                                        val finalScale = morphScale * enterScale
                                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                                        translationX = cx - renderSizePx * 0.5f
                                        translationY = cy - renderSizePx * 0.5f
                                        scaleX = finalScale
                                        scaleY = finalScale
                                        alpha = if (isHiddenTarget) {
                                            ((enterFrac - 0.14f) / 0.72f).coerceIn(0f, 1f)
                                        } else if (morphP < 0.05f && !isExpanded) {
                                            ((enterFrac - 0.14f) / 0.72f).coerceIn(0f, 1f)
                                        } else {
                                            1f
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (sharedCandidatePayload is IslandPayload.IncomingCall) {
                                    val initials = remember(sharedCandidatePayload.callerName) {
                                        extractCallerInitials(sharedCandidatePayload.callerName)
                                    }
                                    ExpandedCallAvatar(
                                        call = sharedCandidatePayload,
                                        initials = initials,
                                        size = renderSizeDp
                                    )
                                } else {
                                    IslandPayloadBadgeIcon(
                                        payload = sharedCandidatePayload,
                                        size = renderSizeDp
                                    )
                                }
                            }
                        } else if (sharedCandidatePayload is IslandPayload.Timer) {
                            SharedTimerElement(
                                timer = sharedCandidatePayload,
                                isExpanded = isExpanded,
                                isHiddenTarget = isHiddenTarget,
                                sharedAnchors = sharedAnchors,
                                expansionProgressProvider = expansionProgressProvider,
                                morphProgressProvider = {
                                    IslandChoreographyKinematics.computeAxisFraction(
                                        currentDp = animHeightDp.value,
                                        compactDp = compactHeightDp,
                                        expandedDp = activeExpandedHeightDp
                                    )
                                },
                                containerWidthPx = containerWidthPx,
                                pillShiftXProvider = {
                                    if (showSplitLayer) {
                                        val dropletPx = compactHeightDp.dp.toPx()
                                        val gapPx = separationGapDp.value.dp.toPx()
                                        val primaryWPx = (animWidthDp.value + horizontalReboundDp.value).dp.toPx()
                                        val totalW = primaryWPx + (gapPx + dropletPx).coerceAtLeast(0f)
                                        animOffsetXPx.value - (totalW - primaryWPx) * 0.5f
                                    } else {
                                        animOffsetXPx.value
                                    }
                                },
                                modifier = Modifier.align(Alignment.TopStart)
                            )
                        }
                    }
                }

                // Split secondary droplet crisp icon layer (inside same root host; zero subtree swap)
                if (showSplitLayer) {
                    val secondaryIconSize = (compactHeightDp.dp - 12.dp).coerceIn(18.dp, 26.dp)
                    val secondaryTouchSizeDp = maxOf(compactHeightDp, IslandGestureKinematics.MIN_TOUCH_TARGET_DP)
                    val secondaryDesc = remember(activeSplitToRender.secondary) {
                        IslandAccessibilitySemantics.describePayload(activeSplitToRender.secondary)
                    }
                    Box(
                        modifier = Modifier
                            .layout { measurable, constraints ->
                                val dPx = compactHeightDp.dp.roundToPx()
                                val touchPx = secondaryTouchSizeDp.dp.roundToPx()
                                val placeable = measurable.measure(Constraints.fixed(touchPx, touchPx))
                                val primaryPx = (animWidthDp.value + horizontalReboundDp.value)
                                    .dp.roundToPx().coerceIn(0, constraints.maxWidth)
                                val gapPx = separationGapDp.value.dp.toPx()
                                val totalW = (primaryPx + (gapPx + dPx).coerceAtLeast(0f))
                                    .coerceAtMost(constraints.maxWidth.toFloat())
                                val pillLeftX = (((constraints.maxWidth - totalW) * 0.5f) + animOffsetXPx.value)
                                    .roundToInt()
                                    .coerceIn(0, (constraints.maxWidth - primaryPx).coerceAtLeast(0))
                                val dropletLeftX = (pillLeftX + primaryPx + gapPx)
                                    .roundToInt()
                                    .coerceIn(0, (constraints.maxWidth - dPx).coerceAtLeast(0))
                                val touchLeftX = (dropletLeftX - (touchPx - dPx) / 2)
                                    .coerceIn(0, (constraints.maxWidth - touchPx).coerceAtLeast(0))
                                val touchTopY = -((touchPx - dPx) / 2)
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.placeRelative(touchLeftX, touchTopY)
                                }
                            }
                            .graphicsLayer {
                                val gapDp = separationGapDp.value
                                val scale = IslandTransitionKinematics.computeDropletContentScale(gapDp)
                                scaleX = scale
                                scaleY = scale
                                alpha = IslandTransitionKinematics.computeDropletContentAlpha(gapDp)
                            }
                            .semantics {
                                role = Role.Button
                                contentDescription = secondaryDesc
                                customActions = listOf(
                                    CustomAccessibilityAction("Uygulamayı aç") {
                                        if (isSplitCurrentlyActive) {
                                            IslandServiceBridge.dispatchOpenPayloadSourceApp(
                                                context,
                                                activeSplitToRender.secondary
                                            )
                                        } else {
                                            false
                                        }
                                    },
                                    CustomAccessibilityAction("Genişlet") {
                                        if (isSplitCurrentlyActive) {
                                            IslandHaptics.performExpandThresholdTick(hostView)
                                            IslandServiceBridge.markLongPressHintSeen(context)
                                            orchestrator.expandPayload(activeSplitToRender.secondary.id)
                                            true
                                        } else {
                                            false
                                        }
                                    },
                                    CustomAccessibilityAction("Gizle") {
                                        if (isSplitCurrentlyActive) {
                                            orchestrator.dismissPayload(activeSplitToRender.secondary.id)
                                            IslandHaptics.performDismissThresholdTick(hostView)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        IslandPayloadBadgeIcon(
                            payload = activeSplitToRender.secondary,
                            size = secondaryIconSize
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

/**
 * Single shared Timer element rendered ONCE via TabularDigitsCanvas (preserving
 * `TabularDigitsCanvas.draw` trace section and 0 recompositions/sec).
 * Travels on a cutout-avoiding arc: drops below camera first on expand, rises last on collapse.
 */
@Composable
private fun SharedTimerElement(
    timer: IslandPayload.Timer,
    isExpanded: Boolean,
    isHiddenTarget: Boolean,
    sharedAnchors: SharedSlotAnchors,
    expansionProgressProvider: () -> Float,
    morphProgressProvider: () -> Float,
    containerWidthPx: Float,
    pillShiftXProvider: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Float,
    modifier: Modifier = Modifier
) {
    val decisecondState = remember(timer.targetEpochMillis, timer.isPaused) {
        mutableLongStateOf(computeTimerDeciseconds(timer))
    }

    LaunchedEffect(timer.targetEpochMillis, timer.isPaused, timer.isCountDown, isExpanded) {
        if (timer.isPaused) return@LaunchedEffect
        val intervalMs = if (isExpanded) 100L else 1000L
        while (isActive) {
            decisecondState.longValue = computeTimerDeciseconds(timer)
            delay(intervalMs)
        }
    }

    Box(
        modifier = modifier.graphicsLayer {
            val morphP = morphProgressProvider().coerceIn(0f, 1f)
            val xT = IslandChoreographyKinematics.computeTimerArcFractionX(morphP)
            val yT = IslandChoreographyKinematics.computeTimerArcFractionY(morphP)
            val cx = containerWidthPx * 0.5f + pillShiftXProvider() +
                sharedAnchors.compactTimerRelX +
                (sharedAnchors.expandedTimerRelX - sharedAnchors.compactTimerRelX) * xT
            val cy = sharedAnchors.compactTimerY +
                (sharedAnchors.expandedTimerY - sharedAnchors.compactTimerY) * yT
            val compactScale = (sharedAnchors.compactTimerHeightPx /
                sharedAnchors.expandedTimerHeightPx.coerceAtLeast(1f)).coerceIn(0.35f, 1f)
            val morphScale = compactScale + (1f - compactScale) * morphP
            val enterFrac = expansionProgressProvider().coerceIn(0f, 1f)
            val enterScale = if (morphP < 0.05f) (0.58f + 0.42f * enterFrac) else 1f
            val finalScale = morphScale * enterScale
            transformOrigin = TransformOrigin(0.5f, 0.5f)
            translationX = cx - size.width * 0.5f
            translationY = cy - size.height * 0.5f
            scaleX = finalScale
            scaleY = finalScale
            alpha = if (isHiddenTarget || (morphP < 0.05f && !isExpanded)) {
                ((enterFrac - 0.14f) / 0.72f).coerceIn(0f, 1f)
            } else {
                1f
            }
        }
    ) {
        TabularDigitsCanvas(
            style = ObsidianTypography.HeadlineLgTabular,
            color = ObsidianColors.TertiaryFixedDim,
            maxCharCount = 7,
            formatChars = { buf ->
                if (isExpanded || morphProgressProvider() > 0.05f) {
                    formatMmSsDecisInto(
                        totalDeciseconds = decisecondState.longValue,
                        out = buf
                    )
                } else {
                    formatMmSsInto(
                        totalSeconds = (decisecondState.longValue / 10L).toInt(),
                        negative = false,
                        out = buf
                    )
                }
            }
        )
    }
}
