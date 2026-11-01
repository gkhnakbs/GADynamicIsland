package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchStrengthController
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.AudioOutputRoute
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianRadius
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Stitch "Dynamic Island Bento Spec" (Section B & Section C) ile birebir uyumlu,
 * OLED #000000 zemin, Geist tabular-nums tipografi ve sıfır-tahsisli (drawWithCache)
 * GPU katmanlarıyla çalışan Expanded (Genişlemiş Kart - 364x180.dp) içerik katmanı.
 */
@Composable
fun IslandExpandedContent(
    payload: IslandPayload,
    orchestrator: IslandEventOrchestrator,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp)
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
// 1. PRO MEDIA CONTROLLER CARD (Stitch Section B.1)
// =============================================================================
@Composable
internal fun ExpandedMediaCard(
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

    // Draw fazını tetikleyen primitive float state (Composition fazında okunmaz -> 0 Recomposition)
    val drawTickState = remember { mutableFloatStateOf(0f) }
    var isFavorite by remember { mutableStateOf(true) }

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
                // Stitch Spec: Ambient Radial Backlight Glow (-top-12 -left-12 w-48 h-48)
                val ambientBrush = Brush.radialGradient(
                    colors = listOf(
                        ObsidianColors.SecondaryContainer.copy(alpha = 0.14f),
                        media.accentColor.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.15f, size.height * 0.20f),
                    radius = size.width * 0.52f
                )
                onDrawBehind {
                    drawRect(brush = ambientBrush)
                }
            },
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Üst Satır: 52.dp (14.dp radius) Albüm Kapağı + Başlık/Sanatçı + Buds Pro Bluetooth Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IslandPayloadBadgeIcon(
                    payload = media,
                    size = 48.dp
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

        // Orta Üst: Lyrics Synchronized Strip (♪ We're up all night to get lucky...)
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
                text = "♪ We're up all night to get lucky...",
                color = ObsidianColors.PrimaryContainer,
                style = ObsidianTypography.LabelMd,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            DynamicColorAudioWaveform(
                accentColor = ObsidianColors.PrimaryContainer,
                isPlaying = media.isPlaying,
                modifier = Modifier.size(width = 18.dp, height = 12.dp)
            )
        }

        // Orta Alt: Faz-atlamalı GPU Scrubber Bar + Tabular Süreler
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .drawWithCache {
                        val trackCorner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                        val trackColor = ObsidianColors.SurfaceContainerHighest
                        val activeFillColor = ObsidianColors.PrimaryContainer
                        onDrawBehind {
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
                            if (fillW > 0f) {
                                drawRoundRect(
                                    color = activeFillColor,
                                    size = Size(fillW, size.height),
                                    cornerRadius = trackCorner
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
                    text = "%02d:%02d".format(currentSec / 60, currentSec % 60),
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelSmTabular
                )
                Text(
                    text = "-%02d:%02d".format(remainingSec / 60, remainingSec % 60),
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelSmTabular
                )
            }
        }

        // Alt Satır: Favorite + Önceki/Oynat/Sonraki + Multi-Session Pager Dots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Sol: Favorite Heart Button
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { isFavorite = !isFavorite })
                    },
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.FAVORITE,
                    tint = if (isFavorite) ObsidianColors.PrimaryContainer else ObsidianColors.OnSurfaceVariant,
                    size = 18.dp
                )
            }

            // Merkez: Önceki, Oynat/Duraklat (Beyaz Parlak Daire), Sonraki
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                MediaTransportIconButton(
                    symbol = ObsidianSymbol.SKIP_PREVIOUS,
                    isPrimary = false,
                    onClick = { IslandServiceBridge.dispatchMediaSkipPrevious() }
                )

                MediaTransportIconButton(
                    symbol = if (media.isPlaying) ObsidianSymbol.PAUSE else ObsidianSymbol.PLAY,
                    isPrimary = true,
                    onClick = { IslandServiceBridge.dispatchMediaTogglePlayPause() }
                )

                MediaTransportIconButton(
                    symbol = ObsidianSymbol.SKIP_NEXT,
                    isPrimary = false,
                    onClick = { IslandServiceBridge.dispatchMediaSkipNext() }
                )
            }

            // Sağ: Multi-session Pager Dots Pill
            Row(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeFullCapsule)
                    .background(ObsidianColors.SurfaceContainerHigh)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.PrimaryContainer)
                )
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.Outline)
                )
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.Outline)
                )
            }
        }
    }
}

@Composable
private fun MediaTransportIconButton(
    symbol: ObsidianSymbol,
    isPrimary: Boolean,
    onClick: () -> Unit
) {
    val boxSize = if (isPrimary) 36.dp else 30.dp
    Box(
        modifier = Modifier
            .size(boxSize)
            .clip(CircleShape)
            .background(if (isPrimary) ObsidianColors.OnSurface else Color.Transparent)
            .pointerInput(symbol) {
                detectTapGestures(onTap = { onClick() })
            },
        contentAlignment = Alignment.Center
    ) {
        ObsidianSymbolGlyph(
            symbol = symbol,
            tint = if (isPrimary) ObsidianColors.Surface else ObsidianColors.OnSurface,
            size = if (isPrimary) 20.dp else 18.dp
        )
    }
}

// =============================================================================
// 2. TURN-BY-TURN NAVIGATION CARD (Stitch Section B.2)
// =============================================================================
@Composable
internal fun ExpandedNavigationCard(
    navigation: IslandPayload.Navigation,
    orchestrator: IslandEventOrchestrator
) {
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
                modifier = Modifier.weight(1f),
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
                    if (navigation.turnIcon != null) {
                        IslandPayloadBadgeIcon(payload = navigation, size = 28.dp)
                    } else {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.TURN_RIGHT,
                            tint = ObsidianColors.PrimaryContainer,
                            size = 24.dp
                        )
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

            // Sağ Üst: Küçültme / Pusula İkonu
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.SurfaceContainerLow)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { orchestrator.collapseToCompact() })
                    },
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.NAVIGATION,
                    tint = ObsidianColors.OnSurfaceVariant,
                    size = 15.dp
                )
            }
        }

        // Alt Satır: Telemetry Chip Strip ("14 dk", "8,4 km", "19:45 ETA") + Kapat Butonu
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelemetryChipPill(
                    text = navigation.etaText ?: "14 dk",
                    textColor = ObsidianColors.PrimaryContainer
                )
                TelemetryChipPill(
                    text = "8,4 km",
                    textColor = ObsidianColors.OnSurfaceVariant
                )
                TelemetryChipPill(
                    text = "19:45 ETA",
                    textColor = ObsidianColors.OnSurface
                )
            }

            // Sağ Alt: Rotayı Bitir (Close) Kırmızı Dairesel Buton
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.ErrorContainer)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { orchestrator.updateNavigation(null) })
                    },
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
// 3. INCOMING CALL & ACTIVE VOIP CARD (Stitch Section B.4)
// =============================================================================
@Composable
internal fun ExpandedIncomingCallCard(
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
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.LabelMd
            )
            DynamicColorAudioWaveform(
                accentColor = ObsidianColors.PrimaryContainer,
                isPlaying = true,
                modifier = Modifier.size(width = 22.dp, height = 14.dp)
            )
        }

        // Ana Satır: Solda #00F5A0 Halka Avatar & Arayan Bilgisi, Sağda Mute / End / Accept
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
                // #00F5A0 Halka Konturlu Avatar
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .border(2.dp, ObsidianColors.PrimaryContainer, CircleShape)
                        .background(ObsidianColors.SurfaceContainerLow),
                    contentAlignment = Alignment.Center
                ) {
                    if (call.avatar != null) {
                        IslandPayloadBadgeIcon(payload = call, size = 42.dp)
                    } else {
                        Text(
                            text = call.callerName.firstOrNull()?.uppercase() ?: "?",
                            color = ObsidianColors.PrimaryContainer,
                            style = ObsidianTypography.HeadlineMd
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = call.callerName,
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.HeadlineSm,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${call.appName} Audio • 01:24",
                        color = ObsidianColors.PrimaryContainer,
                        style = ObsidianTypography.LabelSmTabular,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Sağda Mute + Kırmızı Reddet + Yeşil Kabul Yuvarlak Aksiyon Butonları
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mute / Küçült
                CallCircleActionButton(
                    backgroundColor = ObsidianColors.SurfaceContainerLow,
                    iconTint = ObsidianColors.OnSurface,
                    symbol = ObsidianSymbol.MIC_OFF,
                    size = 36.dp,
                    onClick = { orchestrator.collapseToCompact() }
                )

                // Kırmızı Reddet (End Call)
                CallCircleActionButton(
                    backgroundColor = ObsidianColors.ErrorContainer,
                    iconTint = ObsidianColors.OnErrorContainer,
                    symbol = ObsidianSymbol.CALL_END,
                    size = 40.dp,
                    onClick = {
                        runCatching { call.declineIntent?.send() }
                        orchestrator.updateCall(null)
                    }
                )

                // Yeşil Kabul (Answer Call)
                CallCircleActionButton(
                    backgroundColor = ObsidianColors.PrimaryContainer,
                    iconTint = ObsidianColors.OnPrimaryContainer,
                    symbol = ObsidianSymbol.CALL,
                    size = 40.dp,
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
                color = ObsidianColors.Outline,
                style = ObsidianTypography.LabelSm
            )
            SmallActionPill(
                label = "Sessize Al",
                color = ObsidianColors.SurfaceContainerLow,
                textColor = ObsidianColors.OnSurfaceVariant,
                onClick = { orchestrator.collapseToCompact() }
            )
        }
    }
}

@Composable
private fun CallCircleActionButton(
    backgroundColor: Color,
    iconTint: Color,
    symbol: ObsidianSymbol,
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(backgroundColor)
            .pointerInput(symbol) {
                detectTapGestures(onTap = { onClick() })
            },
        contentAlignment = Alignment.Center
    ) {
        ObsidianSymbolGlyph(
            symbol = symbol,
            tint = iconTint,
            size = 18.dp
        )
    }
}

// =============================================================================
// 4. MULTI-SEGMENT DELIVERY TRACKER (Stitch Section B.3)
// =============================================================================
@Composable
internal fun ExpandedDeliveryCard(
    delivery: IslandPayload.Delivery,
    orchestrator: IslandEventOrchestrator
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
                    if (delivery.trackerIcon != null || delivery.appIcon != null) {
                        IslandPayloadBadgeIcon(payload = delivery, size = 24.dp)
                    } else {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.TWO_WHEELER,
                            tint = ObsidianColors.PrimaryContainer,
                            size = 18.dp
                        )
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
    orchestrator: IslandEventOrchestrator
) {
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

    val totalDecis = decisecondState.longValue
    val totalSecs = totalDecis / 10L
    val decis = totalDecis % 10L
    val mins = totalSecs / 60L
    val secs = totalSecs % 60L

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
                Text(
                    text = "%02d:%02d.%d".format(mins, secs, decis),
                    color = ObsidianColors.TertiaryFixedDim,
                    style = ObsidianTypography.HeadlineLgTabular
                )
                Text(
                    text = timer.label.ifBlank { "Pomodoro Odak" },
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelSm
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerLow)
                        .pointerInput(timer.isPaused) {
                            detectTapGestures(
                                onTap = {
                                    orchestrator.updateTimer(timer.copy(isPaused = !timer.isPaused))
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = if (timer.isPaused) ObsidianSymbol.PLAY else ObsidianSymbol.PAUSE,
                        tint = ObsidianColors.OnSurface,
                        size = 14.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerLow)
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { orchestrator.updateTimer(null) })
                        },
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

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "5 dk sonra",
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.LabelSmTabular
            )
            Row(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeFullCapsule)
                    .background(ObsidianColors.PrimaryContainer)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { orchestrator.collapseToCompact() })
                    }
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

private fun computeTimerDeciseconds(timer: IslandPayload.Timer): Long {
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
    orchestrator: IslandEventOrchestrator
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

                // Power Toggle Button
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerLow)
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
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.POWER_SETTINGS_NEW,
                        tint = if (torchState.isEnabled) ObsidianColors.TertiaryContainer else ObsidianColors.OnSurfaceVariant,
                        size = 18.dp
                    )
                }
            }

            // Orta Satır: Hassas Kaydırma Rayı (Continuous Scrubber Rail)
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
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
                        val trackColor = ObsidianColors.SurfaceContainerLow
                        val activeColor = ObsidianColors.TertiaryContainer
                        onDrawBehind {
                            val fraction = dragFractionState.floatValue
                            drawRoundRect(color = trackColor, cornerRadius = corner)
                            val fillW = (size.width * fraction).coerceIn(0f, size.width)
                            if (fillW > 0f) {
                                drawRoundRect(
                                    color = activeColor,
                                    size = Size(fillW, size.height),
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

    // Diğer Transient Sistem Uyarıları (OTP, Turbo Şarj, Buds Pro, Sessiz Mod, NFC)
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            IslandPayloadBadgeIcon(payload = alert, size = 46.dp)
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
                .clip(ObsidianRadius.ShapeFullCapsule)
                .background(ObsidianColors.SurfaceContainerLow)
                .border(1.dp, alert.accentColor.copy(alpha = 0.35f), ObsidianRadius.ShapeFullCapsule)
                .pointerInput(Unit) { detectTapGestures(onTap = { orchestrator.collapseToCompact() }) }
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = alert.badgeText,
                color = alert.accentColor,
                style = ObsidianTypography.LabelLgTabular
            )
        }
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
            .size(width = 66.dp, height = 26.dp)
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
                val barCount = 7
                val barWidth = 6.dp.toPx()
                val gap = (size.width - barWidth * barCount) / (barCount - 1).coerceAtLeast(1)
                val corner = CornerRadius(barWidth * 0.5f, barWidth * 0.5f)
                val heightFactors = floatArrayOf(0.34f, 0.48f, 0.62f, 0.76f, 0.96f, 0.68f, 0.42f)

                onDrawBehind {
                    val activeBars = (fraction * barCount).roundToInt().coerceIn(0, barCount)
                    for (i in 0 until barCount) {
                        val barH = size.height * heightFactors[i]
                        val topY = size.height - barH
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

            // Slot 3: Yapıştır / Temizle Hedefi
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(ObsidianRadius.ShapeArtwork14)
                    .background(ObsidianColors.SurfaceContainerLow.copy(alpha = 0.65f))
                    .border(1.dp, ObsidianColors.SubtleWhite06, ObsidianRadius.ShapeArtwork14)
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
    Box(
        modifier = Modifier
            .clip(ObsidianRadius.ShapeFullCapsule)
            .background(color)
            .pointerInput(label) {
                detectTapGestures(onTap = { onClick() })
            }
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            style = ObsidianTypography.LabelSm
        )
    }
}
