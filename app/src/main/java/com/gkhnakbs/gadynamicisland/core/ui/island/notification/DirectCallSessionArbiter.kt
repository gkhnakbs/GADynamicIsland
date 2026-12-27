package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.content.Intent
import android.telephony.TelephonyManager
import androidx.compose.ui.graphics.ImageBitmap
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

data class LocalEndCallResult(
    val decision: CallArbiterDecision,
    val shouldInvokeTelecomEndCall: Boolean,
    val onlyDecliningRingingCall: Boolean = false
)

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
 * 4. Aktif görüşme sürerken ikinci arama (Call Waiting) gelip reddedildiğinde veya kapatıldığında
 *    birincil arayanın adını, avatarını ve süresini koruyarak Dinamik Ada'nın ikinci arayanda
 *    takılı kalmasını önler.
 * 5. Hücresel arama bildirimleriyle 3. parti VoIP aramalarını (WhatsApp, Telegram vb.) ayırır.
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
        var subscriptionId: Int = INVALID_SUBSCRIPTION_ID
        var sawTelephonyRinging: Boolean = false
        var confirmedCallerName: String? = null
        var confirmedAvatar: ImageBitmap? = null
    }

    private var sessionSeq: Long = 0L
    private var activeCellular: CellularSession? = null
    private var waitingCellular: CellularSession? = null
    private var heldCellular: CellularSession? = null
    private var recentWaitingCandidate: CellularSession? = null
    private var recentWaitingEndedAtRealtimeMs: Long = -10_000L
    private var locallyAnsweredAtRealtimeMs: Long = -10_000L

    private val activeVoipByKey = LinkedHashMap<String, IslandPayload.IncomingCall>()
    private var pendingCellularNotificationKey: String? = null
    private var pendingCellularNotification: IslandPayload.IncomingCall? = null
    private var savedOngoingPendingCellularKey: String? = null
    private var savedOngoingPendingCellular: IslandPayload.IncomingCall? = null

    private var locallyEndedUntilRealtimeMs: Long = -10_000L
    private var locallyEndedFromState: Int = TelephonyManager.CALL_STATE_IDLE
    private var sawIdleSinceLocalEnd: Boolean = false
    private var sawNewTelephonySinceLocalEnd: Boolean = false
    private var locallyDeclinedWaitingUntilRealtimeMs: Long = -10_000L
    private var locallyDeclinedWaitingNumberKey: String = ""
    private var locallyDeclinedWaitingNotificationKey: String? = null
    private var locallyDeclinedWaitingCallerName: String = ""

    @Synchronized
    fun onTelephonyStateChanged(
        callState: Int,
        rawPhoneNumber: String?,
        defaultDialerAppLabel: String = "Telefon",
        nowEpochMillis: Long,
        nowRealtimeMs: Long,
        isInitialRegistration: Boolean = false,
        subscriptionId: Int = INVALID_SUBSCRIPTION_ID,
        isOtherCellularCallActive: Boolean = false
    ): CallArbiterDecision {
        val cleanNumber = rawPhoneNumber?.trim()?.takeIf { it.isNotEmpty() }
        val safeAppLabel = defaultDialerAppLabel.trim().ifEmpty { "Telefon" }
        anchorRecentWaitingTimestampIfNeeded(nowRealtimeMs)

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

                // Çift SIM cihazlarda ikincil SIM'deki bekleyen arama reddedilip IDLE döndüğünde
                // birincil SIM hâlâ aktif görüşmedeyse birincil oturumu koru:
                val active = activeCellular
                val waiting = waitingCellular
                if (active != null) {
                    val isDifferentSub = subscriptionId != INVALID_SUBSCRIPTION_ID &&
                        active.subscriptionId != INVALID_SUBSCRIPTION_ID &&
                        subscriptionId != active.subscriptionId
                    if (waiting != null && (isDifferentSub || isOtherCellularCallActive)) {
                        recentWaitingCandidate = waiting
                        recentWaitingEndedAtRealtimeMs = nowRealtimeMs
                        waitingCellular = null
                        return CallArbiterDecision.PublishCall(
                            payload = buildCellularPayload(active),
                            shouldCollapseToCompact = true
                        )
                    }
                    if ((isOtherCellularCallActive && active.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK) ||
                        isDifferentSub
                    ) {
                        return CallArbiterDecision.NoChange
                    }
                }

                if (active == null &&
                    waiting == null &&
                    pendingCellularNotification == null &&
                    savedOngoingPendingCellular == null
                ) {
                    // Başlangıç IDLE sinyali veya boşta durum: aktif VoIP aramasına ya da
                    // MainActivity vitrin/demo kartlarına asla dokunmaz.
                    return CallArbiterDecision.NoChange
                }

                clearAllCellularSessions()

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
                if (isSuppressedWaitingBounce(cleanNumber, nowRealtimeMs)) {
                    return CallArbiterDecision.NoChange
                }
                clearLocalEndSuppressionOnNewTelephony()

                // READ_PHONE_STATE sonradan açıldıysa veya ilk aktif görüşme yalnızca bildirimden
                // geldiyse, bekleyen arama geldiğinde mevcut aktif görüşmeyi activeCellular'a sabitle:
                if (activeCellular == null && pendingCellularNotification?.isOngoing == true) {
                    val ongoingNotif = pendingCellularNotification!!
                    activeCellular = CellularSession(
                        id = ongoingNotif.id,
                        telephonyState = TelephonyManager.CALL_STATE_OFFHOOK,
                        isOutgoing = ongoingNotif.isOutgoing,
                        defaultAppLabel = ongoingNotif.appName.ifBlank { safeAppLabel }
                    ).apply {
                        notificationKey = pendingCellularNotificationKey
                        notificationPayload = ongoingNotif
                        isSpeakerphoneOn = ongoingNotif.isSpeakerphoneOn
                        connectedEpochMillis = ongoingNotif.callStartEpochMillis.takeIf { it > 0L } ?: nowEpochMillis
                        snapshotConfirmedIdentity(this)
                    }
                    pendingCellularNotification = null
                    pendingCellularNotificationKey = null
                }

                val existingActive = activeCellular
                if (existingActive == null) {
                    val pending = pendingCellularNotification
                    val id = pending?.id ?: "cellular_call_${++sessionSeq}"
                    val session = CellularSession(
                        id = id,
                        telephonyState = TelephonyManager.CALL_STATE_RINGING,
                        isOutgoing = false,
                        defaultAppLabel = safeAppLabel
                    ).apply {
                        notificationKey = pendingCellularNotificationKey
                        notificationPayload = pending
                        isSpeakerphoneOn = pending?.isSpeakerphoneOn == true
                        this.subscriptionId = subscriptionId
                        sawTelephonyRinging = true
                        snapshotConfirmedIdentity(this)
                    }
                    pendingCellularNotification = null
                    pendingCellularNotificationKey = null
                    activeCellular = session
                    updateSessionPhoneNumber(session, cleanNumber)
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(session),
                        shouldCollapseToCompact = false
                    )
                }

                if (existingActive.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK) {
                    // Önceki OFFHOOK görüşme sırasında ikinci arama (Call Waiting) gelirse
                    // activeCellular üzerindeki kişi adı, numara, avatar ve kronometreyi ASLA ezme!
                    val existingWaiting = waitingCellular
                    val waitingSession = if (existingWaiting != null) {
                        if (cleanNumber != null &&
                            !existingWaiting.rawPhoneNumber.isNullOrBlank() &&
                            CallContactLookupResolver.normalizePhoneLookupKey(cleanNumber) !=
                            CallContactLookupResolver.normalizePhoneLookupKey(existingWaiting.rawPhoneNumber.orEmpty())
                        ) {
                            existingWaiting.contactInfo = null
                            existingWaiting.confirmedCallerName = null
                            existingWaiting.confirmedAvatar = null
                            existingWaiting.notificationPayload = null
                        }
                        existingWaiting.defaultAppLabel = safeAppLabel
                        existingWaiting.sawTelephonyRinging = true
                        if (subscriptionId != INVALID_SUBSCRIPTION_ID) {
                            existingWaiting.subscriptionId = subscriptionId
                        }
                        existingWaiting
                    } else {
                        val pendingWaiting = pendingCellularNotification?.takeIf { !it.isOngoing }
                        val waitingId = pendingWaiting?.id
                            ?.takeIf { it != existingActive.id }
                            ?: "cellular_call_${++sessionSeq}"
                        CellularSession(
                            id = waitingId,
                            telephonyState = TelephonyManager.CALL_STATE_RINGING,
                            isOutgoing = false,
                            defaultAppLabel = safeAppLabel
                        ).apply {
                            if (pendingWaiting != null) {
                                notificationKey = pendingCellularNotificationKey
                                notificationPayload = pendingWaiting
                                pendingCellularNotification = null
                                pendingCellularNotificationKey = null
                            }
                            this.subscriptionId = subscriptionId
                            sawTelephonyRinging = true
                            snapshotConfirmedIdentity(this)
                        }.also {
                            waitingCellular = it
                        }
                    }

                    recentWaitingCandidate = null
                    recentWaitingEndedAtRealtimeMs = -10_000L
                    updateSessionPhoneNumber(waitingSession, cleanNumber)
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(waitingSession),
                        shouldCollapseToCompact = false
                    )
                }

                existingActive.defaultAppLabel = safeAppLabel
                existingActive.sawTelephonyRinging = true
                if (subscriptionId != INVALID_SUBSCRIPTION_ID) {
                    existingActive.subscriptionId = subscriptionId
                }
                if (cleanNumber != null &&
                    !existingActive.rawPhoneNumber.isNullOrBlank() &&
                    CallContactLookupResolver.normalizePhoneLookupKey(cleanNumber) !=
                    CallContactLookupResolver.normalizePhoneLookupKey(existingActive.rawPhoneNumber.orEmpty())
                ) {
                    existingActive.contactInfo = null
                    existingActive.confirmedCallerName = null
                    existingActive.confirmedAvatar = null
                }
                updateSessionPhoneNumber(existingActive, cleanNumber)
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(existingActive),
                    shouldCollapseToCompact = false
                )
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (isSuppressedTelephonyBounce(callState, nowRealtimeMs)) {
                    return CallArbiterDecision.NoChange
                }
                clearLocalEndSuppressionOnNewTelephony()

                val active = activeCellular
                val waiting = waitingCellular
                if (active != null && waiting != null) {
                    if (isInitialRegistration) {
                        return CallArbiterDecision.NoChange
                    }
                    if (subscriptionId != INVALID_SUBSCRIPTION_ID &&
                        waiting.subscriptionId != INVALID_SUBSCRIPTION_ID &&
                        subscriptionId != waiting.subscriptionId
                    ) {
                        return CallArbiterDecision.NoChange
                    }
                    // Bekleyen arama reddedildi veya kapatıldı (ya da kullanıcı 2. hattı açtı):
                    // Önce bekleme adayını kısa süreliğine kenara alıp birincil aramaya dön;
                    // eğer Dialer hemen ardından 2. arayan için ongoing bildirimi yayınlarsa terfi ettirilir.
                    recentWaitingCandidate = waiting
                    recentWaitingEndedAtRealtimeMs = nowRealtimeMs
                    waitingCellular = null
                    active.telephonyState = TelephonyManager.CALL_STATE_OFFHOOK
                    active.defaultAppLabel = safeAppLabel
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(active),
                        shouldCollapseToCompact = true
                    )
                }

                if (active == null) {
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
                        this.subscriptionId = subscriptionId
                        snapshotConfirmedIdentity(this)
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
                    val wasRinging = active.telephonyState == TelephonyManager.CALL_STATE_RINGING
                    active.telephonyState = TelephonyManager.CALL_STATE_OFFHOOK
                    active.defaultAppLabel = safeAppLabel
                    if (subscriptionId != INVALID_SUBSCRIPTION_ID &&
                        active.subscriptionId == INVALID_SUBSCRIPTION_ID
                    ) {
                        active.subscriptionId = subscriptionId
                    }
                    if (wasRinging) {
                        active.isOutgoing = false
                        if (active.connectedEpochMillis <= 0L) {
                            active.connectedEpochMillis = nowEpochMillis
                        }
                    }
                    // Yalnızca numara henüz yoksa ve gelen numara yakın zamanda reddedilen/kapanan
                    // ikinci aramaya ait değilse kaydet; Android 9+ çift yayında ikinci null yayın
                    // mevcut numarayı asla ezmez.
                    val recent = recentWaitingCandidate
                    val elapsedSinceWaitingEnd = nowRealtimeMs - recentWaitingEndedAtRealtimeMs
                    val isStaleWaitingNumber = cleanNumber != null &&
                        recent != null &&
                        elapsedSinceWaitingEnd in 0L..RECENT_WAITING_ANSWER_CONFIRM_MS &&
                        CallContactLookupResolver.normalizePhoneLookupKey(cleanNumber) ==
                        CallContactLookupResolver.normalizePhoneLookupKey(recent.rawPhoneNumber.orEmpty())
                    val isWithinWaitingDeclineWindow = recent != null &&
                        elapsedSinceWaitingEnd in 0L..LOCAL_END_SUPPRESSION_MS
                    if (cleanNumber != null &&
                        active.rawPhoneNumber.isNullOrBlank() &&
                        !isStaleWaitingNumber &&
                        !isWithinWaitingDeclineWindow
                    ) {
                        updateSessionPhoneNumber(active, cleanNumber)
                    }
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(active),
                        shouldCollapseToCompact = wasRinging
                    )
                }
            }

            else -> return CallArbiterDecision.NoChange
        }
    }

    @Synchronized
    fun onContactResolved(rawPhoneNumber: String, contactInfo: CallContactInfo): CallArbiterDecision {
        val resolvedKey = CallContactLookupResolver.normalizePhoneLookupKey(rawPhoneNumber)
        if (resolvedKey.isEmpty()) return CallArbiterDecision.NoChange

        val waiting = waitingCellular
        if (waiting != null) {
            val waitingKey = CallContactLookupResolver.normalizePhoneLookupKey(waiting.rawPhoneNumber.orEmpty())
            if (waitingKey.isNotEmpty() && waitingKey == resolvedKey) {
                if (waiting.contactInfo == contactInfo) return CallArbiterDecision.NoChange
                waiting.contactInfo = contactInfo
                snapshotConfirmedIdentity(waiting)
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(waiting),
                    shouldCollapseToCompact = false
                )
            }
        }

        val active = activeCellular
        if (active != null) {
            val activeKey = CallContactLookupResolver.normalizePhoneLookupKey(active.rawPhoneNumber.orEmpty())
            if (activeKey.isNotEmpty() && activeKey == resolvedKey) {
                if (active.contactInfo == contactInfo) return CallArbiterDecision.NoChange
                active.contactInfo = contactInfo
                snapshotConfirmedIdentity(active)
                if (waiting != null) return CallArbiterDecision.NoChange
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(active),
                    shouldCollapseToCompact = false
                )
            }
        }

        val held = heldCellular
        if (held != null) {
            val heldKey = CallContactLookupResolver.normalizePhoneLookupKey(held.rawPhoneNumber.orEmpty())
            if (heldKey.isNotEmpty() && heldKey == resolvedKey && held.contactInfo != contactInfo) {
                held.contactInfo = contactInfo
                snapshotConfirmedIdentity(held)
            }
        }

        val recent = recentWaitingCandidate
        if (recent != null) {
            val recentKey = CallContactLookupResolver.normalizePhoneLookupKey(recent.rawPhoneNumber.orEmpty())
            if (recentKey.isNotEmpty() && recentKey == resolvedKey && recent.contactInfo != contactInfo) {
                recent.contactInfo = contactInfo
                snapshotConfirmedIdentity(recent)
            }
        }

        return CallArbiterDecision.NoChange
    }

    @Synchronized
    fun onNotificationContactEnriched(
        notificationKey: String,
        contactInfo: CallContactInfo
    ): CallArbiterDecision {
        val waiting = waitingCellular
        if (waiting != null && waiting.notificationKey == notificationKey) {
            val mergedInfo = mergeSessionContactInfo(waiting.contactInfo, contactInfo)
            if (mergedInfo != waiting.contactInfo) {
                waiting.contactInfo = mergedInfo
                snapshotConfirmedIdentity(waiting)
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(waiting),
                    shouldCollapseToCompact = false
                )
            }
            return CallArbiterDecision.NoChange
        }

        val active = activeCellular
        if (active != null && active.notificationKey == notificationKey) {
            val mergedInfo = mergeSessionContactInfo(active.contactInfo, contactInfo)
            if (mergedInfo != active.contactInfo) {
                active.contactInfo = mergedInfo
                snapshotConfirmedIdentity(active)
                if (waiting != null) return CallArbiterDecision.NoChange
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(active),
                    shouldCollapseToCompact = false
                )
            }
            return CallArbiterDecision.NoChange
        }

        val held = heldCellular
        if (held != null && held.notificationKey == notificationKey) {
            val mergedInfo = mergeSessionContactInfo(held.contactInfo, contactInfo)
            if (mergedInfo != held.contactInfo) {
                held.contactInfo = mergedInfo
                snapshotConfirmedIdentity(held)
            }
            return CallArbiterDecision.NoChange
        }

        val recent = recentWaitingCandidate
        if (recent != null && recent.notificationKey == notificationKey) {
            val mergedInfo = mergeSessionContactInfo(recent.contactInfo, contactInfo)
            if (mergedInfo != recent.contactInfo) {
                recent.contactInfo = mergedInfo
                snapshotConfirmedIdentity(recent)
            }
            return CallArbiterDecision.NoChange
        }

        val pending = pendingCellularNotification
        if (pending != null && pendingCellularNotificationKey == notificationKey) {
            val enriched = mergeContactIntoPayload(pending, contactInfo)
            if (enriched != pending) {
                pendingCellularNotification = enriched
                if (waiting != null || active != null) return CallArbiterDecision.NoChange
                return CallArbiterDecision.PublishCall(enriched)
            }
            return CallArbiterDecision.NoChange
        }

        val saved = savedOngoingPendingCellular
        if (saved != null && savedOngoingPendingCellularKey == notificationKey) {
            val enriched = mergeContactIntoPayload(saved, contactInfo)
            if (enriched != saved) {
                savedOngoingPendingCellular = enriched
            }
            return CallArbiterDecision.NoChange
        }

        val voip = activeVoipByKey[notificationKey]
        if (voip != null) {
            val enriched = mergeContactIntoPayload(voip, contactInfo)
            if (enriched != voip) {
                activeVoipByKey[notificationKey] = enriched
                if (activeCellular != null || waitingCellular != null || pendingCellularNotification != null) {
                    return CallArbiterDecision.NoChange
                }
                return CallArbiterDecision.PublishCall(enriched)
            }
        }

        return CallArbiterDecision.NoChange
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
        anchorRecentWaitingTimestampIfNeeded(nowRealtimeMs)

        val isCellularNotification = isCellularCallNotification(
            packageName = packageName,
            defaultDialerPackage = defaultDialerPackage,
            hasActiveCellularSession = activeCellular != null || waitingCellular != null
        )

        if (isCellularNotification) {
            val active = activeCellular
            if (active != null) {
                if (!parsed.isOngoing) {
                    if (active.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK) {
                        val isRecentLocalAnswer = (nowRealtimeMs - locallyAnsweredAtRealtimeMs) in 0L until 2500L
                        val matchesActiveIdentity = isGenericCallTitle(parsed.callerName) ||
                            matchesSessionIdentity(parsed.callerName, active) ||
                            notificationKey == active.notificationKey
                        if (isRecentLocalAnswer && matchesActiveIdentity) {
                            active.notificationKey = notificationKey
                            if (active.notificationPayload == null || !active.notificationPayload!!.isOngoing) {
                                active.notificationPayload = parsed
                                snapshotConfirmedIdentity(active)
                            }
                            return CallArbiterDecision.PublishCall(
                                payload = buildCellularPayload(active),
                                shouldCollapseToCompact = false
                            )
                        }

                        if (isSuppressedWaitingNotificationBounce(notificationKey, parsed.callerName, nowRealtimeMs)) {
                            return CallArbiterDecision.NoChange
                        }

                        val existingWaiting = waitingCellular
                        if (existingWaiting != null) {
                            existingWaiting.notificationKey = notificationKey
                            existingWaiting.notificationPayload = parsed
                            snapshotConfirmedIdentity(existingWaiting)
                            return CallArbiterDecision.PublishCall(
                                payload = buildCellularPayload(existingWaiting),
                                shouldCollapseToCompact = false
                            )
                        }

                        // Mevcut aktif arama için geri düşen stale RINGING bildirimi değilse Call Waiting aç:
                        if (!isGenericCallTitle(parsed.callerName) &&
                            matchesSessionIdentity(parsed.callerName, active)
                        ) {
                            active.notificationKey = notificationKey
                            return CallArbiterDecision.PublishCall(
                                payload = buildCellularPayload(active),
                                shouldCollapseToCompact = false
                            )
                        }

                        if (active.notificationKey == notificationKey) {
                            snapshotConfirmedIdentity(active)
                            active.notificationKey = null
                            active.notificationPayload = null
                        }
                        val waitingId = if (notificationKey != active.id) {
                            notificationKey
                        } else {
                            "cellular_call_${++sessionSeq}"
                        }
                        val createdWaiting = CellularSession(
                            id = waitingId,
                            telephonyState = TelephonyManager.CALL_STATE_RINGING,
                            isOutgoing = false,
                            defaultAppLabel = parsed.appName.ifBlank { active.defaultAppLabel }
                        ).apply {
                            this.notificationKey = notificationKey
                            this.notificationPayload = parsed
                            snapshotConfirmedIdentity(this)
                        }
                        waitingCellular = createdWaiting
                        recentWaitingCandidate = null
                        recentWaitingEndedAtRealtimeMs = -10_000L
                        return CallArbiterDecision.PublishCall(
                            payload = buildCellularPayload(createdWaiting),
                            shouldCollapseToCompact = false
                        )
                    } else {
                        active.notificationKey = notificationKey
                        active.notificationPayload = parsed
                        if (pendingSpeakerphoneOnAnswer) {
                            active.isSpeakerphoneOn = true
                        }
                        snapshotConfirmedIdentity(active)
                        return CallArbiterDecision.PublishCall(
                            payload = buildCellularPayload(active),
                            shouldCollapseToCompact = false
                        )
                    }
                }

                // parsed.isOngoing == true:
                val waiting = waitingCellular
                if (waiting != null) {
                    val isWaitingAnswered = !parsed.isOutgoing &&
                        !isGenericCallTitle(parsed.callerName) &&
                        matchesSessionIdentity(parsed.callerName, waiting) &&
                        !matchesSessionIdentity(parsed.callerName, active)
                    if (isWaitingAnswered) {
                        promoteSessionToActive(
                            promoted = waiting,
                            previousActive = active,
                            notificationKey = notificationKey,
                            parsed = parsed,
                            nowEpochMillis = nowEpochMillis,
                            pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
                        )
                        waitingCellular = null
                        recentWaitingCandidate = null
                        recentWaitingEndedAtRealtimeMs = -10_000L
                        return CallArbiterDecision.PublishCall(
                            payload = buildCellularPayload(waiting),
                            shouldCollapseToCompact = true
                        )
                    }

                    // 2. arama hâlâ çalarken 1. aramaya ait arka plan kronometre/bildirim güncellemesi
                    // bekliyen ekranı bozmaz; yalnızca 1. oturumun bildirim verisini arka planda tazeler:
                    if (waiting.notificationKey != notificationKey || matchesSessionIdentity(parsed.callerName, active)) {
                        active.notificationKey = notificationKey
                        active.notificationPayload = parsed
                        if (active.connectedEpochMillis <= 0L && parsed.callStartEpochMillis > 0L) {
                            active.connectedEpochMillis = parsed.callStartEpochMillis
                        }
                        snapshotConfirmedIdentity(active)
                    }
                    return CallArbiterDecision.NoChange
                }

                // waiting == null iken ongoing bildirimi:
                val recent = recentWaitingCandidate
                val withinConfirmWindow = recent != null &&
                    (nowRealtimeMs - recentWaitingEndedAtRealtimeMs) in 0L..RECENT_WAITING_ANSWER_CONFIRM_MS
                if (withinConfirmWindow &&
                    !parsed.isOutgoing &&
                    !isGenericCallTitle(parsed.callerName) &&
                    matchesSessionIdentity(parsed.callerName, recent!!) &&
                    !matchesSessionIdentity(parsed.callerName, active)
                ) {
                    promoteSessionToActive(
                        promoted = recent,
                        previousActive = active,
                        notificationKey = notificationKey,
                        parsed = parsed,
                        nowEpochMillis = nowEpochMillis,
                        pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
                    )
                    recentWaitingCandidate = null
                    recentWaitingEndedAtRealtimeMs = -10_000L
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(recent),
                        shouldCollapseToCompact = true
                    )
                }

                val held = heldCellular
                if (held != null &&
                    !isGenericCallTitle(parsed.callerName) &&
                    matchesSessionIdentity(parsed.callerName, held) &&
                    !matchesSessionIdentity(parsed.callerName, active)
                ) {
                    promoteSessionToActive(
                        promoted = held,
                        previousActive = active,
                        notificationKey = notificationKey,
                        parsed = parsed,
                        nowEpochMillis = nowEpochMillis,
                        pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
                    )
                    return CallArbiterDecision.PublishCall(
                        payload = buildCellularPayload(held),
                        shouldCollapseToCompact = true
                    )
                }

                active.notificationKey = notificationKey
                active.notificationPayload = parsed
                if (pendingSpeakerphoneOnAnswer) {
                    active.isSpeakerphoneOn = true
                }
                if (active.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK &&
                    active.connectedEpochMillis <= 0L &&
                    parsed.callStartEpochMillis > 0L
                ) {
                    active.connectedEpochMillis = parsed.callStartEpochMillis
                }
                snapshotConfirmedIdentity(active)
                return CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(active),
                    shouldCollapseToCompact = false
                )
            }

            // READ_PHONE_STATE verilmemişse veya bildirim Telephony yayınından milisaniyeler önce geldiyse:
            val prev = pendingCellularNotification
            val saved = savedOngoingPendingCellular
            if (!parsed.isOngoing && prev != null && prev.isOngoing) {
                val isRecentLocalAnswer = (nowRealtimeMs - locallyAnsweredAtRealtimeMs) in 0L until 2500L
                val isSameCaller = matchesPayloadIdentity(parsed.callerName, prev)
                if (isRecentLocalAnswer && (isGenericCallTitle(parsed.callerName) || isSameCaller)) {
                    return CallArbiterDecision.NoChange
                }
                if (isSuppressedWaitingNotificationBounce(notificationKey, parsed.callerName, nowRealtimeMs)) {
                    return CallArbiterDecision.NoChange
                }
                val isDistinctCallWaiting = pendingCellularNotificationKey != notificationKey ||
                    (!isGenericCallTitle(parsed.callerName) &&
                        !isGenericCallTitle(prev.callerName) &&
                        !isSameCaller)
                if (isDistinctCallWaiting) {
                    savedOngoingPendingCellular = prev
                    savedOngoingPendingCellularKey = pendingCellularNotificationKey
                    val waitingId = if (notificationKey == prev.id) {
                        "${notificationKey}_wait_${++sessionSeq}"
                    } else {
                        parsed.id
                    }
                    val waitingPayload = parsed.copy(
                        id = waitingId,
                        notificationKey = notificationKey,
                        autoExpandOnArrival = true
                    )
                    pendingCellularNotificationKey = notificationKey
                    pendingCellularNotification = waitingPayload
                    return CallArbiterDecision.PublishCall(
                        payload = waitingPayload,
                        shouldCollapseToCompact = false
                    )
                }
            }

            if (saved != null && parsed.isOngoing) {
                val matchesSavedIdentity = matchesPayloadIdentity(parsed.callerName, saved)
                val matchesWaiting = prev != null &&
                    !prev.isOngoing &&
                    !isGenericCallTitle(parsed.callerName) &&
                    matchesPayloadIdentity(parsed.callerName, prev) &&
                    !matchesSavedIdentity
                if (matchesWaiting) {
                    val answeredWaiting = mergeNotificationCallPayloads(
                        existing = prev,
                        incoming = parsed,
                        notificationKey = notificationKey,
                        nowEpochMillis = nowEpochMillis,
                        pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
                    )
                    pendingCellularNotificationKey = notificationKey
                    pendingCellularNotification = answeredWaiting
                    return CallArbiterDecision.PublishCall(
                        payload = answeredWaiting,
                        shouldCollapseToCompact = true
                    )
                }
                val waitingWasNeverAnswered = prev != null && !prev.isOngoing
                val matchesSavedReverted = matchesSavedIdentity ||
                    (waitingWasNeverAnswered &&
                        (savedOngoingPendingCellularKey == notificationKey || isGenericCallTitle(parsed.callerName)))
                if (matchesSavedReverted) {
                    val restored = mergeNotificationCallPayloads(
                        existing = saved,
                        incoming = parsed,
                        notificationKey = notificationKey,
                        nowEpochMillis = nowEpochMillis,
                        pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
                    )
                    savedOngoingPendingCellular = null
                    savedOngoingPendingCellularKey = null
                    pendingCellularNotificationKey = notificationKey
                    pendingCellularNotification = restored
                    return CallArbiterDecision.PublishCall(
                        payload = restored,
                        shouldCollapseToCompact = true
                    )
                }
            }

            if (!parsed.isOngoing && saved != null &&
                isSuppressedWaitingNotificationBounce(notificationKey, parsed.callerName, nowRealtimeMs)
            ) {
                return CallArbiterDecision.NoChange
            }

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

        if (activeCellular != null || waitingCellular != null || pendingCellularNotification != null) {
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
        val waiting = waitingCellular
        val active = activeCellular
        if (waiting != null && waiting.notificationKey == notificationKey) {
            if (isSystemOffHook) {
                waiting.notificationKey = null
                return CallArbiterDecision.NoChange
            }
            recentWaitingCandidate = waiting
            recentWaitingEndedAtRealtimeMs = UNKNOWN_REALTIME
            waitingCellular = null
            return if (active != null) {
                CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(active),
                    shouldCollapseToCompact = true
                )
            } else {
                CallArbiterDecision.ClearCall
            }
        }

        if (active != null) {
            // Modem/Telephony hâlâ aktif (RINGING/OFFHOOK) olduğu sürece bildirim silinse de kapatma.
            if (active.notificationKey == notificationKey) {
                snapshotConfirmedIdentity(active)
                active.notificationKey = null
            }
            if (heldCellular?.notificationKey == notificationKey) {
                heldCellular?.notificationKey = null
            }
            return CallArbiterDecision.NoChange
        }

        if (heldCellular?.notificationKey == notificationKey) {
            heldCellular?.notificationKey = null
        }

        if (pendingCellularNotificationKey == notificationKey) {
            if (isSystemOffHook) {
                return CallArbiterDecision.NoChange
            }
            val restoredSaved = savedOngoingPendingCellular
            val restoredSavedKey = savedOngoingPendingCellularKey
            if (restoredSaved != null && restoredSavedKey != notificationKey) {
                pendingCellularNotification = restoredSaved
                pendingCellularNotificationKey = restoredSavedKey
                savedOngoingPendingCellular = null
                savedOngoingPendingCellularKey = null
                return CallArbiterDecision.PublishCall(
                    payload = restoredSaved,
                    shouldCollapseToCompact = true
                )
            }
            savedOngoingPendingCellular = null
            savedOngoingPendingCellularKey = null
            pendingCellularNotificationKey = null
            pendingCellularNotification = null
            val fallbackVoip = activeVoipByKey.values.lastOrNull()
            return if (fallbackVoip != null) {
                CallArbiterDecision.PublishCall(fallbackVoip)
            } else {
                CallArbiterDecision.ClearCall
            }
        }

        if (savedOngoingPendingCellularKey == notificationKey) {
            savedOngoingPendingCellularKey = null
            savedOngoingPendingCellular = null
            return CallArbiterDecision.NoChange
        }

        if (activeVoipByKey.remove(notificationKey) != null) {
            if (activeCellular != null || waitingCellular != null) return CallArbiterDecision.NoChange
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
        nowEpochMillis: Long,
        nowRealtimeMs: Long = 0L
    ): CallArbiterDecision {
        locallyAnsweredAtRealtimeMs = nowRealtimeMs

        val waiting = waitingCellular
        val active = activeCellular
        if (waiting != null) {
            if (active != null) {
                snapshotConfirmedIdentity(active)
                if (active.notificationKey != null && active.notificationKey == waiting.notificationKey) {
                    active.notificationKey = null
                    active.notificationPayload = null
                }
                heldCellular = active
            }
            waiting.telephonyState = TelephonyManager.CALL_STATE_OFFHOOK
            waiting.isOutgoing = false
            waiting.isSpeakerphoneOn = enableSpeakerphone
            if (waiting.connectedEpochMillis <= 0L) {
                waiting.connectedEpochMillis = nowEpochMillis
            }
            snapshotConfirmedIdentity(waiting)
            activeCellular = waiting
            waitingCellular = null
            recentWaitingCandidate = null
            recentWaitingEndedAtRealtimeMs = -10_000L
            return CallArbiterDecision.PublishCall(
                payload = buildCellularPayload(waiting),
                shouldCollapseToCompact = false
            )
        }

        if (active != null) {
            active.telephonyState = TelephonyManager.CALL_STATE_OFFHOOK
            active.isOutgoing = false
            active.isSpeakerphoneOn = enableSpeakerphone
            if (active.connectedEpochMillis <= 0L) {
                active.connectedEpochMillis = nowEpochMillis
            }
            snapshotConfirmedIdentity(active)
            return CallArbiterDecision.PublishCall(
                payload = buildCellularPayload(active),
                shouldCollapseToCompact = false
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
                shouldCollapseToCompact = false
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
                shouldCollapseToCompact = false
            )
        }

        return CallArbiterDecision.NoChange
    }

    @Synchronized
    fun onSpeakerphoneStateChanged(isSpeakerOn: Boolean): CallArbiterDecision {
        val active = activeCellular
        if (active != null) {
            if (active.telephonyState != TelephonyManager.CALL_STATE_OFFHOOK ||
                active.isSpeakerphoneOn == isSpeakerOn
            ) {
                return CallArbiterDecision.NoChange
            }
            active.isSpeakerphoneOn = isSpeakerOn
            if (waitingCellular != null) {
                return CallArbiterDecision.NoChange
            }
            return CallArbiterDecision.PublishCall(
                payload = buildCellularPayload(active),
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
    fun onLocalEndCallDispatched(
        nowRealtimeMs: Long,
        targetCallId: String? = null,
        targetNotificationKey: String? = null
    ): LocalEndCallResult {
        val waiting = waitingCellular
        val active = activeCellular
        if (waiting != null && active != null && (targetCallId == null || targetCallId == waiting.id)) {
            locallyDeclinedWaitingUntilRealtimeMs = nowRealtimeMs + LOCAL_END_SUPPRESSION_MS
            locallyDeclinedWaitingNumberKey = CallContactLookupResolver.normalizePhoneLookupKey(
                waiting.rawPhoneNumber.orEmpty()
            )
            locallyDeclinedWaitingNotificationKey = waiting.notificationKey ?: targetNotificationKey
            locallyDeclinedWaitingCallerName = waiting.contactInfo?.displayName?.takeIf { it.isNotBlank() }
                ?: waiting.confirmedCallerName
                ?: waiting.notificationPayload?.callerName.orEmpty()
            waitingCellular = null
            recentWaitingCandidate = null
            recentWaitingEndedAtRealtimeMs = -10_000L
            return LocalEndCallResult(
                decision = CallArbiterDecision.PublishCall(
                    payload = buildCellularPayload(active),
                    shouldCollapseToCompact = true
                ),
                shouldInvokeTelecomEndCall = true,
                onlyDecliningRingingCall = true
            )
        }

        val savedPending = savedOngoingPendingCellular
        val pending = pendingCellularNotification
        if (active == null &&
            savedPending != null &&
            pending != null &&
            !pending.isOngoing &&
            (targetCallId == null || targetCallId == pending.id)
        ) {
            locallyDeclinedWaitingUntilRealtimeMs = nowRealtimeMs + LOCAL_END_SUPPRESSION_MS
            locallyDeclinedWaitingNumberKey = CallContactLookupResolver.normalizePhoneLookupKey(pending.callerName)
            locallyDeclinedWaitingNotificationKey = pendingCellularNotificationKey ?: targetNotificationKey
            locallyDeclinedWaitingCallerName = pending.callerName
            pendingCellularNotification = savedPending
            pendingCellularNotificationKey = savedOngoingPendingCellularKey
            savedOngoingPendingCellular = null
            savedOngoingPendingCellularKey = null
            return LocalEndCallResult(
                decision = CallArbiterDecision.PublishCall(
                    payload = savedPending,
                    shouldCollapseToCompact = true
                ),
                shouldInvokeTelecomEndCall = true,
                onlyDecliningRingingCall = true
            )
        }

        val matchedVoipKey = when {
            targetNotificationKey != null && activeVoipByKey.containsKey(targetNotificationKey) -> targetNotificationKey
            targetCallId != null -> activeVoipByKey.entries.firstOrNull { it.value.id == targetCallId }?.key
            else -> null
        }
        val isTargetingCellular = (active != null && (targetCallId == null || targetCallId == active.id)) ||
            (pending != null && (targetCallId == null || targetCallId == pending.id))
        if (!isTargetingCellular && matchedVoipKey != null) {
            activeVoipByKey.remove(matchedVoipKey)
            val nextCall = active?.let(::buildCellularPayload)
                ?: pending
                ?: activeVoipByKey.values.lastOrNull()
            return LocalEndCallResult(
                decision = if (nextCall != null) {
                    CallArbiterDecision.PublishCall(nextCall, shouldCollapseToCompact = true)
                } else {
                    CallArbiterDecision.ClearCall
                },
                shouldInvokeTelecomEndCall = false,
                onlyDecliningRingingCall = false
            )
        }

        val prevState = when {
            active != null -> active.telephonyState
            pending?.isOngoing == true -> TelephonyManager.CALL_STATE_OFFHOOK
            activeVoipByKey.values.lastOrNull()?.isOngoing == true -> TelephonyManager.CALL_STATE_OFFHOOK
            else -> TelephonyManager.CALL_STATE_RINGING
        }
        locallyEndedFromState = prevState
        locallyEndedUntilRealtimeMs = nowRealtimeMs + LOCAL_END_SUPPRESSION_MS
        sawIdleSinceLocalEnd = false
        sawNewTelephonySinceLocalEnd = false

        val targetingSpecificCellular = targetCallId != null &&
            ((active != null && active.id == targetCallId) || (pending != null && pending.id == targetCallId))

        clearAllCellularSessions()
        if (!targetingSpecificCellular) {
            activeVoipByKey.clear()
        }

        val fallbackVoip = activeVoipByKey.values.lastOrNull()
        return LocalEndCallResult(
            decision = if (fallbackVoip != null) {
                CallArbiterDecision.PublishCall(fallbackVoip)
            } else {
                CallArbiterDecision.ClearCall
            },
            shouldInvokeTelecomEndCall = active != null || pending != null || targetCallId == null,
            onlyDecliningRingingCall = prevState == TelephonyManager.CALL_STATE_RINGING
        )
    }

    @Synchronized
    fun reset() {
        sessionSeq = 0L
        clearAllCellularSessions()
        activeVoipByKey.clear()
        locallyEndedUntilRealtimeMs = -10_000L
        locallyEndedFromState = TelephonyManager.CALL_STATE_IDLE
        sawIdleSinceLocalEnd = false
        sawNewTelephonySinceLocalEnd = false
        locallyAnsweredAtRealtimeMs = -10_000L
    }

    @Synchronized
    internal fun hasPendingCellularNotification(): Boolean =
        pendingCellularNotification != null || savedOngoingPendingCellular != null

    @Synchronized
    internal fun hasActiveCellularSession(): Boolean =
        activeCellular != null || waitingCellular != null || heldCellular != null

    @Synchronized
    internal fun hasActiveNotificationBackedCall(): Boolean =
        activeVoipByKey.isNotEmpty() ||
            pendingCellularNotificationKey != null ||
            savedOngoingPendingCellularKey != null

    @Synchronized
    fun reconcileActiveNotificationKeys(
        liveValidCallKeys: Set<String>,
        isCellularIdle: Boolean
    ): CallArbiterDecision {
        var changed = false
        val voipIter = activeVoipByKey.iterator()
        while (voipIter.hasNext()) {
            val entry = voipIter.next()
            if (entry.key !in liveValidCallKeys) {
                voipIter.remove()
                changed = true
            }
        }
        val waiting = waitingCellular
        if (!isCellularIdle &&
            waiting != null &&
            !waiting.sawTelephonyRinging &&
            waiting.notificationKey != null &&
            waiting.notificationKey !in liveValidCallKeys
        ) {
            waitingCellular = null
            changed = true
        }
        if (savedOngoingPendingCellularKey != null &&
            savedOngoingPendingCellularKey !in liveValidCallKeys &&
            isCellularIdle
        ) {
            savedOngoingPendingCellularKey = null
            savedOngoingPendingCellular = null
            changed = true
        }
        if (pendingCellularNotificationKey != null &&
            pendingCellularNotificationKey !in liveValidCallKeys &&
            isCellularIdle
        ) {
            pendingCellularNotificationKey = null
            pendingCellularNotification = null
            changed = true
        }
        if (isCellularIdle &&
            (activeCellular != null ||
                waitingCellular != null ||
                heldCellular != null ||
                recentWaitingCandidate != null)
        ) {
            activeCellular = null
            waitingCellular = null
            heldCellular = null
            recentWaitingCandidate = null
            recentWaitingEndedAtRealtimeMs = -10_000L
            changed = true
        }
        if (!changed) return CallArbiterDecision.NoChange
        val nextCall = waitingCellular?.let(::buildCellularPayload)
            ?: activeCellular?.let(::buildCellularPayload)
            ?: pendingCellularNotification
            ?: activeVoipByKey.values.lastOrNull()
        return if (nextCall != null) {
            CallArbiterDecision.PublishCall(
                payload = nextCall,
                shouldCollapseToCompact = waitingCellular == null && activeCellular != null
            )
        } else {
            CallArbiterDecision.ClearCall
        }
    }

    private fun clearAllCellularSessions() {
        activeCellular = null
        waitingCellular = null
        heldCellular = null
        recentWaitingCandidate = null
        recentWaitingEndedAtRealtimeMs = -10_000L
        pendingCellularNotification = null
        pendingCellularNotificationKey = null
        savedOngoingPendingCellular = null
        savedOngoingPendingCellularKey = null
        locallyDeclinedWaitingUntilRealtimeMs = -10_000L
        locallyDeclinedWaitingNumberKey = ""
        locallyDeclinedWaitingNotificationKey = null
        locallyDeclinedWaitingCallerName = ""
    }

    private fun anchorRecentWaitingTimestampIfNeeded(nowRealtimeMs: Long) {
        if (recentWaitingCandidate != null && recentWaitingEndedAtRealtimeMs == UNKNOWN_REALTIME) {
            recentWaitingEndedAtRealtimeMs = nowRealtimeMs
        }
    }

    private fun promoteSessionToActive(
        promoted: CellularSession,
        previousActive: CellularSession,
        notificationKey: String,
        parsed: IslandPayload.IncomingCall,
        nowEpochMillis: Long,
        pendingSpeakerphoneOnAnswer: Boolean
    ) {
        snapshotConfirmedIdentity(previousActive)
        if (previousActive.notificationKey == notificationKey) {
            previousActive.notificationKey = null
            previousActive.notificationPayload = null
        }
        heldCellular = previousActive
        promoted.telephonyState = TelephonyManager.CALL_STATE_OFFHOOK
        promoted.isOutgoing = false
        promoted.notificationKey = notificationKey
        promoted.notificationPayload = parsed
        if (pendingSpeakerphoneOnAnswer) {
            promoted.isSpeakerphoneOn = true
        }
        if (promoted.connectedEpochMillis <= 0L) {
            promoted.connectedEpochMillis = parsed.callStartEpochMillis.takeIf { it > 0L } ?: nowEpochMillis
        }
        snapshotConfirmedIdentity(promoted)
        activeCellular = promoted
    }

    private fun isSuppressedTelephonyBounce(callState: Int, nowRealtimeMs: Long): Boolean {
        if (nowRealtimeMs >= locallyEndedUntilRealtimeMs) return false
        if (sawIdleSinceLocalEnd) return false
        return callState == locallyEndedFromState || locallyEndedFromState == TelephonyManager.CALL_STATE_RINGING
    }

    private fun isSuppressedWaitingBounce(cleanNumber: String?, nowRealtimeMs: Long): Boolean {
        if (nowRealtimeMs >= locallyDeclinedWaitingUntilRealtimeMs) return false
        if (activeCellular?.telephonyState != TelephonyManager.CALL_STATE_OFFHOOK) return false
        if (cleanNumber == null || locallyDeclinedWaitingNumberKey.isEmpty()) return true
        val incomingKey = CallContactLookupResolver.normalizePhoneLookupKey(cleanNumber)
        if (incomingKey == locallyDeclinedWaitingNumberKey) return true
        locallyDeclinedWaitingUntilRealtimeMs = -10_000L
        locallyDeclinedWaitingNumberKey = ""
        locallyDeclinedWaitingNotificationKey = null
        locallyDeclinedWaitingCallerName = ""
        return false
    }

    private fun isSuppressedWaitingNotificationBounce(
        notificationKey: String,
        callerName: String,
        nowRealtimeMs: Long
    ): Boolean {
        if (nowRealtimeMs < locallyDeclinedWaitingUntilRealtimeMs) {
            val matchesKey = locallyDeclinedWaitingNotificationKey != null &&
                notificationKey == locallyDeclinedWaitingNotificationKey
            val matchesNumber = locallyDeclinedWaitingNumberKey.isNotEmpty() &&
                CallContactLookupResolver.normalizePhoneLookupKey(callerName) == locallyDeclinedWaitingNumberKey
            val matchesName = locallyDeclinedWaitingCallerName.isNotEmpty() &&
                !isGenericCallTitle(callerName) &&
                normalizeTrAscii(callerName) == normalizeTrAscii(locallyDeclinedWaitingCallerName)
            if (matchesKey || matchesNumber || matchesName || isGenericCallTitle(callerName)) {
                return true
            }
        }
        val recent = recentWaitingCandidate
        if (waitingCellular == null &&
            recent != null &&
            (nowRealtimeMs - recentWaitingEndedAtRealtimeMs) in 0L until LOCAL_END_SUPPRESSION_MS
        ) {
            val matchesKey = recent.notificationKey != null && notificationKey == recent.notificationKey
            if (matchesKey || matchesSessionIdentity(callerName, recent)) {
                return true
            }
        }
        return false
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
        snapshotConfirmedIdentity(session)
    }

    private fun snapshotConfirmedIdentity(session: CellularSession) {
        val contactName = session.contactInfo?.displayName?.trim().orEmpty()
        val notifName = session.notificationPayload?.callerName?.trim().orEmpty()
        val candidateName = when {
            contactName.isNotEmpty() && !isGenericCallTitle(contactName) -> contactName
            notifName.isNotEmpty() && !isGenericCallTitle(notifName) && notifName.any { it.isLetter() } -> notifName
            !session.formattedNumber.isNullOrBlank() -> session.formattedNumber!!
            notifName.isNotEmpty() && !isGenericCallTitle(notifName) -> notifName
            else -> ""
        }
        if (candidateName.isNotEmpty()) {
            val currentConfirmed = session.confirmedCallerName?.trim().orEmpty()
            val shouldUpdate = currentConfirmed.isEmpty() ||
                isGenericCallTitle(currentConfirmed) ||
                (!currentConfirmed.any { it.isLetter() } && candidateName.any { it.isLetter() }) ||
                (contactName.isNotEmpty() && !isGenericCallTitle(contactName))
            if (shouldUpdate) {
                session.confirmedCallerName = candidateName
            }
        }
        val candidateAvatar = session.contactInfo?.avatar ?: session.notificationPayload?.avatar
        if (candidateAvatar != null) {
            session.confirmedAvatar = candidateAvatar
        }
    }

    private fun mergeSessionContactInfo(
        existingInfo: CallContactInfo?,
        incomingInfo: CallContactInfo
    ): CallContactInfo {
        return CallContactInfo(
            displayName = existingInfo?.displayName?.takeIf { it.isNotBlank() }
                ?: incomingInfo.displayName,
            avatar = existingInfo?.avatar ?: incomingInfo.avatar
        )
    }

    private fun matchesSessionIdentity(candidateTitleOrNumber: String, session: CellularSession): Boolean {
        val candidate = candidateTitleOrNumber.trim()
        if (candidate.isEmpty() || isGenericCallTitle(candidate)) return false

        val candidateHasLetter = candidate.any { it.isLetter() }
        if (!candidateHasLetter) {
            val candKey = CallContactLookupResolver.normalizePhoneLookupKey(candidate)
            if (candKey.length < 7) return false
            val sessionNumKey = CallContactLookupResolver.normalizePhoneLookupKey(session.rawPhoneNumber.orEmpty())
            if (sessionNumKey.isNotEmpty() && candKey == sessionNumKey) return true
            val notifName = session.notificationPayload?.callerName?.trim().orEmpty()
            if (notifName.isNotEmpty() && !notifName.any { it.isLetter() } &&
                CallContactLookupResolver.normalizePhoneLookupKey(notifName) == candKey
            ) {
                return true
            }
            val confirmedName = session.confirmedCallerName?.trim().orEmpty()
            if (confirmedName.isNotEmpty() && !confirmedName.any { it.isLetter() } &&
                CallContactLookupResolver.normalizePhoneLookupKey(confirmedName) == candKey
            ) {
                return true
            }
            return false
        }

        val candNorm = normalizeTrAscii(candidate)
        val knownNames = listOfNotNull(
            session.contactInfo?.displayName,
            session.confirmedCallerName,
            session.notificationPayload?.callerName
        )
        return knownNames.any { raw ->
            val clean = raw.trim()
            clean.isNotEmpty() && !isGenericCallTitle(clean) && normalizeTrAscii(clean) == candNorm
        }
    }

    private fun matchesPayloadIdentity(candidateTitleOrNumber: String, payload: IslandPayload.IncomingCall): Boolean {
        val candidate = candidateTitleOrNumber.trim()
        val payloadName = payload.callerName.trim()
        if (candidate.isEmpty() ||
            isGenericCallTitle(candidate) ||
            payloadName.isEmpty() ||
            isGenericCallTitle(payloadName)
        ) {
            return false
        }
        val candHasLetter = candidate.any { it.isLetter() }
        val payHasLetter = payloadName.any { it.isLetter() }
        return if (!candHasLetter && !payHasLetter) {
            val candKey = CallContactLookupResolver.normalizePhoneLookupKey(candidate)
            val payKey = CallContactLookupResolver.normalizePhoneLookupKey(payloadName)
            candKey.length >= 7 && candKey == payKey
        } else if (candHasLetter && payHasLetter) {
            normalizeTrAscii(candidate) == normalizeTrAscii(payloadName)
        } else {
            false
        }
    }

    private fun buildCellularPayload(session: CellularSession): IslandPayload.IncomingCall {
        val isOngoing = session.telephonyState == TelephonyManager.CALL_STATE_OFFHOOK
        val notif = session.notificationPayload

        val notifCallerName = notif?.callerName?.trim().orEmpty()
        val hasRichNotifCallerName = notifCallerName.isNotEmpty() &&
            !isGenericCallTitle(notifCallerName) &&
            notifCallerName.any { it.isLetter() }
        val confirmedName = session.confirmedCallerName?.trim().orEmpty()
        val hasRichConfirmedName = confirmedName.isNotEmpty() &&
            !isGenericCallTitle(confirmedName) &&
            confirmedName.any { it.isLetter() }

        val resolvedCallerName = when {
            !session.contactInfo?.displayName.isNullOrBlank() -> session.contactInfo!!.displayName
            hasRichNotifCallerName -> notifCallerName
            hasRichConfirmedName -> confirmedName
            !session.formattedNumber.isNullOrBlank() -> session.formattedNumber!!
            notifCallerName.isNotEmpty() && !isGenericCallTitle(notifCallerName) -> notifCallerName
            confirmedName.isNotEmpty() && !isGenericCallTitle(confirmedName) -> confirmedName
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
            avatar = session.contactInfo?.avatar ?: notif?.avatar ?: session.confirmedAvatar,
            acceptIntent = notif?.acceptIntent,
            declineIntent = notif?.declineIntent,
            contentIntent = notif?.contentIntent,
            speakerIntent = notif?.speakerIntent,
            isOutgoing = session.isOutgoing,
            notificationKey = session.notificationKey,
            autoExpandOnArrival = !isOngoing
        )
    }

    private fun mergeContactIntoPayload(
        payload: IslandPayload.IncomingCall,
        contactInfo: CallContactInfo
    ): IslandPayload.IncomingCall {
        val curName = payload.callerName.trim()
        val shouldReplaceName = curName.isEmpty() ||
            isGenericCallTitle(curName) ||
            !curName.any { it.isLetter() }
        val nextName = if (shouldReplaceName && contactInfo.displayName.isNotBlank()) {
            contactInfo.displayName
        } else {
            payload.callerName
        }
        val nextAvatar = payload.avatar ?: contactInfo.avatar
        return payload.copy(
            callerName = nextName,
            avatar = nextAvatar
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
        val preservedCallerName = resolveMergedCallerName(existing?.callerName, incoming.callerName)
        val preservedAvatar = incoming.avatar ?: existing?.avatar

        return when {
            existing != null && !existing.isOngoing && incoming.isOngoing &&
                incoming.statusText.contains("gelen", ignoreCase = true) -> {
                existing.copy(
                    id = stableId,
                    callerName = preservedCallerName,
                    avatar = preservedAvatar,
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
                    callerName = preservedCallerName,
                    avatar = preservedAvatar,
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
                    callerName = preservedCallerName,
                    avatar = preservedAvatar,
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
                callerName = preservedCallerName,
                avatar = preservedAvatar,
                notificationKey = notificationKey
            )
        }
    }

    private fun resolveMergedCallerName(existingName: String?, incomingName: String): String {
        val inc = incomingName.trim()
        val ext = existingName?.trim().orEmpty()
        if (inc.isNotEmpty() && !isGenericCallTitle(inc)) {
            if (ext.isNotEmpty() && !isGenericCallTitle(ext) && ext.any { it.isLetter() } && !inc.any { it.isLetter() }) {
                return ext
            }
            return inc
        }
        if (ext.isNotEmpty() && !isGenericCallTitle(ext)) {
            return ext
        }
        return inc.ifEmpty { ext.ifEmpty { "Gelen Arama" } }
    }

    companion object {
        const val LOCAL_END_SUPPRESSION_MS = 1800L
        const val RECENT_WAITING_ANSWER_CONFIRM_MS = 5000L
        const val INVALID_SUBSCRIPTION_ID = -1
        private const val UNKNOWN_REALTIME = -1L

        fun extractSubscriptionId(intent: Intent?): Int {
            if (intent == null) return INVALID_SUBSCRIPTION_ID
            return runCatching {
                val primary = intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", INVALID_SUBSCRIPTION_ID)
                if (primary != INVALID_SUBSCRIPTION_ID) {
                    primary
                } else {
                    intent.getIntExtra("subscription", INVALID_SUBSCRIPTION_ID)
                }
            }.getOrDefault(INVALID_SUBSCRIPTION_ID)
        }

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

        internal val KNOWN_VOIP_PACKAGES = setOf(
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
                norm == "gorusme aktif" ||
                norm == "aktif gorusme" ||
                norm == "aktif arama" ||
                norm == "devam eden gorusme" ||
                norm == "devam eden arama" ||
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
