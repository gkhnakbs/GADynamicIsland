package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchStrengthController
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlinx.coroutines.isActive

/**
 * Expanded (Genişlemiş Kart - 364x176.dp) modundaki zengin görsel içerik katmanı.
 * Tüm çizimler OLED #000000 zemin üzerinde yüksek kontrast ve sıfır-tahsisli (drawWithCache)
 * GPU katmanlarıyla gerçekleştirilir.
 */
@Composable
fun IslandExpandedContent(
    payload: IslandPayload,
    orchestrator: IslandEventOrchestrator,
    modifier: Modifier = Modifier
) {
    // Kamera deliğinin (top-center) üst metinlerle çakışmaması için üstten güvenli boşluk
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 10.dp)
    ) {
        when (payload) {
            is IslandPayload.Media -> ExpandedMediaCard(
                media = payload
            )

            is IslandPayload.Navigation -> ExpandedNavigationCard(
                navigation = payload,
                orchestrator = orchestrator
            )

            is IslandPayload.IncomingCall -> ExpandedIncomingCallCard(
                call = payload,
                orchestrator = orchestrator
            )

            is IslandPayload.Delivery -> ExpandedDeliveryCard(
                delivery = payload,
                orchestrator = orchestrator
            )

            is IslandPayload.Timer -> ExpandedTimerCard(
                timer = payload,
                orchestrator = orchestrator
            )

            is IslandPayload.TransientSystemAlert -> ExpandedTransientAlertCard(
                alert = payload,
                orchestrator = orchestrator
            )

            is IslandPayload.NotchShelf -> ExpandedNotchShelfCard(
                shelf = payload,
                orchestrator = orchestrator
            )
        }
    }
}

// =============================================================================
// 1. GENİŞLEMİŞ MEDYA KONTROL KARTI (56.dp Kapak, Seekbar, Önceki/Oynat/Sonraki)
// =============================================================================
@Composable
private fun ExpandedMediaCard(
    media: IslandPayload.Media
) {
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
        val effectiveDuration = if (media.durationMs > 0L) media.durationMs else 210_000L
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

    // Draw fazını tetikleyen primitive float state (Composition fazında okunmaz -> 0 Recomposition)
    val drawTickState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(timelineAnchor.isPlaying) {
        if (!timelineAnchor.isPlaying) return@LaunchedEffect
        var lastTickMs = 0L
        while (isActive) {
            withFrameMillis { frameMs ->
                if (frameMs - lastTickMs >= 250L) {
                    lastTickMs = frameMs
                    drawTickState.floatValue = timelineAnchor.computeProgressFraction()
                }
            }
        }
    }

    val snapshotPosMs = timelineAnchor.computeCurrentPositionMs()
    val totalSec = (timelineAnchor.durationMs / 1000L).toInt().coerceAtLeast(1)
    val currentSec = (snapshotPosMs / 1000L).toInt().coerceIn(0, totalSec)
    val remainingSec = (totalSec - currentSec).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                // Albüm kapağının arkasına hafif ambient (ortam) parlama efekti
                val ambientBrush = Brush.radialGradient(
                    colors = listOf(
                        media.accentColor.copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.14f, size.height * 0.28f),
                    radius = size.width * 0.45f
                )
                onDrawBehind {
                    drawRect(brush = ambientBrush)
                }
            },
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Satır: 56.dp Albüm Kapağı + Şarkı/Sanatçı + Sağ Üst Ses Çıkış İkonu & Waveform
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IslandPayloadBadgeIcon(
                payload = media,
                size = 56.dp
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = media.trackTitle,
                    color = ObsidianColors.TextPrimary,
                    style = ObsidianTypography.HeadlineSm,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = media.artistName,
                    color = ObsidianColors.TextSecondary,
                    style = ObsidianTypography.BodyMd,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Sağ Üst: Canlı Dalga + Ses Çıkış (Audio Output) İkonu
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DynamicColorAudioWaveform(
                    accentColor = media.accentColor,
                    isPlaying = media.isPlaying,
                    modifier = Modifier.size(width = 22.dp, height = 18.dp)
                )
                AudioOutputDeviceGlyph(accentColor = media.accentColor)
            }
        }

        // Orta Satır: İlerleme Çubuğu (Seekbar) ve Süre Etiketleri
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "%d:%02d".format(currentSec / 60, currentSec % 60),
                    color = ObsidianColors.TextSecondary,
                    style = ObsidianTypography.LabelMdTabular
                )

                // Faz-atlamalı GPU Seekbar: Konumu doğrudan Draw anında MediaTimelineAnchor ile hesaplar
                Spacer(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .drawWithCache {
                            val trackCorner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                            val trackColor = ObsidianColors.ScrubberRail
                            onDrawBehind {
                                // drawTickState yalnızca Draw fazını geçersiz kılmak için okunur
                                val ignoredTick = drawTickState.floatValue
                                val liveFraction = if (ignoredTick >= 0f) {
                                    timelineAnchor.computeProgressFraction()
                                } else {
                                    0f
                                }
                                drawRoundRect(
                                    color = trackColor,
                                    cornerRadius = trackCorner
                                )
                                val fillW = (size.width * liveFraction).coerceIn(0f, size.width)
                                drawRoundRect(
                                    color = media.accentColor,
                                    size = Size(fillW, size.height),
                                    cornerRadius = trackCorner
                                )
                                drawCircle(
                                    color = ObsidianColors.TextPrimary,
                                    radius = size.height * 0.95f,
                                    center = Offset(
                                        fillW.coerceIn(size.height, size.width - size.height),
                                        size.height * 0.5f
                                    )
                                )
                            }
                        }
                )

                Text(
                    text = "-%d:%02d".format(remainingSec / 60, remainingSec % 60),
                    color = ObsidianColors.TextSecondary,
                    style = ObsidianTypography.LabelMdTabular
                )
            }
        }

        // Alt Satır: Önceki, Oynat/Duraklat, Sonraki Butonları
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Önceki Şarkı Butonu
            MediaTransportButton(
                type = TransportGlyphType.PREVIOUS,
                onClick = { IslandServiceBridge.dispatchMediaSkipPrevious() }
            )

            // Oynat / Duraklat Butonu
            MediaTransportButton(
                type = if (media.isPlaying) TransportGlyphType.PAUSE else TransportGlyphType.PLAY,
                isPrimary = true,
                onClick = { IslandServiceBridge.dispatchMediaTogglePlayPause() }
            )

            // Sonraki Şarkı Butonu
            MediaTransportButton(
                type = TransportGlyphType.NEXT,
                onClick = { IslandServiceBridge.dispatchMediaSkipNext() }
            )
        }
    }
}

private enum class TransportGlyphType { PREVIOUS, PLAY, PAUSE, NEXT }

@Composable
private fun MediaTransportButton(
    type: TransportGlyphType,
    isPrimary: Boolean = false,
    onClick: () -> Unit
) {
    val boxSize = if (isPrimary) 40.dp else 34.dp
    Box(
        modifier = Modifier
            .size(boxSize)
            .clip(CircleShape)
            .background(if (isPrimary) Color(0xFF242428) else Color.Transparent)
            .pointerInput(type) {
                detectTapGestures(onTap = { onClick() })
            }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val path = Path()
                when (type) {
                    TransportGlyphType.PLAY -> {
                        path.moveTo(w * 0.38f, h * 0.28f)
                        path.lineTo(w * 0.72f, h * 0.50f)
                        path.lineTo(w * 0.38f, h * 0.72f)
                        path.close()
                    }
                    TransportGlyphType.PREVIOUS -> {
                        path.moveTo(w * 0.70f, h * 0.30f)
                        path.lineTo(w * 0.38f, h * 0.50f)
                        path.lineTo(w * 0.70f, h * 0.70f)
                        path.close()
                    }
                    TransportGlyphType.NEXT -> {
                        path.moveTo(w * 0.30f, h * 0.30f)
                        path.lineTo(w * 0.62f, h * 0.50f)
                        path.lineTo(w * 0.30f, h * 0.70f)
                        path.close()
                    }
                    TransportGlyphType.PAUSE -> Unit
                }
                onDrawBehind {
                    when (type) {
                        TransportGlyphType.PLAY -> {
                            drawPath(path = path, color = Color.White)
                        }
                        TransportGlyphType.PAUSE -> {
                            val barW = w * 0.11f
                            val barH = h * 0.42f
                            val topY = (h - barH) * 0.5f
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(w * 0.33f, topY),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                            )
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(w * 0.56f, topY),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                            )
                        }
                        TransportGlyphType.PREVIOUS -> {
                            drawPath(path = path, color = Color.White)
                            drawLine(
                                color = Color.White,
                                start = Offset(w * 0.32f, h * 0.32f),
                                end = Offset(w * 0.32f, h * 0.68f),
                                strokeWidth = w * 0.08f,
                                cap = StrokeCap.Round
                            )
                        }
                        TransportGlyphType.NEXT -> {
                            drawPath(path = path, color = Color.White)
                            drawLine(
                                color = Color.White,
                                start = Offset(w * 0.68f, h * 0.32f),
                                end = Offset(w * 0.68f, h * 0.68f),
                                strokeWidth = w * 0.08f,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
            }
    )
}

@Composable
private fun AudioOutputDeviceGlyph(accentColor: Color) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color(0xFF1C1C1E))
            .drawWithCache {
                val w = size.width
                val h = size.height
                val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                onDrawBehind {
                    drawCircle(
                        color = accentColor,
                        radius = w * 0.14f,
                        center = Offset(w * 0.5f, h * 0.5f)
                    )
                    drawArc(
                        color = accentColor.copy(alpha = 0.75f),
                        startAngle = -45f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = Offset(w * 0.22f, h * 0.22f),
                        size = Size(w * 0.56f, h * 0.56f),
                        style = stroke
                    )
                    drawArc(
                        color = accentColor.copy(alpha = 0.75f),
                        startAngle = 135f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = Offset(w * 0.22f, h * 0.22f),
                        size = Size(w * 0.56f, h * 0.56f),
                        style = stroke
                    )
                }
            }
    )
}

// =============================================================================
// 2. GENİŞLEMİŞ NAVİGASYON KARTI (Solda Büyük Dönüş Oku, Mesafe, Cadde, ETA Rozeti)
// =============================================================================
@Composable
private fun ExpandedNavigationCard(
    navigation: IslandPayload.Navigation,
    orchestrator: IslandEventOrchestrator
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst/Orta Bölüm: Solda 56.dp Büyük Dönüş Oku + Sağda Manevra Mesafesi ve Cadde
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            IslandPayloadBadgeIcon(
                payload = navigation,
                size = 56.dp
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = navigation.maneuverDistance,
                    color = ObsidianColors.TextPrimary,
                    style = ObsidianTypography.HeadlineLgTabular,
                    maxLines = 1
                )
                Text(
                    text = navigation.instruction,
                    color = ObsidianColors.TextSecondary,
                    style = ObsidianTypography.BodyMd,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Alt Satır: ETA Rozeti ve Küçültme / Kapatma Aksiyonları
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // ETA Rozeti
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(navigation.accentColor.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = navigation.etaText?.let { "Varış • $it" } ?: "Canlı Rota Aktif",
                    color = navigation.accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallActionPill(
                    label = "Küçült",
                    color = Color(0xFF2C2C2E),
                    textColor = Color.White,
                    onClick = { orchestrator.collapseToCompact() }
                )
                SmallActionPill(
                    label = "Bitir",
                    color = Color(0xFF3A1D1E),
                    textColor = Color(0xFFFF453A),
                    onClick = { orchestrator.updateNavigation(null) }
                )
            }
        }
    }
}

// =============================================================================
// 3. GENİŞLEMİŞ GELEN ARAMA KARTI (Solda Avatar/İsim, Sağda Yeşil Kabul & Kırmızı Reddet)
// =============================================================================
@Composable
private fun ExpandedIncomingCallCard(
    call: IslandPayload.IncomingCall,
    orchestrator: IslandEventOrchestrator
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Satır: Uygulama Başlığı ve Canlı Ses Dalgası
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${call.appName} • Gelen Arama",
                color = Color(0xFF8E8E93),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            DynamicColorAudioWaveform(
                accentColor = call.accentColor,
                isPlaying = true,
                modifier = Modifier.size(width = 24.dp, height = 14.dp)
            )
        }

        // Ana Satır: Solda Avatar ve Arayan İsmi, Sağda Kırmızı (Reddet) ve Yeşil (Kabul) Yuvarlak Butonlar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Avatar
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF30D158), Color(0xFF0A84FF))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = call.callerName.firstOrNull()?.uppercase() ?: "?",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = call.callerName,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Mobil • HD Ses",
                        color = Color(0xFFAEAEB2),
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Sağda Kırmızı (Reddet - AccentCoral) ve Yeşil (Kabul - AccentEmerald) Yuvarlak Aksiyon Butonları
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Kırmızı Reddet Butonu
                CallCircleActionButton(
                    backgroundColor = ObsidianColors.AccentCoral,
                    isAccept = false,
                    onClick = {
                        runCatching { call.declineIntent?.send() }
                        orchestrator.updateCall(null)
                    }
                )

                // Yeşil Kabul Butonu
                CallCircleActionButton(
                    backgroundColor = ObsidianColors.AccentEmerald,
                    isAccept = true,
                    onClick = {
                        runCatching { call.acceptIntent?.send() }
                        orchestrator.collapseToCompact()
                    }
                )
            }
        }

        // Alt İpucu Satırı
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Kapsüle küçültmek için dışarı dokunun",
                color = Color(0xFF636366),
                fontSize = 11.sp
            )
            SmallActionPill(
                label = "Sessize Al",
                color = Color(0xFF1C1C1E),
                textColor = Color(0xFFAEAEB2),
                onClick = { orchestrator.collapseToCompact() }
            )
        }
    }
}

@Composable
private fun CallCircleActionButton(
    backgroundColor: Color,
    isAccept: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(backgroundColor)
            .pointerInput(isAccept) {
                detectTapGestures(onTap = { onClick() })
            }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val stroke = Stroke(
                    width = 2.6.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                val path = Path().apply {
                    if (isAccept) {
                        // Onay / Yukarı Ahize Simgesi
                        moveTo(w * 0.28f, h * 0.52f)
                        lineTo(w * 0.44f, h * 0.66f)
                        lineTo(w * 0.72f, h * 0.36f)
                    } else {
                        // Reddet / Kapat Simgesi
                        moveTo(w * 0.32f, h * 0.32f)
                        lineTo(w * 0.68f, h * 0.68f)
                        moveTo(w * 0.68f, h * 0.32f)
                        lineTo(w * 0.32f, h * 0.68f)
                    }
                }
                onDrawBehind {
                    drawPath(
                        path = path,
                        color = Color.White,
                        style = stroke
                    )
                }
            }
    )
}

// =============================================================================
// 4. GENİŞLEMİŞ TESLİMAT KARTI (Çok Segmentli İlerleme Çubuğu ve Sipariş Durumu)
// =============================================================================
@Composable
private fun ExpandedDeliveryCard(
    delivery: IslandPayload.Delivery,
    orchestrator: IslandEventOrchestrator
) {
    val stages = remember { listOf("Alındı", "Hazırlanıyor", "Yolda", "Kapıda") }
    val clampedProgress = delivery.progressFraction.coerceIn(0f, 1f)
    val activeStageIndex = (clampedProgress * (stages.size - 1)).toInt().coerceIn(0, stages.size - 1)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Satır: İkon, Başlık ve Tahmini Varış Rozeti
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
                IslandPayloadBadgeIcon(
                    payload = delivery,
                    size = 40.dp
                )
                Column {
                    Text(
                        text = delivery.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = delivery.statusText,
                        color = Color(0xFFAEAEB2),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(delivery.accentColor.copy(alpha = 0.22f))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = delivery.shortEtaText,
                    color = delivery.accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }

        // Orta Satır: 4 Segmentli İlerleme Çubuğu (Android 15/16 ProgressStyle Uyumlu)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .drawWithCache {
                        val segmentCount = 4
                        val gapPx = 6.dp.toPx()
                        val totalGaps = gapPx * (segmentCount - 1)
                        val segWidth = (size.width - totalGaps) / segmentCount
                        val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                        val inactiveColor = Color(0xFF2C2C30)

                        onDrawBehind {
                            for (i in 0 until segmentCount) {
                                val startX = i * (segWidth + gapPx)
                                // Zemin segmenti
                                drawRoundRect(
                                    color = inactiveColor,
                                    topLeft = Offset(startX, 0f),
                                    size = Size(segWidth, size.height),
                                    cornerRadius = corner
                                )

                                // Segment içi doluluk oranı
                                val segStartFraction = i / segmentCount.toFloat()
                                val segEndFraction = (i + 1) / segmentCount.toFloat()
                                val segFill = ((clampedProgress - segStartFraction) / (segEndFraction - segStartFraction))
                                    .coerceIn(0f, 1f)

                                if (segFill > 0f) {
                                    drawRoundRect(
                                        color = delivery.accentColor,
                                        topLeft = Offset(startX, 0f),
                                        size = Size(segWidth * segFill, size.height),
                                        cornerRadius = corner
                                    )
                                }
                            }
                        }
                    }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                stages.forEachIndexed { idx, label ->
                    Text(
                        text = label,
                        color = if (idx <= activeStageIndex) Color.White else Color(0xFF636366),
                        fontSize = 10.sp,
                        fontWeight = if (idx == activeStageIndex) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }

        // Alt Satır
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallActionPill(
                label = "Küçült",
                color = Color(0xFF2C2C2E),
                textColor = Color.White,
                onClick = { orchestrator.collapseToCompact() }
            )
        }
    }
}

// =============================================================================
// 5. DİĞER PAYLOAD KARTLARI (Timer, TransientSystemAlert, NotchShelf)
// =============================================================================
@Composable
private fun ExpandedTimerCard(
    timer: IslandPayload.Timer,
    orchestrator: IslandEventOrchestrator
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            IslandPayloadBadgeIcon(payload = timer, size = 48.dp)
            Column {
                Text(
                    text = "Zamanlayıcı",
                    color = Color(0xFFAEAEB2),
                    fontSize = 13.sp
                )
                Text(
                    text = timer.label,
                    color = timer.accentColor,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallActionPill(
                label = "Küçült",
                color = Color(0xFF2C2C2E),
                textColor = Color.White,
                onClick = { orchestrator.collapseToCompact() }
            )
            SmallActionPill(
                label = "Kapat",
                color = Color(0xFF3A1D1E),
                textColor = Color(0xFFFF453A),
                onClick = { orchestrator.updateTimer(null) }
            )
        }
    }
}

@Composable
private fun ExpandedTransientAlertCard(
    alert: IslandPayload.TransientSystemAlert,
    orchestrator: IslandEventOrchestrator
) {
    val isTorchCard = alert.id == TorchStrengthController.TORCH_ALERT_ID

    if (isTorchCard) {
        val torchState by IslandServiceBridge.torchStateFlow.collectAsStateWithLifecycle()
        val dragFractionState = remember(torchState.strengthFraction) {
            mutableFloatStateOf(torchState.strengthFraction.coerceIn(0f, 1f))
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    IslandPayloadBadgeIcon(payload = alert, size = 44.dp)
                    Column {
                        Text(
                            text = "Kademeli El Feneri",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (torchState.isEnabled) {
                                "Seviye ${torchState.currentLevel} / ${torchState.maxLevel.coerceAtLeast(5)}"
                            } else {
                                "Kapalı"
                            },
                            color = Color(0xFFAEAEB2),
                            fontSize = 12.sp
                        )
                    }
                }

                SmallActionPill(
                    label = if (torchState.isEnabled) "Kapat" else "Aç",
                    color = if (torchState.isEnabled) Color(0xFF3A1D1E) else Color(0xFF2C2C2E),
                    textColor = if (torchState.isEnabled) Color(0xFFFF453A) else alert.accentColor,
                    onClick = {
                        IslandServiceBridge.dispatchTorchEnabled(
                            enabled = !torchState.isEnabled,
                            showIslandAlert = false
                        )
                    }
                )
            }

            // Faz-Atlamalı (0 Recomposition) Kademeli El Feneri Güç Kaydırıcısı
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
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
                        val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                        val trackColor = Color(0xFF242428)
                        onDrawBehind {
                            val fraction = dragFractionState.floatValue
                            drawRoundRect(
                                color = trackColor,
                                cornerRadius = corner
                            )
                            val fillW = (size.width * fraction).coerceIn(0f, size.width)
                            if (fillW > 0f) {
                                drawRoundRect(
                                    color = alert.accentColor,
                                    size = Size(fillW, size.height),
                                    cornerRadius = corner
                                )
                            }
                        }
                    }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Parlaklığı ayarlamak için çubuğu kaydırın",
                    color = Color(0xFF636366),
                    fontSize = 11.sp
                )
                SmallActionPill(
                    label = "Küçült",
                    color = Color(0xFF2C2C2E),
                    textColor = Color.White,
                    onClick = { orchestrator.collapseToCompact() }
                )
            }
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            IslandPayloadBadgeIcon(payload = alert, size = 50.dp)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = alert.title,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = alert.subtitle,
                    color = Color(0xFFAEAEB2),
                    fontSize = 13.sp
                )
            }
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(alert.accentColor.copy(alpha = 0.2f))
                .pointerInput(Unit) { detectTapGestures(onTap = { orchestrator.collapseToCompact() }) }
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = alert.badgeText,
                color = alert.accentColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun ExpandedNotchShelfCard(
    shelf: IslandPayload.NotchShelf,
    orchestrator: IslandEventOrchestrator
) {
    val hostView = LocalView.current
    val items by IslandServiceBridge.shelfItemsFlow.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IslandPayloadBadgeIcon(payload = shelf, size = 38.dp)
                Column {
                    Text(
                        text = if (shelf.isDragOverActive) {
                            "Sepete Bırakın"
                        } else {
                            "Notch Shelf (${shelf.itemsCount} Öğe)"
                        },
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = shelf.latestLabel,
                        color = Color(0xFFAEAEB2),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallActionPill(
                    label = "Temizle",
                    color = Color(0xFF3A1D1E),
                    textColor = Color(0xFFFF453A),
                    onClick = {
                        IslandServiceBridge.dispatchClearShelf()
                    }
                )
                SmallActionPill(
                    label = "Küçült",
                    color = Color(0xFF2C2C2E),
                    textColor = Color.White,
                    onClick = { orchestrator.collapseToCompact() }
                )
            }
        }

        // Sepet Öğeleri (Uzun basarak Global Drag OUT başlatılabilir)
        if (items.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.take(3).forEach { item ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1C1C20))
                            .pointerInput(item.id) {
                                detectTapGestures(
                                    onLongPress = {
                                        IslandServiceBridge.dispatchStartGlobalDragOut(hostView, item)
                                    }
                                )
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = item.label,
                            color = Color.White,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        } else {
            Text(
                text = "Dış uygulamalara sürüklemek için öğeye basılı tutun",
                color = Color(0xFF636366),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun SmallActionPill(
    label: String,
    color: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color)
            .pointerInput(label) {
                detectTapGestures(onTap = { onClick() })
            }
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
