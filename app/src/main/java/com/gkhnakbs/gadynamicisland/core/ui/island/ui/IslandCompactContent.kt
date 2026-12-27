package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.DirectCallSessionArbiter
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Compact (Dar Kapsül) modundaki görsel içerik katmanı.
 * Sol slotta 24.dp ikon/albüm kapağı, ortada fiziksel kamera deliği boşluğu (cutoutDeadZoneWidth),
 * sağ slotta ise DynamicColorAudioWaveform veya mesafe/sayaç/durum metni yer alır.
 *
 * Merkezden Dışa Süzülme + Ölçeklenme (Center-Out Slide + Scale + Fade):
 * Ada kamera bölgesinden yatayda genişlerken veya yeni bir durum geldiğinde sol ikon merkezden sola,
 * sağ dalga/metin merkezden sağa doğru büyüyerek (scale 0.58 -> 1.0) kayar; kapanırken merkeze çekilir.
 */
@Composable
fun IslandCompactContent(
    payload: IslandPayload,
    cutoutDeadZoneWidth: Dp,
    modifier: Modifier = Modifier,
    pillHeight: Dp = ObsidianMetrics.CompactHeight,
    expansionProgressProvider: () -> Float = { 1f },
    isActive: Boolean = true,
    isActiveState: State<Boolean>? = null,
    sharedOverlayActiveState: State<Boolean>? = null,
    sharedAnchors: SharedSlotAnchors? = null
) {
    SideEffect {
        if (IslandDiagnostics.isEnabled) {
            IslandDiagnostics.compactRecompositions.incrementAndGet()
        }
    }
    val maxBadgeForHeight = (pillHeight - 8.dp).coerceAtLeast(18.dp)
    val badgeIconSize = (pillHeight - 12.dp).coerceIn(24.dp.coerceAtMost(maxBadgeForHeight), 30.dp)
    val waveformHeight = (pillHeight * 0.44f).coerceIn(14.dp, 20.dp)
    var previousPayloadId by remember { mutableStateOf(payload.id) }
    val payloadRevealAnim = remember { Animatable(1f) }

    LaunchedEffect(payload.id) {
        if (payload.id != previousPayloadId) {
            previousPayloadId = payload.id
            payloadRevealAnim.snapTo(0f)
            payloadRevealAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = 380f
                )
            )
        }
    }

    Row(
        modifier = modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Sol Slot: 24.dp daire/squircle ikon, yanıtlanmış aramada avatar+isim veya OTP bildiriminde ikon+gönderen adı
        Box(
            modifier = Modifier
                .weight(1f)
                .graphicsLayer {
                    val combinedProgress = min(expansionProgressProvider(), payloadRevealAnim.value)
                    val kinematics = IslandTransitionKinematics.computeSlotKinematics(
                        expansionProgress = combinedProgress,
                        isLeftSlot = true,
                        maxSlidePx = 26.dp.toPx()
                    )
                    translationX = kinematics.translationXPx
                    scaleX = kinematics.scale
                    scaleY = kinematics.scale
                    alpha = kinematics.alpha
                },
            contentAlignment = Alignment.CenterStart
        ) {
            if (payload is IslandPayload.IncomingCall) {
                val callerLabel = remember(payload.callerName) {
                    extractCompactCallerLabel(payload.callerName)
                }
                val compactAvatarSize = (pillHeight - 14.dp).coerceIn(20.dp, 24.dp)
                Row(
                    modifier = Modifier.padding(start = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val maskLeading = sharedOverlayActiveState != null && supportsSharedLeadingElement(payload)
                    CompactIncomingInitialsAvatar(
                        call = payload,
                        size = compactAvatarSize,
                        modifier = if (maskLeading) {
                            Modifier
                                .onPlaced { coords ->
                                    if (expansionProgressProvider() >= 0.98f && payloadRevealAnim.value >= 0.98f) {
                                        sharedAnchors?.recordCompactLeading(coords)
                                    }
                                }
                                .drawWithContent {
                                    if (!sharedOverlayActiveState.value) drawContent()
                                }
                        } else {
                            Modifier
                        }
                    )
                    Text(
                        text = callerLabel,
                        color = Color.White,
                        style = ObsidianTypography.CallCompactLabelTabular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (payload is IslandPayload.TransientSystemAlert && isChargingTransientAlert(payload)) {
                Row(
                    modifier = Modifier.padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.BOLT,
                        tint = ObsidianColors.ChargingGreen,
                        size = 16.dp
                    )
                    Text(
                        text = extractCompactChargingLabel(payload),
                        color = Color.White,
                        style = ObsidianTypography.ChargingCompactLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (payload is IslandPayload.TransientSystemAlert && isOtpTransientAlert(payload)) {
                val senderLabel = remember(payload.title) {
                    extractCompactSenderLabel(payload.title)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val maskLeading = sharedOverlayActiveState != null && supportsSharedLeadingElement(payload)
                    IslandPayloadBadgeIcon(
                        payload = payload,
                        size = badgeIconSize,
                        modifier = if (maskLeading) {
                            Modifier
                                .onPlaced { coords ->
                                    if (expansionProgressProvider() >= 0.98f && payloadRevealAnim.value >= 0.98f) {
                                        sharedAnchors?.recordCompactLeading(coords)
                                    }
                                }
                                .drawWithContent {
                                    if (!sharedOverlayActiveState.value) drawContent()
                                }
                        } else {
                            Modifier
                        }
                    )
                    Text(
                        text = senderLabel,
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.LabelMdTabular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val maskLeading = sharedOverlayActiveState != null && supportsSharedLeadingElement(payload)
                    IslandPayloadBadgeIcon(
                        payload = payload,
                        size = badgeIconSize,
                        modifier = if (maskLeading) {
                            Modifier
                                .onPlaced { coords ->
                                    if (expansionProgressProvider() >= 0.98f && payloadRevealAnim.value >= 0.98f) {
                                        sharedAnchors?.recordCompactLeading(coords)
                                    }
                                }
                                .drawWithContent {
                                    if (!sharedOverlayActiveState.value) drawContent()
                                }
                        } else {
                            Modifier
                        }
                    )
                }
            }
        }

        // Kamera Deliği Ölü Bölgesi (Physical Cutout Dead-Zone)
        Spacer(modifier = Modifier.width(cutoutDeadZoneWidth))

        // Sağ Slot: Ses dalgası (Waveform), mesafe ("250 m"), sayaç veya durum metni (Kamera merkezinden sağa süzülme)
        Box(
            modifier = Modifier
                .weight(1f)
                .graphicsLayer {
                    val combinedProgress = min(expansionProgressProvider(), payloadRevealAnim.value)
                    val kinematics = IslandTransitionKinematics.computeSlotKinematics(
                        expansionProgress = combinedProgress,
                        isLeftSlot = false,
                        maxSlidePx = 26.dp.toPx()
                    )
                    translationX = kinematics.translationXPx
                    scaleX = kinematics.scale
                    scaleY = kinematics.scale
                    alpha = kinematics.alpha
                },
            contentAlignment = Alignment.CenterEnd
        ) {
            when (payload) {
                is IslandPayload.Media -> {
                    DynamicColorAudioWaveform(
                        accentColor = payload.accentColor,
                        isPlaying = payload.isPlaying && isActive,
                        isActiveState = isActiveState,
                        modifier = Modifier.size(width = 22.dp, height = waveformHeight)
                    )
                }

                is IslandPayload.IncomingCall -> {
                    if (payload.isOngoing) {
                        Row(
                            modifier = Modifier.padding(end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (payload.callStartEpochMillis > 0L) {
                                CompactLiveCallDurationText(call = payload, isActive = isActive, isActiveState = isActiveState)
                            } else {
                                Text(
                                    text = payload.statusText.ifBlank { "Aranıyor..." },
                                    color = ObsidianColors.CallCompactGreen,
                                    style = ObsidianTypography.CallCompactLabelTabular,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DynamicColorAudioWaveform(
                                accentColor = ObsidianColors.CallCompactGreen,
                                trailingBarColor = ObsidianColors.CallCompactGreen,
                                isPlaying = isActive,
                                isActiveState = isActiveState,
                                barCount = ObsidianMetrics.WaveformBarCount,
                                modifier = Modifier.size(
                                    width = 18.dp,
                                    height = waveformHeight
                                )
                            )
                        }
                    } else {
                        CompactIncomingRingingIndicators(
                            isActive = isActive,
                            isActiveState = isActiveState,
                            modifier = Modifier.padding(end = 3.dp)
                        )
                    }
                }

                is IslandPayload.Navigation -> {
                    Text(
                        text = payload.maneuverDistance,
                        color = payload.accentColor,
                        style = ObsidianTypography.LabelMdTabular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                is IslandPayload.Timer -> {
                    CompactLiveTimerText(
                        timer = payload,
                        isActive = isActive,
                        isActiveState = isActiveState,
                        modifier = if (sharedOverlayActiveState != null) {
                            Modifier
                                .onPlaced { coords ->
                                    if (expansionProgressProvider() >= 0.98f && payloadRevealAnim.value >= 0.98f) {
                                        sharedAnchors?.recordCompactTimer(coords)
                                    }
                                }
                                .drawWithContent {
                                    if (!sharedOverlayActiveState.value) drawContent()
                                }
                        } else {
                            Modifier
                        }
                    )
                }

                is IslandPayload.Delivery -> {
                    Text(
                        text = payload.shortEtaText,
                        color = payload.accentColor,
                        style = ObsidianTypography.LabelMdTabular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                is IslandPayload.TransientSystemAlert -> {
                    val hasCopyableCode = !payload.copyableText.isNullOrBlank()
                    when {
                        isChargingTransientAlert(payload) -> {
                            val batteryPct = resolveChargingBatteryPercent(payload)
                            Row(
                                modifier = Modifier.padding(end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = formatChargingPercentBadge(payload),
                                    color = ObsidianColors.ChargingGreen,
                                    style = ObsidianTypography.ChargingCompactPercentTabular,
                                    maxLines = 1
                                )
                                ChargingBatteryGlyph(
                                    batteryPercent = batteryPct,
                                    tint = ObsidianColors.ChargingGreen,
                                    modifier = Modifier.size(width = 20.dp, height = 11.dp)
                                )
                            }
                        }

                        hasCopyableCode -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = payload.badgeText,
                                    color = payload.accentColor,
                                    style = ObsidianTypography.LabelMdTabular,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                ObsidianSymbolGlyph(
                                    symbol = ObsidianSymbol.CONTENT_COPY,
                                    tint = payload.accentColor,
                                    size = 14.dp
                                )
                            }
                        }

                        else -> {
                            Text(
                                text = payload.badgeText,
                                color = payload.accentColor,
                                style = ObsidianTypography.LabelMdTabular,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                is IslandPayload.NotchShelf -> {
                    Text(
                        text = "${payload.itemsCount} öğe",
                        color = payload.accentColor,
                        style = ObsidianTypography.LabelMdTabular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * 4 çubuklu, drawWithCache üzerinde sıfır Recomposition (Phase-Skipping) ve
 * 30 FPS sınırlı withFrameMillis ile çalışan GPU ses dalgası.
 */
@Composable
fun DynamicColorAudioWaveform(
    accentColor: Color,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    trailingBarColor: Color = accentColor,
    barCount: Int = ObsidianMetrics.WaveformBarCount,
    isActiveState: State<Boolean>? = null
) {
    // Primitive FloatState: Kutulama (Auto-boxing) maliyeti yoktur.
    // .floatValue yalnızca onDrawBehind içinde okunarak Composition ve Layout fazları tamamen atlanır.
    val phaseState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying, isActiveState) {
        if (!isPlaying) {
            phaseState.floatValue = 0f
            return@LaunchedEffect
        }
        if (isActiveState == null) {
            val startMs = System.currentTimeMillis()
            while (isActive) {
                val elapsedMs = System.currentTimeMillis() - startMs
                phaseState.floatValue = (elapsedMs % 62832L) * 0.0065f
                delay(33L) // ~30 FPS without 120Hz spin-discard wakeups
            }
        } else {
            snapshotFlow { isActiveState.value }.collectLatest { active ->
                if (!active) {
                    phaseState.floatValue = 0f
                    return@collectLatest
                }
                val startMs = System.currentTimeMillis()
                while (isActive) {
                    val elapsedMs = System.currentTimeMillis() - startMs
                    phaseState.floatValue = (elapsedMs % 62832L) * 0.0065f
                    delay(33L)
                }
            }
        }
    }

    Spacer(
        modifier = modifier.drawWithCache {
            val safeBarCount = barCount.coerceAtLeast(1)
            val totalWidth = size.width
            val totalHeight = size.height
            val barWidth = ObsidianMetrics.WaveformBarWidth.toPx().coerceAtMost(totalWidth / safeBarCount)
            val gap = if (safeBarCount > 1) (totalWidth - barWidth * safeBarCount) / (safeBarCount - 1) else 0f
            val cornerPx = ObsidianMetrics.WaveformBarCorner.toPx()
            val cornerRadius = CornerRadius(cornerPx, cornerPx)
            val minBarHeight = ObsidianMetrics.WaveformMinHeight.toPx().coerceAtMost(totalHeight * 0.3f)
            val maxAmplitude = (totalHeight - minBarHeight).coerceAtLeast(0f)

            val phaseOffsets = floatArrayOf(0.0f, 1.35f, 2.7f, 0.85f, 2.05f, 0.45f)
            val freqMultipliers = floatArrayOf(1.0f, 1.45f, 1.15f, 1.6f, 1.3f, 1.5f)

            onDrawBehind {
                val currentPhase = phaseState.floatValue
                for (i in 0 until safeBarCount) {
                    val fraction = if (currentPhase == 0f) {
                        if (safeBarCount >= 6) {
                            when (i) {
                                0 -> 0.45f
                                1 -> 0.85f
                                2 -> 0.25f
                                3 -> 0.70f
                                4 -> 0.85f
                                else -> 0.30f
                            }
                        } else {
                            // Duraklatılmış durumda statik dengeli çubuk yükseklikleri
                            when (i) {
                                1 -> 0.45f
                                2 -> 0.30f
                                else -> 0.15f
                            }
                        }
                    } else {
                        abs(
                            sin(
                                currentPhase * freqMultipliers[i % freqMultipliers.size] +
                                    phaseOffsets[i % phaseOffsets.size]
                            )
                        )
                    }

                    val barHeight = (minBarHeight + maxAmplitude * fraction).coerceIn(minBarHeight, totalHeight)
                    val topY = (totalHeight - barHeight) * 0.5f
                    val leftX = i * (barWidth + gap)
                    val barColor = if (i == safeBarCount - 1) trailingBarColor else accentColor

                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(leftX, topY),
                        size = Size(barWidth, barHeight),
                        cornerRadius = cornerRadius
                    )
                }
            }
        }
    )
}

private val BadgeSquircleShape = RoundedCornerShape(percent = 36)

/**
 * IslandPayload tipine göre 24.dp (veya özelleştirilebilir) daire/squircle içinde
 * varsa bitmap görselini, yoksa sıfır-tahsisli vektörel Canvas ikonunu çizer.
 */
@Composable
fun IslandPayloadBadgeIcon(
    payload: IslandPayload,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp
) {
    val bitmap: ImageBitmap? = when (payload) {
        is IslandPayload.Media -> payload.albumArt
        is IslandPayload.Navigation -> payload.turnIcon
        is IslandPayload.IncomingCall -> payload.avatar
        is IslandPayload.Delivery -> payload.trackerIcon ?: payload.appIcon
        is IslandPayload.TransientSystemAlert -> payload.icon
        is IslandPayload.NotchShelf -> payload.latestThumbnail
        is IslandPayload.Timer -> null
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(BadgeSquircleShape)
        )
    } else {
        val accent = payload.accentColor
        val badgeBrush = remember(accent) {
            Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = 0.26f),
                    accent.copy(alpha = 0.08f)
                )
            )
        }
        val symbol = when (payload) {
            is IslandPayload.Media -> ObsidianSymbol.HEADPHONES
            is IslandPayload.Navigation -> ObsidianSymbol.TURN_RIGHT
            is IslandPayload.IncomingCall -> ObsidianSymbol.CALL
            is IslandPayload.Timer -> ObsidianSymbol.TIMER
            is IslandPayload.Delivery -> ObsidianSymbol.TWO_WHEELER
            is IslandPayload.TransientSystemAlert -> resolveTransientAlertSymbol(payload)
            is IslandPayload.NotchShelf -> ObsidianSymbol.WIDGETS
        }
        Box(
            modifier = modifier
                .size(size)
                .clip(BadgeSquircleShape)
                .background(brush = badgeBrush),
            contentAlignment = Alignment.Center
        ) {
            ObsidianSymbolGlyph(
                symbol = symbol,
                tint = accent,
                size = size * 0.68f
            )
        }
    }
}

@Composable
private fun CompactLiveTimerText(
    timer: IslandPayload.Timer,
    isActive: Boolean = true,
    isActiveState: State<Boolean>? = null,
    modifier: Modifier = Modifier
) {
    val remainingSecState = remember(timer.targetEpochMillis, timer.isPaused) {
        mutableLongStateOf(computeTimerSeconds(timer))
    }

    LaunchedEffect(timer.targetEpochMillis, timer.isPaused, timer.isCountDown, isActive, isActiveState) {
        if (timer.isPaused || !isActive) return@LaunchedEffect
        if (isActiveState == null) {
            while (this.isActive) {
                remainingSecState.longValue = computeTimerSeconds(timer)
                delay(1000L)
            }
        } else {
            snapshotFlow { isActiveState.value }.collectLatest { active ->
                if (!active) return@collectLatest
                while (this.isActive) {
                    remainingSecState.longValue = computeTimerSeconds(timer)
                    delay(1000L)
                }
            }
        }
    }

    val totalSeconds by remainingSecState
    val mins = totalSeconds / 60L
    val secs = totalSeconds % 60L
    val formatted = remember(mins, secs) {
        "%02d:%02d".format(mins, secs)
    }

    Text(
        text = formatted,
        color = timer.accentColor,
        style = ObsidianTypography.LabelMdTabular,
        maxLines = 1,
        modifier = modifier
    )
}

private fun computeTimerSeconds(timer: IslandPayload.Timer): Long {
    val now = System.currentTimeMillis()
    val diffMs = if (timer.isCountDown) {
        (timer.targetEpochMillis - now).coerceAtLeast(0L)
    } else {
        (now - timer.targetEpochMillis).coerceAtLeast(0L)
    }
    return diffMs / 1000L
}

/**
 * Küçültülmüş (Compact) gelen arama kapsülünün sol tarafındaki 20.dp dairesel kişi/baş harf avatarı.
 */
@Composable
private fun CompactIncomingInitialsAvatar(
    call: IslandPayload.IncomingCall,
    size: Dp,
    modifier: Modifier = Modifier
) {
    if (call.avatar != null) {
        val ringColor = if (call.isOngoing) {
            ObsidianColors.CallCompactGreen.copy(alpha = 0.55f)
        } else {
            ObsidianColors.SubtleWhite10
        }
        Image(
            bitmap = call.avatar,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .border(0.75.dp, ringColor, CircleShape)
        )
    } else {
        val initials = remember(call.callerName) {
            extractCallerInitials(call.callerName)
        }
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
                    style = ObsidianTypography.CallAvatarInitialsCompact,
                    maxLines = 1
                )
            } else {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.PERSON,
                    tint = ObsidianColors.VoidBase,
                    size = size * 0.60f
                )
            }
        }
    }
}

/**
 * Küçültülmüş (Compact) gelen arama kapsülünün sağ tarafındaki kırmızı reddet + nefes alan yeşil yanıtla göstergeleri.
 */
@Composable
private fun CompactIncomingRingingIndicators(
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
    isActiveState: State<Boolean>? = null
) {
    val pulseAlphaState = remember { mutableFloatStateOf(1f) }

    LaunchedEffect(isActive, isActiveState) {
        if (!isActive) {
            pulseAlphaState.floatValue = 1f
            return@LaunchedEffect
        }
        if (isActiveState == null) {
            val startMs = System.currentTimeMillis()
            while (this.isActive) {
                val elapsedMs = System.currentTimeMillis() - startMs
                val wave = (sin((elapsedMs % 62832L) * 0.0052f) + 1f) * 0.5f
                pulseAlphaState.floatValue = 0.42f + 0.58f * wave
                delay(48L) // ~20 FPS pulse without 120Hz spin-discard wakeups
            }
        } else {
            snapshotFlow { isActiveState.value }.collectLatest { active ->
                if (!active) {
                    pulseAlphaState.floatValue = 1f
                    return@collectLatest
                }
                val startMs = System.currentTimeMillis()
                while (this.isActive) {
                    val elapsedMs = System.currentTimeMillis() - startMs
                    val wave = (sin((elapsedMs % 62832L) * 0.0052f) + 1f) * 0.5f
                    pulseAlphaState.floatValue = 0.42f + 0.58f * wave
                    delay(48L)
                }
            }
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ObsidianSymbolGlyph(
            symbol = ObsidianSymbol.CALL_END,
            tint = ObsidianColors.CallDeclineRed,
            size = 16.dp
        )
        Box(
            modifier = Modifier.graphicsLayer {
                alpha = pulseAlphaState.floatValue
            },
            contentAlignment = Alignment.Center
        ) {
            ObsidianSymbolGlyph(
                symbol = ObsidianSymbol.CALL,
                tint = ObsidianColors.CallAcceptGreen,
                size = 16.dp
            )
        }
    }
}

/**
 * Küçültülmüş (Compact) görüşme kapsülünün sol tarafında ahize ikonunun hemen sağında
 * yeşil (#30D158) tabular fontla akan canlı görüşme süresi ("04:12" vb.).
 */
@Composable
private fun CompactLiveCallDurationText(
    call: IslandPayload.IncomingCall,
    isActive: Boolean = true,
    isActiveState: State<Boolean>? = null
) {
    if (!call.isOngoing || call.callStartEpochMillis <= 0L) return

    val anchorEpoch = remember(call.id, call.callStartEpochMillis) {
        call.callStartEpochMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
    }
    val elapsedSecState = remember(anchorEpoch) {
        mutableLongStateOf(((System.currentTimeMillis() - anchorEpoch).coerceAtLeast(0L)) / 1000L)
    }

    LaunchedEffect(anchorEpoch, isActive, isActiveState) {
        if (!isActive) return@LaunchedEffect
        if (isActiveState == null) {
            while (this.isActive) {
                elapsedSecState.longValue =
                    ((System.currentTimeMillis() - anchorEpoch).coerceAtLeast(0L)) / 1000L
                delay(1000L)
            }
        } else {
            snapshotFlow { isActiveState.value }.collectLatest { active ->
                if (!active) return@collectLatest
                while (this.isActive) {
                    elapsedSecState.longValue =
                        ((System.currentTimeMillis() - anchorEpoch).coerceAtLeast(0L)) / 1000L
                    delay(1000L)
                }
            }
        }
    }

    val totalSeconds by elapsedSecState
    val formatted = remember(totalSeconds) {
        formatCallDurationTabular(totalSeconds)
    }

    Text(
        text = formatted,
        color = ObsidianColors.CallCompactGreen,
        style = ObsidianTypography.CallCompactLabelTabular,
        maxLines = 1
    )
}

private val GENERIC_CALLER_TITLES = setOf(
    "gelen arama",
    "giden arama",
    "arama",
    "incoming call",
    "outgoing call",
    "bilinmeyen",
    "bilinmeyen numara",
    "gizli numara",
    "özel numara",
    "private number",
    "unknown"
)

internal fun extractCallerInitials(callerName: String): String? {
    val trimmed = callerName.trim()
    if (trimmed.isEmpty()) return null
    val trLocale = Locale.forLanguageTag("tr")
    if (trimmed.lowercase(Locale.ROOT) in GENERIC_CALLER_TITLES ||
        trimmed.lowercase(trLocale) in GENERIC_CALLER_TITLES
    ) {
        return null
    }
    val tokens = trimmed
        .split(Regex("\\s+"))
        .map { token -> token.trim { !it.isLetterOrDigit() } }
        .filter { token -> token.isNotEmpty() && token.first().isLetter() }
    return when {
        tokens.size >= 2 -> "${tokens.first().first().uppercaseChar()}${tokens.last().first().uppercaseChar()}"
        tokens.size == 1 -> "${tokens.first().first().uppercaseChar()}"
        else -> null
    }
}

internal fun formatCallDurationTabular(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val mins = (safe % 3600L) / 60L
    val secs = safe % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, mins, secs)
    } else {
        "%02d:%02d".format(mins, secs)
    }
}

internal fun extractCompactCallerLabel(callerName: String): String {
    val trimmed = callerName.trim()
    if (trimmed.isEmpty() || DirectCallSessionArbiter.isGenericCallTitle(trimmed)) {
        return "Arama"
    }
    val firstWord = trimmed.substringBefore(' ').trim()
    return if (firstWord.length >= 2 &&
        !firstWord.all { it.isDigit() || it == '+' || it == '(' || it == ')' || it == '-' }
    ) {
        firstWord
    } else {
        trimmed
    }
}

internal fun extractCompactSenderLabel(rawTitle: String): String {
    val cleaned = rawTitle.substringBefore('•').trim()
    if (cleaned.isEmpty() || RichNotificationParser.isGenericMessagingHeader(cleaned)) {
        return "SMS"
    }
    return cleaned
}

@Composable
internal fun ChargingBatteryGlyph(
    batteryPercent: Int,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val fillFraction = (batteryPercent.coerceIn(0, 100) / 100f).coerceIn(0.14f, 1f)
    Spacer(
        modifier = modifier.drawWithCache {
            val strokeWidthPx = 1.2.dp.toPx()
            val halfStrokePx = strokeWidthPx * 0.5f
            val nubWidthPx = 1.6.dp.toPx()
            val nubGapPx = 1.2.dp.toPx()
            val nubHeightPx = size.height * 0.42f
            val bodyWidthPx = (size.width - nubWidthPx - nubGapPx).coerceAtLeast(1f)
            val bodyCorner = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
            val outlineColor = tint.copy(alpha = 0.48f)
            val nubColor = tint.copy(alpha = 0.55f)
            val innerInset = strokeWidthPx + 1.dp.toPx()
            val maxInnerWidth = (bodyWidthPx - innerInset * 2f).coerceAtLeast(0f)
            val innerHeight = (size.height - innerInset * 2f).coerceAtLeast(0f)
            val innerCorner = CornerRadius(1.2.dp.toPx(), 1.2.dp.toPx())
            val nubCorner = CornerRadius(1.dp.toPx(), 1.dp.toPx())
            val strokeStyle = Stroke(width = strokeWidthPx)

            onDrawBehind {
                // Outer battery outline
                drawRoundRect(
                    color = outlineColor,
                    topLeft = Offset(halfStrokePx, halfStrokePx),
                    size = Size(
                        width = (bodyWidthPx - strokeWidthPx).coerceAtLeast(0f),
                        height = (size.height - strokeWidthPx).coerceAtLeast(0f)
                    ),
                    cornerRadius = bodyCorner,
                    style = strokeStyle
                )

                // Proportional inner charge bar
                val fillW = maxInnerWidth * fillFraction
                if (fillW > 0f && innerHeight > 0f) {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(innerInset, innerInset),
                        size = Size(fillW, innerHeight),
                        cornerRadius = innerCorner
                    )
                }

                // Right positive terminal nub
                drawRoundRect(
                    color = nubColor,
                    topLeft = Offset(bodyWidthPx + nubGapPx, (size.height - nubHeightPx) * 0.5f),
                    size = Size(nubWidthPx, nubHeightPx),
                    cornerRadius = nubCorner
                )
            }
        }
    )
}

internal fun isChargingTransientAlert(alert: IslandPayload.TransientSystemAlert): Boolean {
    return alert.id.startsWith(IslandPayload.TransientSystemAlert.CHARGING_ALERT_ID_PREFIX)
}

internal fun resolveChargingBatteryPercent(alert: IslandPayload.TransientSystemAlert): Int {
    alert.batteryPercent?.let { return it.coerceIn(0, 100) }
    val digits = alert.badgeText.filter { it.isDigit() }
    return digits.toIntOrNull()?.coerceIn(0, 100) ?: 80
}

internal fun formatChargingPercentBadge(alert: IslandPayload.TransientSystemAlert): String {
    return "${resolveChargingBatteryPercent(alert)}%"
}

internal fun extractCompactChargingLabel(alert: IslandPayload.TransientSystemAlert): String {
    return if (resolveChargingBatteryPercent(alert) >= 100) "Şarj Dolu" else "Şarj Oluyor"
}

internal fun isOtpTransientAlert(alert: IslandPayload.TransientSystemAlert): Boolean {
    return !alert.copyableText.isNullOrBlank() || alert.badgeText.contains("✓")
}

internal fun usesWideCompactWidth(payload: IslandPayload): Boolean {
    return when (payload) {
        is IslandPayload.IncomingCall -> true
        is IslandPayload.TransientSystemAlert ->
            isOtpTransientAlert(payload) || isChargingTransientAlert(payload)
        else -> false
    }
}

internal fun resolveTransientAlertSymbol(payload: IslandPayload.TransientSystemAlert): ObsidianSymbol {
    return when {
        payload.id == "hw_torch_control" || payload.id == "hardware_torch_card" ->
            ObsidianSymbol.FLASHLIGHT_ON
        payload.id == "hw_ringer_normal" ->
            ObsidianSymbol.VOLUME_UP
        payload.id == "hw_ringer_vibrate" || payload.id.startsWith("ringer_vibrate") ->
            ObsidianSymbol.VIBRATION
        payload.id == "hw_ringer_silent" ||
            payload.id.startsWith("hw_ringer_") ||
            payload.id.startsWith("ringer_") ->
            ObsidianSymbol.VOLUME_OFF
        payload.id.startsWith("hw_bt_") || payload.id.startsWith("buds_") ->
            ObsidianSymbol.HEADPHONES
        payload.id.startsWith("nfc_") ->
            ObsidianSymbol.CONTACTLESS
        payload.badgeText.contains("✓") ->
            ObsidianSymbol.CHECK
        !payload.copyableText.isNullOrBlank() ->
            ObsidianSymbol.VERIFIED_USER
        else ->
            ObsidianSymbol.BOLT
    }
}
