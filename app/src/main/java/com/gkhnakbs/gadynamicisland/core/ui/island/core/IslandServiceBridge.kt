package com.gkhnakbs.gadynamicisland.core.ui.island.core

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.view.View
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchStrengthController
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchTelemetryState
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallArbiterDecision
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallContactLookupResolver
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.DirectCallSessionArbiter
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.IslandNotificationListenerService
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.service.IslandAccessibilityService
import com.gkhnakbs.gadynamicisland.core.ui.island.shelf.ShelfItem
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

interface MediaTransportActions {
    fun togglePlayPause()
    fun skipToNext()
    fun skipToPrevious()
    fun seekToFraction(fraction: Float)
    fun toggleFavorite()
    fun openSourceApp()
}

interface TorchControlActions {
    fun setTorchEnabled(enabled: Boolean, showIslandAlert: Boolean = false)
    fun setTorchStrengthFraction(fraction: Float)
    fun triggerTorchIslandCard()
}

interface ShelfControlActions {
    fun startGlobalDragOut(sourceView: View, item: ShelfItem): Boolean
    fun clearShelf()
}

interface CallNotificationActions {
    fun triggerActiveCallSpeakerAction(callId: String?): Boolean
}

interface TelephonyControlActions {
    fun onPhoneStatePermissionGranted()
}

/**
 * Uygulama katmanı (MainActivity, Bildirim/Medya dinleyicileri, Notch Shelf) ile
 * IslandAccessibilityService arasındaki sıfır-gecikmeli tekil (Singleton) bağlantı köprüsü.
 *
 * Bellek Sızıntısı Koruması (Zero StaticFieldLeak):
 * Bu singleton içinde Android Context barındıran hiçbir sınıf statik alanda tutulmaz.
 * Servis yöneticileri yalnızca yaşam döngüleri boyunca WeakReference<Interface> üzerinden
 * komut alır ve saf @Immutable StateFlow verilerini günceller.
 */
object IslandServiceBridge {

    /**
     * Tüm ada durumlarını ve öncelik kuyruğunu yöneten tekil orkestratör.
     */
    val orchestrator: IslandEventOrchestrator = IslandEventOrchestrator()

    /**
     * Kamera deliği (DisplayCutout) X ekseni piksel kalibrasyon akışı (-50px..+50px).
     */
    val offsetXFlow: MutableStateFlow<Int> = MutableStateFlow(0)

    /**
     * Kamera deliği (DisplayCutout) Y ekseni piksel kalibrasyon akışı (-30px..+50px).
     */
    val offsetYFlow: MutableStateFlow<Int> = MutableStateFlow(0)

    private val _isServiceConnected = MutableStateFlow(false)
    val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

    private val _isNotificationListenerConnected = MutableStateFlow(false)
    val isNotificationListenerConnected: StateFlow<Boolean> = _isNotificationListenerConnected.asStateFlow()

    private val _torchStateFlow = MutableStateFlow(
        TorchTelemetryState(
            isAvailable = true,
            isEnabled = false,
            currentLevel = 3,
            maxLevel = 5,
            supportsStrengthControl = true
        )
    )
    val torchStateFlow: StateFlow<TorchTelemetryState> = _torchStateFlow.asStateFlow()

    private val _shelfItemsFlow = MutableStateFlow<List<ShelfItem>>(emptyList())
    val shelfItemsFlow: StateFlow<List<ShelfItem>> = _shelfItemsFlow.asStateFlow()

    private val _cutoutGeometryFlow = MutableStateFlow<CutoutGeometry?>(null)
    val cutoutGeometryFlow: StateFlow<CutoutGeometry?> = _cutoutGeometryFlow.asStateFlow()

    @Volatile
    private var mediaActionsRef: WeakReference<MediaTransportActions>? = null

    @Volatile
    private var torchActionsRef: WeakReference<TorchControlActions>? = null

    @Volatile
    private var shelfActionsRef: WeakReference<ShelfControlActions>? = null

    @Volatile
    private var callNotificationActionsRef: WeakReference<CallNotificationActions>? = null

    @Volatile
    private var telephonyActionsRef: WeakReference<TelephonyControlActions>? = null

    internal val callSessionArbiter = DirectCallSessionArbiter()
    private val callContactResolver = CallContactLookupResolver()

    internal fun setServiceConnected(connected: Boolean) {
        _isServiceConnected.value = connected
    }

    internal fun setNotificationListenerConnected(connected: Boolean) {
        _isNotificationListenerConnected.value = connected
    }

    internal fun updateTorchState(state: TorchTelemetryState) {
        _torchStateFlow.value = state
    }

    internal fun updateShelfItems(items: List<ShelfItem>) {
        _shelfItemsFlow.value = items
    }

    internal fun updateCutoutGeometry(geometry: CutoutGeometry) {
        _cutoutGeometryFlow.value = geometry
    }

    internal fun bindMediaTransportActions(actions: MediaTransportActions?) {
        mediaActionsRef = actions?.let { WeakReference(it) }
    }

    internal fun bindTorchControlActions(actions: TorchControlActions?) {
        torchActionsRef = actions?.let { WeakReference(it) }
    }

    internal fun bindShelfControlActions(actions: ShelfControlActions?) {
        shelfActionsRef = actions?.let { WeakReference(it) }
    }

    internal fun bindCallNotificationActions(actions: CallNotificationActions?) {
        callNotificationActionsRef = actions?.let { WeakReference(it) }
    }

    internal fun bindTelephonyControlActions(actions: TelephonyControlActions?) {
        telephonyActionsRef = actions?.let { WeakReference(it) }
    }

    fun notifyPhoneStatePermissionGranted() {
        telephonyActionsRef?.get()?.onPhoneStatePermissionGranted()
    }

    // =========================================================================
    // MEDYA KOMUT YÖNLENDİRİCİLERİ (Aktif Oturum veya Simülasyon Fallback)
    // =========================================================================
    fun dispatchMediaTogglePlayPause() {
        val activeHandler = mediaActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.togglePlayPause()
            return
        }

        val currentMedia = findActiveMediaPayload() ?: return
        val now = SystemClock.elapsedRealtime()
        val effectiveDuration = if (currentMedia.durationMs > 0L) currentMedia.durationMs else 210_000L
        val anchor = MediaTimelineAnchor(
            anchorPositionMs = currentMedia.anchorPositionMs,
            anchorElapsedRealtimeMs = currentMedia.timelineAnchorRealtimeMs.takeIf { it > 0L } ?: now,
            durationMs = effectiveDuration,
            playbackSpeed = currentMedia.playbackSpeed,
            isPlaying = currentMedia.isPlaying
        )
        val frozenPos = anchor.computeCurrentPositionMs(now)
        orchestrator.updateMedia(
            currentMedia.copy(
                isPlaying = !currentMedia.isPlaying,
                anchorPositionMs = frozenPos,
                timelineAnchorRealtimeMs = now,
                progressFraction = anchor.computeProgressFraction(now)
            )
        )
    }

    fun dispatchMediaSkipNext() {
        val activeHandler = mediaActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.skipToNext()
            return
        }
        val currentMedia = findActiveMediaPayload() ?: return
        orchestrator.updateMedia(
            currentMedia.copy(
                anchorPositionMs = 0L,
                timelineAnchorRealtimeMs = SystemClock.elapsedRealtime(),
                progressFraction = 0f
            )
        )
    }

    fun dispatchMediaSkipPrevious() {
        val activeHandler = mediaActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.skipToPrevious()
            return
        }
        val currentMedia = findActiveMediaPayload() ?: return
        val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        orchestrator.updateMedia(
            currentMedia.copy(
                anchorPositionMs = 0L,
                timelineAnchorRealtimeMs = now,
                progressFraction = 0f
            )
        )
    }

    fun dispatchMediaSeekToFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val activeHandler = mediaActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.seekToFraction(clamped)
            return
        }
        val currentMedia = findActiveMediaPayload() ?: return
        val effectiveDuration = if (currentMedia.durationMs > 0L) currentMedia.durationMs else 230_000L
        val targetPosMs = (effectiveDuration * clamped).toLong()
        val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        orchestrator.updateMedia(
            currentMedia.copy(
                anchorPositionMs = targetPosMs,
                timelineAnchorRealtimeMs = now,
                progressFraction = clamped
            )
        )
    }

    fun dispatchMediaToggleFavorite() {
        val activeHandler = mediaActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.toggleFavorite()
            return
        }
        val currentMedia = findActiveMediaPayload() ?: return
        orchestrator.updateMedia(
            currentMedia.copy(
                isFavorite = !currentMedia.isFavorite
            )
        )
    }

    fun dispatchMediaOpenSourceApp() {
        orchestrator.collapseToCompact()
        mediaActionsRef?.get()?.openSourceApp()
    }

    private fun findActiveMediaPayload(): IslandPayload.Media? {
        orchestrator.currentMedia?.let { return it }
        return when (val currentUi = orchestrator.uiState.value) {
            is IslandUiState.Compact -> currentUi.payload as? IslandPayload.Media
            is IslandUiState.Expanded -> currentUi.payload as? IslandPayload.Media
            is IslandUiState.Split ->
                (currentUi.primary as? IslandPayload.Media) ?: (currentUi.secondary as? IslandPayload.Media)
            IslandUiState.Hidden -> null
        }
    }

    // =========================================================================
    // EL FENERİ (TORCH) KOMUT YÖNLENDİRİCİLERİ
    // =========================================================================
    fun dispatchTorchEnabled(enabled: Boolean, showIslandAlert: Boolean = false) {
        val activeHandler = torchActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.setTorchEnabled(enabled, showIslandAlert)
            return
        }
        val current = _torchStateFlow.value
        val updated = current.copy(isEnabled = enabled)
        _torchStateFlow.value = updated
    }

    fun dispatchTorchStrengthFraction(fraction: Float) {
        val activeHandler = torchActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.setTorchStrengthFraction(fraction)
            return
        }
        val clamped = fraction.coerceIn(0f, 1f)
        val current = _torchStateFlow.value
        val maxLvl = current.maxLevel.coerceAtLeast(5)
        val level = (clamped * maxLvl).roundToInt().coerceIn(1, maxLvl)
        _torchStateFlow.value = current.copy(
            isEnabled = clamped > 0.02f,
            currentLevel = level,
            maxLevel = maxLvl,
            supportsStrengthControl = true
        )
    }

    fun dispatchTriggerTorchIslandCard() {
        val activeHandler = torchActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.triggerTorchIslandCard()
            return
        }
        val current = _torchStateFlow.value
        val updated = current.copy(
            isEnabled = true,
            maxLevel = current.maxLevel.coerceAtLeast(5),
            currentLevel = current.currentLevel.coerceIn(1, 5),
            supportsStrengthControl = true
        )
        _torchStateFlow.value = updated
        val pct = (updated.strengthFraction * 100f).roundToInt()
        orchestrator.postTransientAlert(
            IslandPayload.TransientSystemAlert(
                id = TorchStrengthController.TORCH_ALERT_ID,
                title = "El Feneri",
                subtitle = "Seviye ${updated.currentLevel}/${updated.maxLevel} • Kaydırarak ayarla",
                badgeText = "%$pct",
                durationMillis = 5000L,
                accentColor = TorchStrengthController.TORCH_ACCENT_COLOR
            )
        )
    }

    // =========================================================================
    // NOTCH SHELF (ÇENTİK SEPETİ) KOMUT YÖNLENDİRİCİLERİ
    // =========================================================================
    fun dispatchStartGlobalDragOut(sourceView: View, item: ShelfItem): Boolean {
        return shelfActionsRef?.get()?.startGlobalDragOut(sourceView, item) ?: false
    }

    fun dispatchClearShelf() {
        val activeHandler = shelfActionsRef?.get()
        if (activeHandler != null) {
            activeHandler.clearShelf()
        } else {
            _shelfItemsFlow.value = emptyList()
            orchestrator.updateShelf(null)
        }
    }

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var speakerRoutingJob: Job? = null
    @Volatile
    internal var pendingSpeakerphoneOnAnswer: Boolean = false
        private set

    @Volatile
    private var lastAnswerRealtimeMs: Long = 0L

    @Volatile
    private var lastDialerSpeakerClickMs: Long = 0L

    internal fun isCallAnswerTransitionActive(nowRealtimeMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val last = lastAnswerRealtimeMs
        return last > 0L && (nowRealtimeMs - last) in 0L..4500L
    }

    internal fun shouldSendAcceptIntentOnAnswer(
        isSystemCellularRinging: Boolean,
        telecomAcceptSucceeded: Boolean
    ): Boolean {
        // Hücresel/Telecom araması TelecomManager.acceptRingingCall() ile arka planda yanıtlandıysa
        // acceptIntent (InCallActivity startActivity) tetiklenmez; böylece tam ekran arama ekranı
        // açılıp Ongoing bildirimindeki Hoparlör aksiyonunu bastırmaz.
        return !isSystemCellularRinging || !telecomAcceptSucceeded
    }

    /**
     * Gelen aramayı normal (ahize) veya hoparlör açık (Speakerphone) modda yanıtlar.
     *
     * Kök Neden Çözümü (Android 13/14/15/16 Telecom & One UI):
     * 1. Hücresel aramalarda önce TelecomManager.acceptRingingCall() kullanılarak arama arka planda
     *    yanıtlanır; tam ekran InCallActivity açılmadığı için Dialer anında "Hoparlör" aksiyonlu
     *    Ongoing bildirimini yayınlar.
     * 2. Android 14+ AudioDeviceBroker'da MODE_IN_CALL sahibi uid 1000 (Telecom) olduğu için
     *    yalnızca AudioManager çağrısı yetmez; Ongoing bildirimindeki gerçek Hoparlör PendingIntent'i
     *    veya Samsung RemoteViews mini-controller Hoparlör butonu tetiklenir ve gerçek iletişim
     *    cihazı (TYPE_BUILTIN_SPEAKER) doğrulanana dek çift-tıklama korumalı izlenir.
     */
    @SuppressLint("MissingPermission")
    fun dispatchAnswerCall(
        context: Context,
        call: IslandPayload.IncomingCall,
        enableSpeakerphone: Boolean
    ) {
        val appContext = context.applicationContext ?: context
        val nowRealtime = SystemClock.elapsedRealtime()
        lastAnswerRealtimeMs = nowRealtime
        lastDialerSpeakerClickMs = 0L
        pendingSpeakerphoneOnAnswer = enableSpeakerphone

        val isSystemRinging = isDeviceCurrentlyRinging(appContext)
        var telecomAccepted = false
        if (isSystemRinging) {
            telecomAccepted = runCatching {
                val telecom = appContext.getSystemService(TelecomManager::class.java)
                if (telecom != null) {
                    @Suppress("DEPRECATION")
                    telecom.acceptRingingCall()
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }
        if (shouldSendAcceptIntentOnAnswer(isSystemRinging, telecomAccepted)) {
            sendPendingIntentAllowingBackgroundLaunch(appContext, call.acceptIntent)
        }

        // Dinamik Ada durumunu yanıtlanmış (isOngoing = true) hale getir ve küçültülmüş (Compact) görüşme kapsülüne geç
        val nowEpoch = System.currentTimeMillis()
        val decision = callSessionArbiter.onLocalAnswerDispatched(
            enableSpeakerphone = enableSpeakerphone,
            nowEpochMillis = nowEpoch
        )
        if (decision is CallArbiterDecision.PublishCall) {
            applyCallArbiterDecision(decision)
        } else {
            val activeCall = orchestrator.currentCall ?: call
            orchestrator.updateCall(
                activeCall.copy(
                    isOngoing = true,
                    isSpeakerphoneOn = enableSpeakerphone,
                    callStartEpochMillis = activeCall.callStartEpochMillis.takeIf { it > 0L } ?: nowEpoch,
                    statusText = if (enableSpeakerphone) "Hoparlör Açık" else "Görüşme Aktif",
                    autoExpandOnArrival = false
                )
            )
            orchestrator.collapseToCompact()
        }

        speakerRoutingJob?.cancel()
        if (!enableSpeakerphone) {
            applySpeakerphoneRoute(appContext, false)
            return
        }

        applySpeakerphoneRoute(appContext, true)
        speakerRoutingJob = bridgeScope.launch(Dispatchers.Main) {
            val audioManager = appContext.getSystemService(AudioManager::class.java)
            var dialerSpeakerClicks = 0
            var verifiedPostActiveHold = false

            repeat(26) {
                delay(160L)
                if (!pendingSpeakerphoneOnAnswer) return@launch

                val inActiveCall = isDeviceInActiveCallSession(appContext, audioManager)
                val speakerAlreadyOn = isSystemSpeakerphoneActive(audioManager)

                if (inActiveCall && speakerAlreadyOn) {
                    if (!verifiedPostActiveHold) {
                        // Samsung Telecom'un ANSWERED -> ACTIVE geçişinde (+275ms) ahizeye geri
                        // döndürme ihtimaline karşı bir kez daha doğrula:
                        verifiedPostActiveHold = true
                        delay(420L)
                        if (isSystemSpeakerphoneActive(audioManager)) {
                            pendingSpeakerphoneOnAnswer = false
                            return@launch
                        }
                    } else {
                        pendingSpeakerphoneOnAnswer = false
                        return@launch
                    }
                }

                if (inActiveCall && !speakerAlreadyOn) {
                    applySpeakerphoneRoute(appContext, true)
                    val now = SystemClock.elapsedRealtime()
                    if (dialerSpeakerClicks < 3 && (now - lastDialerSpeakerClickMs) >= 650L) {
                        val targetCall = orchestrator.currentCall ?: call
                        val clicked = triggerDialerSpeakerControl(appContext, targetCall)
                        if (clicked) {
                            lastDialerSpeakerClickMs = now
                            dialerSpeakerClicks++
                        }
                    }
                }
            }
            pendingSpeakerphoneOnAnswer = false
        }
    }

    internal fun onOngoingCallNotificationUpdated(
        context: Context,
        call: IslandPayload.IncomingCall
    ) {
        if (!pendingSpeakerphoneOnAnswer) return
        val appContext = context.applicationContext ?: context
        bridgeScope.launch(Dispatchers.Main) {
            if (!pendingSpeakerphoneOnAnswer) return@launch
            val audioManager = appContext.getSystemService(AudioManager::class.java)
            if (isSystemSpeakerphoneActive(audioManager)) {
                return@launch
            }
            val now = SystemClock.elapsedRealtime()
            if ((now - lastDialerSpeakerClickMs) >= 650L) {
                if (triggerDialerSpeakerControl(appContext, call)) {
                    lastDialerSpeakerClickMs = now
                }
            }
            applySpeakerphoneRoute(appContext, true)
        }
    }

    /**
     * Aktif görüşme sırasında hoparlör (Speakerphone) durumunu açıp kapatır.
     */
    fun dispatchToggleCallSpeakerphone(
        context: Context,
        call: IslandPayload.IncomingCall
    ) {
        val appContext = context.applicationContext ?: context
        val nextSpeakerState = !call.isSpeakerphoneOn
        pendingSpeakerphoneOnAnswer = false
        speakerRoutingJob?.cancel()

        val activeCall = orchestrator.currentCall ?: call
        triggerDialerSpeakerControl(appContext, activeCall)
        applySpeakerphoneRoute(appContext, nextSpeakerState)

        val decision = callSessionArbiter.onSpeakerphoneStateChanged(nextSpeakerState)
        if (decision is CallArbiterDecision.PublishCall) {
            applyCallArbiterDecision(decision)
        } else {
            orchestrator.updateCall(
                activeCall.copy(
                    isSpeakerphoneOn = nextSpeakerState,
                    statusText = if (nextSpeakerState) "Hoparlör Açık" else "Görüşme Aktif"
                )
            )
        }
    }

    private fun triggerDialerSpeakerControl(
        context: Context,
        call: IslandPayload.IncomingCall
    ): Boolean {
        val liveTriggered = callNotificationActionsRef?.get()
            ?.triggerActiveCallSpeakerAction(call.id) == true
        if (liveTriggered) return true

        val speakerPi = orchestrator.currentCall?.speakerIntent ?: call.speakerIntent
        if (speakerPi != null) {
            return sendPendingIntentAllowingBackgroundLaunch(context, speakerPi)
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun isDeviceCurrentlyRinging(context: Context): Boolean {
        val telephonyRinging = runCatching {
            val tm = context.getSystemService(TelephonyManager::class.java)
            tm?.callState == TelephonyManager.CALL_STATE_RINGING
        }.getOrDefault(false)
        if (telephonyRinging) return true

        return runCatching {
            val am = context.getSystemService(AudioManager::class.java)
            am?.mode == AudioManager.MODE_RINGTONE
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun isDeviceInActiveCallSession(
        context: Context,
        audioManager: AudioManager?
    ): Boolean {
        val offHook = runCatching {
            val tm = context.getSystemService(TelephonyManager::class.java)
            tm?.callState == TelephonyManager.CALL_STATE_OFFHOOK
        }.getOrDefault(false)
        if (offHook) return true

        val mode = audioManager?.mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    @Suppress("DEPRECATION")
    private fun isSystemSpeakerphoneActive(audioManager: AudioManager?): Boolean {
        if (audioManager == null) return false
        val commSpeaker = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            } else {
                false
            }
        }.getOrDefault(false)
        return commSpeaker || runCatching { audioManager.isSpeakerphoneOn }.getOrDefault(false)
    }

    /**
     * Gelen veya devam eden aramayı reddeder / sonlandırır.
     */
    @SuppressLint("MissingPermission")
    fun dispatchDeclineOrEndCall(
        context: Context,
        call: IslandPayload.IncomingCall
    ) {
        val appContext = context.applicationContext ?: context
        pendingSpeakerphoneOnAnswer = false
        speakerRoutingJob?.cancel()
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        callSessionArbiter.onLocalEndCallDispatched(nowRealtime)
        sendPendingIntentAllowingBackgroundLaunch(appContext, call.declineIntent)
        runCatching {
            val telecom = appContext.getSystemService(TelecomManager::class.java)
            @Suppress("DEPRECATION")
            telecom?.endCall()
        }
        orchestrator.updateCall(null)
    }

    /**
     * Doğrudan Telephony katmanından (`PhoneStateReceiver` / `TelephonyCallback`) gelen
     * gelen ve giden hücresel çağrı durumlarını işler, numara varsa rehberden kişi çözer.
     */
    fun onDirectTelephonyCallState(
        context: Context,
        callState: Int,
        rawPhoneNumber: String?,
        isInitialCallback: Boolean = false
    ) {
        val appContext = context.applicationContext ?: context
        val defaultDialerPkg = resolveDefaultDialerPackage(appContext)
        val dialerLabel = resolveDefaultDialerLabel(appContext, defaultDialerPkg)
        val nowEpoch = System.currentTimeMillis()
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)

        val decision = callSessionArbiter.onTelephonyStateChanged(
            callState = callState,
            rawPhoneNumber = rawPhoneNumber,
            defaultDialerAppLabel = dialerLabel,
            nowEpochMillis = nowEpoch,
            nowRealtimeMs = nowRealtime,
            isInitialRegistration = isInitialCallback
        )
        applyCallArbiterDecision(decision)

        val cleanNumber = rawPhoneNumber?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanNumber != null &&
            (callState == TelephonyManager.CALL_STATE_RINGING || callState == TelephonyManager.CALL_STATE_OFFHOOK)
        ) {
            bridgeScope.launch(Dispatchers.IO) {
                val contactInfo = callContactResolver.resolveContact(appContext, cleanNumber) ?: return@launch
                val resolvedDecision = callSessionArbiter.onContactResolved(cleanNumber, contactInfo)
                applyCallArbiterDecision(resolvedDecision)
            }
        }
    }

    fun onCallNotificationPosted(
        context: Context,
        notificationKey: String,
        packageName: String,
        parsedCall: IslandPayload.IncomingCall
    ) {
        val appContext = context.applicationContext ?: context
        val defaultDialerPkg = resolveDefaultDialerPackage(appContext)
        val nowEpoch = System.currentTimeMillis()
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)

        val decision = callSessionArbiter.onNotificationPosted(
            notificationKey = notificationKey,
            packageName = packageName,
            parsed = parsedCall,
            defaultDialerPackage = defaultDialerPkg,
            nowEpochMillis = nowEpoch,
            nowRealtimeMs = nowRealtime,
            pendingSpeakerphoneOnAnswer = pendingSpeakerphoneOnAnswer
        )
        applyCallArbiterDecision(decision)
        if (decision is CallArbiterDecision.PublishCall && decision.payload.isOngoing) {
            onOngoingCallNotificationUpdated(appContext, decision.payload)
        }
    }

    fun onCallNotificationRemoved(
        notificationKey: String,
        isSystemOffHook: Boolean
    ): Boolean {
        val decision = callSessionArbiter.onNotificationRemoved(
            notificationKey = notificationKey,
            isSystemOffHook = isSystemOffHook
        )
        applyCallArbiterDecision(decision)
        return decision != CallArbiterDecision.NoChange
    }

    fun onHardwareCommunicationSpeakerChanged(isSpeakerActive: Boolean) {
        val current = orchestrator.currentCall
        if (current != null && (current.id.startsWith("spec_") || current.id.startsWith("state0"))) {
            return
        }
        if (pendingSpeakerphoneOnAnswer && !isSpeakerActive) {
            return
        }
        val decision = callSessionArbiter.onSpeakerphoneStateChanged(isSpeakerActive)
        applyCallArbiterDecision(decision)
    }

    internal fun resetCallArbiterForTest() {
        callSessionArbiter.reset()
    }

    private fun applyCallArbiterDecision(decision: CallArbiterDecision) {
        when (decision) {
            CallArbiterDecision.NoChange -> Unit
            CallArbiterDecision.ClearCall -> {
                pendingSpeakerphoneOnAnswer = false
                speakerRoutingJob?.cancel()
                orchestrator.updateCall(null)
            }
            is CallArbiterDecision.PublishCall -> {
                orchestrator.updateCall(decision.payload)
                if (decision.shouldCollapseToCompact) {
                    orchestrator.collapseToCompact()
                }
            }
        }
    }

    private fun resolveDefaultDialerPackage(context: Context): String? {
        return runCatching {
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        }.getOrNull()
    }

    private fun resolveDefaultDialerLabel(context: Context, dialerPkg: String?): String {
        if (dialerPkg.isNullOrBlank()) return "Telefon"
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(dialerPkg, 0)
            pm.getApplicationLabel(info).toString().takeIf { it.isNotBlank() } ?: "Telefon"
        }.getOrDefault("Telefon")
    }

    fun dispatchOpenNavigationApp(context: Context, navigation: IslandPayload.Navigation) {
        val intent = navigation.contentIntent ?: return
        val appContext = context.applicationContext ?: context
        sendPendingIntentAllowingBackgroundLaunch(appContext, intent)
        orchestrator.collapseToCompact()
    }

    /**
     * Gelen aramanın zil sesini susturur ve adayı kompakt kapsüle küçültür.
     */
    @SuppressLint("MissingPermission")
    fun dispatchSilenceCallRinger(context: Context) {
        val appContext = context.applicationContext ?: context
        runCatching {
            val telecom = appContext.getSystemService(TelecomManager::class.java)
            telecom?.silenceRinger()
        }
        orchestrator.collapseToCompact()
    }

    /**
     * Arama kartına dokunulduğunda ilgili telefon / VoIP uygulamasını açar.
     */
    fun dispatchOpenCallApp(context: Context, call: IslandPayload.IncomingCall) {
        val appContext = context.applicationContext ?: context
        val targetIntent = call.contentIntent ?: call.acceptIntent
        if (targetIntent != null) {
            sendPendingIntentAllowingBackgroundLaunch(appContext, targetIntent)
        } else {
            val launchIntent = runCatching {
                val dialerPkg = resolveDefaultDialerPackage(appContext)
                dialerPkg?.let { appContext.packageManager.getLaunchIntentForPackage(it) }
            }.getOrNull() ?: Intent(Intent.ACTION_DIAL)
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { appContext.startActivity(launchIntent) }
        }
        orchestrator.collapseToCompact()
    }

    private fun applySpeakerphoneRoute(context: Context, enabled: Boolean) {
        runCatching {
            val audioManager = context.getSystemService(AudioManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (enabled) {
                    val speakerDevice = audioManager.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speakerDevice != null) {
                        audioManager.setCommunicationDevice(speakerDevice)
                    }
                } else {
                    audioManager.clearCommunicationDevice()
                }
            }
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = enabled
        }
    }

    internal fun sendCallPendingIntent(
        context: Context,
        pendingIntent: PendingIntent?
    ): Boolean = sendPendingIntentAllowingBackgroundLaunch(context, pendingIntent)

    private fun sendPendingIntentAllowingBackgroundLaunch(
        context: Context,
        pendingIntent: PendingIntent?
    ): Boolean {
        if (pendingIntent == null) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    )
                pendingIntent.send(
                    context,
                    0,
                    null,
                    null,
                    null,
                    null,
                    options.toBundle()
                )
            } else {
                pendingIntent.send()
            }
            true
        }.recoverCatching {
            pendingIntent.send()
            true
        }.getOrDefault(false)
    }

    /**
     * Doğrudan SMS_RECEIVED yayını ile Bildirim Dinleyicisi (NotificationListenerService) arasında
     * aynı OTP kodunun birkaç saniye içinde iki kez tetiklenmesini engelleyen tekilleştirme penceresi.
     */
    internal const val OTP_DEDUP_WINDOW_MS = 4500L

    @Volatile
    private var lastDispatchedOtpCode: String? = null

    @Volatile
    private var lastDispatchedOtpRealtimeMs: Long = -10_000L

    internal fun shouldAcceptOtp(
        otpCode: String,
        nowRealtimeMs: Long
    ): Boolean {
        val clean = otpCode.trim()
        if (clean.isEmpty()) return false
        val prevCode = lastDispatchedOtpCode
        val elapsed = nowRealtimeMs - lastDispatchedOtpRealtimeMs
        if (prevCode == clean && elapsed in 0L until OTP_DEDUP_WINDOW_MS) {
            return false
        }
        lastDispatchedOtpCode = clean
        lastDispatchedOtpRealtimeMs = nowRealtimeMs
        return true
    }

    internal fun resetOtpDeduplicationForTest() {
        lastDispatchedOtpCode = null
        lastDispatchedOtpRealtimeMs = -10_000L
    }

    fun postOtpAlertFromDirectSms(
        otpCode: String,
        senderTitle: String
    ) {
        val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (!shouldAcceptOtp(otpCode, now)) return
        orchestrator.postTransientAlert(
            com.gkhnakbs.gadynamicisland.core.ui.island.notification.SmsOtpReceiver.buildDirectSmsOtpPayload(
                otpCode = otpCode,
                senderTitle = senderTitle
            )
        )
    }

    fun postOtpAlertFromNotification(alert: IslandPayload.TransientSystemAlert) {
        val code = alert.copyableText?.trim()
        if (!code.isNullOrEmpty()) {
            val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
            if (!shouldAcceptOtp(code, now)) return
        }
        orchestrator.postTransientAlert(alert)
    }

    /**
     * Ayıklanan OTP doğrulama kodunu tek dokunuşla sistem panosuna (ClipboardManager) kopyalar,
     * adada "Kopyalandı ✓" görsel onayını gösterir ve kısa süre sonra adayı kapatır.
     */
    fun copyOtpToClipboard(context: Context, alert: IslandPayload.TransientSystemAlert) {
        val codeToCopy = alert.copyableText?.takeIf { it.isNotBlank() } ?: return
        runCatching {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("OTP Code", codeToCopy))
        }
        orchestrator.postTransientAlert(
            alert.copy(
                title = alert.title,
                subtitle = "$codeToCopy panoya kopyalandı",
                badgeText = "Kopyalandı ✓",
                copyableText = null,
                accentColor = ObsidianColors.AccentEmerald,
                durationMillis = 1200L
            )
        )
        orchestrator.dismissTransientAlertAfterDelay(1050L)
    }

    fun updateOffsetsPx(offsetX: Int, offsetY: Int) {
        offsetXFlow.value = offsetX.coerceIn(-50, 50)
        offsetYFlow.value = offsetY.coerceIn(-30, 50)
    }

    fun resetOffsets() {
        offsetXFlow.value = 0
        offsetYFlow.value = 0
    }

    enum class ServiceConnectionState {
        PERMISSION_REQUIRED,
        CONNECTING,
        CONNECTED
    }

    fun resolveServiceConnectionState(
        hasPermissionInSettings: Boolean,
        isLiveConnected: Boolean
    ): ServiceConnectionState = when {
        isLiveConnected -> ServiceConnectionState.CONNECTED
        hasPermissionInSettings -> ServiceConnectionState.CONNECTING
        else -> ServiceConnectionState.PERMISSION_REQUIRED
    }

    internal const val REBIND_COOLDOWN_MS = 1500L

    @Volatile
    private var lastNotificationRebindRealtimeMs: Long = -10_000L

    internal fun shouldRequestNotificationListenerRebind(
        hasPermissionInSettings: Boolean,
        isLiveConnected: Boolean,
        force: Boolean,
        nowRealtimeMs: Long
    ): Boolean {
        if (!hasPermissionInSettings || isLiveConnected) return false
        if (!force) {
            val elapsed = nowRealtimeMs - lastNotificationRebindRealtimeMs
            if (elapsed in 0L until REBIND_COOLDOWN_MS) {
                return false
            }
        }
        lastNotificationRebindRealtimeMs = nowRealtimeMs
        return true
    }

    internal fun resetRebindStateForTest() {
        lastNotificationRebindRealtimeMs = -10_000L
    }

    fun ensureNotificationListenerReboundIfPermitted(
        context: Context,
        force: Boolean = false
    ): Boolean {
        val appContext = context.applicationContext ?: context
        val hasPerm = hasNotificationListenerPermissionInSettings(appContext)
        val isConnected = _isNotificationListenerConnected.value
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (!shouldRequestNotificationListenerRebind(
                hasPermissionInSettings = hasPerm,
                isLiveConnected = isConnected,
                force = force,
                nowRealtimeMs = nowRealtime
            )
        ) {
            return false
        }

        val component = ComponentName(appContext, IslandNotificationListenerService::class.java)
        runCatching {
            val pm = appContext.packageManager
            if (pm.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
        return runCatching {
            NotificationListenerService.requestRebind(component)
            true
        }.getOrDefault(false)
    }

    /**
     * Sistem ayarlarından IslandAccessibilityService izninin verilip verilmediğini kontrol eder
     * (servisin canlı olarak bağlanıp bağlanmadığından bağımsızdır).
     */
    fun hasAccessibilityPermissionInSettings(context: Context): Boolean {
        val expectedComponent = ComponentName(context, IslandAccessibilityService::class.java)
        val enabledServices = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        }.getOrNull() ?: return false

        return enabledServices
            .split(':')
            .any { ComponentName.unflattenFromString(it) == expectedComponent }
    }

    /**
     * Sistem ayarlarından IslandNotificationListenerService izninin verilip verilmediğini kontrol eder
     * (servisin canlı olarak bağlanıp bağlanmadığından bağımsızdır).
     */
    fun hasNotificationListenerPermissionInSettings(context: Context): Boolean {
        val expectedComponent = ComponentName(context, IslandNotificationListenerService::class.java)
        val enabledListeners = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            )
        }.getOrNull() ?: return false

        return enabledListeners
            .split(':')
            .any { ComponentName.unflattenFromString(it) == expectedComponent }
    }

    /**
     * Sistem ayarlarından IslandAccessibilityService'in etkin olup olmadığını kontrol eder.
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        return _isServiceConnected.value || hasAccessibilityPermissionInSettings(context)
    }

    /**
     * Sistem ayarlarından IslandNotificationListenerService'in etkin olup olmadığını kontrol eder.
     */
    fun isNotificationListenerEnabled(context: Context): Boolean {
        return _isNotificationListenerConnected.value || hasNotificationListenerPermissionInSettings(context)
    }
}
