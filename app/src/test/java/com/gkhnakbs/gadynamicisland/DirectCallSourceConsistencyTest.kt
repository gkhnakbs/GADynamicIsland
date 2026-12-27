package com.gkhnakbs.gadynamicisland

import android.app.Notification
import android.telephony.TelephonyManager
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallArbiterDecision
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallContactInfo
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallContactLookupResolver
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.DirectCallSessionArbiter
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.LocalEndCallResult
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
    fun `Teams multi-key VoIP call clears completely without zombie leak and filters Teams post-call history`() {
        val arbiter = DirectCallSessionArbiter()
        val incomingKey = "0|com.microsoft.teams|10|call_ring|1001"
        val ongoingKey = "0|com.microsoft.teams|11|call_active|1001"

        // 1. Teams gelen arama + aktif arama bildirimleri (iki farklı key)
        val ringDecision = arbiter.onNotificationPosted(
            notificationKey = incomingKey,
            packageName = "com.microsoft.teams",
            parsed = IslandPayload.IncomingCall(
                id = incomingKey,
                callerName = "Ali Veli",
                appName = "Teams",
                isOngoing = false
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 1_000L,
            nowRealtimeMs = 1_000L
        )
        assertTrue(ringDecision is CallArbiterDecision.PublishCall)

        val ongoingDecision = arbiter.onNotificationPosted(
            notificationKey = ongoingKey,
            packageName = "com.microsoft.teams",
            parsed = IslandPayload.IncomingCall(
                id = ongoingKey,
                callerName = "Ali Veli",
                appName = "Teams",
                isOngoing = true,
                callStartEpochMillis = 2_000L
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 2_000L,
            nowRealtimeMs = 2_000L
        )
        assertTrue(ongoingDecision is CallArbiterDecision.PublishCall)

        // 2. İlk incoming key silindiğinde aktif ongoingKey kalmaya devam eder
        val removeIncoming = arbiter.onNotificationRemoved(incomingKey, isSystemOffHook = false)
        assertTrue(removeIncoming is CallArbiterDecision.PublishCall)
        assertEquals(ongoingKey, (removeIncoming as CallArbiterDecision.PublishCall).payload.id)

        // 3. Arama kapandığında ongoingKey silinir -> ClearCall döner (asla incomingKey hayalet olarak dirilmez)
        val removeOngoing = arbiter.onNotificationRemoved(ongoingKey, isSystemOffHook = false)
        assertEquals(CallArbiterDecision.ClearCall, removeOngoing)

        // 4. Reconciliation: bildirim kaldırma olayı kaçırılsa bile canlı listede yoksa temizler
        arbiter.onNotificationPosted(
            notificationKey = ongoingKey,
            packageName = "com.microsoft.teams",
            parsed = IslandPayload.IncomingCall(
                id = ongoingKey,
                callerName = "Ali Veli",
                appName = "Teams",
                isOngoing = true,
                callStartEpochMillis = 5_000L
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 5_000L,
            nowRealtimeMs = 5_000L
        )
        val reconciled = arbiter.reconcileActiveNotificationKeys(
            liveValidCallKeys = emptySet(),
            isCellularIdle = true
        )
        assertEquals(CallArbiterDecision.ClearCall, reconciled)

        // 5. Teams cevapsız/sonlanan arama metinleri ses modu teardown'ında bile (isDeviceInActiveCall = true) elenir
        val parser = RichNotificationParser()
        val teamsPostCallTitles = listOf(
            "Cevapsız sesli arama" to "Ali Veli",
            "Cevapsız görüntülü arama" to "Ali Veli",
            "Missed audio call" to "Ali Veli",
            "Missed video call" to "Ali Veli",
            "Arama sonlandı" to "02:14",
            "Call ended" to "02:14",
            "Başka bir cihazda yanıtlandı" to "Teams"
        )
        for ((title, body) in teamsPostCallTitles) {
            assertTrue(
                "Expected post-call history filter for '$title'",
                parser.isMissedCallHistoryNotification(
                    notificationFlags = Notification.FLAG_AUTO_CANCEL,
                    callType = -1,
                    title = title,
                    body = body,
                    subText = "",
                    isDeviceRinging = false,
                    isDeviceInActiveCall = true
                )
            )
        }
        // Statik özet bildirimi (FLAG_ONGOING_EVENT/CallStyle/aksiyon yok) elenir
        assertTrue(
            parser.isStaticNonLiveCallNotification(
                notificationFlags = Notification.FLAG_AUTO_CANCEL,
                callType = -1,
                hasExplicitCallControls = false,
                hasFullScreenCall = false,
                showChronometer = false,
                isDeviceRinging = false
            )
        )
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

    @Test
    fun `rejecting second incoming call during active cellular call restores first caller identity avatar and timer`() {
        val arbiter = DirectCallSessionArbiter()
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val callANotifKey = "0|com.samsung.android.incallui|100|null|1001"
        val callBNotifKey = "0|com.samsung.android.incallui|101|null|1002"

        // 1. Caller A ile aktif görüşme başlar (RINGING -> OFFHOOK), hoparlör açık, saat 10_000L
        arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905321111111",
            nowEpochMillis = 8_000L,
            nowRealtimeMs = 1_000L
        )
        arbiter.onContactResolved(
            rawPhoneNumber = "+905321111111",
            contactInfo = CallContactInfo(displayName = "Ahmet Yılmaz")
        )
        val answeredA = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = null,
            nowEpochMillis = 10_000L,
            nowRealtimeMs = 3_000L
        ) as CallArbiterDecision.PublishCall
        val callAId = answeredA.payload.id
        orchestrator.updateCall(answeredA.payload)
        if (answeredA.shouldCollapseToCompact) orchestrator.collapseToCompact()

        val speakerA = arbiter.onSpeakerphoneStateChanged(true) as CallArbiterDecision.PublishCall
        orchestrator.updateCall(speakerA.payload)

        arbiter.onNotificationPosted(
            notificationKey = callANotifKey,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = callANotifKey,
                callerName = "Ahmet Yılmaz",
                appName = "Telefon",
                statusText = "Görüşme Aktif",
                isOngoing = true,
                callStartEpochMillis = 10_000L,
                notificationKey = callANotifKey
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 10_100L,
            nowRealtimeMs = 3_100L
        )
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertEquals("Ahmet Yılmaz", orchestrator.currentCall?.callerName)

        // 2. Görüşme sırasında arkadaş B arar (Call Waiting): RINGING + null duplicate + rehber + bildirim
        val waitingRing1 = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905322222222",
            nowEpochMillis = 25_000L,
            nowRealtimeMs = 18_000L
        ) as CallArbiterDecision.PublishCall
        assertFalse(waitingRing1.payload.isOngoing)
        assertTrue(waitingRing1.payload.autoExpandOnArrival)
        assertTrue(waitingRing1.payload.id != callAId)

        val waitingRingNull = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = null,
            nowEpochMillis = 25_050L,
            nowRealtimeMs = 18_050L
        ) as CallArbiterDecision.PublishCall
        assertEquals(waitingRing1.payload.id, waitingRingNull.payload.id)

        val waitingContact = arbiter.onContactResolved(
            rawPhoneNumber = "+905322222222",
            contactInfo = CallContactInfo(displayName = "Mehmet Kaya")
        ) as CallArbiterDecision.PublishCall
        assertEquals("Mehmet Kaya", waitingContact.payload.callerName)

        val waitingNotif = arbiter.onNotificationPosted(
            notificationKey = callBNotifKey,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = callBNotifKey,
                callerName = "Mehmet Kaya",
                appName = "Telefon",
                statusText = "Gelen Arama • Çalıyor...",
                isOngoing = false,
                notificationKey = callBNotifKey,
                autoExpandOnArrival = true
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 25_150L,
            nowRealtimeMs = 18_150L
        ) as CallArbiterDecision.PublishCall
        orchestrator.updateCall(waitingNotif.payload)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)
        assertEquals("Mehmet Kaya", (orchestrator.uiState.value as IslandUiState.Expanded).payload.let { (it as IslandPayload.IncomingCall).callerName })

        // 3. Kullanıcı arkadaş B'yi telefon ekranından reddeder/kapatır:
        //    bildirim silinir -> Telephony OFFHOOK'a döner + ikinci OFFHOOK B'nin numarasını taşır + geç rehber/bildirim güncellemesi gelir
        val removedB = arbiter.onNotificationRemoved(
            notificationKey = callBNotifKey,
            isSystemOffHook = false
        ) as CallArbiterDecision.PublishCall
        assertEquals(callAId, removedB.payload.id)
        assertEquals("Ahmet Yılmaz", removedB.payload.callerName)
        assertTrue(removedB.shouldCollapseToCompact)
        orchestrator.updateCall(removedB.payload)
        if (removedB.shouldCollapseToCompact) orchestrator.collapseToCompact()

        val backToOffhook = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "+905322222222",
            nowEpochMillis = 27_000L,
            nowRealtimeMs = 20_000L
        )
        if (backToOffhook is CallArbiterDecision.PublishCall) {
            orchestrator.updateCall(backToOffhook.payload)
            if (backToOffhook.shouldCollapseToCompact) orchestrator.collapseToCompact()
        }

        // Geç gelen rehber ve bildirim zenginleştirmesi A'yı bozmamalı
        arbiter.onContactResolved(
            rawPhoneNumber = "+905322222222",
            contactInfo = CallContactInfo(displayName = "Mehmet Kaya")
        )
        arbiter.onNotificationContactEnriched(
            notificationKey = callBNotifKey,
            contactInfo = CallContactInfo(displayName = "Mehmet Kaya")
        )

        // Dialer genel veya Ahmet Yılmaz başlıklı ongoing bildirimi günceller
        val ongoingAfterReject = arbiter.onNotificationPosted(
            notificationKey = callANotifKey,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = callANotifKey,
                callerName = "Görüşme Aktif",
                appName = "Telefon",
                statusText = "Görüşme Aktif",
                isOngoing = true,
                callStartEpochMillis = 10_000L,
                notificationKey = callANotifKey
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 27_200L,
            nowRealtimeMs = 20_200L
        ) as CallArbiterDecision.PublishCall
        orchestrator.updateCall(ongoingAfterReject.payload)

        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        val restored = orchestrator.currentCall!!
        assertEquals(callAId, restored.id)
        assertEquals("Ahmet Yılmaz", restored.callerName)
        assertEquals(10_000L, restored.callStartEpochMillis)
        assertTrue(restored.isOngoing)
        assertTrue(restored.isSpeakerphoneOn)
    }

    @Test
    fun `declining waiting call from Dynamic Island restores primary ongoing call without wiping active session`() {
        val arbiter = DirectCallSessionArbiter()
        val callANotifKey = "0|com.google.android.dialer|10|null|1001"
        val callBNotifKey = "0|com.google.android.dialer|11|null|1002"

        val startA = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "+905321111111",
            nowEpochMillis = 10_000L,
            nowRealtimeMs = 1_000L
        ) as CallArbiterDecision.PublishCall
        arbiter.onContactResolved("+905321111111", CallContactInfo("Ahmet Yılmaz"))
        arbiter.onNotificationPosted(
            notificationKey = callANotifKey,
            packageName = "com.google.android.dialer",
            parsed = IslandPayload.IncomingCall(
                id = callANotifKey,
                callerName = "Ahmet Yılmaz",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 10_000L,
                notificationKey = callANotifKey
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 10_100L,
            nowRealtimeMs = 1_100L
        )

        val waitingB = arbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905322222222",
            nowEpochMillis = 20_000L,
            nowRealtimeMs = 11_000L
        ) as CallArbiterDecision.PublishCall
        arbiter.onContactResolved("+905322222222", CallContactInfo("Mehmet Kaya"))
        val waitingBNotif = arbiter.onNotificationPosted(
            notificationKey = callBNotifKey,
            packageName = "com.google.android.dialer",
            parsed = IslandPayload.IncomingCall(
                id = callBNotifKey,
                callerName = "Mehmet Kaya",
                appName = "Telefon",
                isOngoing = false,
                notificationKey = callBNotifKey
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 20_100L,
            nowRealtimeMs = 11_100L
        ) as CallArbiterDecision.PublishCall

        val endResult: LocalEndCallResult = arbiter.onLocalEndCallDispatched(
            nowRealtimeMs = 12_000L,
            targetCallId = waitingBNotif.payload.id,
            targetNotificationKey = waitingBNotif.payload.notificationKey
        )
        assertTrue(endResult.onlyDecliningRingingCall)
        assertTrue(endResult.decision is CallArbiterDecision.PublishCall)
        val restored = endResult.decision as CallArbiterDecision.PublishCall
        assertTrue(restored.shouldCollapseToCompact)
        assertEquals(startA.payload.id, restored.payload.id)
        assertEquals("Ahmet Yılmaz", restored.payload.callerName)
        assertTrue(restored.payload.isOngoing)

        // 1800ms bastırma penceresi içinde gelen B bounce'ları A'yı bozmamalı
        assertEquals(
            CallArbiterDecision.NoChange,
            arbiter.onTelephonyStateChanged(
                callState = TelephonyManager.CALL_STATE_RINGING,
                rawPhoneNumber = "+905322222222",
                nowEpochMillis = 21_500L,
                nowRealtimeMs = 12_500L
            )
        )
        assertEquals(
            CallArbiterDecision.NoChange,
            arbiter.onNotificationPosted(
                notificationKey = callBNotifKey,
                packageName = "com.google.android.dialer",
                parsed = IslandPayload.IncomingCall(
                    id = callBNotifKey,
                    callerName = "Mehmet Kaya",
                    appName = "Telefon",
                    isOngoing = false,
                    notificationKey = callBNotifKey
                ),
                defaultDialerPackage = "com.google.android.dialer",
                nowEpochMillis = 21_600L,
                nowRealtimeMs = 12_600L
            )
        )
        assertTrue(arbiter.hasActiveCellularSession())
        assertTrue(waitingB.payload.id != startA.payload.id)
    }

    @Test
    fun `answering waiting call promotes second caller and swapping or ending second call restores held first caller`() {
        // Senaryo A: Dinamik Ada üzerinden beklemedeki aramayı yanıtlama -> B aktifleşir, A held olur
        val arbiterA = DirectCallSessionArbiter()
        arbiterA.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "+905321111111",
            nowEpochMillis = 10_000L,
            nowRealtimeMs = 1_000L
        )
        arbiterA.onContactResolved("+905321111111", CallContactInfo("Ahmet Yılmaz"))

        arbiterA.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905322222222",
            nowEpochMillis = 15_000L,
            nowRealtimeMs = 6_000L
        )
        arbiterA.onContactResolved("+905322222222", CallContactInfo("Mehmet Kaya"))

        val localAnswerB = arbiterA.onLocalAnswerDispatched(
            enableSpeakerphone = false,
            nowEpochMillis = 16_000L,
            nowRealtimeMs = 7_000L
        ) as CallArbiterDecision.PublishCall
        assertEquals("Mehmet Kaya", localAnswerB.payload.callerName)
        assertTrue(localAnswerB.payload.isOngoing)

        // Kullanıcı tekrar Ahmet Yılmaz'a geçtiğinde (Dialer Ahmet Yılmaz ongoing bildirimi yayınladığında)
        val swappedBackA = arbiterA.onNotificationPosted(
            notificationKey = "0|com.google.android.dialer|20|null|1001",
            packageName = "com.google.android.dialer",
            parsed = IslandPayload.IncomingCall(
                id = "0|com.google.android.dialer|20|null|1001",
                callerName = "Ahmet Yılmaz",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 10_000L
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 22_000L,
            nowRealtimeMs = 13_000L
        ) as CallArbiterDecision.PublishCall
        assertEquals("Ahmet Yılmaz", swappedBackA.payload.callerName)

        // Senaryo B: OEM Dialer üzerinden beklemedeki aramayı yanıtlama (RINGING -> OFFHOOK ardından B için ongoing bildirimi)
        val arbiterB = DirectCallSessionArbiter()
        val notifKeyA = "0|com.samsung.android.incallui|1|null|1001"
        val notifKeyB = "0|com.samsung.android.incallui|2|null|1002"
        arbiterB.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "+905321111111",
            nowEpochMillis = 10_000L,
            nowRealtimeMs = 1_000L
        )
        arbiterB.onContactResolved("+905321111111", CallContactInfo("Ahmet Yılmaz"))
        arbiterB.onNotificationPosted(
            notificationKey = notifKeyA,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = notifKeyA,
                callerName = "Ahmet Yılmaz",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 10_000L
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 10_100L,
            nowRealtimeMs = 1_100L
        )

        arbiterB.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905322222222",
            nowEpochMillis = 15_000L,
            nowRealtimeMs = 6_000L
        )
        arbiterB.onContactResolved("+905322222222", CallContactInfo("Mehmet Kaya"))
        arbiterB.onNotificationPosted(
            notificationKey = notifKeyB,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = notifKeyB,
                callerName = "Mehmet Kaya",
                appName = "Telefon",
                isOngoing = false
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 15_100L,
            nowRealtimeMs = 6_100L
        )

        // Dialer'dan yanıtlandı -> OFFHOOK döner, ardından Dialer Mehmet Kaya'yı ongoing bildirir
        arbiterB.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = null,
            nowEpochMillis = 16_000L,
            nowRealtimeMs = 7_000L
        )
        val promotedB = arbiterB.onNotificationPosted(
            notificationKey = notifKeyB,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = notifKeyB,
                callerName = "Mehmet Kaya",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 16_000L
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 16_200L,
            nowRealtimeMs = 7_200L
        ) as CallArbiterDecision.PublishCall
        assertEquals("Mehmet Kaya", promotedB.payload.callerName)
        assertTrue(promotedB.payload.isOngoing)

        // B kapatılıp Dialer Ahmet Yılmaz'ı tekrar ongoing yayınladığında A geri gelir
        val restoredA = arbiterB.onNotificationPosted(
            notificationKey = notifKeyA,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = notifKeyA,
                callerName = "Ahmet Yılmaz",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 10_000L
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 25_000L,
            nowRealtimeMs = 16_000L
        ) as CallArbiterDecision.PublishCall
        assertEquals("Ahmet Yılmaz", restoredA.payload.callerName)
    }

    @Test
    fun `dual SIM secondary SIM IDLE notification-only call waiting and VoIP contact enrichment never overwrite primary caller`() {
        // 1. Çift SIM: SIM 1 OFFHOOK -> SIM 2 RINGING -> SIM 2 IDLE (diğer SIM hâlâ aktif) -> SIM 1 IDLE
        val dualSimArbiter = DirectCallSessionArbiter()
        dualSimArbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "+905321111111",
            nowEpochMillis = 1_000L,
            nowRealtimeMs = 1_000L,
            subscriptionId = 1
        )
        dualSimArbiter.onContactResolved("+905321111111", CallContactInfo("Ahmet Yılmaz"))

        dualSimArbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_RINGING,
            rawPhoneNumber = "+905322222222",
            nowEpochMillis = 5_000L,
            nowRealtimeMs = 5_000L,
            subscriptionId = 2
        )
        val sim2Contact = dualSimArbiter.onContactResolved("+905322222222", CallContactInfo("Mehmet Kaya")) as CallArbiterDecision.PublishCall
        assertEquals("Mehmet Kaya", sim2Contact.payload.callerName)

        val sim2Rejected = dualSimArbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_IDLE,
            rawPhoneNumber = null,
            nowEpochMillis = 6_000L,
            nowRealtimeMs = 6_000L,
            subscriptionId = 2,
            isOtherCellularCallActive = true
        ) as CallArbiterDecision.PublishCall
        assertEquals("Ahmet Yılmaz", sim2Rejected.payload.callerName)
        assertTrue(sim2Rejected.shouldCollapseToCompact)

        val sim1Ended = dualSimArbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_IDLE,
            rawPhoneNumber = null,
            nowEpochMillis = 20_000L,
            nowRealtimeMs = 20_000L,
            subscriptionId = 1,
            isOtherCellularCallActive = false
        )
        assertEquals(CallArbiterDecision.ClearCall, sim1Ended)

        // 2. Notification-only mod (READ_PHONE_STATE yok): ayrı key ve tek key senaryoları
        val notifOnlyDistinct = DirectCallSessionArbiter()
        val keyA = "0|com.google.android.dialer|1|null|100"
        val keyB = "0|com.google.android.dialer|2|null|100"
        notifOnlyDistinct.onNotificationPosted(
            notificationKey = keyA,
            packageName = "com.google.android.dialer",
            parsed = IslandPayload.IncomingCall(
                id = keyA,
                callerName = "Ahmet Yılmaz",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 1_000L
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 1_000L,
            nowRealtimeMs = 1_000L
        )
        val waitingDistinct = notifOnlyDistinct.onNotificationPosted(
            notificationKey = keyB,
            packageName = "com.google.android.dialer",
            parsed = IslandPayload.IncomingCall(
                id = keyB,
                callerName = "Mehmet Kaya",
                appName = "Telefon",
                isOngoing = false
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 5_000L,
            nowRealtimeMs = 5_000L
        ) as CallArbiterDecision.PublishCall
        assertFalse(waitingDistinct.payload.isOngoing)
        assertEquals("Mehmet Kaya", waitingDistinct.payload.callerName)

        val restoredDistinct = notifOnlyDistinct.onNotificationRemoved(keyB, isSystemOffHook = false) as CallArbiterDecision.PublishCall
        assertTrue(restoredDistinct.payload.isOngoing)
        assertEquals("Ahmet Yılmaz", restoredDistinct.payload.callerName)

        // Tek paylaşılan bildirim anahtarı senaryosu
        val notifOnlyShared = DirectCallSessionArbiter()
        val sharedKey = "0|com.samsung.android.incallui|1|null|100"
        notifOnlyShared.onNotificationPosted(
            notificationKey = sharedKey,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = sharedKey,
                callerName = "Ahmet Yılmaz",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 1_000L
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 1_000L,
            nowRealtimeMs = 1_000L
        )
        notifOnlyShared.onNotificationPosted(
            notificationKey = sharedKey,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = sharedKey,
                callerName = "Mehmet Kaya",
                appName = "Telefon",
                isOngoing = false
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 5_000L,
            nowRealtimeMs = 5_000L
        )
        val restoredShared = notifOnlyShared.onNotificationPosted(
            notificationKey = sharedKey,
            packageName = "com.samsung.android.incallui",
            parsed = IslandPayload.IncomingCall(
                id = sharedKey,
                callerName = "Görüşme Aktif",
                appName = "Telefon",
                isOngoing = true,
                callStartEpochMillis = 1_000L
            ),
            defaultDialerPackage = "com.samsung.android.dialer",
            nowEpochMillis = 7_000L,
            nowRealtimeMs = 7_000L
        ) as CallArbiterDecision.PublishCall
        assertTrue(restoredShared.payload.isOngoing)
        assertEquals("Ahmet Yılmaz", restoredShared.payload.callerName)

        // 3. Kayıtsız numarayla hücresel görüşme sürerken VoIP enrichment mevcut numarayı ezmemeli
        val voipGuardArbiter = DirectCallSessionArbiter()
        voipGuardArbiter.onTelephonyStateChanged(
            callState = TelephonyManager.CALL_STATE_OFFHOOK,
            rawPhoneNumber = "+905321112233",
            nowEpochMillis = 1_000L,
            nowRealtimeMs = 1_000L
        )
        val voipKey = "0|com.whatsapp|55|null|1001"
        voipGuardArbiter.onNotificationPosted(
            notificationKey = voipKey,
            packageName = "com.whatsapp",
            parsed = IslandPayload.IncomingCall(
                id = voipKey,
                callerName = "Zeynep",
                appName = "WhatsApp",
                isOngoing = false
            ),
            defaultDialerPackage = "com.google.android.dialer",
            nowEpochMillis = 2_000L,
            nowRealtimeMs = 2_000L
        )
        assertEquals(
            CallArbiterDecision.NoChange,
            voipGuardArbiter.onNotificationContactEnriched(
                notificationKey = voipKey,
                contactInfo = CallContactInfo(displayName = "Zeynep")
            )
        )
    }

    @Test
    fun `RichNotificationParser classifies call waiting notifications as incoming not ongoing`() {
        val parser = RichNotificationParser()
        val waitingLabels = listOf(
            "Arama bekliyor",
            "Bekleyen arama",
            "Bekleyen çağrı",
            "Çağrı bekliyor",
            "Call waiting"
        )
        for (label in waitingLabels) {
            assertFalse(
                "Expected '$label' to be classified as incoming (isOngoing = false)",
                parser.inferIsOngoingCall(
                    callType = -1,
                    hasExplicitAnswer = false,
                    showChronometer = true,
                    body = label,
                    subText = "",
                    title = "Mehmet Kaya",
                    isDeviceInActiveCall = true,
                    isDeviceRinging = false
                )
            )
        }
    }
}
