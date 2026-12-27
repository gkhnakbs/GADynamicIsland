package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.CutoutGeometry
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchStrengthController
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.AudioOutputRoute
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianRadius
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Cihazın gerçek DisplayCutout (cutoutPath + boundingRectTop), statusBar yüksekliği ve ekran
 * genişliğini tek seferde hesaplayıp önbelleğe alan sıfır-maliyetli geometri sağlayıcısı.
 */
@Composable
internal fun rememberDeviceCutoutGeometry(): CutoutGeometry {
    val context = LocalContext.current
    val bridgeGeometry by IslandServiceBridge.cutoutGeometryFlow.collectAsStateWithLifecycle()
    val fallbackGeometry = remember(context) {
        IslandWindowController.computeCutoutGeometry(context)
    }
    return bridgeGeometry ?: fallbackGeometry
}

@Composable
internal fun rememberDynamicStatusBarTopDp(): Dp {
    val geometry = rememberDeviceCutoutGeometry()
    return geometry.statusBarClearanceDp.dp
}

/**
 * Stitch "Dynamic Island Bento Spec" (Section B & Section C) ile birebir uyumlu,
 * OLED #000000 zemin, Geist tabular-nums tipografi ve sıfır-tahsisli (drawWithCache)
 * GPU katmanlarıyla çalışan Expanded (Genişlemiş Kart) içerik katmanı.
 */
@Composable
fun IslandExpandedContent(
    payload: IslandPayload,
    orchestrator: IslandEventOrchestrator,
    modifier: Modifier = Modifier,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null,
    companionPayload: IslandPayload? = null
) {
    val topStatusBarClearanceDp = rememberDynamicStatusBarTopDp()
    val isCallPayload = payload is IslandPayload.IncomingCall
    val isChargePayload = (payload as? IslandPayload.TransientSystemAlert)
        ?.let(::isChargingTransientAlert) == true
    val deviceGeometry = rememberDeviceCutoutGeometry()
    val callTotalHeightDp = ObsidianMetrics.computeExpandedCallTotalHeightDp(deviceGeometry.compactHeightDp)
    val callHalfHeightDp = callTotalHeightDp * 0.5f
    val callVerticalPadDp = ((callTotalHeightDp - ObsidianMetrics.ExpandedCallAvatarSize.value) * 0.5f)
        .coerceAtLeast(12f).dp
    val callStartPadDp = (callHalfHeightDp - ObsidianMetrics.ExpandedCallAvatarSize.value * 0.5f)
        .coerceAtLeast(12f).dp
    val callEndPadDp = (callHalfHeightDp - ObsidianMetrics.ExpandedCallActionSize.value * 0.5f)
        .coerceAtLeast(12f).dp
    val chargeTotalHeightDp = ObsidianMetrics.computeExpandedChargeTotalHeightDp(deviceGeometry.compactHeightDp)
    val chargeVerticalPadDp = ((chargeTotalHeightDp - ObsidianMetrics.ExpandedChargeIconTileSize.value) * 0.5f)
        .coerceAtLeast(16f).dp
    val mediaAccentColor = (payload as? IslandPayload.Media)?.accentColor
    // Dış siyah çerçeve (#000000) kamera deliğinin en üstünden başlarken,
    // arka plan ambiyans gradyanı (Media) kamera deliği merkezini aydınlatmadan sol albüm kapağı
    // etrafına yayılır; içerikler ise cihazın kamera/statusBar yüksekliği kadar aşağıdan başlar.
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val cornerPx = when {
                    isCallPayload -> ObsidianMetrics.ExpandedCallCornerRadius.toPx()
                    isChargePayload -> ObsidianMetrics.ExpandedChargeCornerRadius.toPx()
                    else -> ObsidianMetrics.ExpandedCornerRadius.toPx()
                }
                val cardCorner = CornerRadius(cornerPx, cornerPx)
                val glowCenterX = (ObsidianMetrics.ExpandedPerimeterPadding + 24.dp).toPx()
                val glowCenterY = (topStatusBarClearanceDp + 30.dp).toPx()
                val glowRadius = size.width * 0.44f
                val ambientBrush = when {
                    isChargePayload -> Brush.radialGradient(
                        colors = listOf(
                            ObsidianColors.ChargingTileGlow,
                            ObsidianColors.ChargingGreen.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        center = Offset(
                            x = (ObsidianMetrics.ExpandedChargePadding +
                                ObsidianMetrics.ExpandedChargeIconTileSize * 0.5f).toPx(),
                            y = size.height * 0.5f
                        ),
                        radius = 44.dp.toPx()
                    )
                    mediaAccentColor != null -> Brush.radialGradient(
                        colors = listOf(
                            mediaAccentColor.copy(alpha = 0.22f),
                            ObsidianColors.SecondaryContainer.copy(alpha = 0.09f),
                            Color.Transparent
                        ),
                        center = Offset(glowCenterX, glowCenterY),
                        radius = glowRadius.coerceAtLeast(1f)
                    )
                    else -> null
                }
                onDrawBehind {
                    if (ambientBrush != null) {
                        drawRoundRect(
                            brush = ambientBrush,
                            cornerRadius = cardCorner
                        )
                    }
                }
            }
            .then(
                when {
                    isCallPayload -> Modifier.padding(
                        start = callStartPadDp,
                        end = callEndPadDp,
                        top = callVerticalPadDp,
                        bottom = callVerticalPadDp
                    )
                    isChargePayload -> Modifier.padding(
                        horizontal = ObsidianMetrics.ExpandedChargePadding,
                        vertical = chargeVerticalPadDp
                    )
                    else -> Modifier
                        .windowInsetsPadding(WindowInsets(top = topStatusBarClearanceDp))
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = 14.dp
                        )
                }
            )
    ) {
        when (payload) {
            is IslandPayload.Media -> ExpandedMediaCard(
                media = payload,
                sharedOverlayActiveState = sharedOverlayActiveState,
                sharedAnchors = sharedAnchors
            )

            is IslandPayload.Navigation -> ExpandedNavigationCard(
                navigation = payload,
                orchestrator = orchestrator,
                sharedOverlayActiveState = sharedOverlayActiveState,
                sharedAnchors = sharedAnchors
            )

            is IslandPayload.IncomingCall -> ExpandedIncomingCallCard(
                call = payload,
                sharedOverlayActiveState = sharedOverlayActiveState,
                sharedAnchors = sharedAnchors
            )

            is IslandPayload.Delivery -> ExpandedDeliveryCard(
                delivery = payload,
                orchestrator = orchestrator,
                sharedOverlayActiveState = sharedOverlayActiveState,
                sharedAnchors = sharedAnchors
            )

            is IslandPayload.Timer -> ExpandedTimerCard(
                timer = payload,
                orchestrator = orchestrator,
                sharedOverlayActiveState = sharedOverlayActiveState,
                sharedAnchors = sharedAnchors
            )

            is IslandPayload.TransientSystemAlert -> ExpandedTransientAlertCard(
                alert = payload,
                orchestrator = orchestrator,
                sharedOverlayActiveState = sharedOverlayActiveState,
                sharedAnchors = sharedAnchors
            )

            is IslandPayload.NotchShelf -> ExpandedNotchShelfCard(
                shelf = payload,
                orchestrator = orchestrator
            )
        }
    }

    if (companionPayload != null && !isCallPayload && !isChargePayload) {
        val companionDesc = remember(companionPayload) {
            IslandAccessibilitySemantics.describeCompanionChip(companionPayload)
        }
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopEnd
        ) {
            Box(
                modifier = Modifier
                    .padding(end = 8.dp)
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = companionDesc
                    }
                    .pointerInput(companionPayload.id) {
                        detectTapGestures(
                            onTap = {
                                orchestrator.switchToCompanionAndSwapOrder()
                            }
                        )
                    },
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeFullCapsule)
                        .background(ObsidianColors.SurfaceContainerHigh)
                        .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeFullCapsule)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IslandPayloadBadgeIcon(
                        payload = companionPayload,
                        size = 16.dp
                    )
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.SWAP_HORIZ,
                        tint = ObsidianColors.OnSurfaceVariant,
                        size = 13.dp
                    )
                    Text(
                        text = "Geç",
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.LabelSm,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// =============================================================================
// 1. PRO MEDIA CONTROLLER CARD (Stitch Section B.1)
// =============================================================================
@Composable
internal fun ExpandedMediaCard(
    media: IslandPayload.Media,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null
) {
    SideEffect {
        if (IslandDiagnostics.isEnabled) {
            IslandDiagnostics.expandedMediaRecompositions.incrementAndGet()
        }
    }
    // Uyarı #2 (Do Not Touch): while(isPlaying) { delay(1000) } döngüsü KULLANILMAZ.
    // Konum hesabı MediaTimelineAnchor.computeCurrentPositionMs() ile doğrudan çizim anında yapılır.
    val timelineAnchor = remember(
        media.anchorPositionMs,
        media.timelineAnchorRealtimeMs,
        media.durationMs,
        media.playbackSpeed,
        media.isPlaying,
        media.progressFraction
    ) {
        val effectiveDuration = if (media.durationMs > 0L) media.durationMs else 239_000L
        val effectiveAnchorPos = if (media.anchorPositionMs > 0L || media.timelineAnchorRealtimeMs > 0L) {
            media.anchorPositionMs
        } else {
            (effectiveDuration * media.progressFraction.coerceIn(0f, 1f)).toLong()
        }
        val effectiveRealtime = if (media.timelineAnchorRealtimeMs > 0L) {
            media.timelineAnchorRealtimeMs
        } else {
            SystemClock.elapsedRealtime()
        }
        MediaTimelineAnchor(
            anchorPositionMs = effectiveAnchorPos,
            anchorElapsedRealtimeMs = effectiveRealtime,
            durationMs = effectiveDuration,
            playbackSpeed = media.playbackSpeed,
            isPlaying = media.isPlaying
        )
    }

    val totalSec = (timelineAnchor.durationMs / 1000L).toInt().coerceAtLeast(1)

    // Draw fazını tetikleyen primitive float state (Scrubber + sayaçlar için 0 Recomposition)
    val drawTickState = remember(timelineAnchor) {
        mutableFloatStateOf(timelineAnchor.computeProgressFraction())
    }

    // Kullanıcı parmağıyla çubuğu kaydırırken (scrubbing) anlık kesir ve durumu tutar
    var isScrubbing by remember { mutableStateOf(false) }
    val scrubFractionState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(timelineAnchor, isScrubbing) {
        if (isScrubbing) return@LaunchedEffect
        drawTickState.floatValue = timelineAnchor.computeProgressFraction()

        if (!timelineAnchor.isPlaying) return@LaunchedEffect
        while (isActive) {
            delay(250L) // 4 Hz draw-phase-only tick (0 recompositions, no 120Hz wakeup loop)
            drawTickState.floatValue = timelineAnchor.computeProgressFraction()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Satır: 52.dp (14.dp radius) Albüm Kapağı + Başlık/Sanatçı + Buds Pro Bluetooth Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Medya uygulamasını aç: ${media.trackTitle}"
                    }
                    .pointerInput(media.id) {
                        detectTapGestures(
                            onTap = {
                                IslandServiceBridge.dispatchMediaOpenSourceApp()
                            }
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IslandPayloadBadgeIcon(
                    payload = media,
                    size = 48.dp,
                    modifier = if (sharedOverlayActiveState != null) {
                        Modifier
                            .onPlaced { coords -> sharedAnchors?.recordExpandedLeading(coords) }
                            .drawWithContent {
                                if (!sharedOverlayActiveState.value) drawContent()
                            }
                    } else {
                        Modifier
                    }
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = media.trackTitle,
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.HeadlineSm,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = media.artistName,
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.BodySm,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Sağ Üst: Aktif Ses Çıkış Rotası Pill (Hoparlör / Bluetooth / Kulaklık)
            val routeSymbol = when (media.audioRoute) {
                AudioOutputRoute.BLUETOOTH -> ObsidianSymbol.BLUETOOTH_AUDIO
                AudioOutputRoute.HEADPHONES -> ObsidianSymbol.HEADPHONES
                AudioOutputRoute.SPEAKER -> ObsidianSymbol.VOLUME_UP
            }
            val routeTint = when (media.audioRoute) {
                AudioOutputRoute.BLUETOOTH -> ObsidianColors.SecondaryContainer
                AudioOutputRoute.HEADPHONES -> ObsidianColors.PrimaryContainer
                AudioOutputRoute.SPEAKER -> ObsidianColors.OnSurfaceVariant
            }
            Row(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeFullCapsule)
                    .background(ObsidianColors.SurfaceContainerHigh)
                    .border(1.dp, ObsidianColors.SubtleWhite06, ObsidianRadius.ShapeFullCapsule)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = routeSymbol,
                    tint = routeTint,
                    size = 13.dp
                )
                Text(
                    text = media.audioOutputName.ifBlank { "Hoparlör" },
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelSmTabular,
                    maxLines = 1
                )
            }
        }

        // Orta Üst: Yalnızca medya oturumunda gerçek şarkı sözü (lyricsLine) varsa gösterilir
        if (!media.lyricsLine.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ObsidianRadius.ShapeFullCapsule)
                    .background(ObsidianColors.SurfaceContainerLowest.copy(alpha = 0.85f))
                    .border(1.dp, ObsidianColors.SubtleWhite06, ObsidianRadius.ShapeFullCapsule)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.LYRICS,
                    tint = ObsidianColors.PrimaryContainer,
                    size = 13.dp
                )
                Text(
                    text = media.lyricsLine,
                    color = ObsidianColors.PrimaryContainer,
                    style = ObsidianTypography.LabelMd,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Orta Alt: Dokunmatik & Sürüklenebilir (Interactive Seek/Scrub) GPU Scrubber Bar + Tabular Süreler
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val scrubberHeightDp = if (!media.lyricsLine.isNullOrBlank()) 36.dp else 48.dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(scrubberHeightDp)
                    .semantics { contentDescription = "Oynatma konumu" }
                    .pointerInput(timelineAnchor) {
                        detectTapGestures { offset ->
                            val widthPx = size.width.toFloat().coerceAtLeast(1f)
                            val targetFraction = (offset.x / widthPx).coerceIn(0f, 1f)
                            drawTickState.floatValue = targetFraction
                            IslandServiceBridge.dispatchMediaSeekToFraction(targetFraction)
                        }
                    }
                    .pointerInput(timelineAnchor) {
                        detectHorizontalDragGestures(
                            onDragStart = { startOffset ->
                                val widthPx = size.width.toFloat().coerceAtLeast(1f)
                                val startFrac = (startOffset.x / widthPx).coerceIn(0f, 1f)
                                isScrubbing = true
                                scrubFractionState.floatValue = startFrac
                                drawTickState.floatValue = startFrac
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val widthPx = size.width.toFloat().coerceAtLeast(1f)
                                val dragFrac = (change.position.x / widthPx).coerceIn(0f, 1f)
                                scrubFractionState.floatValue = dragFrac
                                drawTickState.floatValue = dragFrac
                            },
                            onDragEnd = {
                                val finalFrac = scrubFractionState.floatValue.coerceIn(0f, 1f)
                                isScrubbing = false
                                drawTickState.floatValue = finalFrac
                                IslandServiceBridge.dispatchMediaSeekToFraction(finalFrac)
                            },
                            onDragCancel = {
                                isScrubbing = false
                            }
                        )
                    }
                    .drawWithCache {
                        val trackHeightPx = 5.dp.toPx()
                        val trackCorner = CornerRadius(trackHeightPx * 0.5f, trackHeightPx * 0.5f)
                        val thumbRadiusPx = 5.5.dp.toPx()
                        val trackColor = ObsidianColors.SurfaceContainerHighest
                        val activeFillColor = ObsidianColors.PrimaryContainer
                        onDrawBehind {
                            val liveFraction = if (isScrubbing) {
                                scrubFractionState.floatValue
                            } else {
                                val tick = drawTickState.floatValue
                                if (tick >= 0f) timelineAnchor.computeProgressFraction() else 0f
                            }.coerceIn(0f, 1f)

                            val centerY = size.height * 0.5f
                            val topY = centerY - trackHeightPx * 0.5f

                            drawRoundRect(
                                color = trackColor,
                                topLeft = Offset(0f, topY),
                                size = Size(size.width, trackHeightPx),
                                cornerRadius = trackCorner
                            )
                            val fillW = (size.width * liveFraction).coerceIn(0f, size.width)
                            if (fillW > 0f) {
                                drawRoundRect(
                                    color = activeFillColor,
                                    topLeft = Offset(0f, topY),
                                    size = Size(fillW, trackHeightPx),
                                    cornerRadius = trackCorner
                                )
                            }
                            val thumbX = fillW.coerceIn(thumbRadiusPx, (size.width - thumbRadiusPx).coerceAtLeast(thumbRadiusPx))
                            drawCircle(
                                color = Color.White,
                                radius = if (isScrubbing) thumbRadiusPx * 1.2f else thumbRadiusPx,
                                center = Offset(thumbX, centerY)
                            )
                        }
                    }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabularDigitsCanvas(
                    style = ObsidianTypography.LabelSmTabular,
                    color = ObsidianColors.OnSurfaceVariant,
                    maxCharCount = 5,
                    formatChars = { buf ->
                        val sec = if (isScrubbing) {
                            (totalSec * scrubFractionState.floatValue).roundToInt().coerceIn(0, totalSec)
                        } else {
                            val tick = drawTickState.floatValue
                            if (tick >= 0f) {
                                (timelineAnchor.computeCurrentPositionMs() / 1000L).toInt().coerceIn(0, totalSec)
                            } else {
                                0
                            }
                        }
                        formatMmSsInto(totalSeconds = sec, negative = false, out = buf)
                    }
                )
                TabularDigitsCanvas(
                    style = ObsidianTypography.LabelSmTabular,
                    color = ObsidianColors.OnSurfaceVariant,
                    maxCharCount = 6,
                    alignEnd = true,
                    formatChars = { buf ->
                        val sec = if (isScrubbing) {
                            (totalSec * scrubFractionState.floatValue).roundToInt().coerceIn(0, totalSec)
                        } else {
                            val tick = drawTickState.floatValue
                            if (tick >= 0f) {
                                (timelineAnchor.computeCurrentPositionMs() / 1000L).toInt().coerceIn(0, totalSec)
                            } else {
                                0
                            }
                        }
                        val rem = (totalSec - sec).coerceAtLeast(0)
                        formatMmSsInto(totalSeconds = rem, negative = true, out = buf)
                    }
                )
            }
        }

        // Alt Satır: Favorite + Önceki/Oynat/Sonraki + Multi-Session Pager Dots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Sol: Favorite Heart Button (>=48dp touch target)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = if (media.isFavorite) "Favorilerden çıkar" else "Favorilere ekle"
                    }
                    .pointerInput(media.id, media.isFavorite) {
                        detectTapGestures(
                            onTap = {
                                IslandServiceBridge.dispatchMediaToggleFavorite()
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            if (media.isFavorite) {
                                ObsidianColors.PrimaryContainer.copy(alpha = 0.16f)
                            } else {
                                Color.Transparent
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.FAVORITE,
                        tint = if (media.isFavorite) ObsidianColors.PrimaryContainer else ObsidianColors.OnSurfaceVariant,
                        size = 18.dp
                    )
                }
            }

            // Merkez: Önceki, Oynat/Duraklat (Beyaz Parlak Daire), Sonraki (>=48dp touch targets)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MediaTransportIconButton(
                    symbol = ObsidianSymbol.SKIP_PREVIOUS,
                    isPrimary = false,
                    contentDesc = "Önceki parça",
                    onClick = { IslandServiceBridge.dispatchMediaSkipPrevious() }
                )

                MediaTransportIconButton(
                    symbol = if (media.isPlaying) ObsidianSymbol.PAUSE else ObsidianSymbol.PLAY,
                    isPrimary = true,
                    contentDesc = if (media.isPlaying) "Duraklat" else "Oynat",
                    onClick = { IslandServiceBridge.dispatchMediaTogglePlayPause() }
                )

                MediaTransportIconButton(
                    symbol = ObsidianSymbol.SKIP_NEXT,
                    isPrimary = false,
                    contentDesc = "Sonraki parça",
                    onClick = { IslandServiceBridge.dispatchMediaSkipNext() }
                )
            }

            // Sağ: Canlı Ses Dalgası (Audio Equalizer Waveform) Rozeti
            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeFullCapsule)
                    .background(ObsidianColors.SurfaceContainerHigh)
                    .border(1.dp, ObsidianColors.SubtleWhite06, ObsidianRadius.ShapeFullCapsule)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                DynamicColorAudioWaveform(
                    accentColor = media.accentColor,
                    isPlaying = media.isPlaying,
                    modifier = Modifier.size(width = 20.dp, height = 14.dp)
                )
            }
        }
    }
}

@Composable
private fun MediaTransportIconButton(
    symbol: ObsidianSymbol,
    isPrimary: Boolean,
    contentDesc: String,
    onClick: () -> Unit
) {
    val visualSize = if (isPrimary) 36.dp else 30.dp
    Box(
        modifier = Modifier
            .size(48.dp)
            .semantics {
                role = Role.Button
                contentDescription = contentDesc
            }
            .pointerInput(symbol) {
                detectTapGestures(onTap = { onClick() })
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .clip(CircleShape)
                .background(if (isPrimary) ObsidianColors.OnSurface else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            ObsidianSymbolGlyph(
                symbol = symbol,
                tint = if (isPrimary) ObsidianColors.Surface else ObsidianColors.OnSurface,
                size = if (isPrimary) 20.dp else 18.dp
            )
        }
    }
}

// =============================================================================
// 2. TURN-BY-TURN NAVIGATION CARD (Stitch Section B.2)
// =============================================================================
@Composable
internal fun ExpandedNavigationCard(
    navigation: IslandPayload.Navigation,
    orchestrator: IslandEventOrchestrator,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Satır: 42.dp Dönüş Kutusu + Mesafe & Cadde + Sağ Üst Pusula Rozeti
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Navigasyon uygulamasını aç"
                    }
                    .pointerInput(navigation.id, navigation.contentIntent) {
                        if (navigation.contentIntent != null) {
                            detectTapGestures(
                                onTap = {
                                    IslandServiceBridge.dispatchOpenNavigationApp(context, navigation)
                                }
                            )
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(ObsidianRadius.ShapeDefault)
                        .background(ObsidianColors.SurfaceContainerLow)
                        .border(
                            width = 1.dp,
                            color = ObsidianColors.PrimaryContainer.copy(alpha = 0.32f),
                            shape = ObsidianRadius.ShapeDefault
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val navSlotMod = if (sharedOverlayActiveState != null) {
                        Modifier
                            .onPlaced { coords -> sharedAnchors?.recordExpandedLeading(coords) }
                            .drawWithContent {
                                if (!sharedOverlayActiveState.value) drawContent()
                            }
                    } else {
                        Modifier
                    }
                    if (navigation.turnIcon != null) {
                        IslandPayloadBadgeIcon(payload = navigation, size = 28.dp, modifier = navSlotMod)
                    } else {
                        Box(modifier = Modifier.size(28.dp).then(navSlotMod), contentAlignment = Alignment.Center) {
                            ObsidianSymbolGlyph(
                                symbol = ObsidianSymbol.TURN_RIGHT,
                                tint = ObsidianColors.PrimaryContainer,
                                size = 24.dp
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = navigation.maneuverDistance,
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.HeadlineMdTabular,
                        maxLines = 1
                    )
                    Text(
                        text = navigation.instruction,
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.BodyMd,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Sağ Üst: Küçültme / Pusula İkonu (>=48dp touch target)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Adayı daralt"
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { orchestrator.collapseToCompact() })
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerLow),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.NAVIGATION,
                        tint = ObsidianColors.OnSurfaceVariant,
                        size = 15.dp
                    )
                }
            }
        }

        // Alt Satır: Telemetry Chip Strip (Gerçek kalan süre, kalan km, varış saati) + Kapat Butonu
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val hasAnyTelemetry = !navigation.etaText.isNullOrBlank() ||
                !navigation.remainingDistance.isNullOrBlank() ||
                !navigation.arrivalTime.isNullOrBlank()

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!navigation.etaText.isNullOrBlank()) {
                    TelemetryChipPill(
                        text = navigation.etaText,
                        textColor = ObsidianColors.PrimaryContainer
                    )
                }
                if (!navigation.remainingDistance.isNullOrBlank()) {
                    TelemetryChipPill(
                        text = navigation.remainingDistance,
                        textColor = ObsidianColors.OnSurfaceVariant
                    )
                }
                val arrival = navigation.arrivalTime
                if (!arrival.isNullOrBlank() && arrival != navigation.etaText) {
                    val arrivalLabel = if (
                        arrival.contains("ETA", ignoreCase = true) ||
                        arrival.contains("varış", ignoreCase = true)
                    ) {
                        arrival
                    } else {
                        "$arrival Varış"
                    }
                    TelemetryChipPill(
                        text = arrivalLabel,
                        textColor = ObsidianColors.OnSurface
                    )
                }
                if (!hasAnyTelemetry) {
                    TelemetryChipPill(
                        text = navigation.maneuverDistance,
                        textColor = ObsidianColors.PrimaryContainer
                    )
                }
            }

            // Sağ Alt: Rotayı Bitir / Gizle (Close) Kırmızı Dairesel Buton (>=48dp touch target)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Navigasyonu gizle"
                    }
                    .pointerInput(navigation.id) {
                        detectTapGestures(
                            onTap = {
                                if (navigation.id.startsWith("spec_") || navigation.id.startsWith("state0")) {
                                    orchestrator.updateNavigation(null)
                                } else {
                                    orchestrator.dismissPayload(navigation.id)
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.ErrorContainer),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.CLOSE,
                        tint = ObsidianColors.OnErrorContainer,
                        size = 14.dp
                    )
                }
            }
        }
    }
}

@Composable
internal fun TelemetryChipPill(
    text: String,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(ObsidianRadius.ShapeFullCapsule)
            .background(ObsidianColors.SurfaceContainerLow)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            style = ObsidianTypography.LabelSmTabular,
            maxLines = 1
        )
    }
}

// =============================================================================
// 3. CALL & INCOMING CALL CAPSULES (Stitch iOS Dynamic Island States 01 & 07)
// =============================================================================
internal object CallAnswerTransitionKinematics {
    fun endButtonTranslationX(progress: Float, slideDistancePx: Float): Float =
        progress * slideDistancePx

    fun speakerScale(progress: Float): Float =
        (0.45f + 0.55f * progress).coerceIn(0.40f, 1.08f)

    fun speakerAlpha(progress: Float): Float =
        ((progress.coerceIn(0f, 1f) - 0.12f) / 0.88f).coerceIn(0f, 1f)

    fun acceptScale(progress: Float): Float =
        (1f - 0.55f * progress.coerceIn(0f, 1f)).coerceIn(0.40f, 1f)

    fun acceptAlpha(progress: Float): Float =
        (1f - (progress.coerceIn(0f, 1f) / 0.62f)).coerceIn(0f, 1f)

    fun callerNameTranslationY(progress: Float, shiftDownPx: Float): Float =
        progress * shiftDownPx

    fun durationTranslationY(progress: Float, slideInPx: Float): Float =
        (1f - progress.coerceIn(0f, 1f)) * slideInPx

    fun durationAlpha(progress: Float): Float =
        ((progress.coerceIn(0f, 1f) - 0.15f) / 0.85f).coerceIn(0f, 1f)
}

@Composable
internal fun ExpandedIncomingCallCard(
    call: IslandPayload.IncomingCall,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null
) {
    val context = LocalContext.current
    val initials = remember(call.callerName) {
        extractCallerInitials(call.callerName)
    }

    var trackedCallId by remember { mutableStateOf(call.id) }
    var lastIsOngoing by remember { mutableStateOf(call.isOngoing) }
    val ongoingProgress = remember { Animatable(if (call.isOngoing) 1f else 0f) }

    LaunchedEffect(call.id, call.isOngoing) {
        val idChanged = call.id != trackedCallId
        val wasOngoing = lastIsOngoing
        trackedCallId = call.id
        lastIsOngoing = call.isOngoing

        if (idChanged || (wasOngoing && !call.isOngoing)) {
            ongoingProgress.snapTo(if (call.isOngoing) 1f else 0f)
        } else {
            val target = if (call.isOngoing) 1f else 0f
            if (ongoingProgress.targetValue != target) {
                ongoingProgress.animateTo(
                    targetValue = target,
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = 380f
                    )
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Sol Küme: 48.dp Pastel Dairesel Avatar + Animasyonlu Süre / Arayan Adı
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .heightIn(min = 48.dp)
                .semantics {
                    role = Role.Button
                    contentDescription = "Arama uygulamasını aç: ${call.callerName}"
                }
                .pointerInput(call.id, call.contentIntent) {
                    detectTapGestures(
                        onTap = {
                            IslandServiceBridge.dispatchOpenCallApp(context, call)
                        }
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ExpandedCallAvatar(
                call = call,
                initials = initials,
                size = ObsidianMetrics.ExpandedCallAvatarSize,
                modifier = if (sharedOverlayActiveState != null) {
                    Modifier
                        .onPlaced { coords -> sharedAnchors?.recordExpandedLeading(coords) }
                        .drawWithContent {
                            if (!sharedOverlayActiveState.value) drawContent()
                        }
                } else {
                    Modifier
                }
            )

            Box(
                modifier = Modifier.height(ObsidianMetrics.ExpandedCallAvatarSize),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 7.dp)
                        .graphicsLayer {
                            val p = ongoingProgress.value
                            alpha = CallAnswerTransitionKinematics.durationAlpha(p)
                            translationY = CallAnswerTransitionKinematics.durationTranslationY(
                                progress = p,
                                slideInPx = 6.dp.toPx()
                            )
                        }
                ) {
                    if (call.isOngoing && call.callStartEpochMillis > 0L) {
                        OngoingCallDurationText(call = call)
                    } else {
                        Text(
                            text = if (call.isOngoing) call.statusText.ifBlank { "Aranıyor..." } else "00:00",
                            color = ObsidianColors.CallAcceptGreen,
                            style = ObsidianTypography.CallDurationExpandedTabular,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Text(
                    text = call.callerName,
                    color = Color.White,
                    style = ObsidianTypography.CallCallerNameExpanded,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .graphicsLayer {
                            translationY = CallAnswerTransitionKinematics.callerNameTranslationY(
                                progress = ongoingProgress.value,
                                shiftDownPx = 7.5.dp.toPx()
                            )
                        }
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Sağ Aksiyon Kümesi: Kalıcı bileşim (Persistent Composition) + 120Hz Phase-Skipping Katmanlar
        val touchActionSize = maxOf(
            ObsidianMetrics.ExpandedCallActionSize,
            IslandGestureKinematics.MIN_TOUCH_TARGET_DP.dp
        )
        val centerToCenterDist = ObsidianMetrics.ExpandedCallActionSize +
            ObsidianMetrics.ExpandedCallActionSpacing
        val totalActionsWidth = centerToCenterDist + touchActionSize
        Box(
            modifier = Modifier.size(
                width = totalActionsWidth,
                height = touchActionSize
            )
        ) {
            // Slot 1 (Aktif Görüşmede): Hoparlör Butonu
            CallCircleActionButton(
                backgroundColor = if (call.isSpeakerphoneOn) {
                    Color.White
                } else {
                    ObsidianColors.CallSpeakerInactiveBg
                },
                iconTint = if (call.isSpeakerphoneOn) {
                    ObsidianColors.VoidBase
                } else {
                    Color.White
                },
                symbol = ObsidianSymbol.VOLUME_UP,
                size = ObsidianMetrics.ExpandedCallActionSize,
                contentDesc = if (call.isSpeakerphoneOn) "Hoparlörü kapat" else "Hoparlörü aç",
                enabled = call.isOngoing,
                onClick = {
                    IslandServiceBridge.dispatchToggleCallSpeakerphone(context, call)
                },
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .graphicsLayer {
                        val p = ongoingProgress.value
                        val s = CallAnswerTransitionKinematics.speakerScale(p)
                        scaleX = s
                        scaleY = s
                        alpha = CallAnswerTransitionKinematics.speakerAlpha(p)
                    }
            )

            // Slot 2 (Gelen Aramada): Yeşil Yanıtla Butonu
            CallCircleActionButton(
                backgroundColor = ObsidianColors.CallAcceptGreen,
                iconTint = Color.White,
                symbol = ObsidianSymbol.CALL,
                size = ObsidianMetrics.ExpandedCallActionSize,
                contentDesc = "Aramayı yanıtla",
                enabled = !call.isOngoing,
                onClick = {
                    IslandServiceBridge.dispatchAnswerCall(
                        context = context,
                        call = call,
                        enableSpeakerphone = false
                    )
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .graphicsLayer {
                        val p = ongoingProgress.value
                        val s = CallAnswerTransitionKinematics.acceptScale(p)
                        scaleX = s
                        scaleY = s
                        alpha = CallAnswerTransitionKinematics.acceptAlpha(p)
                    }
            )

            // Slot 1 -> Slot 2 (Yanıtlandığında sağa kayan) Kırmızı Reddet / Sonlandır Butonu
            CallCircleActionButton(
                backgroundColor = ObsidianColors.CallDeclineRed,
                iconTint = Color.White,
                symbol = ObsidianSymbol.CALL_END,
                size = ObsidianMetrics.ExpandedCallActionSize,
                contentDesc = if (call.isOngoing) "Aramayı sonlandır" else "Aramayı reddet",
                enabled = true,
                onClick = {
                    IslandServiceBridge.dispatchDeclineOrEndCall(context, call)
                },
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .graphicsLayer {
                        val slidePx = (
                            ObsidianMetrics.ExpandedCallActionSize +
                                ObsidianMetrics.ExpandedCallActionSpacing
                            ).toPx()
                        translationX = CallAnswerTransitionKinematics.endButtonTranslationX(
                            progress = ongoingProgress.value,
                            slideDistancePx = slidePx
                        )
                    }
            )
        }
    }
}

@Composable
internal fun ExpandedCallAvatar(
    call: IslandPayload.IncomingCall,
    initials: String?,
    size: Dp,
    modifier: Modifier = Modifier
) {
    if (call.avatar != null) {
        Image(
            bitmap = call.avatar,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(ObsidianColors.CallAvatarPastelBlue),
            contentAlignment = Alignment.Center
        ) {
            if (initials != null) {
                Text(
                    text = initials,
                    color = ObsidianColors.VoidBase,
                    style = ObsidianTypography.CallAvatarInitialsExpanded,
                    maxLines = 1
                )
            } else {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.PERSON,
                    tint = ObsidianColors.VoidBase,
                    size = 22.dp
                )
            }
        }
    }
}

@Composable
private fun OngoingCallDurationText(call: IslandPayload.IncomingCall) {
    val anchorEpoch = remember(call.id, call.callStartEpochMillis) {
        call.callStartEpochMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
    }
    val elapsedSecState = remember(anchorEpoch) {
        mutableLongStateOf(((System.currentTimeMillis() - anchorEpoch).coerceAtLeast(0L)) / 1000L)
    }

    LaunchedEffect(anchorEpoch) {
        while (isActive) {
            elapsedSecState.longValue =
                ((System.currentTimeMillis() - anchorEpoch).coerceAtLeast(0L)) / 1000L
            delay(1000L)
        }
    }

    val totalSeconds by elapsedSecState
    val formatted = remember(totalSeconds) {
        formatCallDurationTabular(totalSeconds)
    }

    Text(
        text = formatted,
        color = ObsidianColors.CallAcceptGreen,
        style = ObsidianTypography.CallDurationExpandedTabular,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun CallCircleActionButton(
    backgroundColor: Color,
    iconTint: Color,
    symbol: ObsidianSymbol,
    size: Dp,
    contentDesc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val currentOnClick by rememberUpdatedState(onClick)
    val pressScaleAnim = remember { Animatable(1f) }
    val touchSize = maxOf(size, IslandGestureKinematics.MIN_TOUCH_TARGET_DP.dp)
    val tapModifier = if (enabled) {
        Modifier
            .semantics {
                role = Role.Button
                contentDescription = contentDesc
            }
            .pointerInput(symbol) {
                detectTapGestures(
                    onPress = {
                        coroutineScope {
                            val downJob = launch {
                                pressScaleAnim.animateTo(
                                    targetValue = 0.94f,
                                    animationSpec = spring(stiffness = 800f)
                                )
                            }
                            try {
                                tryAwaitRelease()
                            } finally {
                                downJob.cancel()
                                launch {
                                    pressScaleAnim.animateTo(
                                        targetValue = 1f,
                                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f)
                                    )
                                }
                            }
                        }
                    },
                    onTap = { currentOnClick() }
                )
            }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(touchSize)
            .graphicsLayer {
                val s = pressScaleAnim.value
                scaleX = s
                scaleY = s
            }
            .then(tapModifier),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(backgroundColor),
            contentAlignment = Alignment.Center
        ) {
            ObsidianSymbolGlyph(
                symbol = symbol,
                tint = iconTint,
                size = 20.dp
            )
        }
    }
}

// =============================================================================
// 4. MULTI-SEGMENT DELIVERY TRACKER (Stitch Section B.3)
// =============================================================================
@Composable
internal fun ExpandedDeliveryCard(
    delivery: IslandPayload.Delivery,
    orchestrator: IslandEventOrchestrator,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null
) {
    val clampedProgress = delivery.progressFraction.coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { orchestrator.collapseToCompact() })
            },
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Satır: Kurye İkonu + Başlık/Durum + Sağda Canlı Noktalı ETA Rozeti
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerLow),
                    contentAlignment = Alignment.Center
                ) {
                    val delSlotMod = if (sharedOverlayActiveState != null) {
                        Modifier
                            .onPlaced { coords -> sharedAnchors?.recordExpandedLeading(coords) }
                            .drawWithContent {
                                if (!sharedOverlayActiveState.value) drawContent()
                            }
                    } else {
                        Modifier
                    }
                    if (delivery.trackerIcon != null || delivery.appIcon != null) {
                        IslandPayloadBadgeIcon(payload = delivery, size = 24.dp, modifier = delSlotMod)
                    } else {
                        Box(modifier = Modifier.size(24.dp).then(delSlotMod), contentAlignment = Alignment.Center) {
                            ObsidianSymbolGlyph(
                                symbol = ObsidianSymbol.TWO_WHEELER,
                                tint = ObsidianColors.PrimaryContainer,
                                size = 18.dp
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = delivery.title,
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.HeadlineSm,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = delivery.statusText,
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.BodySm,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Sağ Üst: Canlı Noktalı ETA Rozeti ("12 dk")
            Row(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeFullCapsule)
                    .background(ObsidianColors.SurfaceContainerLow)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.PrimaryContainer)
                )
                Text(
                    text = delivery.shortEtaText,
                    color = ObsidianColors.PrimaryContainer,
                    style = ObsidianTypography.LabelSmTabular
                )
            }
        }

        // Orta Satır: 4 Segmentli İlerleme Çubuğu (Stitch Section B.3)
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .drawWithCache {
                    val segmentCount = 4
                    val gapPx = 6.dp.toPx()
                    val totalGaps = gapPx * (segmentCount - 1)
                    val segWidth = (size.width - totalGaps) / segmentCount
                    val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                    val inactiveColor = ObsidianColors.SurfaceContainerHighest
                    val activeColor = ObsidianColors.PrimaryContainer

                    onDrawBehind {
                        for (i in 0 until segmentCount) {
                            val startX = i * (segWidth + gapPx)
                            drawRoundRect(
                                color = inactiveColor,
                                topLeft = Offset(startX, 0f),
                                size = Size(segWidth, size.height),
                                cornerRadius = corner
                            )

                            val segStartFraction = i / segmentCount.toFloat()
                            val segEndFraction = (i + 1) / segmentCount.toFloat()
                            val segFill = ((clampedProgress - segStartFraction) / (segEndFraction - segStartFraction))
                                .coerceIn(0f, 1f)

                            if (segFill > 0f) {
                                drawRoundRect(
                                    color = activeColor,
                                    topLeft = Offset(startX, 0f),
                                    size = Size(segWidth * segFill, size.height),
                                    cornerRadius = corner
                                )
                            }
                        }
                    }
                }
        )

        // Alt Satır: Mesafe Bilgisi & Kurye Etiketi
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Teslimat adresinize 400m mesafede",
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.BodySm,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Kurye: Ali V.",
                color = ObsidianColors.Outline,
                style = ObsidianTypography.LabelSmTabular
            )
        }
    }
}

// =============================================================================
// 5. LIVE TIMER & MEETING RADAR (Stitch Section C.4)
// =============================================================================
@Composable
internal fun ExpandedTimerCard(
    timer: IslandPayload.Timer,
    orchestrator: IslandEventOrchestrator,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null
) {
    SideEffect {
        if (IslandDiagnostics.isEnabled) {
            IslandDiagnostics.expandedTimerRecompositions.incrementAndGet()
        }
    }
    val decisecondState = remember(timer.targetEpochMillis, timer.isPaused) {
        mutableLongStateOf(computeTimerDeciseconds(timer))
    }

    LaunchedEffect(timer.targetEpochMillis, timer.isPaused, timer.isCountDown) {
        if (timer.isPaused) return@LaunchedEffect
        while (isActive) {
            decisecondState.longValue = computeTimerDeciseconds(timer)
            delay(100L)
        }
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TabularDigitsCanvas(
                    style = ObsidianTypography.HeadlineLgTabular,
                    color = ObsidianColors.TertiaryFixedDim,
                    maxCharCount = 7,
                    modifier = if (sharedOverlayActiveState != null) {
                        Modifier.onPlaced { coords -> sharedAnchors?.recordExpandedTimer(coords) }
                    } else {
                        Modifier
                    },
                    isVisibleProvider = sharedOverlayActiveState?.let { s -> { !s.value } },
                    formatChars = { buf ->
                        // Read ONLY in Draw phase -> 0 recompositions/sec!
                        formatMmSsDecisInto(
                            totalDeciseconds = decisecondState.longValue,
                            out = buf
                        )
                    }
                )
                Text(
                    text = timer.label.ifBlank { "Pomodoro Odak" },
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelSm
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = if (timer.isPaused) "Zamanlayıcıyı başlat" else "Zamanlayıcıyı duraklat"
                        }
                        .pointerInput(timer.isPaused) {
                            detectTapGestures(
                                onTap = {
                                    orchestrator.updateTimer(timer.copy(isPaused = !timer.isPaused))
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.SurfaceContainerLow),
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = if (timer.isPaused) ObsidianSymbol.PLAY else ObsidianSymbol.PAUSE,
                            tint = ObsidianColors.OnSurface,
                            size = 14.dp
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Zamanlayıcıyı kapat"
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { orchestrator.updateTimer(null) })
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.SurfaceContainerLow),
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.REPLAY,
                            tint = ObsidianColors.OnSurface,
                            size = 14.dp
                        )
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "5 dk sonra",
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.LabelSmTabular
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Toplantıya katıl"
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { orchestrator.collapseToCompact() })
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeFullCapsule)
                        .background(ObsidianColors.PrimaryContainer)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.VIDEOCAM,
                        tint = ObsidianColors.OnPrimaryContainer,
                        size = 14.dp
                    )
                    Text(
                        text = "Meet'e Katıl",
                        color = ObsidianColors.OnPrimaryContainer,
                        style = ObsidianTypography.LabelSmTabular
                    )
                }
            }
        }
    }
}

internal fun computeTimerDeciseconds(timer: IslandPayload.Timer): Long {
    val now = System.currentTimeMillis()
    val diffMs = if (timer.isCountDown) {
        (timer.targetEpochMillis - now).coerceAtLeast(0L)
    } else {
        (now - timer.targetEpochMillis).coerceAtLeast(0L)
    }
    return diffMs / 100L
}

// =============================================================================
// 6. STEPPED FLASHLIGHT (TORCH) & TRANSIENT ALERTS (Stitch Section C.2 & D)
// =============================================================================
@Composable
internal fun ExpandedTransientAlertCard(
    alert: IslandPayload.TransientSystemAlert,
    orchestrator: IslandEventOrchestrator,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null
) {
    val isTorchCard = alert.id == TorchStrengthController.TORCH_ALERT_ID

    if (isTorchCard) {
        val torchState by IslandServiceBridge.torchStateFlow.collectAsStateWithLifecycle()
        val dragFractionState = remember(torchState.strengthFraction) {
            mutableFloatStateOf(torchState.strengthFraction.coerceIn(0f, 1f))
        }
        val pct = (dragFractionState.floatValue * 100f).roundToInt()

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Üst Satır: Fener İkonu + Fener Gücü (%70 Parlaklık) + 7-Bar Segmented Level Steps + Power Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.TertiaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.FLASHLIGHT_ON,
                            tint = ObsidianColors.OnTertiaryContainer,
                            size = 20.dp
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Fener Gücü",
                            color = ObsidianColors.OnSurface,
                            style = ObsidianTypography.LabelMd
                        )
                        Text(
                            text = if (torchState.isEnabled) "%$pct Parlaklık" else "Kapalı",
                            color = ObsidianColors.TertiaryFixedDim,
                            style = ObsidianTypography.LabelSmTabular
                        )
                    }
                }

                // Stitch Section C.2: 7-Bar Segmented Level Steps (0 Recomposition Draw + Drag)
                SteppedTorchBarsControl(
                    fraction = dragFractionState.floatValue,
                    onFractionChange = { newFrac ->
                        dragFractionState.floatValue = newFrac
                        IslandServiceBridge.dispatchTorchStrengthFraction(newFrac)
                    }
                )

                // Power Toggle Button (>=48dp touch target)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = if (torchState.isEnabled) "El fenerini kapat" else "El fenerini aç"
                        }
                        .pointerInput(torchState.isEnabled) {
                            detectTapGestures(
                                onTap = {
                                    val next = !torchState.isEnabled
                                    dragFractionState.floatValue = if (next) 0.7f else 0f
                                    IslandServiceBridge.dispatchTorchEnabled(
                                        enabled = next,
                                        showIslandAlert = false
                                    )
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.SurfaceContainerLow),
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.POWER_SETTINGS_NEW,
                            tint = if (torchState.isEnabled) ObsidianColors.TertiaryContainer else ObsidianColors.OnSurfaceVariant,
                            size = 18.dp
                        )
                    }
                }
            }

            // Orta Satır: Hassas Kaydırma Rayı (Continuous Scrubber Rail, 48dp touch height)
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .semantics { contentDescription = "El feneri parlaklığı" }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            dragFractionState.floatValue = frac
                            IslandServiceBridge.dispatchTorchStrengthFraction(frac)
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            dragFractionState.floatValue = frac
                            IslandServiceBridge.dispatchTorchStrengthFraction(frac)
                        }
                    }
                    .drawWithCache {
                        val railH = 18.dp.toPx()
                        val corner = CornerRadius(railH * 0.5f, railH * 0.5f)
                        val trackColor = ObsidianColors.SurfaceContainerLow
                        val activeColor = ObsidianColors.TertiaryContainer
                        onDrawBehind {
                            val topY = (size.height - railH) * 0.5f
                            val fraction = dragFractionState.floatValue
                            drawRoundRect(
                                color = trackColor,
                                topLeft = Offset(0f, topY),
                                size = Size(size.width, railH),
                                cornerRadius = corner
                            )
                            val fillW = (size.width * fraction).coerceIn(0f, size.width)
                            if (fillW > 0f) {
                                drawRoundRect(
                                    color = activeColor,
                                    topLeft = Offset(0f, topY),
                                    size = Size(fillW, railH),
                                    cornerRadius = corner
                                )
                            }
                        }
                    }
            )

            // Alt Satır
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Kademeli HAL parlaklık kontrolü (API 33+)",
                    color = ObsidianColors.Outline,
                    style = ObsidianTypography.LabelSm
                )
                SmallActionPill(
                    label = "Küçült",
                    color = ObsidianColors.SurfaceContainerLow,
                    textColor = ObsidianColors.OnSurface,
                    onClick = { orchestrator.collapseToCompact() }
                )
            }
        }
        return
    }

    if (isChargingTransientAlert(alert)) {
        ExpandedChargingCard(
            alert = alert,
            orchestrator = orchestrator
        )
        return
    }

    // Diğer Transient Sistem Uyarıları (OTP, Buds Pro, Sessiz Mod, NFC)
    val context = LocalContext.current
    val isCopyableOtp = !alert.copyableText.isNullOrBlank()
    Row(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(alert.id, alert.copyableText) {
                detectTapGestures(
                    onTap = {
                        if (isCopyableOtp) {
                            IslandServiceBridge.copyOtpToClipboard(context, alert)
                        } else {
                            orchestrator.collapseToCompact()
                        }
                    }
                )
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            IslandPayloadBadgeIcon(
                payload = alert,
                size = 46.dp,
                modifier = if (sharedOverlayActiveState != null) {
                    Modifier
                        .onPlaced { coords -> sharedAnchors?.recordExpandedLeading(coords) }
                        .drawWithContent {
                            if (!sharedOverlayActiveState.value) drawContent()
                        }
                } else {
                    Modifier
                }
            )
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = alert.title,
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.HeadlineSm,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = alert.subtitle,
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.BodySm,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .semantics {
                    role = Role.Button
                    contentDescription = if (isCopyableOtp) {
                        "Doğrulama kodunu kopyala: ${alert.badgeText}"
                    } else {
                        "Adayı daralt"
                    }
                }
                .pointerInput(alert.id, alert.copyableText) {
                    detectTapGestures(
                        onTap = {
                            if (isCopyableOtp) {
                                IslandServiceBridge.copyOtpToClipboard(context, alert)
                            } else {
                                orchestrator.collapseToCompact()
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeFullCapsule)
                    .background(ObsidianColors.SurfaceContainerLow)
                    .border(1.dp, alert.accentColor.copy(alpha = 0.45f), ObsidianRadius.ShapeFullCapsule)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = alert.badgeText,
                    color = alert.accentColor,
                    style = ObsidianTypography.LabelLgTabular
                )
                if (isCopyableOtp) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.CONTENT_COPY,
                        tint = alert.accentColor,
                        size = 15.dp
                    )
                }
            }
        }
    }
}

/**
 * Stitch "iOS Dynamic Island States" (04. Charge) ile birebir uyumlu Expanded Şarj Kartı.
 */
@Composable
internal fun ExpandedChargingCard(
    alert: IslandPayload.TransientSystemAlert,
    orchestrator: IslandEventOrchestrator
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(alert.id) {
                detectTapGestures(onTap = { orchestrator.collapseToCompact() })
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(ObsidianMetrics.ExpandedChargeIconTileSize)
                    .clip(ObsidianRadius.ShapeDefault)
                    .background(ObsidianColors.ChargingTileBg),
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.BOLT,
                    tint = ObsidianColors.ChargingGreen,
                    size = ObsidianMetrics.ExpandedChargeBoltSize
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = alert.title,
                    color = Color.White,
                    style = ObsidianTypography.ChargingExpandedTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = alert.subtitle,
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.ChargingExpandedSubtitleTabular,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = formatChargingPercentBadge(alert),
            color = ObsidianColors.ChargingGreen,
            style = ObsidianTypography.ChargingExpandedPercentTabular,
            maxLines = 1
        )
    }
}

/**
 * Stitch Section C.2: 7 kademeli yükselen çubuklu (Segmented Level Steps) fener göstergesi.
 * hem dokunma hem yatay sürükleme ile 0 Recomposition üzerinde çalışır.
 */
@Composable
internal fun SteppedTorchBarsControl(
    fraction: Float,
    onFractionChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Spacer(
        modifier = modifier
            .size(width = 66.dp, height = 48.dp)
            .semantics { contentDescription = "Kademeli el feneri parlaklığı" }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onFractionChange(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onFractionChange(frac)
                }
            }
            .drawWithCache {
                val visualH = 26.dp.toPx()
                val visualBottomY = (size.height + visualH) * 0.5f
                val barCount = 7
                val barWidth = 6.dp.toPx()
                val gap = (size.width - barWidth * barCount) / (barCount - 1).coerceAtLeast(1)
                val corner = CornerRadius(barWidth * 0.5f, barWidth * 0.5f)
                val heightFactors = floatArrayOf(0.34f, 0.48f, 0.62f, 0.76f, 0.96f, 0.68f, 0.42f)

                onDrawBehind {
                    val activeBars = (fraction * barCount).roundToInt().coerceIn(0, barCount)
                    for (i in 0 until barCount) {
                        val barH = visualH * heightFactors[i]
                        val topY = visualBottomY - barH
                        val leftX = i * (barWidth + gap)
                        val isLit = i < activeBars
                        drawRoundRect(
                            color = if (isLit) ObsidianColors.TertiaryContainer else ObsidianColors.SurfaceVariant,
                            topLeft = Offset(leftX, topY),
                            size = Size(barWidth, barH),
                            cornerRadius = corner
                        )
                    }
                }
            }
    )
}

// =============================================================================
// 7. NOTCH SHELF — EPHEMERAL DRAG & DROP BASKET (Stitch Section C.1)
// =============================================================================
@Composable
internal fun ExpandedNotchShelfCard(
    shelf: IslandPayload.NotchShelf,
    orchestrator: IslandEventOrchestrator
) {
    val hostView = LocalView.current
    val items by IslandServiceBridge.shelfItemsFlow.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Başlık: NOTCH SHELF • GLOBAL DROP ZONE + Aktif Öğe Sayısı
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.DRAG_INDICATOR,
                    tint = ObsidianColors.SecondaryContainer,
                    size = 16.dp
                )
                Text(
                    text = if (shelf.isDragOverActive) {
                        "SEPETE BIRAKIN • DROP ZONE"
                    } else {
                        "NOTCH SHELF • GLOBAL DROP ZONE"
                    },
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelMd
                )
            }

            Text(
                text = "${shelf.itemsCount.coerceAtLeast(items.size)} Aktif Öğe",
                color = ObsidianColors.SecondaryContainer,
                style = ObsidianTypography.LabelSmTabular
            )
        }

        // Orta Satır: 3 Sütunlu Drag & Drop Bento Yuvaları (Stitch Section C.1)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (items.isNotEmpty()) {
                items.take(2).forEach { item ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(ObsidianRadius.ShapeArtwork14)
                            .background(ObsidianColors.SurfaceContainerLow)
                            .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeArtwork14)
                            .pointerInput(item.id) {
                                detectTapGestures(
                                    onLongPress = {
                                        IslandServiceBridge.dispatchStartGlobalDragOut(hostView, item)
                                    }
                                )
                            }
                            .padding(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = item.label,
                                color = ObsidianColors.OnSurfaceVariant,
                                style = ObsidianTypography.LabelSmTabular,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                ObsidianSymbolGlyph(
                                    symbol = ObsidianSymbol.CONTENT_COPY,
                                    tint = ObsidianColors.PrimaryContainer,
                                    size = 11.dp
                                )
                                Text(
                                    text = if (item.mimeType.startsWith("image/")) "IMG" else "Metin",
                                    color = ObsidianColors.PrimaryContainer,
                                    style = ObsidianTypography.LabelSm
                                )
                            }
                        }
                    }
                }
            } else {
                // Simülasyon / Varsayılan Bento Slot 1: IMG
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(ObsidianRadius.ShapeArtwork14)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    ObsidianColors.SurfaceContainerHigh,
                                    ObsidianColors.SurfaceContainerLow
                                )
                            )
                        )
                        .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeArtwork14)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "render_04.png",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.LabelSmTabular,
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .clip(ObsidianRadius.ShapeSm)
                            .background(ObsidianColors.VoidBase.copy(alpha = 0.75f))
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "IMG",
                            color = ObsidianColors.OnSurface,
                            style = ObsidianTypography.LabelSmTabular
                        )
                    }
                }

                // Simülasyon / Varsayılan Bento Slot 2: Copied Text Snippet
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(ObsidianRadius.ShapeArtwork14)
                        .background(ObsidianColors.SurfaceContainerLow)
                        .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeArtwork14)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "IBAN: TR42...",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.LabelSmTabular,
                        maxLines = 1
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.CONTENT_COPY,
                            tint = ObsidianColors.PrimaryContainer,
                            size = 11.dp
                        )
                        Text(
                            text = "Metin",
                            color = ObsidianColors.PrimaryContainer,
                            style = ObsidianTypography.LabelSm
                        )
                    }
                }
            }

            // Slot 3: Yapıştır / Temizle Hedefi (>=48dp touch height + TalkBack semantics)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(ObsidianRadius.ShapeArtwork14)
                    .background(ObsidianColors.SurfaceContainerLow.copy(alpha = 0.65f))
                    .border(1.dp, ObsidianColors.SubtleWhite06, ObsidianRadius.ShapeArtwork14)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Yapıştır veya rafı küçült"
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { orchestrator.collapseToCompact() },
                            onLongPress = { IslandServiceBridge.dispatchClearShelf() }
                        )
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.ADD_CIRCLE,
                    tint = ObsidianColors.Outline,
                    size = 16.dp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Yapıştır",
                    color = ObsidianColors.Outline,
                    style = ObsidianTypography.LabelSm
                )
            }
        }

        // Alt Bilgi & Aksiyon Satırı
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Dış uygulamaya sürüklemek için basılı tutun",
                color = ObsidianColors.Outline,
                style = ObsidianTypography.LabelSm
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallActionPill(
                    label = "Temizle",
                    color = ObsidianColors.ErrorContainer,
                    textColor = ObsidianColors.OnErrorContainer,
                    onClick = { IslandServiceBridge.dispatchClearShelf() }
                )
                SmallActionPill(
                    label = "Küçült",
                    color = ObsidianColors.SurfaceContainerLow,
                    textColor = ObsidianColors.OnSurface,
                    onClick = { orchestrator.collapseToCompact() }
                )
            }
        }
    }
}

@Composable
internal fun SmallActionPill(
    label: String,
    color: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    val currentOnClick by rememberUpdatedState(onClick)
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .pointerInput(label) {
                detectTapGestures(onTap = { currentOnClick() })
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(ObsidianRadius.ShapeFullCapsule)
                .background(color)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = label,
                color = textColor,
                style = ObsidianTypography.LabelSm
            )
        }
    }
}
