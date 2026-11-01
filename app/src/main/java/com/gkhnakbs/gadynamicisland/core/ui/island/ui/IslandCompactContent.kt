package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.sin

/**
 * Compact (Dar Kapsül) modundaki görsel içerik katmanı.
 * Sol slotta 24.dp ikon/albüm kapağı, ortada fiziksel kamera deliği boşluğu (cutoutDeadZoneWidth),
 * sağ slotta ise DynamicColorAudioWaveform veya mesafe/sayaç/durum metni yer alır.
 */
@Composable
fun IslandCompactContent(
    payload: IslandPayload,
    cutoutDeadZoneWidth: Dp,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Sol Slot: 24.dp daire/squircle ikon veya albüm kapağı
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IslandPayloadBadgeIcon(
                    payload = payload,
                    size = 24.dp
                )
            }
        }

        // Kamera Deliği Ölü Bölgesi (Physical Cutout Dead-Zone)
        Spacer(modifier = Modifier.width(cutoutDeadZoneWidth))

        // Sağ Slot: Ses dalgası (Waveform), mesafe ("250 m"), sayaç veya durum metni
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd
        ) {
            when (payload) {
                is IslandPayload.Media -> {
                    DynamicColorAudioWaveform(
                        accentColor = payload.accentColor,
                        isPlaying = payload.isPlaying,
                        modifier = Modifier.size(width = 22.dp, height = 16.dp)
                    )
                }

                is IslandPayload.IncomingCall -> {
                    DynamicColorAudioWaveform(
                        accentColor = payload.accentColor,
                        isPlaying = true,
                        modifier = Modifier.size(width = 22.dp, height = 16.dp)
                    )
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
                    Text(
                        text = payload.badgeText,
                        color = payload.accentColor,
                        style = ObsidianTypography.LabelMdTabular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
    modifier: Modifier = Modifier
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

                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(leftX, topY),
                        size = Size(barWidth, barHeight),
                        cornerRadius = cornerRadius
                    )
                }
            }
        }
    )
}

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

    val shape = RoundedCornerShape(percent = 36)

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        val accent = payload.accentColor
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.32f),
                            accent.copy(alpha = 0.12f)
                        )
                    )
                )
                .drawWithCache {
                    val glyphPath = Path()
                    val strokePx = (this.size.minDimension * 0.11f).coerceAtLeast(1.5f)
                    val strokeStyle = Stroke(
                        width = strokePx,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    val w = this.size.width
                    val h = this.size.height

                    // İkon yolunu yalnızca boyut değiştiğinde önbellekte oluştur (Zero-Allocation Draw)
                    glyphPath.reset()
                    when (payload) {
                        is IslandPayload.Navigation -> {
                            // Sağa dönüş navigasyon oku
                            glyphPath.moveTo(w * 0.32f, h * 0.72f)
                            glyphPath.lineTo(w * 0.32f, h * 0.42f)
                            glyphPath.lineTo(w * 0.70f, h * 0.42f)
                            glyphPath.moveTo(w * 0.54f, h * 0.26f)
                            glyphPath.lineTo(w * 0.72f, h * 0.42f)
                            glyphPath.lineTo(w * 0.54f, h * 0.58f)
                        }

                        is IslandPayload.TransientSystemAlert -> {
                            // Şimşek / Hızlı Şarj ikonu
                            glyphPath.moveTo(w * 0.56f, h * 0.18f)
                            glyphPath.lineTo(w * 0.30f, h * 0.54f)
                            glyphPath.lineTo(w * 0.50f, h * 0.54f)
                            glyphPath.lineTo(w * 0.44f, h * 0.82f)
                            glyphPath.lineTo(w * 0.70f, h * 0.46f)
                            glyphPath.lineTo(w * 0.50f, h * 0.46f)
                            glyphPath.close()
                        }

                        is IslandPayload.Delivery -> {
                            // Kargo / Paket kutusu ikonu
                            glyphPath.moveTo(w * 0.50f, h * 0.22f)
                            glyphPath.lineTo(w * 0.76f, h * 0.36f)
                            glyphPath.lineTo(w * 0.76f, h * 0.66f)
                            glyphPath.lineTo(w * 0.50f, h * 0.80f)
                            glyphPath.lineTo(w * 0.24f, h * 0.66f)
                            glyphPath.lineTo(w * 0.24f, h * 0.36f)
                            glyphPath.close()
                        }

                        else -> Unit
                    }

                    onDrawBehind {
                        when (payload) {
                            is IslandPayload.Media -> {
                                // Plak / Nota halkası
                                drawCircle(
                                    color = accent,
                                    radius = w * 0.32f,
                                    style = strokeStyle
                                )
                                drawCircle(
                                    color = accent,
                                    radius = w * 0.11f
                                )
                            }

                            is IslandPayload.Navigation -> {
                                drawPath(
                                    path = glyphPath,
                                    color = accent,
                                    style = strokeStyle
                                )
                            }

                            is IslandPayload.IncomingCall -> {
                                // Ahize / Çağrı halkası
                                drawCircle(
                                    color = accent,
                                    radius = w * 0.28f
                                )
                                drawCircle(
                                    color = Color.Black,
                                    radius = w * 0.10f
                                )
                            }

                            is IslandPayload.Timer -> {
                                // Kronometre kadranı ve ibresi
                                drawCircle(
                                    color = accent,
                                    radius = w * 0.30f,
                                    style = strokeStyle
                                )
                                drawLine(
                                    color = accent,
                                    start = Offset(w * 0.50f, h * 0.50f),
                                    end = Offset(w * 0.50f, h * 0.32f),
                                    strokeWidth = strokePx,
                                    cap = StrokeCap.Round
                                )
                                drawLine(
                                    color = accent,
                                    start = Offset(w * 0.50f, h * 0.50f),
                                    end = Offset(w * 0.64f, h * 0.50f),
                                    strokeWidth = strokePx,
                                    cap = StrokeCap.Round
                                )
                            }

                            is IslandPayload.TransientSystemAlert -> {
                                drawPath(
                                    path = glyphPath,
                                    color = accent
                                )
                            }

                            is IslandPayload.Delivery -> {
                                drawPath(
                                    path = glyphPath,
                                    color = accent,
                                    style = strokeStyle
                                )
                            }

                            is IslandPayload.NotchShelf -> {
                                drawRoundRect(
                                    color = accent,
                                    topLeft = Offset(w * 0.25f, h * 0.28f),
                                    size = Size(w * 0.50f, h * 0.44f),
                                    cornerRadius = CornerRadius(strokePx, strokePx),
                                    style = strokeStyle
                                )
                            }
                        }
                    }
                }
        )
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
