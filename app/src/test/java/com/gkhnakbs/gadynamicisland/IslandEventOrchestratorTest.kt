package com.gkhnakbs.gadynamicisland

import android.media.AudioManager
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.HardwareTelemetryManager
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchTelemetryState
import com.gkhnakbs.gadynamicisland.core.ui.island.media.AlbumArtPaletteCache
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandTransitionKinematics
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandEventOrchestratorTest {

    @Test
    fun `initial state is Hidden with ZERO_HIDDEN profile`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orchestrator.uiState.value.windowProfile)
    }

    @Test
    fun `single active payload produces Compact state`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)

        val state = orchestrator.uiState.value
        assertTrue(state is IslandUiState.Compact)
        assertEquals(media, (state as IslandUiState.Compact).payload)
        assertEquals(WindowBoundsProfile.COMPACT_PILL, state.windowProfile)
    }

    @Test
    fun `two active payloads produce Split state ordered by priority weight`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        val nav = IslandPayload.Navigation(id = "n1", maneuverDistance = "200 m", instruction = "Turn right")

        orchestrator.updateMedia(media)
        orchestrator.updateNavigation(nav)

        val state = orchestrator.uiState.value
        assertTrue(state is IslandUiState.Split)
        val split = state as IslandUiState.Split
        // Navigation (75) > Media (35)
        assertEquals(nav, split.primary)
        assertEquals(media, split.secondary)
        assertEquals(WindowBoundsProfile.SPLIT_METABALL, split.windowProfile)

        // Swap order
        orchestrator.swapSplitOrder()
        val swapped = orchestrator.uiState.value as IslandUiState.Split
        assertEquals(media, swapped.primary)
        assertEquals(nav, swapped.secondary)
    }

    @Test
    fun `collapseToCompact ignores calls when not Expanded`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)

        orchestrator.collapseToCompact()
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.uiState.value.windowProfile)
    }

    @Test
    fun `transition from Split to Compact holds SPLIT_METABALL bounds for merge animation`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        val nav = IslandPayload.Navigation(id = "n1", maneuverDistance = "200 m", instruction = "Turn right")

        orchestrator.updateMedia(media)
        orchestrator.updateNavigation(nav)
        assertEquals(WindowBoundsProfile.SPLIT_METABALL, orchestrator.uiState.value.windowProfile)
        assertEquals(WindowBoundsProfile.SPLIT_METABALL, orchestrator.windowBoundsProfile.value)

        // Remove second task -> logical state becomes Compact immediately, but bounds hold SPLIT_METABALL
        orchestrator.updateNavigation(null)
        val stateAfterRemoval = orchestrator.uiState.value
        assertTrue(stateAfterRemoval is IslandUiState.Compact)
        assertEquals(WindowBoundsProfile.SPLIT_METABALL, stateAfterRemoval.windowProfile)
        assertEquals(WindowBoundsProfile.SPLIT_METABALL, orchestrator.windowBoundsProfile.value)
    }

    @Test
    fun `transition from Compact or Expanded to Hidden holds previous windowBoundsProfile for exit animation`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.windowBoundsProfile.value)

        // Clear all -> logical uiState is Hidden immediately so UI starts horizontal shrink,
        // while windowBoundsProfile holds COMPACT_PILL until shrink completes
        orchestrator.clearAll()
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.windowBoundsProfile.value)

        // After hold delay expires, windowBoundsProfile MUST release to ZERO_HIDDEN (and not get stuck)
        val deadlineHidden = System.currentTimeMillis() + IslandEventOrchestrator.COLLAPSE_WINDOW_HOLD_DELAY_MS + 1000L
        while (orchestrator.windowBoundsProfile.value != WindowBoundsProfile.ZERO_HIDDEN &&
            System.currentTimeMillis() < deadlineHidden
        ) {
            Thread.sleep(25L)
        }
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orchestrator.windowBoundsProfile.value)
    }

    @Test
    fun `collapsing from Expanded to Compact releases EXPANDED_CARD bounds after hold delay`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)
        orchestrator.expandPayload("m1")
        assertEquals(WindowBoundsProfile.EXPANDED_CARD, orchestrator.windowBoundsProfile.value)

        orchestrator.collapseToCompact()
        assertEquals(WindowBoundsProfile.EXPANDED_CARD, orchestrator.windowBoundsProfile.value)

        // After 450ms hold delay, windowBoundsProfile MUST shrink back to COMPACT_PILL so top 20% screen is not blocked
        val deadlineCompact = System.currentTimeMillis() + IslandEventOrchestrator.COLLAPSE_WINDOW_HOLD_DELAY_MS + 1000L
        while (orchestrator.windowBoundsProfile.value != WindowBoundsProfile.COMPACT_PILL &&
            System.currentTimeMillis() < deadlineCompact
        ) {
            Thread.sleep(25L)
        }
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.windowBoundsProfile.value)
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.uiState.value.windowProfile)
    }

    @Test
    fun `system force hidden bypasses bounds hold and immediately sets ZERO_HIDDEN`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val media = IslandPayload.Media(id = "m1", trackTitle = "Song", artistName = "Artist")
        orchestrator.updateMedia(media)
        assertEquals(WindowBoundsProfile.COMPACT_PILL, orchestrator.windowBoundsProfile.value)

        orchestrator.setSystemForceHidden(true)
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertEquals(WindowBoundsProfile.ZERO_HIDDEN, orchestrator.windowBoundsProfile.value)
    }

    @Test
    fun `IslandServiceBridge clamps and resets calibration offsets`() {
        IslandServiceBridge.updateOffsetsPx(offsetX = 120, offsetY = -80)
        assertEquals(50, IslandServiceBridge.offsetXFlow.value)
        assertEquals(-30, IslandServiceBridge.offsetYFlow.value)

        IslandServiceBridge.resetOffsets()
        assertEquals(0, IslandServiceBridge.offsetXFlow.value)
        assertEquals(0, IslandServiceBridge.offsetYFlow.value)
    }

    @Test
    fun `RichNotificationParser extracts Google Maps distance instruction and ETA`() {
        val parser = RichNotificationParser()
        val nav = parser.parseNavigationPayload(
            id = "maps_1",
            title = "250 m - Atatürk Blv.",
            body = "Sağa dönün",
            subText = "14 dk • 19:45 varış",
            shortCriticalText = ""
        )
        assertEquals("250 m", nav.maneuverDistance)
        assertEquals("Sağa dönün", nav.instruction)
        assertEquals("14 dk", nav.etaText)
        assertEquals("19:45", nav.arrivalTime)

        val fullNav = parser.parseNavigationPayload(
            id = "maps_2",
            title = "110 m - İnönü Cd.",
            body = "Sola dönün",
            subText = "12 dk • 8,4 km • 20:35 varış",
            shortCriticalText = ""
        )
        assertEquals("110 m", fullNav.maneuverDistance)
        assertEquals("Sola dönün", fullNav.instruction)
        assertEquals("12 dk", fullNav.etaText)
        assertEquals("8,4 km", fullNav.remainingDistance)
        assertEquals("20:35", fullNav.arrivalTime)
    }

    @Test
    fun `RichNotificationParser semantic stage engine maps Turkish delivery states`() {
        val parser = RichNotificationParser()
        assertEquals(0.25f, parser.inferSemanticDeliveryProgress("Sipariş alındı"), 0.001f)
        assertEquals(0.50f, parser.inferSemanticDeliveryProgress("Siparişiniz hazırlanıyor"), 0.001f)
        assertEquals(0.75f, parser.inferSemanticDeliveryProgress("Kurye yolda, adresinize geliyor"), 0.001f)
        assertEquals(0.95f, parser.inferSemanticDeliveryProgress("Kurye kapıda"), 0.001f)
    }

    @Test
    fun `RichNotificationParser extracts OTP codes accurately across all Turkish and English keywords`() {
        val parser = RichNotificationParser()

        // 1. "verification" & "code" (including uppercase 'I' in Turkish locale)
        assertEquals(
            "591024",
            parser.extractOtpCodeIfPresent("Google", "G-591024 is your Google VERIFICATION CODE.")
        )
        assertEquals(
            "738291",
            parser.extractOtpCodeIfPresent("Steam", "Your login code is 738291")
        )

        // 2. "parola"
        assertEquals(
            "918273",
            parser.extractOtpCodeIfPresent("e-Devlet", "Tek kullanımlık giriş parolanız 918273 olarak oluşturulmuştur.")
        )

        // 3. "şifre" & "sifre" (with date, currency amount, card last 4 digits, 4-digit sender shortcode, and B002 suffix)
        assertEquals(
            "839204",
            parser.extractOtpCodeIfPresent(
                "3340",
                "Sonu 4512 ile biten kartınızla 08.11.2026 tarihinde 1500 TL harcama için 3D Secure şifreniz: 839204. B002"
            )
        )
        assertEquals(
            "604129",
            parser.extractOtpCodeIfPresent("Garanti BBVA", "Mobil giris icin tek kullanimlik sifre: 604129")
        )

        // 4. "otp"
        assertEquals(
            "4491",
            parser.extractOtpCodeIfPresent("Bank", "Use OTP 4491 to authorize your transaction.")
        )

        // 5. "kod" (with hyphenated format 482-910 cleaned to 482910)
        assertEquals(
            "482910",
            parser.extractOtpCodeIfPresent("WhatsApp", "WhatsApp kodunuz: 482-910. Bu kodu kimseyle paylaşmayın.")
        )

        // 6. Negative cases: discount/promo codes or normal messages without OTP keywords
        assertEquals(
            null,
            parser.extractOtpCodeIfPresent("Trendyol", "Sepette 2500 TL üzeri alışverişte 1000 TL indirim kodu fırsatını kaçırma!")
        )
        assertEquals(
            null,
            parser.extractOtpCodeIfPresent("Ahmet", "Yarın saat 1430 gibi buluşalım mı?")
        )

        // 7. Sender label resolution for Compact OTP left slot
        assertEquals(
            "Garanti BBVA",
            parser.resolveMessageSenderLabel(
                title = "Garanti BBVA",
                appLabel = "Mesajlar"
            )
        )
        assertEquals(
            "GARANTI",
            parser.resolveMessageSenderLabel(
                title = "Mesajlar",
                messagingSender = "GARANTI",
                appLabel = "Mesajlar"
            )
        )
        assertEquals(
            "Garanti BBVA",
            com.gkhnakbs.gadynamicisland.core.ui.island.ui.extractCompactSenderLabel("Garanti BBVA • SMS")
        )
        val otpAlert = IslandPayload.TransientSystemAlert(
            id = "otp_1",
            title = "Garanti BBVA",
            subtitle = "Doğrulama Kodu • Dokunarak kopyala",
            badgeText = "482910",
            copyableText = "482910"
        )
        assertTrue(com.gkhnakbs.gadynamicisland.core.ui.island.ui.usesWideCompactWidth(otpAlert))
    }

    @Test
    fun `RichNotificationParser classifies incoming vs ongoing calls and call actions accurately`() {
        val parser = RichNotificationParser()

        // Action label classification (Turkish & English, case-insensitive)
        assertTrue(parser.isAcceptAction("Yanıtla"))
        assertTrue(parser.isAcceptAction("YANITLA"))
        assertTrue(parser.isAcceptAction("Cevapla"))
        assertTrue(parser.isAcceptAction("Kabul Et"))
        assertTrue(parser.isAcceptAction("Answer"))
        assertTrue(parser.isAcceptAction("Accept"))

        assertTrue(parser.isDeclineAction("Reddet"))
        assertTrue(parser.isDeclineAction("Kapat"))
        assertTrue(parser.isDeclineAction("Sonlandır"))
        assertTrue(parser.isDeclineAction("Decline"))
        assertTrue(parser.isDeclineAction("Hang up"))

        assertTrue(parser.isReplyAction("Mesaj gönder"))
        assertTrue(parser.isReplyAction("Reply"))

        // Incoming (unanswered) call -> isOngoing = false, no mock duration
        val isIncomingOngoing = parser.inferIsOngoingCall(
            callType = 1, // CALL_TYPE_INCOMING
            hasExplicitAnswer = true,
            showChronometer = false,
            body = "Gelen arama",
            subText = ""
        )
        assertEquals(false, isIncomingOngoing)
        assertEquals(
            "Gelen arama",
            parser.resolveCallStatusText(isOngoing = false, body = "Gelen arama", subText = "")
        )
        assertEquals(
            "Gelen Arama • Çalıyor...",
            parser.resolveCallStatusText(isOngoing = false, body = "", subText = "")
        )

        // Ongoing (answered) call -> isOngoing = true
        val isActiveOngoing = parser.inferIsOngoingCall(
            callType = 2, // CALL_TYPE_ONGOING
            hasExplicitAnswer = false,
            showChronometer = true,
            body = "01:15",
            subText = ""
        )
        assertEquals(true, isActiveOngoing)
        assertEquals(
            "Görüşme Aktif",
            parser.resolveCallStatusText(isOngoing = true, body = "01:15", subText = "")
        )

        // Ringing call with showChronometer=true or device not off-hook must NOT be treated as ongoing
        assertEquals(
            false,
            parser.inferIsOngoingCall(
                callType = -1,
                hasExplicitAnswer = false,
                showChronometer = true,
                body = "00:02",
                subText = "",
                isDeviceInActiveCall = false
            )
        )
        assertEquals(
            false,
            parser.inferIsOngoingCall(
                callType = -1,
                hasExplicitAnswer = false,
                showChronometer = true,
                body = "Gelen arama",
                subText = "",
                isDeviceInActiveCall = true
            )
        )

        // Compact caller label extraction ("Ahmet Yılmaz" -> "Ahmet", phone number preserved)
        assertEquals("Ahmet", com.gkhnakbs.gadynamicisland.core.ui.island.ui.extractCompactCallerLabel("Ahmet Yılmaz"))
        assertEquals("05462849163", com.gkhnakbs.gadynamicisland.core.ui.island.ui.extractCompactCallerLabel("05462849163"))

        // Answering a call transitions IslandUiState from Expanded to Compact with live duration timer
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val ringingCall = IslandPayload.IncomingCall(
            id = "call_1",
            callerName = "Ahmet Yılmaz",
            appName = "Telefon",
            isOngoing = false,
            autoExpandOnArrival = true
        )
        orchestrator.updateCall(ringingCall)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)

        // Minimizing a ringing call keeps isOngoing = false in Compact mode
        orchestrator.collapseToCompact()
        val compactRingingState = orchestrator.uiState.value as IslandUiState.Compact
        assertEquals(false, (compactRingingState.payload as IslandPayload.IncomingCall).isOngoing)

        // Ending the call and receiving a new ringing call with the same ID must auto-expand again
        orchestrator.updateCall(null)
        orchestrator.updateCall(ringingCall)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)

        val answeredCall = ringingCall.copy(
            isOngoing = true,
            callStartEpochMillis = 1000L,
            autoExpandOnArrival = false
        )
        orchestrator.updateCall(answeredCall)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)

        // Outgoing dialing call -> isOngoing = true, autoExpandOnArrival = false, dialing = true (no timer yet)
        assertEquals(
            true,
            parser.inferIsOngoingCall(
                callType = 2, // CALL_TYPE_ONGOING
                hasExplicitAnswer = false,
                showChronometer = false,
                body = "Çalıyor...",
                subText = "",
                isDeviceInActiveCall = true,
                isDeviceRinging = false
            )
        )
        assertEquals(
            true,
            parser.isOutgoingDialingCall(
                callType = 2,
                hasExplicitAnswer = false,
                showChronometer = false,
                body = "Aranıyor...",
                subText = "",
                isDeviceRinging = false
            )
        )
        // Outgoing call connected -> showChronometer = true and no dialing keyword -> dialing = false (timer starts)
        assertEquals(
            false,
            parser.isOutgoingDialingCall(
                callType = 2,
                hasExplicitAnswer = false,
                showChronometer = true,
                body = "00:01",
                subText = "",
                isDeviceRinging = false
            )
        )
        // Outgoing dialing call stays Compact (never auto-expands) even when connected
        val outgoingOrchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val outgoingDialing = IslandPayload.IncomingCall(
            id = "call_out",
            callerName = "Mehmet Demir",
            appName = "Telefon",
            statusText = "Aranıyor...",
            isOngoing = true,
            callStartEpochMillis = 0L,
            autoExpandOnArrival = false
        )
        outgoingOrchestrator.updateCall(outgoingDialing)
        assertTrue(outgoingOrchestrator.uiState.value is IslandUiState.Compact)
        outgoingOrchestrator.updateCall(
            outgoingDialing.copy(statusText = "Görüşme Aktif", callStartEpochMillis = 5000L)
        )
        assertTrue(outgoingOrchestrator.uiState.value is IslandUiState.Compact)

        // Incoming ringing device MUST force isOngoing = false even if notification reports CALL_TYPE_ONGOING
        assertEquals(
            false,
            parser.inferIsOngoingCall(
                callType = 2,
                hasExplicitAnswer = false,
                showChronometer = true,
                body = "00:01",
                subText = "",
                isDeviceInActiveCall = false,
                isDeviceRinging = true
            )
        )
    }

    @Test
    fun `HardwareTelemetryManager builds distinct ringer mode alerts for silent vibrate and normal`() {
        val silent = HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_SILENT)
        assertEquals("hw_ringer_silent", silent.id)
        assertEquals("Sessiz Mod", silent.title)
        assertEquals("Sessiz", silent.badgeText)
        assertEquals(ObsidianColors.AccentCoral, silent.accentColor)

        val vibrate = HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_VIBRATE)
        assertEquals("hw_ringer_vibrate", vibrate.id)
        assertEquals("Titreşim Modu", vibrate.title)
        assertEquals("Titreşim", vibrate.badgeText)
        assertEquals(ObsidianColors.AccentAmber, vibrate.accentColor)

        val normal = HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_NORMAL)
        assertEquals("hw_ringer_normal", normal.id)
        assertEquals("Sesli Mod", normal.title)
        assertEquals("Sesli", normal.badgeText)
        assertEquals(ObsidianColors.AccentEmerald, normal.accentColor)
    }

    @Test
    fun `MediaTimelineAnchor extrapolates position without polling and clamps at duration`() {
        val anchor = MediaTimelineAnchor(
            anchorPositionMs = 30_000L,
            anchorElapsedRealtimeMs = 100_000L,
            durationMs = 100_000L,
            playbackSpeed = 1.0f,
            isPlaying = true
        )

        // 15 seconds later -> 45,000ms (0.45f)
        assertEquals(45_000L, anchor.computeCurrentPositionMs(nowElapsedRealtimeMs = 115_000L))
        assertEquals(0.45f, anchor.computeProgressFraction(nowElapsedRealtimeMs = 115_000L), 0.001f)

        // Clamped at durationMs (100,000ms)
        assertEquals(100_000L, anchor.computeCurrentPositionMs(nowElapsedRealtimeMs = 250_000L))

        // Media payload has no fake lyrics by default
        val media = IslandPayload.Media(id = "m1", trackTitle = "Test", artistName = "Artist")
        assertEquals(null, media.lyricsLine)
    }

    @Test
    fun `IslandServiceBridge dispatchMediaSeekToFraction updates active media position and progress`() {
        val orchestrator = IslandServiceBridge.orchestrator
        orchestrator.clearAll()
        orchestrator.updateMedia(
            IslandPayload.Media(
                id = "m_seek",
                trackTitle = "Track",
                artistName = "Artist",
                durationMs = 200_000L,
                anchorPositionMs = 20_000L,
                progressFraction = 0.10f,
                isPlaying = true
            )
        )

        IslandServiceBridge.dispatchMediaSeekToFraction(0.75f)

        val updated = orchestrator.currentMedia!!
        assertEquals(0.75f, updated.progressFraction, 0.001f)
        assertEquals(150_000L, updated.anchorPositionMs)
        assertEquals(false, updated.isFavorite)

        // Toggle favorite in simulation fallback mode
        IslandServiceBridge.dispatchMediaToggleFavorite()
        assertEquals(true, orchestrator.currentMedia!!.isFavorite)

        var openSourceCalled = false
        var toggleFavoriteCalled = false
        IslandServiceBridge.bindMediaTransportActions(object : com.gkhnakbs.gadynamicisland.core.ui.island.core.MediaTransportActions {
            override fun togglePlayPause() = Unit
            override fun skipToNext() = Unit
            override fun skipToPrevious() = Unit
            override fun seekToFraction(fraction: Float) = Unit
            override fun toggleFavorite() {
                toggleFavoriteCalled = true
            }
            override fun openSourceApp() {
                openSourceCalled = true
            }
        })
        IslandServiceBridge.dispatchMediaToggleFavorite()
        assertTrue(toggleFavoriteCalled)
        IslandServiceBridge.dispatchMediaOpenSourceApp()
        assertTrue(openSourceCalled)
        IslandServiceBridge.bindMediaTransportActions(null)
        orchestrator.clearAll()
    }

    @Test
    fun `AlbumArtPaletteCache clamps dark colors into OLED high contrast luminance range`() {
        val cache = AlbumArtPaletteCache()
        // Very dark blue (R=10, G=20, B=45)
        val darkBlueArgb = (0xFF shl 24) or (10 shl 16) or (20 shl 8) or 45
        val clamped = cache.clampColorForOledContrast(darkBlueArgb)

        val r = (clamped.red * 255f).toInt()
        val g = (clamped.green * 255f).toInt()
        val b = (clamped.blue * 255f).toInt()
        val hsl = FloatArray(3)
        AlbumArtPaletteCache.rgbToHsl(r, g, b, hsl)

        assertTrue("Saturation should be >= 0.55f, was ${hsl[1]}", hsl[1] >= 0.54f)
        assertTrue("Lightness should be in [0.58..0.75], was ${hsl[2]}", hsl[2] in 0.57f..0.76f)
    }

    @Test
    fun `TorchTelemetryState calculates strengthFraction accurately`() {
        val state = TorchTelemetryState(
            cameraId = "0",
            isAvailable = true,
            isEnabled = true,
            currentLevel = 3,
            maxLevel = 5,
            supportsStrengthControl = true
        )
        assertEquals(0.60f, state.strengthFraction, 0.001f)

        val offState = state.copy(isEnabled = false)
        assertEquals(0.0f, offState.strengthFraction, 0.001f)
    }

    @Test
    fun `IslandTransitionKinematics computes horizontal expansion and center-out slot transforms`() {
        // At camera cutout width (32dp), expansion progress is 0f
        assertEquals(
            0f,
            IslandTransitionKinematics.computeHorizontalExpansionProgress(
                currentWidthDp = 32f,
                cutoutWidthDp = 32f,
                compactWidthDp = 172f
            ),
            0.001f
        )

        // At full compact width (172dp), expansion progress is 1f
        assertEquals(
            1f,
            IslandTransitionKinematics.computeHorizontalExpansionProgress(
                currentWidthDp = 172f,
                cutoutWidthDp = 32f,
                compactWidthDp = 172f
            ),
            0.001f
        )

        // Elastic overshoot (e.g. 180dp) produces > 1f progress
        val overshoot = IslandTransitionKinematics.computeHorizontalExpansionProgress(
            currentWidthDp = 180f,
            cutoutWidthDp = 32f,
            compactWidthDp = 172f
        )
        assertTrue("Expected overshoot > 1f but was $overshoot", overshoot > 1.0f)

        // Center-Out slot transform at progress = 0f: left slot shifted right (+maxSlide), right slot shifted left (-maxSlide), scale ~0.58f, alpha = 0f
        val leftStart = IslandTransitionKinematics.computeSlotKinematics(
            expansionProgress = 0f,
            isLeftSlot = true,
            maxSlidePx = 80f
        )
        val rightStart = IslandTransitionKinematics.computeSlotKinematics(
            expansionProgress = 0f,
            isLeftSlot = false,
            maxSlidePx = 80f
        )
        assertTrue(leftStart.translationXPx > 0f)
        assertTrue(rightStart.translationXPx < 0f)
        assertEquals(0f, leftStart.alpha, 0.001f)
        assertEquals(0.58f, leftStart.scale, 0.001f)

        // At progress = 1f: both slots settle at translationX = 0f, scale = 1f, alpha = 1f
        val leftEnd = IslandTransitionKinematics.computeSlotKinematics(
            expansionProgress = 1f,
            isLeftSlot = true,
            maxSlidePx = 80f
        )
        assertEquals(0f, leftEnd.translationXPx, 0.001f)
        assertEquals(1f, leftEnd.scale, 0.001f)
        assertEquals(1f, leftEnd.alpha, 0.001f)
    }

    @Test
    fun `IslandTransitionKinematics computes liquid droplet merge and detach progress`() {
        // Fully merged inside primary pill -> progress = 0f, icon alpha = 0f
        assertEquals(0f, IslandTransitionKinematics.computeDropletDetachFraction(IslandTransitionKinematics.SPLIT_MERGED_GAP_DP), 0.001f)
        assertEquals(0f, IslandTransitionKinematics.computeDropletContentAlpha(IslandTransitionKinematics.SPLIT_MERGED_GAP_DP), 0.001f)

        // Fully detached (8dp spec gap) -> progress = 1f, icon alpha = 1f, scale = 1f
        assertEquals(1f, IslandTransitionKinematics.computeDropletDetachFraction(IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP), 0.001f)
        assertEquals(1f, IslandTransitionKinematics.computeDropletContentAlpha(IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP), 0.001f)
        assertEquals(1f, IslandTransitionKinematics.computeDropletContentScale(IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP), 0.001f)
    }
}
