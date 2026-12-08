package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.telephony.TelephonyManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import java.util.Locale

sealed interface CallArbiterDecision {
    data object NoChange : CallArbiterDecision

    data class PublishCall(
        val payload: IslandPayload.IncomingCall,
        val shouldCollapseToCompact: Boolean = false
    ) : CallArbiterDecision

    data object ClearCall : CallArbiterDecision
}

/**
 * Gelen ve giden hücresel aramalar için doğrudan Telephony kaynağını (`PhoneStateReceiver` +
 * `TelephonyCallback.CallStateListener`), rehber çözümlemesini (`CallContactLookupResolver`),
 * donanım hoparlör rotasını (`AudioManager.OnCommunicationDeviceChangedListener`) ve
 * `IslandNotificationListenerService` bildirimlerini tek bir kararlı oturum kimliğinde birleştiren hakem.
 *
 * Çözdüğü Problemler:
 * 1. Android 9+ cihazlarda `ACTION_PHONE_STATE_CHANGED` yayınının biri `null`, diğeri numaralı
 *    2 kez gelmesi sırasında numaranın kaybolmasını engeller.
 * 2. Giden aramalarda (`IDLE -> OFFHOOK`) OEM Dialer tam ekrandayken bildirim yayınlamasa dahi
 *    Dinamik Ada'yı doğrudan Telephony + Rehber kaynağından çalıştırır.
 * 3. Samsung One UI gibi sistemlerde arama yanıtlanırken `Incoming` bildirimi silinip ~100ms
 *    sonra `Ongoing` bildirimi yayınlandığında yaşanan kırpışmayı (flicker) ve erken kapanmayı önler.
 * 4. Hücresel arama bildirimleriyle 3. parti VoIP aramalarını (WhatsApp, Telegram vb.) ayırır.
 */
class DirectCallSessionArbiter {

    private class CellularSession(
        val id: String,
        var telephonyState: Int,
        var isOutgoing: Boolean,
        var defaultAppLabel: String = "Telefon"
    ) {
        var rawPhoneNumber: String? = null
        var formattedNumber: String? = null
        var contactInfo: CallContactInfo? = null
        var isSpeakerphoneOn: Boolean = false
        var connectedEpochMillis: Long = 0L
        var notificationKey: String? = null
        var notificationPayload: IslandPayload.IncomingCall? = null
    }

    private var sessionSeq: Long = 0L
    private var activeCellular: CellularSession? = null
    private val activeVoipByKey = LinkedHashMap<String, IslandPayload.IncomingCall>()
    private var pendingCellularNotificationKey: String? = null
    private var pendingCellularNotification: IslandPayload.IncomingCall? = null

    private var locallyEndedUntilRealtimeMs: Long = -10_000L
    private var locallyEndedFromState: Int = TelephonyManager.CALL_STATE_IDLE
    private var sawIdleSinceLocalEnd: Boolean = false
    private var sawNewTelephonySinceLocalEnd: Boolean = false

    @Synchronized
    fun onTelephonyStateChanged(
        callState: Int,
        rawPhoneNumber: String?,
        defaultDialerAppLabel: String = "Telefon",
        nowEpochMillis: Long,
        nowRealtimeMs: Long,
        isInitialRegistration: Boolean = false
    ): CallArbiterDecision {
        val cleanNumber = rawPhoneNumber?.trim()?.takeIf { it.isNotEmpty() }
        val safeAppLabel = defaultDialerAppLabel.trim().ifEmpty { "Telefon" }

        when (callState) {
            TelephonyManager.CALL_STATE_IDLE -> {
                if (nowRealtimeMs < locallyEndedUntilRealtimeMs) {
                    sawIdleSinceLocalEnd = true
                } else {
                    locallyEndedUntilRealtimeMs = -10_000L
                    locallyEndedFromState = TelephonyManager.CALL_STATE_IDLE
                    sawIdleSinceLocalEnd = false
                    sawNewTelephonySinceLocalEnd = false
                }

                if (activeCellular == null && pendingCellularNotification == null) {
                    // Başlangıç IDLE sinyali veya boşta durum: aktif VoIP aramasına ya da
                    // MainActivity vitrin/demo kartlarına asla dokunmaz.
                    return CallArbiterDecision.NoChange
                }

                activeCellular = null
                pendingCellularNotification = null
                pendingCellularNotificationKey = null

                val fallbackVoip = activeVoipByKey.values.lastOrNull()
                return if (fallbackVoip != null) {
                    CallArbiterDecision.PublishCall(fallbackVoip)
                } else {
                    CallArbiterDecision.ClearCall
                }
            }

            TelephonyManager.CALL_STATE_RINGING -> {
                if (isSuppressedTelephonyBounce(callState, nowRealtimeMs)) {
                    return CallArbiterDecision.NoChange
                }
                clearLocalEndSuppressionOnNewTelephony()

                var session = activeCellular
                if (session == null) {
                    val pending = pendingCellularNotification
                    val id = pending?.id ?: "cellular_call_${++sessionSeq}"
                    session = CellularSession(
                        id = id,
                        telephonyState = TelephonyManager.CALL_STATE_RINGING,
                        isOutgoing = false,
                        defaultAppLabel = safeAppLabel
                    ).apply {
                        notificationKey = pendingCellularNotificationKey
                        notificationPayload = pending
                        isSpeakerphoneOn = pending?.isSpeakerphoneOn == true
                    }
                    pendingCellularNotification = null
                    pendingCellularNotificationKey = null
                    activeCellular = session
                } else {
                    // Önceki OFFHOOK görüşme sırasında ikinci arama (Call Waiting) gelirse
                    if (session.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK) {
                        session.telephonyState = TelephonyManager.CALL_STATE_RINGING
                        if (cleanNumber != null &&
                            CallContactLookupResolver.normalizePhoneLookupKey(cleanNumber) !=
                            CallContactLookupResolver.normalizePhoneLookupKey(session.rawPhoneNumber.orEmpty())
                        ) {
                            session.contactInfo = null
                        }
                    }
                    session.defaultAppLabel = safeAppLabel
                }

                updateSessionPhoneNumber(session, cleanNumber)
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(session),
                    shouldCollapseToCompact = false
                )
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (isSuppressedTelephonyBounce(callState, nowRealtimeMs)) {
                    return CallArbiterDecision.NoChange
                }
                clearLocalEndSuppressionOnNewTelephony()

                val existing = activeCellular
                if (existing == null) {
                    val pending = pendingCellularNotification
                    val id = pending?.id ?: "cellular_call_${++sessionSeq}"
                    val isOutgoing = when {
                        pending == null -> true
                        pending.isOutgoing -> true
                        !pending.isOngoing -> false // Önce gelen arama bildirimi vardı, şimdi yanıtlandı
                        else -> pending.callStartEpochMillis <= 0L
                    }
                    val connectedEpoch = when {
                        pending?.callStartEpochMillis?.let { it > 0L } == true -> pending.callStartEpochMillis
                        !isOutgoing -> nowEpochMillis
                        else -> 0L
                    }
                    val session = CellularSession(
                        id = id,
                        telephonyState = TelephonyManager.CALL_STATE_OFFHOOK,
                        isOutgoing = isOutgoing,
                        defaultAppLabel = safeAppLabel
                    ).apply {
                        notificationKey = pendingCellularNotificationKey
                        notificationPayload = pending
                        isSpeakerphoneOn = pending?.isSpeakerphoneOn == true
                        connectedEpochMillis = connectedEpoch
                    }
                    pendingCellularNotification = null
                    pendingCellularNotificationKey = null
                    activeCellular = session
                    updateSessionPhoneNumber(session, cleanNumber)

                    val collapse = pending != null && !pending.isOngoing
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(session),
                        shouldCollapseToCompact = collapse
                    )
                } else {
                    val wasRinging = existing.telephonyState == TelephonyManager.CALL_STATE_RINGING
                    existing.telephonyState = TelephonyManager.CALL_STATE_OFFHOOK
                    existing.defaultAppLabel = safeAppLabel
                    if (wasRinging) {
                        existing.isOutgoing = false
                        if (existing.connectedEpochMillis <= 0L) {
                            existing.connectedEpochMillis = nowEpochMillis
                        }
                    }
                    // Yalnızca numara henüz yoksa veya gelen ikinci yayında geldiyse kaydet;
                    // Android 9+ çift yayında ikinci null yayın mevcut numarayı asla ezmez.
                    if (cleanNumber != null && existing.rawPhoneNumber.isNullOrBlank()) {
                        updateSessionPhoneNumber(existing, cleanNumber)
                    }
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(existing),
                        shouldCollapseToCompact = wasRinging
                    )
                }
            }

            else -> return CallArbiterDecision.NoChange
        }
    }

    @Synchronized
    fun onContactResolved(rawPhoneNumber: String, contactInfo: CallContactInfo): CallArbiterDecision {
        val session = activeCellular ?: return CallArbiterDecision.NoChange
        val sessionKey = CallContactLookupResolver.normalizePhoneLookupKey(session.rawPhoneNumber.orEmpty())
        val resolvedKey = CallContactLookupResolver.normalizePhoneLookupKey(rawPhoneNumber)
        if (sessionKey.isEmpty() || sessionKey != resolvedKey) {
            return CallArbiterDecision.NoChange
        }
        session.contactInfo = contactInfo
        return CallArbiterDecision.PublishCall(
            payload = buildCellularPayload(session),
            shouldCollapseToCompact = false
        )
    }

    @Synchronized
    fun onNotificationPosted(
        notificationKey: String,
        packageName: String,
        parsed: IslandPayload.IncomingCall,
        defaultDialerPackage: String?,
        nowEpochMillis: Long,
        nowRealtimeMs: Long,
        pendingSpeakerphoneOnAnswer: Boolean = false
    ): CallArbiterDecision {
        if (nowRealtimeMs < locallyEndedUntilRealtimeMs && !sawNewTelephonySinceLocalEnd) {
            return CallArbiterDecision.NoChange
        }

        val isCellularNotification = isCellularCallNotification(
            packageName = packageName,
            defaultDialerPackage = defaultDialerPackage,
            hasActiveCellularSession = activeCellular != null
        )

        if (isCellularNotification) {
            val session = activeCellular
            if (session != null) {
                session.notificationKey = notificationKey
                session.notificationPayload = parsed
                if (pendingSpeakerphoneOnAnswer) {
                    session.isSpeakerphoneOn = true
                }
                if (session.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK &&
                    session.connectedEpochMillis <= 0L &&
                    parsed.callStartEpochMillis > 0L
                ) {
                    session.connectedEpochMillis = parsed.callStartEpochMillis
                }
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(session),
                    shouldCollapseToCompact = false
                )
            }

            // READ_PHONE_STATE verilmemişse veya bildirim Telephony yayınından milisaniyeler önce geldiyse:
            val prev = pendingCellularNotification
            val merged = mergeNotificationCallPayloads(
                existing = prev,
                incoming = parsed,
                notificationKey = notificationKey,
                nowEpochMillis = nowEpochMillis,
                pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
            )
            pendingCellularNotificationKey = notificationKey
            pendingCellularNotification = merged
            val justAnswered = prev != null && !prev.isOngoing && merged.isOngoing
            return CallArbiterDecision.PublishCall(
                payload = merged,
                shouldCollapseToCompact = justAnswered
            )
        }

        // 3. Parti VoIP bildirimi (WhatsApp, Telegram, Instagram vb.)
        val prevVoip = activeVoipByKey[notificationKey]
        val mergedVoip = mergeNotificationCallPayloads(
            existing = prevVoip,
            incoming = parsed,
            notificationKey = notificationKey,
            nowEpochMillis = nowEpochMillis,
            pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
        )
        activeVoipByKey[notificationKey] = mergedVoip

        if (activeCellular != null) {
            return CallArbiterDecision.NoChange
        }

        val justAnswered = prevVoip != null && !prevVoip.isOngoing && mergedVoip.isOngoing
        return CallArbiterDecision.PublishCall(
            payload = mergedVoip,
            shouldCollapseToCompact = justAnswered
        )
    }

    @Synchronized
    fun onNotificationRemoved(
        notificationKey: String,
        isSystemOffHook: Boolean
    ): CallArbiterDecision {
        val session = activeCellular
        if (session != null) {
            // Modem/Telephony hâlâ aktif (RINGING/OFFHOOK) olduğu sürece bildirim silinse de kapatma.
            if (session.notificationKey == notificationKey) {
                session.notificationKey = null
            }
            return CallArbiterDecision.NoChange
        }

        if (pendingCellularNotificationKey == notificationKey) {
            if (isSystemOffHook) {
                return CallArbiterDecision.NoChange
            }
            pendingCellularNotificationKey = null
            pendingCellularNotification = null
            val fallbackVoip = activeVoipByKey.values.lastOrNull()
            return if (fallbackVoip != null) {
                CallArbiterDecision.PublishCall(fallbackVoip)
            } else {
                CallArbiterDecision.ClearCall
            }
        }

        if (activeVoipByKey.remove(notificationKey) != null) {
            if (activeCellular != null) return CallArbiterDecision.NoChange
            val nextCall = pendingCellularNotification ?: activeVoipByKey.values.lastOrNull()
            return if (nextCall != null) {
                CallArbiterDecision.PublishCall(nextCall)
            } else {
                CallArbiterDecision.ClearCall
            }
        }

        return CallArbiterDecision.NoChange
    }

    @Synchronized
    fun onLocalAnswerDispatched(
        enableSpeakerphone: Boolean,
        nowEpochMillis: Long
    ): CallArbiterDecision {
        val session = activeCellular
        if (session != null) {
            session.telephonyState = TelephonyManager.CALL_STATE_OFFHOOK
            session.isOutgoing = false
            session.isSpeakerphoneOn = enableSpeakerphone
            if (session.connectedEpochMillis <= 0L) {
                session.connectedEpochMillis = nowEpochMillis
            }
            return CallArbiterDecision.PublishCall(
                payload = buildCellularPayload(session),
                shouldCollapseToCompact = true
            )
        }

        val pending = pendingCellularNotification
        if (pending != null) {
            val updated = pending.copy(
                isOngoing = true,
                isSpeakerphoneOn = enableSpeakerphone,
                callStartEpochMillis = pending.callStartEpochMillis.takeIf { it > 0L } ?: nowEpochMillis,
                statusText = if (enableSpeakerphone) "Hoparlör Açık" else "Görüşme Aktif",
                autoExpandOnArrival = false
            )
            pendingCellularNotification = updated
            return CallArbiterDecision.PublishCall(
                payload = updated,
                shouldCollapseToCompact = true
            )
        }

        val voipEntry = activeVoipByKey.entries.lastOrNull()
        if (voipEntry != null) {
            val updated = voipEntry.value.copy(
                isOngoing = true,
                isSpeakerphoneOn = enableSpeakerphone,
                callStartEpochMillis = voipEntry.value.callStartEpochMillis.takeIf { it > 0L } ?: nowEpochMillis,
                statusText = if (enableSpeakerphone) "Hoparlör Açık" else "Görüşme Aktif",
                autoExpandOnArrival = false
            )
            activeVoipByKey[voipEntry.key] = updated
            return CallArbiterDecision.PublishCall(
                payload = updated,
                shouldCollapseToCompact = true
            )
        }

        return CallArbiterDecision.NoChange
    }

    @Synchronized
    fun onSpeakerphoneStateChanged(isSpeakerOn: Boolean): CallArbiterDecision {
        val session = activeCellular
        if (session != null) {
            if (session.telephonyState != TelephonyManager.CALL_STATE_OFFHOOK ||
                session.isSpeakerphoneOn == isSpeakerOn
            ) {
                return CallArbiterDecision.NoChange
            }
            session.isSpeakerphoneOn = isSpeakerOn
            return CallArbiterDecision.PublishCall(
                payload = buildCellularPayload(session),
                shouldCollapseToCompact = false
            )
        }

        val pending = pendingCellularNotification
        if (pending != null) {
            if (!pending.isOngoing || pending.isSpeakerphoneOn == isSpeakerOn) {
                return CallArbiterDecision.NoChange
            }
            val updated = pending.copy(
                isSpeakerphoneOn = isSpeakerOn,
                statusText = if (isSpeakerOn) "Hoparlör Açık" else "Görüşme Aktif"
            )
            pendingCellularNotification = updated
            return CallArbiterDecision.PublishCall(updated)
        }

        val voipEntry = activeVoipByKey.entries.lastOrNull()
        if (voipEntry != null) {
            val voip = voipEntry.value
            if (!voip.isOngoing || voip.isSpeakerphoneOn == isSpeakerOn) {
                return CallArbiterDecision.NoChange
            }
            val updated = voip.copy(
                isSpeakerphoneOn = isSpeakerOn,
                statusText = if (isSpeakerOn) "Hoparlör Açık" else "Görüşme Aktif"
            )
            activeVoipByKey[voipEntry.key] = updated
            return CallArbiterDecision.PublishCall(updated)
        }

        return CallArbiterDecision.NoChange
    }

    @Synchronized
    fun onLocalEndCallDispatched(nowRealtimeMs: Long) {
        val prevState = when {
            activeCellular != null -> activeCellular!!.telephonyState
            pendingCellularNotification?.isOngoing == true -> TelephonyManager.CALL_STATE_OFFHOOK
            activeVoipByKey.values.lastOrNull()?.isOngoing == true -> TelephonyManager.CALL_STATE_OFFHOOK
            else -> TelephonyManager.CALL_STATE_RINGING
        }
        locallyEndedFromState = prevState
        locallyEndedUntilRealtimeMs = nowRealtimeMs + LOCAL_END_SUPPRESSION_MS
        sawIdleSinceLocalEnd = false
        sawNewTelephonySinceLocalEnd = false

        activeCellular = null
        pendingCellularNotification = null
        pendingCellularNotificationKey = null
        activeVoipByKey.clear()
    }

    @Synchronized
    fun reset() {
        sessionSeq = 0L
        activeCellular = null
        activeVoipByKey.clear()
        pendingCellularNotificationKey = null
        pendingCellularNotification = null
        locallyEndedUntilRealtimeMs = -10_000L
        locallyEndedFromState = TelephonyManager.CALL_STATE_IDLE
        sawIdleSinceLocalEnd = false
        sawNewTelephonySinceLocalEnd = false
    }

    @Synchronized
    internal fun hasPendingCellularNotification(): Boolean = pendingCellularNotification != null

    @Synchronized
    internal fun hasActiveCellularSession(): Boolean = activeCellular != null

    private fun isSuppressedTelephonyBounce(callState: Int, nowRealtimeMs: Long): Boolean {
        if (nowRealtimeMs >= locallyEndedUntilRealtimeMs) return false
        if (sawIdleSinceLocalEnd) return false
        return callState == locallyEndedFromState || locallyEndedFromState == TelephonyManager.CALL_STATE_RINGING
    }

    private fun clearLocalEndSuppressionOnNewTelephony() {
        if (sawIdleSinceLocalEnd) {
            locallyEndedUntilRealtimeMs = -10_000L
            locallyEndedFromState = TelephonyManager.CALL_STATE_IDLE
            sawIdleSinceLocalEnd = false
        }
        sawNewTelephonySinceLocalEnd = true
    }

    private fun updateSessionPhoneNumber(session: CellularSession, cleanNumber: String?) {
        if (cleanNumber.isNullOrBlank()) return
        session.rawPhoneNumber = cleanNumber
        session.formattedNumber = CallContactLookupResolver.formatPhoneNumberForDisplay(cleanNumber)
            .ifBlank { cleanNumber }
    }

    private fun buildCellularPayload(session: CellularSession): IslandPayload.IncomingCall {
        val isOngoing = session.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK
        val notif = session.notificationPayload

        val notifCallerName = notif?.callerName?.trim().orEmpty()
        val hasRichNotifCallerName = notifCallerName.isNotEmpty() &&
            !isGenericCallTitle(notifCallerName) &&
            notifCallerName.any { it.isLetter() }

        val resolvedCallerName = when {
            !session.contactInfo?.displayName.isNullOrBlank() -> session.contactInfo!!.displayName
            hasRichNotifCallerName -> notifCallerName
            !session.formattedNumber.isNullOrBlank() -> session.formattedNumber!!
            notifCallerName.isNotEmpty() && !isGenericCallTitle(notifCallerName) -> notifCallerName
            session.isOutgoing -> "Giden Arama"
            else -> "Gelen Arama"
        }

        val resolvedStatusText = when {
            !isOngoing -> {
                notif?.statusText?.takeIf { it.isNotBlank() } ?: "Gelen Arama • Çalıyor..."
            }
            session.isSpeakerphoneOn -> "Hoparlör Açık"
            session.isOutgoing && session.connectedEpochMillis <= 0L -> {
                notif?.statusText?.takeIf { it.isNotBlank() && it != "Görüşme Aktif" } ?: "Aranıyor..."
            }
            else -> {
                val activeStatus = notif?.takeIf { it.isOngoing }?.statusText
                    ?.takeIf { text ->
                        text.isNotBlank() &&
                            !text.contains("gelen", ignoreCase = true) &&
                            !text.contains("incoming", ignoreCase = true) &&
                            !text.contains("çalıyor", ignoreCase = true)
                    }
                activeStatus ?: "Görüşme Aktif"
            }
        }

        return IslandPayload.IncomingCall(
            id = session.id,
            callerName = resolvedCallerName,
            appName = notif?.appName?.takeIf { it.isNotBlank() } ?: session.defaultAppLabel,
            statusText = resolvedStatusText,
            isOngoing = isOngoing,
            isSpeakerphoneOn = session.isSpeakerphoneOn,
            callStartEpochMillis = if (isOngoing) session.connectedEpochMillis else 0L,
            avatar = session.contactInfo?.avatar ?: notif?.avatar,
            acceptIntent = notif?.acceptIntent,
            declineIntent = notif?.declineIntent,
            contentIntent = notif?.contentIntent,
            speakerIntent = notif?.speakerIntent,
            isOutgoing = session.isOutgoing,
            notificationKey = session.notificationKey,
            autoExpandOnArrival = !isOngoing
        )
    }

    private fun mergeNotificationCallPayloads(
        existing: IslandPayload.IncomingCall?,
        incoming: IslandPayload.IncomingCall,
        notificationKey: String,
        nowEpochMillis: Long,
        pendingSpeakerphoneOnAnswer: Boolean
    ): IslandPayload.IncomingCall {
        val wantSpeaker = existing?.isSpeakerphoneOn == true || pendingSpeakerphoneOnAnswer
        val stableId = existing?.id ?: incoming.id

        return when {
            existing != null && !existing.isOngoing && incoming.isOngoing &&
                incoming.statusText.contains("gelen", ignoreCase = true) -> {
                existing.copy(
                    id = stableId,
                    callerName = incoming.callerName.ifEmpty { existing.callerName },
                    avatar = incoming.avatar ?: existing.avatar,
                    acceptIntent = incoming.acceptIntent ?: existing.acceptIntent,
                    declineIntent = incoming.declineIntent ?: existing.declineIntent,
                    contentIntent = incoming.contentIntent ?: existing.contentIntent,
                    speakerIntent = incoming.speakerIntent ?: existing.speakerIntent,
                    notificationKey = notificationKey,
                    isOngoing = false,
                    callStartEpochMillis = 0L,
                    autoExpandOnArrival = true
                )
            }
            existing != null && existing.isOngoing && !incoming.isOngoing -> {
                val startEpoch = when {
                    existing.callStartEpochMillis > 0L -> existing.callStartEpochMillis
                    incoming.callStartEpochMillis > 0L -> nowEpochMillis
                    else -> 0L
                }
                incoming.copy(
                    id = stableId,
                    isOngoing = true,
                    isSpeakerphoneOn = wantSpeaker,
                    callStartEpochMillis = startEpoch,
                    statusText = if (wantSpeaker) "Hoparlör Açık" else incoming.statusText,
                    speakerIntent = incoming.speakerIntent ?: existing.speakerIntent,
                    notificationKey = notificationKey,
                    isOutgoing = existing.isOutgoing || incoming.isOutgoing,
                    autoExpandOnArrival = false
                )
            }
            incoming.isOngoing -> {
                val startEpoch = when {
                    existing != null && !existing.isOngoing -> {
                        incoming.callStartEpochMillis.takeIf { it > 0L } ?: nowEpochMillis
                    }
                    existing != null && existing.callStartEpochMillis > 0L -> existing.callStartEpochMillis
                    else -> incoming.callStartEpochMillis
                }
                incoming.copy(
                    id = stableId,
                    isSpeakerphoneOn = wantSpeaker,
                    callStartEpochMillis = startEpoch,
                    statusText = if (wantSpeaker) "Hoparlör Açık" else incoming.statusText,
                    speakerIntent = incoming.speakerIntent ?: existing?.speakerIntent,
                    notificationKey = notificationKey,
                    autoExpandOnArrival = false
                )
            }
            else -> incoming.copy(
                id = stableId,
                notificationKey = notificationKey
            )
        }
    }

    companion object {
        const val LOCAL_END_SUPPRESSION_MS = 1800L

        private val CELLULAR_DIALER_PACKAGES = setOf(
            "com.samsung.android.incallui",
            "com.samsung.android.dialer",
            "com.google.android.dialer",
            "com.android.incallui",
            "com.android.dialer",
            "com.android.server.telecom",
            "com.android.phone",
            "com.miui.dialer",
            "com.oplus.dialer",
            "com.oneplus.dialer",
            "com.vivo.dialer",
            "com.huawei.contacts",
            "com.transsion.dialer"
        )

        private val KNOWN_VOIP_PACKAGES = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "org.telegram.plus",
            "com.instagram.android",
            "com.facebook.orca",
            "com.discord",
            "com.viber.voip",
            "com.skype.raider",
            "us.zoom.videomeetings",
            "com.microsoft.teams",
            "com.google.android.apps.tachyon",
            "org.thoughtcrime.securesms"
        )

        internal fun isCellularCallNotification(
            packageName: String,
            defaultDialerPackage: String?,
            hasActiveCellularSession: Boolean = false
        ): Boolean {
            val lowPkg = packageName.trim().lowercase(Locale.ROOT)
            if (lowPkg.isEmpty()) return hasActiveCellularSession
            if (!defaultDialerPackage.isNullOrBlank() &&
                lowPkg == defaultDialerPackage.trim().lowercase(Locale.ROOT)
            ) {
                return true
            }
            if (lowPkg in CELLULAR_DIALER_PACKAGES) return true
            if (lowPkg in KNOWN_VOIP_PACKAGES) return false
            return lowPkg.contains("incallui") ||
                lowPkg.contains("dialer") ||
                lowPkg.endsWith(".telecom") ||
                lowPkg.endsWith(".phone")
        }

        internal fun isGenericCallTitle(title: String): Boolean {
            val norm = normalizeTrAscii(title.trim())
            if (norm.isEmpty()) return true
            return norm == "gelen arama" ||
                norm == "gelen cagri" ||
                norm == "giden arama" ||
                norm == "giden cagri" ||
                norm == "incoming call" ||
                norm == "outgoing call" ||
                norm == "active call" ||
                norm == "ongoing call" ||
                norm == "calling" ||
                norm == "dialing" ||
                norm == "araniyor" ||
                norm == "ariyor" ||
                norm == "arama" ||
                norm == "telefon" ||
                norm == "phone" ||
                norm == "sistem" ||
                norm == "call" ||
                norm == "bilinmeyen" ||
                norm == "unknown" ||
                norm == "private number" ||
                norm == "gizli numara" ||
                norm == "ozel numara"
        }

        private fun normalizeTrAscii(input: String): String {
            val sb = StringBuilder(input.length)
            for (ch in input) {
                when (ch) {
                    '\u0307' -> continue
                    'İ', 'I', 'ı', 'i' -> sb.append('i')
                    'Ş', 'ş' -> sb.append('s')
                    'Ğ', 'ğ' -> sb.append('g')
                    'Ü', 'ü' -> sb.append('u')
                    'Ö', 'ö' -> sb.append('o')
                    'Ç', 'ç' -> sb.append('c')
                    in 'A'..'Z' -> sb.append(ch + 32)
                    else -> sb.append(ch.lowercaseChar())
                }
            }
            return sb.toString()
        }
    }
}
