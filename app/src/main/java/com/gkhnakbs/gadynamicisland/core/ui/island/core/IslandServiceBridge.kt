package com.gkhnakbs.gadynamicisland.core.ui.island.core

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.View
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchStrengthController
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.TorchTelemetryState
import com.gkhnakbs.gadynamicisland.core.ui.island.media.MediaTimelineAnchor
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
    private var pendingSpeakerphoneOnAnswer: Boolean = false

    /**
     * Gelen aramayı normal (ahize) veya hoparlör açık (Speakerphone) modda yanıtlar.
     * Android 14/15/16 (API 34-36) Background Activity Launch (BAL) kısıtlamalarını aşmak için
     * ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED kullanır ve ek olarak
     * TelecomManager.acceptRingingCall() ile sistem düzeyinde yanıtlamayı garanti eder.
     */
    @SuppressLint("MissingPermission")
    fun dispatchAnswerCall(
        context: Context,
        call: IslandPayload.IncomingCall,
        enableSpeakerphone: Boolean
    ) {
        val appContext = context.applicationContext ?: context
        pendingSpeakerphoneOnAnswer = enableSpeakerphone

        // 1. Bildirim PendingIntent'ini BAL izniyle tetikle + TelecomManager üzerinden yanıtla
        sendPendingIntentAllowingBackgroundLaunch(appContext, call.acceptIntent)
        runCatching {
            val telecom = appContext.getSystemService(TelecomManager::class.java)
            @Suppress("DEPRECATION")
            telecom?.acceptRingingCall()
        }

        // 2. Hoparlör yönlendirmesi istendiyse hem anında hem de ses oturumu MODE_IN_CALL'a geçtikten sonra uygula
        speakerRoutingJob?.cancel()
        applySpeakerphoneRoute(appContext, enableSpeakerphone)
        if (enableSpeakerphone) {
            speakerRoutingJob = bridgeScope.launch(Dispatchers.Main) {
                val audioManager = appContext.getSystemService(AudioManager::class.java)
                repeat(20) {
                    delay(200L)
                    val mode = audioManager?.mode
                    val isInCallAudio = mode == AudioManager.MODE_IN_CALL ||
                        mode == AudioManager.MODE_IN_COMMUNICATION
                    applySpeakerphoneRoute(appContext, true)
                    if (pendingSpeakerphoneOnAnswer && isInCallAudio) {
                        val speakerPi = orchestrator.currentCall?.speakerIntent ?: call.speakerIntent
                        if (speakerPi != null) {
                            pendingSpeakerphoneOnAnswer = false
                            sendPendingIntentAllowingBackgroundLaunch(appContext, speakerPi)
                        }
                    }
                }
                pendingSpeakerphoneOnAnswer = false
            }
        }

        // 3. Dinamik Ada durumunu yanıtlanmış (isOngoing = true) hale getir ve küçültülmüş (Compact) görüşme kapsülüne geç
        val nowEpoch = System.currentTimeMillis()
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

    internal fun onOngoingCallNotificationUpdated(
        context: Context,
        call: IslandPayload.IncomingCall
    ) {
        if (!pendingSpeakerphoneOnAnswer) return
        val appContext = context.applicationContext ?: context
        if (call.speakerIntent != null) {
            pendingSpeakerphoneOnAnswer = false
            sendPendingIntentAllowingBackgroundLaunch(appContext, call.speakerIntent)
        }
        applySpeakerphoneRoute(appContext, true)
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
        if (call.speakerIntent != null) {
            sendPendingIntentAllowingBackgroundLaunch(appContext, call.speakerIntent)
        }
        applySpeakerphoneRoute(appContext, nextSpeakerState)

        val activeCall = orchestrator.currentCall ?: call
        orchestrator.updateCall(
            activeCall.copy(
                isSpeakerphoneOn = nextSpeakerState,
                statusText = if (nextSpeakerState) "Hoparlör Açık" else "Görüşme Aktif"
            )
        )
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
        sendPendingIntentAllowingBackgroundLaunch(appContext, call.declineIntent)
        runCatching {
            val telecom = appContext.getSystemService(TelecomManager::class.java)
            @Suppress("DEPRECATION")
            telecom?.endCall()
        }
        orchestrator.updateCall(null)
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

    /**
     * Sistem ayarlarından IslandAccessibilityService'in etkin olup olmadığını kontrol eder.
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        if (_isServiceConnected.value) return true
        val expectedComponent = ComponentName(context, IslandAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        return enabledServices
            .split(':')
            .any { ComponentName.unflattenFromString(it) == expectedComponent }
    }

    /**
     * Sistem ayarlarından IslandNotificationListenerService'in etkin olup olmadığını kontrol eder.
     */
    fun isNotificationListenerEnabled(context: Context): Boolean {
        if (_isNotificationListenerConnected.value) return true
        val expectedComponent = ComponentName(context, IslandNotificationListenerService::class.java)
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false

        return enabledListeners
            .split(':')
            .any { ComponentName.unflattenFromString(it) == expectedComponent }
    }
}
