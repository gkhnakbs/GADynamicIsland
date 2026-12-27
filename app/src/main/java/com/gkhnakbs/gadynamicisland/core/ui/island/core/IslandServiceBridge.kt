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
import android.provider.AlarmClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.view.View
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchStrengthController
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchTelemetryState
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallArbiterDecision
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.CallContactLookupResolver
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.DirectCallSessionArbiter
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.IslandNotificationListenerService
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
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
    fun reconcileActiveCallNotifications() = Unit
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

    private val _showIdlePillFlow = MutableStateFlow(true)
    val showIdlePillFlow: StateFlow<Boolean> = _showIdlePillFlow.asStateFlow()

    private val _hasSeenLongPressHintFlow = MutableStateFlow(true)
    val hasSeenLongPressHintFlow: StateFlow<Boolean> = _hasSeenLongPressHintFlow.asStateFlow()

    fun initPreferences(context: Context) {
        val enabled = IslandPreferences.isIdlePillEnabled(context)
        _showIdlePillFlow.value = enabled
        orchestrator.setIdlePillEnabled(enabled)
        _hasSeenLongPressHintFlow.value = IslandPreferences.hasSeenLongPressExpandHint(context)
    }

    fun setShowIdlePill(context: Context, enabled: Boolean) {
        IslandPreferences.setIdlePillEnabled(context, enabled)
        _showIdlePillFlow.value = enabled
        orchestrator.setIdlePillEnabled(enabled)
    }

    fun markLongPressHintSeen(context: Context) {
        if (!_hasSeenLongPressHintFlow.value) {
            _hasSeenLongPressHintFlow.value = true
        }
        IslandPreferences.setLongPressExpandHintShown(context, true)
    }

    fun resetLongPressHintForDebug(context: Context) {
        IslandPreferences.setLongPressExpandHintShown(context, false)
        _hasSeenLongPressHintFlow.value = false
    }

    fun maybeShowOneTimeLongPressHint(context: Context) {
        if (IslandDiagnostics.isEnabled) return
        if (IslandPreferences.hasSeenLongPressExpandHint(context)) return
        markLongPressHintSeen(context)
        orchestrator.postTransientAlert(
            IslandPayload.TransientSystemAlert(
                id = "hint_long_press_expand",
                title = "Dinamik Ada",
                subtitle = "Genişletmek için basılı tutun",
                badgeText = "Basılı tut",
                durationMillis = 2800L
            )
        )
    }

    private fun tryLaunchPackage(context: Context, packageName: String?): Boolean {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        val launchIntent = runCatching {
            context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }.getOrNull() ?: return false
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun dispatchOpenPayloadSourceApp(context: Context, payload: IslandPayload): Boolean {
        val appContext = context.applicationContext ?: context
        return when (payload) {
            is IslandPayload.Media -> {
                val activeHandler = mediaActionsRef?.get()
                if (activeHandler != null) {
                    orchestrator.collapseToCompact()
                    activeHandler.openSourceApp()
                    true
                } else {
                    val launched = tryLaunchPackage(appContext, payload.packageName)
                    if (launched) orchestrator.collapseToCompact()
                    launched
                }
            }
            is IslandPayload.Navigation -> {
                if (payload.contentIntent != null) {
                    dispatchOpenNavigationApp(appContext, payload)
                    true
                } else {
                    false
                }
            }
            is IslandPayload.IncomingCall -> {
                if (!orchestrator.isDemoPayloadId(payload.id)) {
                    dispatchOpenCallApp(appContext, payload)
                    true
                } else {
                    false
                }
            }
            is IslandPayload.Timer -> {
                val opened = sendPendingIntentAllowingBackgroundLaunch(appContext, payload.contentIntent) ||
                    tryLaunchPackage(appContext, payload.packageName) ||
                    (!orchestrator.isDemoPayloadId(payload.id) && runCatching {
                        val timerIntent = Intent(AlarmClock.ACTION_SHOW_TIMERS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        appContext.startActivity(timerIntent)
                        true
                    }.getOrDefault(false))
                if (opened) orchestrator.collapseToCompact()
                opened
            }
            is IslandPayload.Delivery -> {
                val opened = sendPendingIntentAllowingBackgroundLaunch(appContext, payload.contentIntent) ||
                    tryLaunchPackage(appContext, payload.packageName)
                if (opened) orchestrator.collapseToCompact()
                opened
            }
            is IslandPayload.TransientSystemAlert -> {
                if (!payload.copyableText.isNullOrBlank()) {
                    copyOtpToClipboard(appContext, payload)
                    true
                } else {
                    val opened = sendPendingIntentAllowingBackgroundLaunch(appContext, payload.contentIntent) ||
                        tryLaunchPackage(appContext, payload.packageName)
                    if (opened) orchestrator.collapseToCompact()
                    opened
                }
            }
            is IslandPayload.NotchShelf -> {
                val launched = tryLaunchPackage(appContext, appContext.packageName)
                if (launched) orchestrator.collapseToCompact()
                launched
            }
        }
    }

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
            IslandUiState.Hidden, IslandUiState.Idle -> null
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
    private var voipLivenessWatchdogJob: Job? = null
    private var audioNormalReconcileJob: Job? = null
    @Volatile
    private var cachedDialerPkg: String? = null
    @Volatile
    private var cachedDialerLabel: String = "Telefon"
    @Volatile
    private var cachedDialerAtRealtimeMs: Long = -100_000L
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
        if (orchestrator.isDemoPayloadId(call.id)) {
            handleDemoAnswerCall(call, enableSpeakerphone)
            return
        }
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

        // Dinamik Ada durumunu yanıtlanmış (isOngoing = true) hale getir ve 120Hz geçiş için Expanded modda tut
        val nowEpoch = System.currentTimeMillis()
        val decision = callSessionArbiter.onLocalAnswerDispatched(
            enableSpeakerphone = enableSpeakerphone,
            nowEpochMillis = nowEpoch,
            nowRealtimeMs = nowRealtime
        )
        if (decision is CallArbiterDecision.PublishCall) {
            orchestrator.onCallAnsweredFromIsland(decision.payload)
        } else {
            val activeCall = orchestrator.currentCall ?: call
            orchestrator.onCallAnsweredFromIsland(
                activeCall.copy(
                    isOngoing = true,
                    isSpeakerphoneOn = enableSpeakerphone,
                    callStartEpochMillis = activeCall.callStartEpochMillis.takeIf { it > 0L } ?: nowEpoch,
                    statusText = if (enableSpeakerphone) "Hoparlör Açık" else "Görüşme Aktif",
                    autoExpandOnArrival = false
                )
            )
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
        if (orchestrator.isDemoPayloadId(call.id)) {
            handleDemoToggleSpeakerphone(call)
            return
        }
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

    internal fun handleDemoAnswerCall(
        call: IslandPayload.IncomingCall,
        enableSpeakerphone: Boolean,
        nowEpochMillis: Long = System.currentTimeMillis()
    ) {
        val activeCall = orchestrator.currentCall?.takeIf { it.id == call.id } ?: call
        orchestrator.onCallAnsweredFromIsland(
            activeCall.copy(
                isOngoing = true,
                isSpeakerphoneOn = enableSpeakerphone,
                callStartEpochMillis = activeCall.callStartEpochMillis.takeIf { it > 0L } ?: nowEpochMillis,
                statusText = if (enableSpeakerphone) "Hoparlör Açık" else "Görüşme Aktif",
                autoExpandOnArrival = false
            )
        )
    }

    internal fun handleDemoToggleSpeakerphone(call: IslandPayload.IncomingCall) {
        val activeCall = orchestrator.currentCall?.takeIf { it.id == call.id } ?: call
        val nextSpeakerState = !activeCall.isSpeakerphoneOn
        orchestrator.updateCall(
            activeCall.copy(
                isSpeakerphoneOn = nextSpeakerState,
                statusText = if (nextSpeakerState) "Hoparlör Açık" else "Görüşme Aktif"
            )
        )
    }

    internal fun handleDemoDeclineOrEndCall() {
        orchestrator.updateCall(null)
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
        if (orchestrator.isDemoPayloadId(call.id)) {
            handleDemoDeclineOrEndCall()
            return
        }
        val appContext = context.applicationContext ?: context
        pendingSpeakerphoneOnAnswer = false
        speakerRoutingJob?.cancel()
        audioNormalReconcileJob?.cancel()
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        val endResult = callSessionArbiter.onLocalEndCallDispatched(
            nowRealtimeMs = nowRealtime,
            targetCallId = call.id,
            targetNotificationKey = call.notificationKey
        )
        syncVoipLivenessWatchdog()
        val declineSent = sendPendingIntentAllowingBackgroundLaunch(appContext, call.declineIntent)
        val shouldCallTelecomEnd = endResult.shouldInvokeTelecomEndCall &&
            (!endResult.onlyDecliningRingingCall || (!declineSent && isDeviceCurrentlyRinging(appContext)))
        if (shouldCallTelecomEnd) {
            runCatching {
                val telecom = appContext.getSystemService(TelecomManager::class.java)
                @Suppress("DEPRECATION")
                telecom?.endCall()
            }
        }
        applyCallArbiterDecision(endResult.decision)
    }

    /**
     * Doğrudan Telephony katmanından (`PhoneStateReceiver` / `TelephonyCallback`) gelen
     * gelen ve giden hücresel çağrı durumlarını işler, numara varsa rehberden kişi çözer.
     */
    fun onDirectTelephonyCallState(
        context: Context,
        callState: Int,
        rawPhoneNumber: String?,
        isInitialCallback: Boolean = false,
        subscriptionId: Int = DirectCallSessionArbiter.INVALID_SUBSCRIPTION_ID
    ) {
        val appContext = context.applicationContext ?: context
        val defaultDialerPkg = resolveDefaultDialerPackage(appContext)
        val dialerLabel = resolveDefaultDialerLabel(appContext, defaultDialerPkg)
        val nowEpoch = System.currentTimeMillis()
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        val isOtherCellularCallActive = callState == TelephonyManager.CALL_STATE_IDLE &&
            isTelephonyOffHook(appContext)

        val decision = callSessionArbiter.onTelephonyStateChanged(
            callState = callState,
            rawPhoneNumber = rawPhoneNumber,
            defaultDialerAppLabel = dialerLabel,
            nowEpochMillis = nowEpoch,
            nowRealtimeMs = nowRealtime,
            isInitialRegistration = isInitialCallback,
            subscriptionId = subscriptionId,
            isOtherCellularCallActive = isOtherCellularCallActive
        )
        applyCallArbiterDecision(decision)

        val cleanNumber = rawPhoneNumber?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanNumber != null &&
            (callState == TelephonyManager.CALL_STATE_RINGING || callState == TelephonyManager.CALL_STATE_OFFHOOK)
        ) {
            val cached = callContactResolver.getCachedContact(cleanNumber)
            if (cached != null) {
                val resolvedDecision = callSessionArbiter.onContactResolved(cleanNumber, cached)
                applyCallArbiterDecision(resolvedDecision)
            } else {
                bridgeScope.launch(Dispatchers.IO) {
                    val contactInfo = callContactResolver.resolveContact(appContext, cleanNumber) ?: return@launch
                    val resolvedDecision = callSessionArbiter.onContactResolved(cleanNumber, contactInfo)
                    applyCallArbiterDecision(resolvedDecision)
                }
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

        val currentPayload = (decision as? CallArbiterDecision.PublishCall)?.payload ?: parsedCall
        val rawName = currentPayload.callerName.trim()
        val isPhoneNumber = !rawName.any { it.isLetter() } && rawName.count { it.isDigit() } >= 7
        val needsEnrichment = currentPayload.avatar == null || isPhoneNumber
        if (needsEnrichment && rawName.isNotEmpty() && !DirectCallSessionArbiter.isGenericCallTitle(rawName)) {
            bridgeScope.launch(Dispatchers.IO) {
                val contactInfo = if (isPhoneNumber) {
                    callContactResolver.resolveContact(appContext, rawName)
                } else {
                    callContactResolver.resolveContactByDisplayName(appContext, rawName)
                } ?: return@launch
                val enrichedDecision = callSessionArbiter.onNotificationContactEnriched(
                    notificationKey = notificationKey,
                    contactInfo = contactInfo
                )
                applyCallArbiterDecision(enrichedDecision)
            }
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

    fun onSystemAudioModeChanged(context: Context, mode: Int) {
        if (mode != AudioManager.MODE_NORMAL) return
        val appContext = context.applicationContext ?: context
        if (!callSessionArbiter.hasActiveNotificationBackedCall() &&
            !callSessionArbiter.hasActiveCellularSession()
        ) {
            return
        }
        audioNormalReconcileJob?.cancel()
        audioNormalReconcileJob = bridgeScope.launch {
            delay(750L)
            reconcileActiveCallsNow(appContext)
            if (callSessionArbiter.hasActiveNotificationBackedCall() ||
                callSessionArbiter.hasActiveCellularSession()
            ) {
                delay(1250L)
                reconcileActiveCallsNow(appContext)
            }
        }
    }

    fun requestActiveCallReconciliation(context: Context) {
        val appContext = context.applicationContext ?: context
        if (!callSessionArbiter.hasActiveNotificationBackedCall() &&
            !callSessionArbiter.hasActiveCellularSession()
        ) {
            return
        }
        bridgeScope.launch {
            reconcileActiveCallsNow(appContext)
        }
    }

    fun reconcileLiveCallNotificationKeys(
        context: Context,
        liveValidCallKeys: Set<String>
    ) {
        val appContext = context.applicationContext ?: context
        val isCellularIdle = isTelephonyCallIdle(appContext)
        val decision = callSessionArbiter.reconcileActiveNotificationKeys(
            liveValidCallKeys = liveValidCallKeys,
            isCellularIdle = isCellularIdle
        )
        applyCallArbiterDecision(decision)
    }

    private fun reconcileActiveCallsNow(appContext: Context) {
        callNotificationActionsRef?.get()?.reconcileActiveCallNotifications()
        if (callSessionArbiter.hasActiveCellularSession() && isTelephonyCallIdle(appContext)) {
            onDirectTelephonyCallState(
                context = appContext,
                callState = TelephonyManager.CALL_STATE_IDLE,
                rawPhoneNumber = null,
                isInitialCallback = false
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun isTelephonyCallIdle(context: Context): Boolean {
        return runCatching {
            val tm = context.getSystemService(TelephonyManager::class.java)
            tm?.callState == TelephonyManager.CALL_STATE_IDLE
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun isTelephonyOffHook(context: Context): Boolean {
        return runCatching {
            val tm = context.getSystemService(TelephonyManager::class.java)
            tm?.callState == TelephonyManager.CALL_STATE_OFFHOOK
        }.getOrDefault(false)
    }

    private fun syncVoipLivenessWatchdog() {
        if (callSessionArbiter.hasActiveNotificationBackedCall()) {
            if (voipLivenessWatchdogJob?.isActive == true) return
            voipLivenessWatchdogJob = bridgeScope.launch {
                while (callSessionArbiter.hasActiveNotificationBackedCall()) {
                    delay(2500L)
                    if (!callSessionArbiter.hasActiveNotificationBackedCall()) break
                    callNotificationActionsRef?.get()?.reconcileActiveCallNotifications()
                }
            }
        } else {
            voipLivenessWatchdogJob?.cancel()
            voipLivenessWatchdogJob = null
        }
    }

    internal fun resetCallArbiterForTest() {
        voipLivenessWatchdogJob?.cancel()
        voipLivenessWatchdogJob = null
        audioNormalReconcileJob?.cancel()
        audioNormalReconcileJob = null
        callSessionArbiter.reset()
    }

    private fun applyCallArbiterDecision(decision: CallArbiterDecision) {
        when (decision) {
            CallArbiterDecision.NoChange -> Unit
            CallArbiterDecision.ClearCall -> {
                pendingSpeakerphoneOnAnswer = false
                speakerRoutingJob?.cancel()
                audioNormalReconcileJob?.cancel()
                orchestrator.updateCall(null)
            }
            is CallArbiterDecision.PublishCall -> {
                orchestrator.updateCall(decision.payload)
                if (decision.shouldCollapseToCompact) {
                    orchestrator.collapseToCompact()
                }
            }
        }
        syncVoipLivenessWatchdog()
    }

    private fun resolveDefaultDialerPackage(context: Context): String? {
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (cachedDialerPkg != null && (nowRealtime - cachedDialerAtRealtimeMs) in 0L..30_000L) {
            return cachedDialerPkg
        }
        val resolvedPkg = runCatching {
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        }.getOrNull()
        cachedDialerPkg = resolvedPkg
        cachedDialerLabel = resolveUncachedDialerLabel(context, resolvedPkg)
        cachedDialerAtRealtimeMs = nowRealtime
        return resolvedPkg
    }

    private fun resolveDefaultDialerLabel(context: Context, dialerPkg: String?): String {
        if (dialerPkg.isNullOrBlank()) return "Telefon"
        val nowRealtime = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (dialerPkg == cachedDialerPkg && (nowRealtime - cachedDialerAtRealtimeMs) in 0L..30_000L) {
            return cachedDialerLabel
        }
        val resolved = resolveUncachedDialerLabel(context, dialerPkg)
        cachedDialerLabel = resolved
        return resolved
    }

    private fun resolveUncachedDialerLabel(context: Context, dialerPkg: String?): String {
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
        senderTitle: String,
        context: Context? = null,
        rawOriginatingAddress: String? = null
    ) {
        val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        val normalizedTitle = senderTitle.trim().ifEmpty { "SMS" }
        if (!shouldAcceptOtp(otpCode, now)) {
            maybeEnrichExistingOtpAlert(
                otpCode = otpCode,
                candidateTitle = normalizedTitle,
                candidateIcon = null
            )
            resolveOtpContactIfNeeded(
                context = context,
                otpCode = otpCode,
                rawAddressOrTitle = rawOriginatingAddress?.takeIf { it.isNotBlank() } ?: normalizedTitle
            )
            return
        }
        orchestrator.postTransientAlert(
            com.gkhnakbs.gadynamicisland.core.ui.island.notification.SmsOtpReceiver.buildDirectSmsOtpPayload(
                otpCode = otpCode,
                senderTitle = normalizedTitle
            )
        )
        resolveOtpContactIfNeeded(
            context = context,
            otpCode = otpCode,
            rawAddressOrTitle = rawOriginatingAddress?.takeIf { it.isNotBlank() } ?: normalizedTitle
        )
    }

    fun postOtpAlertFromNotification(
        alert: IslandPayload.TransientSystemAlert,
        context: Context? = null
    ) {
        val code = alert.copyableText?.trim()
        if (!code.isNullOrEmpty()) {
            val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
            if (!shouldAcceptOtp(code, now)) {
                maybeEnrichExistingOtpAlert(
                    otpCode = code,
                    candidateTitle = alert.title,
                    candidateIcon = alert.icon
                )
                resolveOtpContactIfNeeded(
                    context = context,
                    otpCode = code,
                    rawAddressOrTitle = alert.title
                )
                return
            }
        }
        orchestrator.postTransientAlert(alert)
        if (!code.isNullOrEmpty()) {
            resolveOtpContactIfNeeded(
                context = context,
                otpCode = code,
                rawAddressOrTitle = alert.title
            )
        }
    }

    private fun maybeEnrichExistingOtpAlert(
        otpCode: String,
        candidateTitle: String,
        candidateIcon: androidx.compose.ui.graphics.ImageBitmap?
    ) {
        orchestrator.enrichActiveTransientAlert(otpCode) { current ->
            val nextTitle = if (isRicherOtpSenderTitle(current.title, candidateTitle)) {
                candidateTitle.trim()
            } else {
                current.title
            }
            val nextIcon = current.icon ?: candidateIcon
            current.copy(
                title = nextTitle,
                icon = nextIcon
            )
        }
    }

    private fun isRicherOtpSenderTitle(current: String, candidate: String): Boolean {
        val cand = candidate.trim()
        if (cand.isEmpty() || RichNotificationParser.isGenericMessagingHeader(cand)) return false
        val cur = current.trim()
        if (cur.isEmpty() ||
            cur.equals("SMS", ignoreCase = true) ||
            cur.equals("Mesaj", ignoreCase = true) ||
            RichNotificationParser.isGenericMessagingHeader(cur)
        ) {
            return true
        }
        val curHasLetters = cur.any { it.isLetter() }
        val candHasLetters = cand.any { it.isLetter() }
        return !curHasLetters && candHasLetters
    }

    private fun resolveOtpContactIfNeeded(
        context: Context?,
        otpCode: String,
        rawAddressOrTitle: String
    ) {
        if (context == null) return
        val clean = rawAddressOrTitle.trim()
        val isPhoneLike = !clean.any { it.isLetter() } && clean.count { it.isDigit() } >= 7
        if (!isPhoneLike) return
        val appContext = context.applicationContext ?: context
        val cached = callContactResolver.getCachedContact(clean)
        if (cached != null) {
            maybeEnrichExistingOtpAlert(
                otpCode = otpCode,
                candidateTitle = cached.displayName,
                candidateIcon = cached.avatar
            )
            return
        }
        bridgeScope.launch(Dispatchers.IO) {
            val resolved = callContactResolver.resolveContact(appContext, clean) ?: return@launch
            maybeEnrichExistingOtpAlert(
                otpCode = otpCode,
                candidateTitle = resolved.displayName,
                candidateIcon = resolved.avatar
            )
        }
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
