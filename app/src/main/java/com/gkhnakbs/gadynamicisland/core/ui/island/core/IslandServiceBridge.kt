package com.gkhnakbs.gadynamicisland.core.ui.island.core

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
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
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface MediaTransportActions {
    fun togglePlayPause()
    fun skipToNext()
    fun skipToPrevious()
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
        orchestrator.updateMedia(
            currentMedia.copy(
                anchorPositionMs = 0L,
                timelineAnchorRealtimeMs = SystemClock.elapsedRealtime(),
                progressFraction = 0f
            )
        )
    }

    private fun findActiveMediaPayload(): IslandPayload.Media? {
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
