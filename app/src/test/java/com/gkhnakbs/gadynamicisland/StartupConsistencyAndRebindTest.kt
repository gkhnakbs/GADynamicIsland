package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupConsistencyAndRebindTest {

    @Test
    fun `resolveServiceConnectionState distinguishes permission required connecting and connected`() {
        assertEquals(
            IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED,
            IslandServiceBridge.resolveServiceConnectionState(
                hasPermissionInSettings = false,
                isLiveConnected = false
            )
        )
        assertEquals(
            IslandServiceBridge.ServiceConnectionState.CONNECTING,
            IslandServiceBridge.resolveServiceConnectionState(
                hasPermissionInSettings = true,
                isLiveConnected = false
            )
        )
        assertEquals(
            IslandServiceBridge.ServiceConnectionState.CONNECTED,
            IslandServiceBridge.resolveServiceConnectionState(
                hasPermissionInSettings = true,
                isLiveConnected = true
            )
        )
        assertEquals(
            IslandServiceBridge.ServiceConnectionState.CONNECTED,
            IslandServiceBridge.resolveServiceConnectionState(
                hasPermissionInSettings = false,
                isLiveConnected = true
            )
        )
    }

    @Test
    fun `shouldRequestNotificationListenerRebind enforces cooldown force and connection gates`() {
        IslandServiceBridge.resetRebindStateForTest()

        // İzin yoksa hiçbir koşulda rebind isteme
        assertFalse(
            IslandServiceBridge.shouldRequestNotificationListenerRebind(
                hasPermissionInSettings = false,
                isLiveConnected = false,
                force = true,
                nowRealtimeMs = 1_000L
            )
        )

        // Servis zaten canlı bağlıysa rebind isteme
        assertFalse(
            IslandServiceBridge.shouldRequestNotificationListenerRebind(
                hasPermissionInSettings = true,
                isLiveConnected = true,
                force = true,
                nowRealtimeMs = 1_000L
            )
        )

        // İlk deneme izin var ve bağlı değil -> kabul edilir
        assertTrue(
            IslandServiceBridge.shouldRequestNotificationListenerRebind(
                hasPermissionInSettings = true,
                isLiveConnected = false,
                force = false,
                nowRealtimeMs = 1_000L
            )
        )

        // Cooldown (1500ms) içinde force = false engellenir
        assertFalse(
            IslandServiceBridge.shouldRequestNotificationListenerRebind(
                hasPermissionInSettings = true,
                isLiveConnected = false,
                force = false,
                nowRealtimeMs = 1_800L
            )
        )

        // Cooldown içinde force = true geçer
        assertTrue(
            IslandServiceBridge.shouldRequestNotificationListenerRebind(
                hasPermissionInSettings = true,
                isLiveConnected = false,
                force = true,
                nowRealtimeMs = 1_800L
            )
        )

        // Cooldown süresi dolduktan sonra normal çağrı yeniden kabul edilir
        assertTrue(
            IslandServiceBridge.shouldRequestNotificationListenerRebind(
                hasPermissionInSettings = true,
                isLiveConnected = false,
                force = false,
                nowRealtimeMs = 1_800L + IslandServiceBridge.REBIND_COOLDOWN_MS
            )
        )
    }

    @Test
    fun `clearDemoPayloads removes all demo alerts and demo expanded state while preserving real payloads`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        // 1. Tüm demo ön eklerini doğrula ve temizlendiğini gör
        val demoPrefixes = listOf(
            "spec_media_card",
            "state01_media",
            "chat_reply_1",
            "ocr_extract_2",
            "screenshot_share_3",
            "meet_join_4",
            "buds_alert_5",
            "ringer_alert_6",
            "nfc_alert_7"
        )
        for (demoId in demoPrefixes) {
            assertTrue("Expected demo id: $demoId", orchestrator.isDemoPayloadId(demoId))
            orchestrator.postTransientAlert(
                IslandPayload.TransientSystemAlert(
                    id = demoId,
                    title = "Demo",
                    subtitle = "Demo",
                    badgeText = "Demo",
                    durationMillis = 5_000L
                )
            )
            orchestrator.expandPayload(demoId)
            orchestrator.clearDemoPayloads()
            assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        }

        // 2. Gerçek çağrı (MIN_cellular_call_1), gerçek medya (expanded) ve gerçek OTP korunur
        val realMedia = IslandPayload.Media(
            id = "media_com.spotify.music",
            trackTitle = "Real Song",
            artistName = "Real Artist"
        )
        orchestrator.updateMedia(realMedia)
        orchestrator.expandPayload(realMedia.id)

        val realOtp = IslandPayload.TransientSystemAlert(
            id = "sms_otp_101",
            title = "GARANTI",
            subtitle = "Doğrulama Kodu",
            badgeText = "482910",
            copyableText = "482910",
            durationMillis = 10_000L
        )
        orchestrator.postTransientAlert(realOtp)

        val realCall = IslandPayload.IncomingCall(
            id = "cellular_call_1",
            callerName = "Ahmet Yılmaz",
            appName = "Telefon",
            isOngoing = true,
            callStartEpochMillis = 12_345L,
            autoExpandOnArrival = false
        )
        orchestrator.updateCall(realCall)
        // Küçültülmüş gerçek çağrı durumu (MIN_cellular_call_1)
        orchestrator.expandPayload(realCall.id)
        orchestrator.collapseToCompact()

        // MainActivity arka plana giderken clearDemoPayloads() çağrılır
        orchestrator.clearDemoPayloads()

        assertEquals(realCall, orchestrator.currentCall)
        assertEquals(realMedia, orchestrator.currentMedia)
        val uiAfterClear = orchestrator.uiState.value
        assertTrue("Expected Compact minimized call, was $uiAfterClear", uiAfterClear is IslandUiState.Compact)
        assertEquals(realCall.id, (uiAfterClear as IslandUiState.Compact).payload.id)

        // Çağrı bitince gerçek genişlemiş medya kartı hâlâ yerinde olmalı
        orchestrator.updateCall(null)
        val afterCallEnded = orchestrator.uiState.value
        assertTrue(
            "Expected real transient or expanded media after call ended, was $afterCallEnded",
            afterCallEnded is IslandUiState.Compact || afterCallEnded is IslandUiState.Expanded
        )

        // Gerçek donanım uyarı kimlikleri demo sanılmamalı
        assertFalse(orchestrator.isDemoPayloadId("hw_bt_buds"))
        assertFalse(orchestrator.isDemoPayloadId("hw_ringer_silent"))
        assertFalse(orchestrator.isDemoPayloadId("hw_charge_1"))
        assertFalse(orchestrator.isDemoPayloadId("sms_otp_999"))
        assertFalse(orchestrator.isDemoPayloadId("MIN_cellular_call_1"))
        assertNotNull(orchestrator.currentMedia)
    }

    @Test
    fun `refreshActiveTransientTimerOnRendererAttach extends early transient alert lifetime`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val alert = IslandPayload.TransientSystemAlert(
            id = "sms_otp_early",
            title = "GARANTI",
            subtitle = "Doğrulama Kodu",
            badgeText = "591024",
            copyableText = "591024",
            durationMillis = 600L
        )
        orchestrator.postTransientAlert(alert)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)

        // İlk 350ms pencere bağlanmasını beklerken geçer, ardından renderer bağlanır ve zamanlayıcıyı tazeler
        Thread.sleep(350L)
        orchestrator.refreshActiveTransientTimerOnRendererAttach()

        // İlk gönderimden 700ms (> 600ms) geçmesine rağmen tazeleme sayesinde hâlâ görünür olmalı
        Thread.sleep(350L)
        val midState = orchestrator.uiState.value
        assertTrue("Alert should remain visible after timer refresh, was $midState", midState is IslandUiState.Compact)

        // Taze sürenin (600ms) dolmasının ardından kendiliğinden kapanmalı
        val deadline = System.currentTimeMillis() + 1200L
        while (orchestrator.uiState.value != IslandUiState.Hidden && System.currentTimeMillis() < deadline) {
            Thread.sleep(25L)
        }
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        assertNull(orchestrator.currentCall)
    }
}
