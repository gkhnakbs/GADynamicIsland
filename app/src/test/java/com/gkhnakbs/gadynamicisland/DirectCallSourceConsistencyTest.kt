package com.gkhnakbs.gadynamicisland

import android.app.Notification
import android.telephony.TelephonyManager
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallArbiterDecision
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallContactInfo
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallContactLookupResolver
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.DirectCallSessionArbiter
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.extractCompactCallerLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectCallSourceConsistencyTest {

    @Test
    fun `incoming call captured directly from Telephony preserves number across duplicate null broadcast and enriches with contact`() {
        val arbiter = DirectCallSessionArbiter()

        // 1. İlk PHONE_STATE yayını numaralı gelir -> bildirim beklemeden gelen arama başlar
        val firstDecision = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905321234567",
            defaultDialerAppLabel = "Telefon",
            nowEpochMillis = 10_000L,
            nowRealtimeMs = 1_000L
        )
        assertTrue(firstDecision is CallArbiterDecision.PublishCall)
        val firstCall = (firstDecision as CallArbiterDecision.PublishCall).payload
        assertFalse(firstCall.isOngoing)
        assertFalse(firstCall.isOutgoing)
        assertTrue(firstCall.autoExpandOnArrival)
        assertEquals("+90 532 123 45 67", firstCall.callerName)

        // 2. Android 9+ ikinci PHONE_STATE yayını null numarayla gelir -> mevcut numara ve ID korunur
        val duplicateNullDecision = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = null,
            defaultDialerAppLabel = "Telefon",
            nowEpochMillis = 10_050L,
            nowRealtimeMs = 1_050L
        )
        val duplicateCall = (duplicateNullDecision as CallArbiterDecision.PublishCall).payload
        assertEquals(firstCall.id, duplicateCall.id)
        assertEquals("+90 532 123 45 67", duplicateCall.callerName)

        // 3. Rehber sorgusu kişi adını çözdüğünde aynı oturum ID'si ile kişi adı gösterilir
        val contactDecision = arbiter.onContactResolved(
            rawPhoneNumber = "0532 123 45 67",
            contactInfo = CallContactInfo(displayName = "Ayşe Yılmaz", avatar = null)
        )
        val contactCall = (contactDecision as CallArbiterDecision.PublishCall).payload
        assertEquals(firstCall.id, contactCall.id)
        assertEquals("Ayşe Yılmaz", contactCall.callerName)
    }

    @Test
    fun `dialer notification posted after direct telephony keeps stable id and generic title does not overwrite contact name`() {
        val arbiter = DirectCallSessionArbiter()

        val initialDecision = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "05321234567",
            nowEpochMillis = 10_000L,
            nowRealtimeMs = 1_000L
        ) as CallArbiterDecision.PublishCall
        val initialId = initialDecision.payload.id

        arbiter.onContactResolved(
            rawPhoneNumber = "05321234567",
            contactInfo = CallContactInfo(displayName = "Mehmet Demir")
        )

        val dialerNotif = IslandPayload.IncomingCall(
            id = "0|com.samsung.android.incallui|100|null|10001",
            callerName = "Gelen Arama",
            appName = "Telefon",
            statusText = "Mobil arama",
            isOngoing = false,
            notificationKey = "0|com.samsung.android.incallui|100|null|10001"
        )
        val mergedDecision = arbiter.onNotificationPosted(
            notificationKey = "0|com.samsung.android.incallui|100|null|10001",
            packageName = "com.samsung.android.incallui",
            parsed = dialerNotif,
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 10_200L,
            nowRealtimeMs = 1_200L
        ) as CallArbiterDecision.PublishCall

        assertEquals(initialId, mergedDecision.payload.id)
        assertEquals("Mehmet Demir", mergedDecision.payload.callerName)
        assertEquals("Mobil arama", mergedDecision.payload.statusText)
        assertEquals("0|com.samsung.android.incallui|100|null|10001", mergedDecision.payload.notificationKey)
    }

    @Test
    fun `outgoing cellular call starts directly from OFFHOOK without notification and begins timer when answered`() {
        val arbiter = DirectCallSessionArbiter()
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        // Tam ekran Dialer içinden arama başlatıldığında doğrudan IDLE -> OFFHOOK gelir
        val dialingDecision = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "05559876543",
            defaultDialerAppLabel = "Telefon",
            nowEpochMillis = 20_000L,
            nowRealtimeMs = 2_000L
        ) as CallArbiterDecision.PublishCall

        val dialingCall = dialingDecision.payload
        assertTrue(dialingCall.isOutgoing)
        assertTrue(dialingCall.isOngoing)
        assertFalse(dialingCall.autoExpandOnArrival)
        assertEquals(0L, dialingCall.callStartEpochMillis)
        assertEquals("0555 987 65 43", dialingCall.callerName)
        assertEquals("Aranıyor...", dialingCall.statusText)

        orchestrator.updateCall(dialingCall)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)

        // Karşı taraf aramayı açtığında Dialer kronometreli bildirimi günceller -> süre sayacı başlar
        val connectedNotif = IslandPayload.IncomingCall(
            id = "dialer_notif_key",
            callerName = "05559876543",
            appName = "Telefon",
            statusText = "Görüşme Aktif",
            isOngoing = true,
            callStartEpochMillis = 25_000L,
            isOutgoing = false,
            autoExpandOnArrival = false
        )
        val connectedDecision = arbiter.onNotificationPosted(
            notificationKey = "dialer_notif_key",
            packageName = "com.google.android.dialer",
            parsed = connectedNotif,
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 25_000L,
            nowRealtimeMs = 7_000L
        ) as CallArbiterDecision.PublishCall

        assertEquals(dialingCall.id, connectedDecision.payload.id)
        assertEquals(25_000L, connectedDecision.payload.callStartEpochMillis)
        assertEquals("Görüşme Aktif", connectedDecision.payload.statusText)
    }

    @Test
    fun `answering incoming call collapses immediately on OFFHOOK and survives Samsung incoming notification removal`() {
        val arbiter = DirectCallSessionArbiter()
        val notifKey = "0|com.samsung.android.incallui|1|null|1001"

        arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905321112233",
            nowEpochMillis = 30_000L,
            nowRealtimeMs = 3_000L
        )
        arbiter.onNotificationPosted(
            notificationKey = notifKey,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = notifKey,
                callerName = "Ali Kaya",
                appName = "Telefon",
                isOngoing = false
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 30_100L,
            nowRealtimeMs = 3_100L
        )

        // Kullanıcı aramayı açtığında Telephony OFFHOOK olur -> hemen kompakt aktif görüşmeye küçülür
        val offhookDecision = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = null,
            nowEpochMillis = 32_000L,
            nowRealtimeMs = 5_000L
        ) as CallArbiterDecision.PublishCall

        assertTrue(offhookDecision.shouldCollapseToCompact)
        assertTrue(offhookDecision.payload.isOngoing)
        assertFalse(offhookDecision.payload.isOutgoing)
        assertEquals(32_000L, offhookDecision.payload.callStartEpochMillis)
        assertEquals("Görüşme Aktif", offhookDecision.payload.statusText)

        // Samsung One UI Incoming bildirimini sildiğinde aktif hücresel oturum korunur
        val removalDecision = arbiter.onNotificationRemoved(
            notificationKey = notifKey,
            isSystemOffHook = false
        )
        assertEquals(CallArbiterDecision.NoChange, removalDecision)
    }

    @Test
    fun `IDLE clears cellular call while initial IDLE never clears active VoIP call or demo card`() {
        val arbiter = DirectCallSessionArbiter()

        // Başlangıç IDLE sinyali demo kartı veya boş durumu bozmaz
        assertEquals(
            CallArbiterDecision.NoChange,
            arbiter.onTelephonyStateChanged(
                callState = TelephonyManager.CALL_STATE_IDLE,
                rawPhoneNumber = null,
                nowEpochMillis = 1_000L,
                nowRealtimeMs = 1_000L,
                isInitialRegistration = true
            )
        )

        // Aktif WhatsApp VoIP araması varken TelephonyCallback ilk kayıt IDLE gönderirse VoIP silinmez
        val voipKey = "0|com.whatsapp|99|null|10100"
        val voipCall = IslandPayload.IncomingCall(
            id = voipKey,
            callerName = "Zeynep",
            appName = "WhatsApp",
            isOngoing = true,
            callStartEpochMillis = 5_000L,
            autoExpandOnArrival = false
        )
        val voipDecision = arbiter.onNotificationPosted(
            notificationKey = voipKey,
            packageName = "com.whatsapp",
            parsed = voipCall,
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 5_000L,
            nowRealtimeMs = 2_000L
        )
        assertTrue(voipDecision is CallArbiterDecision.PublishCall)
        assertEquals(
            CallArbiterDecision.NoChange,
            arbiter.onTelephonyStateChanged(
                callState = TelephonyManager.CALL_STATE_IDLE,
                rawPhoneNumber = null,
                nowEpochMillis = 5_100L,
                nowRealtimeMs = 2_100L,
                isInitialRegistration = true
            )
        )

        // Araya hücresel arama girip sonlandığında IDLE tekrar VoIP aramasına veya ClearCall'a döner
        arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "05321234567",
            nowEpochMillis = 6_000L,
            nowRealtimeMs = 3_000L
        )
        val endCellularReturnVoip = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_IDLE,
            rawPhoneNumber = null,
            nowEpochMillis = 8_000L,
            nowRealtimeMs = 5_000L
        ) as CallArbiterDecision.PublishCall
        assertEquals(voipKey, endCellularReturnVoip.payload.id)

        val endVoip = arbiter.onNotificationRemoved(voipKey, isSystemOffHook = false)
        assertEquals(CallArbiterDecision.ClearCall, endVoip)
    }

    @Test
    fun `local end call suppresses delayed notification bounces during 1800ms window`() {
        val arbiter = DirectCallSessionArbiter()
        val notifKey = "0|com.google.android.dialer|5|null|100"

        arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "05321234567",
            nowEpochMillis = 10_000L,
            nowRealtimeMs = 1_000L
        )
        arbiter.onLocalEndCallDispatched(nowRealtimeMs = 1_200L)

        // 500ms sonra gelen gecikmeli bildirim ve aynı RINGING yayını hayalet kart açmaz
        val bounceNotif = arbiter.onNotificationPosted(
            notificationKey = notifKey,
            packageName = "com.google.android.dialer",
            parsed = IslandPayload.IncomingCall(
                id = notifKey,
                callerName = "05321234567",
                appName = "Telefon",
                isOngoing = false
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 10_700L,
            nowRealtimeMs = 1_700L
        )
        assertEquals(CallArbiterDecision.NoChange, bounceNotif)

        val bounceTelephony = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "05321234567",
            nowEpochMillis = 10_800L,
            nowRealtimeMs = 1_800L
        )
        assertEquals(CallArbiterDecision.NoChange, bounceTelephony)

        // Bastırma penceresi (1800ms) geçtikten sonra yeni gelen arama normal şekilde açılır
        val nextCall = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "05329998877",
            nowEpochMillis = 13_000L,
            nowRealtimeMs = 4_000L
        )
        assertTrue(nextCall is CallArbiterDecision.PublishCall)
    }

    @Test
    fun `hardware communication speaker change updates active call state and ignores demo payloads`() {
        IslandServiceBridge.resetCallArbiterForTest()
        val orchestrator = IslandServiceBridge.orchestrator
        orchestrator.clearAll()

        // Demo kartı aktifken donanım ses cihazı değişikliği demo kartına dokunmaz
        val demoCall = IslandPayload.IncomingCall(
            id = "spec_call_card",
            callerName = "Ahmet Yılmaz",
            appName = "Telefon",
            isOngoing = true,
            isSpeakerphoneOn = false,
            callStartEpochMillis = 1_000L
        )
        orchestrator.updateCall(demoCall)
        IslandServiceBridge.onHardwareCommunicationSpeakerChanged(isSpeakerActive = true)
        assertFalse(orchestrator.currentCall!!.isSpeakerphoneOn)
        orchestrator.clearAll()

        // Gerçek aktif oturumda donanım hoparlör açılıp kapandığında hakem senkronize eder
        val arbiter = DirectCallSessionArbiter()
        arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "05321234567",
            nowEpochMillis = 5_000L,
            nowRealtimeMs = 1_000L
        )
        val speakerOn = arbiter.onSpeakerphoneStateChanged(true) as CallArbiterDecision.PublishCall
        assertTrue(speakerOn.payload.isSpeakerphoneOn)
        assertEquals("Hoparlör Açık", speakerOn.payload.statusText)

        val speakerOff = arbiter.onSpeakerphoneStateChanged(false) as CallArbiterDecision.PublishCall
        assertFalse(speakerOff.payload.isSpeakerphoneOn)
        assertEquals("Aranıyor...", speakerOff.payload.statusText)
    }

    @Test
    fun `phone number formatter missed call filter and compact caller label work accurately`() {
        assertEquals(
            "+90 532 123 45 67",
            CallContactLookupResolver.formatPhoneNumberForDisplay("+905321234567")
        )
        assertEquals(
            "0532 123 45 67",
            CallContactLookupResolver.formatPhoneNumberForDisplay("05321234567")
        )
        assertEquals(
            "0532 123 45 67",
            CallContactLookupResolver.formatPhoneNumberForDisplay("5321234567")
        )
        assertEquals(
            "444 03 33",
            CallContactLookupResolver.formatPhoneNumberForDisplay("4440333")
        )
        assertEquals(
            "GARANTI",
            CallContactLookupResolver.formatPhoneNumberForDisplay("GARANTI")
        )

        assertEquals("Arama", extractCompactCallerLabel("Gelen Arama"))
        assertEquals("Arama", extractCompactCallerLabel("Giden Arama"))
        assertEquals("(0532) 123 45 67", extractCompactCallerLabel("(0532) 123 45 67"))
        assertEquals("+90 532 123 45 67", extractCompactCallerLabel("+90 532 123 45 67"))

        val parser = RichNotificationParser()
        assertTrue(
            parser.isMissedCallHistoryNotification(
                notificationFlags = Notification.FLAG_AUTO_CANCEL,
                callType = -1,
                title = "Cevapsız arama",
                body = "Ahmet Yılmaz",
                subText = "",
                isDeviceRinging = false,
                isDeviceInActiveCall = false
            )
        )
        assertFalse(
            parser.isMissedCallHistoryNotification(
                notificationFlags = Notification.FLAG_ONGOING_EVENT,
                callType = Notification.CallStyle.CALL_TYPE_ONGOING,
                title = "Görüşme Aktif",
                body = "00:12",
                subText = "",
                isDeviceRinging = false,
                isDeviceInActiveCall = true
            )
        )
    }
}
