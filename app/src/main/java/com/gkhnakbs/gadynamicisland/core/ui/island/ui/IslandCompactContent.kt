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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
    expansionProgressProvider: () -> Float = { 1f }
) {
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
            if (payload is IslandPayload.IncomingCall && payload.isOngoing) {
                val callerLabel = remember(payload.callerName) {
                    extractCompactCallerLabel(payload.callerName)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    CompactCallAvatarBadge(
                        call = payload,
                        size = badgeIconSize
                    )
                    Text(
                        text = callerLabel,
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.LabelMdTabular,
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
                    IslandPayloadBadgeIcon(
                        payload = payload,
                        size = badgeIconSize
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
                    IslandPayloadBadgeIcon(
                        payload = payload,
                        size = badgeIconSize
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
                        isPlaying = payload.isPlaying,
                        modifier = Modifier.size(width = 22.dp, height = waveformHeight)
                    )
                }

                is IslandPayload.IncomingCall -> {
                    if (payload.isOngoing && payload.callStartEpochMillis > 0L) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            CompactLiveCallDurationText(call = payload)
                            DynamicColorAudioWaveform(
                                accentColor = ObsidianColors.PrimaryContainer,
                                trailingBarColor = ObsidianColors.TertiaryFixedDim,
                                isPlaying = true,
                                modifier = Modifier.size(width = 18.dp, height = waveformHeight)
                            )
                        }
                    } else {
                        // Arama henüz yanıtlanmadıysa (gelen veya giden çalarken) kompakt görünümde süre GÖSTERİLMEZ, yalnızca ses dalgası gösterilir
                        DynamicColorAudioWaveform(
                            accentColor = payload.accentColor,
                            isPlaying = true,
                            modifier = Modifier.size(width = 22.dp, height = waveformHeight)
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
                    CompactLiveTimerText(timer = payload)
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
                    if (hasCopyableCode) {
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
                    } else {
                        Text(
                            text = payload.badgeText,
                            color = payload.accentColor,
                            style = ObsidianTypography.LabelMdTabular,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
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
    trailingBarColor: Color = accentColor
) {
    // Primitive FloatState: Kutulama (Auto-boxing) maliyeti yoktur.
    // .floatValue yalnızca onDrawBehind içinde okunarak Composition ve Layout fazları tamamen atlanır.
    val phaseState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        if (!isPlaying) {
            phaseState.floatValue = 0f
            return@LaunchedEffect
        }
        var lastFrameTimeMs = 0L
        while (isActive) {
            withFrameMillis { frameTimeMs ->
                // 30 FPS sınırlaması (~33ms aralık) ile minimum GPU yükü
                if (frameTimeMs - lastFrameTimeMs >= 32L) {
                    lastFrameTimeMs = frameTimeMs
                    phaseState.floatValue = (frameTimeMs % 62832L) * 0.0065f
                }
            }
        }
    }

    Spacer(
        modifier = modifier.drawWithCache {
            val barCount = ObsidianMetrics.WaveformBarCount
            val totalWidth = size.width
            val totalHeight = size.height
            val barWidth = ObsidianMetrics.WaveformBarWidth.toPx().coerceAtMost(totalWidth / barCount)
            val gap = if (barCount > 1) (totalWidth - barWidth * barCount) / (barCount - 1) else 0f
            val cornerPx = ObsidianMetrics.WaveformBarCorner.toPx()
            val cornerRadius = CornerRadius(cornerPx, cornerPx)
            val minBarHeight = ObsidianMetrics.WaveformMinHeight.toPx().coerceAtMost(totalHeight * 0.3f)
            val maxAmplitude = (totalHeight - minBarHeight).coerceAtLeast(0f)

            val phaseOffsets = floatArrayOf(0.0f, 1.35f, 2.7f, 0.85f)
            val freqMultipliers = floatArrayOf(1.0f, 1.45f, 1.15f, 1.6f)

            onDrawBehind {
                val currentPhase = phaseState.floatValue
                for (i in 0 until barCount) {
                    val fraction = if (currentPhase == 0f) {
                        // Duraklatılmış durumda statik dengeli çubuk yükseklikleri
                        when (i) {
                            1 -> 0.45f
                            2 -> 0.30f
                            else -> 0.15f
                        }
                    } else {
                        abs(sin(currentPhase * freqMultipliers[i] + phaseOffsets[i]))
                    }

                    val barHeight = (minBarHeight + maxAmplitude * fraction).coerceIn(minBarHeight, totalHeight)
                    val topY = (totalHeight - barHeight) * 0.5f
                    val leftX = i * (barWidth + gap)
                    val barColor = if (i == barCount - 1) trailingBarColor else accentColor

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
private fun CompactLiveTimerText(timer: IslandPayload.Timer) {
    val remainingSecState = remember(timer.targetEpochMillis, timer.isPaused) {
        mutableLongStateOf(computeTimerSeconds(timer))
    }

    LaunchedEffect(timer.targetEpochMillis, timer.isPaused, timer.isCountDown) {
        if (timer.isPaused) return@LaunchedEffect
        while (isActive) {
            remainingSecState.longValue = computeTimerSeconds(timer)
            delay(1000L)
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
        maxLines = 1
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
 * Küçültülmüş (Compact) görüşme kapsülünün sol tarafındaki dairesel arayan avatarı
 * ve sağ alt köşesindeki #00F5A0 canlı aktif görüşme noktası.
 */
@Composable
private fun CompactCallAvatarBadge(
    call: IslandPayload.IncomingCall,
    size: Dp
) {
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        if (call.avatar != null) {
            Image(
                bitmap = call.avatar,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .border(
                        width = 1.dp,
                        color = ObsidianColors.PrimaryContainer.copy(alpha = 0.45f),
                        shape = CircleShape
                    )
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                ObsidianColors.PrimaryContainer.copy(alpha = 0.28f),
                                ObsidianColors.SurfaceContainerLow
                            )
                        )
                    )
                    .border(
                        width = 1.dp,
                        color = ObsidianColors.PrimaryContainer.copy(alpha = 0.45f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.PERSON,
                    tint = ObsidianColors.PrimaryContainer,
                    size = size * 0.60f
                )
            }
        }

        // Sağ alt köşedeki #00F5A0 canlı yeşil durum noktası
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(7.5.dp)
                .clip(CircleShape)
                .background(ObsidianColors.PrimaryContainer)
                .border(1.2.dp, ObsidianColors.VoidBase, CircleShape)
        )
    }
}

/**
 * Küçültülmüş (Compact) görüşme kapsülünün sağ tarafında kamera deliğinin hemen sağında
 * yeşil (#00F5A0) tabular fontla akan canlı görüşme süresi ("00:01", "04:12" vb.).
 */
@Composable
private fun CompactLiveCallDurationText(call: IslandPayload.IncomingCall) {
    if (!call.isOngoing || call.callStartEpochMillis <= 0L) return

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
    val mins = totalSeconds / 60L
    val secs = totalSeconds % 60L
    val formatted = remember(mins, secs) {
        "%02d:%02d".format(mins, secs)
    }

    Text(
        text = formatted,
        color = ObsidianColors.PrimaryContainer,
        style = ObsidianTypography.LabelMdTabular,
        maxLines = 1
    )
}

internal fun extractCompactCallerLabel(callerName: String): String {
    val trimmed = callerName.trim()
    if (trimmed.isEmpty() ||
        trimmed.equals("Gelen Arama", ignoreCase = true) ||
        trimmed.equals("Giden Arama", ignoreCase = true)
    ) {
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
    return cleaned.ifEmpty { "Mesaj" }
}

internal fun isOtpTransientAlert(alert: IslandPayload.TransientSystemAlert): Boolean {
    return !alert.copyableText.isNullOrBlank() || alert.badgeText.contains("✓")
}

internal fun usesWideCompactWidth(payload: IslandPayload): Boolean {
    return when (payload) {
        is IslandPayload.IncomingCall -> payload.isOngoing
        is IslandPayload.TransientSystemAlert -> isOtpTransientAlert(payload)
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
