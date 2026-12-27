package com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator

import android.app.PendingIntent
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class IslandPriority(val weight: Int) {
    CRITICAL_CALL(100),
    TRANSIENT_ALERT(90),
    NAVIGATION(75),
    TIMER_CHRONO(65),
    LIVE_DELIVERY(50),
    MEDIA_PLAYBACK(35),
    NOTCH_SHELF(15)
}

enum class WindowBoundsProfile(val rank: Int) {
    ZERO_HIDDEN(0),
    IDLE_PILL(1),
    COMPACT_PILL(2),
    COMPACT_WIDE_PILL(3),
    SPLIT_METABALL(4),
    EXPANDED_CALL_PILL(5),
    EXPANDED_CHARGE_CARD(6),
    EXPANDED_CARD(7)
}

@Immutable
enum class AudioOutputRoute {
    SPEAKER,
    BLUETOOTH,
    HEADPHONES
}

@Immutable
sealed interface IslandPayload {
    val id: String
    val priority: IslandPriority
    val accentColor: Color
    val autoExpandOnArrival: Boolean

    @Immutable
    data class IncomingCall(
        override val id: String,
        val callerName: String,
        val appName: String,
        val statusText: String = "Gelen Arama • Çalıyor...",
        val isOngoing: Boolean = false,
        val isSpeakerphoneOn: Boolean = false,
        val callStartEpochMillis: Long = 0L,
        val avatar: ImageBitmap? = null,
        val acceptIntent: PendingIntent? = null,
        val declineIntent: PendingIntent? = null,
        val contentIntent: PendingIntent? = null,
        val speakerIntent: PendingIntent? = null,
        val isOutgoing: Boolean = false,
        val notificationKey: String? = null,
        override val priority: IslandPriority = IslandPriority.CRITICAL_CALL,
        override val accentColor: Color = ObsidianColors.AccentEmerald,
        override val autoExpandOnArrival: Boolean = true
    ) : IslandPayload

    @Immutable
    data class TransientSystemAlert(
        override val id: String,
        val title: String,
        val subtitle: String,
        val badgeText: String,
        val icon: ImageBitmap? = null,
        val durationMillis: Long = 3500L,
        val copyableText: String? = null,
        val batteryPercent: Int? = null,
        override val priority: IslandPriority = IslandPriority.TRANSIENT_ALERT,
        override val accentColor: Color = ObsidianColors.AccentEmerald,
        override val autoExpandOnArrival: Boolean = false,
        val contentIntent: PendingIntent? = null,
        val packageName: String = ""
    ) : IslandPayload {
        companion object {
            const val CHARGING_ALERT_ID_PREFIX = "hw_charge_"
        }
    }

    @Immutable
    data class Navigation(
        override val id: String,
        val maneuverDistance: String,
        val instruction: String,
        val etaText: String? = null,
        val remainingDistance: String? = null,
        val arrivalTime: String? = null,
        val turnIcon: ImageBitmap? = null,
        val contentIntent: PendingIntent? = null,
        override val priority: IslandPriority = IslandPriority.NAVIGATION,
        override val accentColor: Color = ObsidianColors.AccentCyan,
        override val autoExpandOnArrival: Boolean = false
    ) : IslandPayload

    @Immutable
    data class Timer(
        override val id: String,
        val label: String,
        val targetEpochMillis: Long,
        val isCountDown: Boolean = true,
        val isPaused: Boolean = false,
        override val priority: IslandPriority = IslandPriority.TIMER_CHRONO,
        override val accentColor: Color = ObsidianColors.AccentAmber,
        override val autoExpandOnArrival: Boolean = false,
        val contentIntent: PendingIntent? = null,
        val packageName: String = ""
    ) : IslandPayload

    @Immutable
    data class Delivery(
        override val id: String,
        val title: String,
        val statusText: String,
        val shortEtaText: String,
        val progressFraction: Float,
        val appIcon: ImageBitmap? = null,
        val trackerIcon: ImageBitmap? = null,
        override val priority: IslandPriority = IslandPriority.LIVE_DELIVERY,
        override val accentColor: Color = ObsidianColors.AccentCyan,
        override val autoExpandOnArrival: Boolean = false,
        val contentIntent: PendingIntent? = null,
        val packageName: String = ""
    ) : IslandPayload

    @Immutable
    data class Media(
        override val id: String,
        val trackTitle: String,
        val artistName: String,
        val albumArt: ImageBitmap? = null,
        val isPlaying: Boolean = true,
        val isFavorite: Boolean = false,
        val progressFraction: Float = 0f,
        val packageName: String = "",
        val audioOutputName: String = "Hoparlör",
        val audioRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
        val timelineAnchorRealtimeMs: Long = 0L,
        val anchorPositionMs: Long = 0L,
        val durationMs: Long = 0L,
        val playbackSpeed: Float = 1f,
        val lyricsLine: String? = null,
        override val priority: IslandPriority = IslandPriority.MEDIA_PLAYBACK,
        override val accentColor: Color = ObsidianColors.AccentCyan,
        override val autoExpandOnArrival: Boolean = false
    ) : IslandPayload

    @Immutable
    data class NotchShelf(
        override val id: String,
        val itemsCount: Int,
        val latestLabel: String,
        val latestThumbnail: ImageBitmap? = null,
        val isDragOverActive: Boolean = false,
        override val priority: IslandPriority = IslandPriority.NOTCH_SHELF,
        override val accentColor: Color = ObsidianColors.AccentCyan,
        override val autoExpandOnArrival: Boolean = false
    ) : IslandPayload
}

@Immutable
sealed interface IslandUiState {
    val windowProfile: WindowBoundsProfile

    @Immutable
    data object Hidden : IslandUiState {
        override val windowProfile = WindowBoundsProfile.ZERO_HIDDEN
    }

    @Immutable
    data object Idle : IslandUiState {
        override val windowProfile = WindowBoundsProfile.IDLE_PILL
    }

    @Immutable
    data class Compact(
        val payload: IslandPayload,
        val isTransient: Boolean = false,
        override val windowProfile: WindowBoundsProfile = WindowBoundsProfile.COMPACT_PILL
    ) : IslandUiState

    @Immutable
    data class Split(
        val primary: IslandPayload,
        val secondary: IslandPayload,
        override val windowProfile: WindowBoundsProfile = WindowBoundsProfile.SPLIT_METABALL
    ) : IslandUiState

    @Immutable
    data class Expanded(
        val payload: IslandPayload,
        val requiresKeyboardFocus: Boolean = false,
        override val windowProfile: WindowBoundsProfile = WindowBoundsProfile.EXPANDED_CARD,
        val companionPayload: IslandPayload? = null
    ) : IslandUiState
}

/**
 * Tüm sistem olaylarını öncelik sırasına (IslandPriority) göre birleştiren,
 * aynı anda iki görev varsa Split (Bölünmüş Ada) durumunu üreten ve kapanma animasyonu
 * sırasında pencere sınırlarını 350ms koruyan merkezi durum makinesi.
 */
class IslandEventOrchestrator(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    initialShowIdlePill: Boolean = false
) {
    private val callFlow = MutableStateFlow<IslandPayload.IncomingCall?>(null)
    private val transientFlow = MutableStateFlow<IslandPayload.TransientSystemAlert?>(null)
    private val navigationFlow = MutableStateFlow<IslandPayload.Navigation?>(null)
    private val timerFlow = MutableStateFlow<IslandPayload.Timer?>(null)
    private val deliveryFlow = MutableStateFlow<IslandPayload.Delivery?>(null)
    private val mediaFlow = MutableStateFlow<IslandPayload.Media?>(null)
    private val shelfFlow = MutableStateFlow<IslandPayload.NotchShelf?>(null)

    @Immutable
    private data class ControlState(
        val expandedId: String? = null,
        val requiresKeyboardFocus: Boolean = false,
        val isSplitSwapped: Boolean = false,
        val dismissedIds: Set<String> = emptySet(),
        val dismissedOrder: List<String> = emptyList(),
        val boundsHoldTick: Long = 0L,
        val forceHiddenBySystem: Boolean = false, // Yatay ekran (Landscape) / ters portre
        val forceHiddenByFullscreen: Boolean = false, // Tam ekran video / immersive mod
        val forceHiddenByShade: Boolean = false, // Bildirim çekmecesi açık
        val isKeyguardLocked: Boolean = false, // Kilit ekranı aktif
        val isImeVisible: Boolean = false, // Ekran klavyesi (IME) açık
        val companionExpandedOverPreemptor: Boolean = false, // Ongoing call/transient üzerinde açık companion
        val showIdlePill: Boolean = false
    )

    private val controlState = MutableStateFlow(ControlState(showIdlePill = initialShowIdlePill))
    val isKeyguardLocked: Boolean
        get() = controlState.value.isKeyguardLocked
    val isNotificationShadeExpanded: Boolean
        get() = controlState.value.forceHiddenByShade
    val isImeVisible: Boolean
        get() = controlState.value.isImeVisible
    private val stateCombineScope = CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined)
    private val _windowBoundsProfile = MutableStateFlow(
        if (initialShowIdlePill) WindowBoundsProfile.IDLE_PILL else WindowBoundsProfile.ZERO_HIDDEN
    )
    val windowBoundsProfile: StateFlow<WindowBoundsProfile> = _windowBoundsProfile
    private val _canRestoreDismissed = MutableStateFlow(false)
    val canRestoreDismissed: StateFlow<Boolean> = _canRestoreDismissed

    private var transientJob: Job? = null
    private var watchdogJob: Job? = null
    private var shrinkBoundsDelayJob: Job? = null
    @Volatile
    private var lastIntrinsicProfile: WindowBoundsProfile =
        if (initialShowIdlePill) WindowBoundsProfile.IDLE_PILL else WindowBoundsProfile.ZERO_HIDDEN
    @Volatile
    private var heldProfileFloor: WindowBoundsProfile? = null
    @Volatile
    private var lastOutsideCollapseRealtimeMs: Long = 0L
    @Volatile
    private var hasAttachedRenderer: Boolean = false
    @Volatile
    private var slowMotionActive: Boolean = false

    private fun compactBoundsProfileFor(payload: IslandPayload): WindowBoundsProfile {
        val isWide = when (payload) {
            is IslandPayload.IncomingCall -> true
            is IslandPayload.TransientSystemAlert ->
                !payload.copyableText.isNullOrBlank() ||
                    payload.badgeText.contains("✓") ||
                    payload.id.startsWith(IslandPayload.TransientSystemAlert.CHARGING_ALERT_ID_PREFIX)
            else -> false
        }
        return if (isWide) WindowBoundsProfile.COMPACT_WIDE_PILL else WindowBoundsProfile.COMPACT_PILL
    }

    @Synchronized
    private fun resolveEffectiveBounds(intrinsicProfile: WindowBoundsProfile): WindowBoundsProfile {
        val prevIntrinsic = lastIntrinsicProfile
        lastIntrinsicProfile = intrinsicProfile

        if (intrinsicProfile.rank < prevIntrinsic.rank) {
            val existingFloor = heldProfileFloor
            if (existingFloor == null || prevIntrinsic.rank > existingFloor.rank) {
                heldProfileFloor = prevIntrinsic
            }
            shrinkBoundsDelayJob?.cancel()
            val holdTimeoutMs = when {
                !hasAttachedRenderer -> COLLAPSE_WINDOW_HOLD_DELAY_MS
                slowMotionActive -> SAFETY_COLLAPSE_HOLD_SLOW_MO_TIMEOUT_MS
                else -> SAFETY_COLLAPSE_HOLD_TIMEOUT_MS
            }
            shrinkBoundsDelayJob = scope.launch {
                delay(holdTimeoutMs)
                releaseHeldBoundsIfNeeded()
            }
        } else if (intrinsicProfile.rank >= (heldProfileFloor?.rank ?: 0)) {
            shrinkBoundsDelayJob?.cancel()
            heldProfileFloor = null
        }

        val floor = heldProfileFloor
        val effective = if (floor != null && floor.rank > intrinsicProfile.rank) {
            floor
        } else {
            intrinsicProfile
        }
        _windowBoundsProfile.value = effective
        return effective
    }

    val uiState: StateFlow<IslandUiState> = combine(
        callFlow,
        transientFlow,
        navigationFlow,
        timerFlow,
        deliveryFlow,
        mediaFlow,
        shelfFlow,
        controlState
    ) { values ->
        val call = values[0] as IslandPayload.IncomingCall?
        val transient = values[1] as IslandPayload.TransientSystemAlert?
        val nav = values[2] as IslandPayload.Navigation?
        val timer = values[3] as IslandPayload.Timer?
        val delivery = values[4] as IslandPayload.Delivery?
        val media = values[5] as IslandPayload.Media?
        val shelf = values[6] as IslandPayload.NotchShelf?
        val ctrl = values[7] as ControlState

        val activeList = listOfNotNull(nav, timer, delivery, media, shelf)
            .filter { it.id !in ctrl.dismissedIds }
            .sortedByDescending { it.priority.weight }

        val liveIds = listOfNotNull(call?.id, transient?.id, nav?.id, timer?.id, delivery?.id, media?.id, shelf?.id).toSet()
        _canRestoreDismissed.value = ctrl.dismissedOrder.any { it in liveIds }

        val isRingingCall = call != null && !call.isOngoing && call.id !in ctrl.dismissedIds

        // 0a. Yatay / ters portre: her şey (çalan arama dahil) gizlenir
        if (ctrl.forceHiddenBySystem) {
            shrinkBoundsDelayJob?.cancel()
            heldProfileFloor = null
            lastIntrinsicProfile = WindowBoundsProfile.ZERO_HIDDEN
            _windowBoundsProfile.value = WindowBoundsProfile.ZERO_HIDDEN
            return@combine IslandUiState.Hidden
        }

        // 0b. Tam ekran veya bildirim çekmecesi: çalan arama dışındakiler gizlenir
        if ((ctrl.forceHiddenByFullscreen || ctrl.forceHiddenByShade) && !isRingingCall) {
            shrinkBoundsDelayJob?.cancel()
            heldProfileFloor = null
            lastIntrinsicProfile = WindowBoundsProfile.ZERO_HIDDEN
            _windowBoundsProfile.value = WindowBoundsProfile.ZERO_HIDDEN
            return@combine IslandUiState.Hidden
        }

        // 0c. Kilit ekranı gizlilik filtresi
        val effectiveCall = call?.takeIf { !ctrl.isKeyguardLocked || IslandSystemStatePolicy.isAllowedOnLockScreen(it) }
        val effectiveTransient = transient?.takeIf { !ctrl.isKeyguardLocked || IslandSystemStatePolicy.isAllowedOnLockScreen(it) }
        val effectiveActiveList = if (ctrl.isKeyguardLocked) {
            activeList.filter { IslandSystemStatePolicy.isAllowedOnLockScreen(it) }
        } else {
            activeList
        }

        // 1. Çalan (Ringing) Kritik Arama: her zaman 1. öncelik
        if (effectiveCall != null && !effectiveCall.isOngoing && effectiveCall.id !in ctrl.dismissedIds) {
            val minimized = ctrl.expandedId == "MIN_${effectiveCall.id}"
            return@combine if (!minimized && (effectiveCall.autoExpandOnArrival || ctrl.expandedId == effectiveCall.id)) {
                val bounds = resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CALL_PILL)
                IslandUiState.Expanded(
                    payload = effectiveCall,
                    requiresKeyboardFocus = ctrl.requiresKeyboardFocus,
                    windowProfile = bounds,
                    companionPayload = null
                )
            } else {
                val bounds = resolveEffectiveBounds(compactBoundsProfileFor(effectiveCall))
                IslandUiState.Compact(effectiveCall, windowProfile = bounds)
            }
        }

        // 1.5. Ongoing Call / Transient Alert üzerinden açıkça seçilmiş ("Geç") companion kartı
        if (ctrl.companionExpandedOverPreemptor && ctrl.expandedId != null) {
            effectiveActiveList.find { it.id == ctrl.expandedId }?.let { target ->
                resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CARD)
                val companion = effectiveCall?.takeIf { it.id !in ctrl.dismissedIds }
                    ?: effectiveTransient?.takeIf { it.id !in ctrl.dismissedIds }
                    ?: effectiveActiveList.firstOrNull { it.id != target.id }
                return@combine IslandUiState.Expanded(
                    payload = target,
                    requiresKeyboardFocus = ctrl.requiresKeyboardFocus,
                    companionPayload = companion
                )
            }
        }

        // 2. Devam Eden (Ongoing) Arama
        if (effectiveCall != null && effectiveCall.id !in ctrl.dismissedIds) {
            val minimized = ctrl.expandedId == "MIN_${effectiveCall.id}"
            return@combine if (!minimized && (effectiveCall.autoExpandOnArrival || ctrl.expandedId == effectiveCall.id)) {
                val bounds = resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CALL_PILL)
                val companion = effectiveActiveList.firstOrNull { it.id != effectiveCall.id }
                IslandUiState.Expanded(
                    payload = effectiveCall,
                    requiresKeyboardFocus = ctrl.requiresKeyboardFocus,
                    windowProfile = bounds,
                    companionPayload = companion
                )
            } else {
                val bounds = resolveEffectiveBounds(compactBoundsProfileFor(effectiveCall))
                IslandUiState.Compact(effectiveCall, windowProfile = bounds)
            }
        }

        // 3. Geçici Sistem Uyarısı (3.5 sn Preemption)
        if (effectiveTransient != null && effectiveTransient.id !in ctrl.dismissedIds) {
            return@combine if (ctrl.expandedId == effectiveTransient.id) {
                val expandedProfile = if (
                    effectiveTransient.id.startsWith(IslandPayload.TransientSystemAlert.CHARGING_ALERT_ID_PREFIX)
                ) {
                    WindowBoundsProfile.EXPANDED_CHARGE_CARD
                } else {
                    WindowBoundsProfile.EXPANDED_CARD
                }
                val bounds = resolveEffectiveBounds(expandedProfile)
                IslandUiState.Expanded(
                    payload = effectiveTransient,
                    requiresKeyboardFocus = ctrl.requiresKeyboardFocus,
                    windowProfile = bounds,
                    companionPayload = effectiveActiveList.firstOrNull { it.id != effectiveTransient.id }
                )
            } else {
                val bounds = resolveEffectiveBounds(compactBoundsProfileFor(effectiveTransient))
                IslandUiState.Compact(effectiveTransient, isTransient = true, windowProfile = bounds)
            }
        }

        // 4. Global Sürükle-Bırak (Notch Shelf Drag IN algılandığında otomatik genişleme)
        val dragShelf = shelf?.takeIf { it.isDragOverActive && !ctrl.isKeyguardLocked }
        if (dragShelf != null) {
            resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CARD)
            return@combine IslandUiState.Expanded(dragShelf, requiresKeyboardFocus = false)
        }

        if (effectiveActiveList.isEmpty()) {
            return@combine if (ctrl.showIdlePill && !ctrl.isKeyguardLocked) {
                resolveEffectiveBounds(WindowBoundsProfile.IDLE_PILL)
                IslandUiState.Idle
            } else {
                resolveEffectiveBounds(WindowBoundsProfile.ZERO_HIDDEN)
                IslandUiState.Hidden
            }
        }

        // 5. Kullanıcı Tarafından Genişletilmiş (Expanded) Görev Varsa
        if (ctrl.expandedId != null) {
            effectiveActiveList.find { it.id == ctrl.expandedId }?.let { target ->
                resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CARD)
                val companion = if (effectiveActiveList.size >= 2) {
                    effectiveActiveList.firstOrNull { it.id != target.id }
                } else {
                    null
                }
                return@combine IslandUiState.Expanded(
                    payload = target,
                    requiresKeyboardFocus = ctrl.requiresKeyboardFocus,
                    companionPayload = companion
                )
            }
        }

        // 6. İki veya Daha Fazla Görev Varsa -> SPLIT METABALL
        if (effectiveActiveList.size >= 2) {
            val (primary, secondary) = if (ctrl.isSplitSwapped) {
                effectiveActiveList[1] to effectiveActiveList[0]
            } else {
                effectiveActiveList[0] to effectiveActiveList[1]
            }
            val bounds = resolveEffectiveBounds(WindowBoundsProfile.SPLIT_METABALL)
            return@combine IslandUiState.Split(primary, secondary, bounds)
        }

        // 7. Tek Aktif Görev -> COMPACT PILL
        val singlePayload = effectiveActiveList.first()
        val bounds = resolveEffectiveBounds(compactBoundsProfileFor(singlePayload))
        IslandUiState.Compact(singlePayload, windowProfile = bounds)
    }
        .distinctUntilChanged()
        .stateIn(stateCombineScope, SharingStarted.Eagerly, IslandUiState.Hidden)

    fun updateCall(call: IslandPayload.IncomingCall?) {
        val prev = callFlow.value
        callFlow.value = call
        if (call == null) {
            controlState.update { state ->
                val shouldClearExpanded = prev != null &&
                    (state.expandedId == prev.id || state.expandedId == "MIN_${prev.id}")
                val nextDismissedIds = if (prev != null) state.dismissedIds - prev.id else state.dismissedIds
                val nextDismissedOrder = if (prev != null) state.dismissedOrder - prev.id else state.dismissedOrder
                state.copy(
                    expandedId = if (shouldClearExpanded) null else state.expandedId,
                    requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus,
                    companionExpandedOverPreemptor = if (shouldClearExpanded) false else state.companionExpandedOverPreemptor,
                    dismissedIds = nextDismissedIds,
                    dismissedOrder = nextDismissedOrder
                )
            }
        } else {
            val switchingCalls = prev != null && prev.id != call.id
            val keepingExpandedOngoingCall = call.isOngoing &&
                prev?.id == call.id &&
                controlState.value.expandedId == call.id
            if (!keepingExpandedOngoingCall) {
                watchdogJob?.cancel()
            }
            if (switchingCalls) {
                val returningToOngoingCall = call.isOngoing && !call.autoExpandOnArrival
                controlState.update { state ->
                    val stalePrevExpanded = state.expandedId == prev.id ||
                        state.expandedId == "MIN_${prev.id}"
                    val clearExpanded = stalePrevExpanded ||
                        (returningToOngoingCall && state.expandedId != null)
                    state.copy(
                        expandedId = if (clearExpanded) null else state.expandedId,
                        requiresKeyboardFocus = if (clearExpanded) false else state.requiresKeyboardFocus,
                        companionExpandedOverPreemptor = if (clearExpanded) false else state.companionExpandedOverPreemptor
                    )
                }
            }
            if (!call.isOngoing && call.autoExpandOnArrival && (prev == null || prev.id != call.id)) {
                // Yeni gelen (henüz yanıtlanmamış) aramalarda önceki karttan kalan expanded/MIN_/dismissed durumunu sıfırla
                controlState.update { state ->
                    state.copy(
                        expandedId = null,
                        requiresKeyboardFocus = false,
                        companionExpandedOverPreemptor = false,
                        dismissedIds = state.dismissedIds - call.id,
                        dismissedOrder = state.dismissedOrder - call.id
                    )
                }
            }
        }
    }

    val currentCall: IslandPayload.IncomingCall?
        get() = callFlow.value

    /**
     * Arama doğrudan Dinamik Ada üzerinden yanıtlandığında kartı hemen kapatmaz;
     * Sonlandır butonunun sağa kayıp Hoparlör butonunun belirdiği 120Hz geçişi gösterir
     * ve ardından otomatik olarak kompakt aktif görüşme kapsülüne küçültür.
     */
    fun onCallAnsweredFromIsland(answeredCall: IslandPayload.IncomingCall) {
        shrinkBoundsDelayJob?.cancel()
        heldProfileFloor = null
        callFlow.value = answeredCall
        controlState.update { state ->
            state.copy(
                expandedId = answeredCall.id,
                requiresKeyboardFocus = false,
                companionExpandedOverPreemptor = false,
                dismissedIds = state.dismissedIds - answeredCall.id
            )
        }
        restartWatchdog(CALL_POST_ANSWER_EXPANDED_HOLD_MS)
    }

    fun updateNavigation(nav: IslandPayload.Navigation?) {
        val prev = navigationFlow.value
        navigationFlow.value = nav
        if (nav == null && prev != null) {
            pruneRemovedPayloadId(prev.id)
        }
    }

    fun updateTimer(timer: IslandPayload.Timer?) {
        val prev = timerFlow.value
        timerFlow.value = timer
        if (timer == null && prev != null) {
            pruneRemovedPayloadId(prev.id)
        }
    }

    fun updateDelivery(delivery: IslandPayload.Delivery?) {
        val prev = deliveryFlow.value
        deliveryFlow.value = delivery
        if (delivery == null && prev != null) {
            pruneRemovedPayloadId(prev.id)
        }
    }

    fun updateMedia(media: IslandPayload.Media?) {
        val prev = mediaFlow.value
        mediaFlow.value = media
        if (media == null && prev != null) {
            pruneRemovedPayloadId(prev.id)
        }
    }

    val currentMedia: IslandPayload.Media?
        get() = mediaFlow.value

    fun updateShelf(shelf: IslandPayload.NotchShelf?) {
        val prev = shelfFlow.value
        shelfFlow.value = shelf
        if (shelf == null && prev != null) {
            pruneRemovedPayloadId(prev.id)
        }
    }

    private fun countActiveRegularPayloads(dismissedIds: Set<String>): Int {
        var count = 0
        navigationFlow.value?.let { if (it.id !in dismissedIds) count++ }
        timerFlow.value?.let { if (it.id !in dismissedIds) count++ }
        deliveryFlow.value?.let { if (it.id !in dismissedIds) count++ }
        mediaFlow.value?.let { if (it.id !in dismissedIds) count++ }
        shelfFlow.value?.let { if (it.id !in dismissedIds) count++ }
        return count
    }

    private fun resetSplitSwapIfFewerThanTwoRegular() {
        controlState.update { state ->
            if (state.isSplitSwapped && countActiveRegularPayloads(state.dismissedIds) < 2) {
                state.copy(isSplitSwapped = false)
            } else {
                state
            }
        }
    }

    private fun pruneRemovedPayloadId(id: String) {
        controlState.update { state ->
            val shouldClearExpanded = state.expandedId == id || state.expandedId == "MIN_$id"
            val hadDismissed = id in state.dismissedIds || id in state.dismissedOrder
            val nextDismissedIds = state.dismissedIds - id
            val shouldResetSwap = state.isSplitSwapped && countActiveRegularPayloads(nextDismissedIds) < 2
            if (!shouldClearExpanded && !hadDismissed && !shouldResetSwap) return@update state
            state.copy(
                expandedId = if (shouldClearExpanded) null else state.expandedId,
                requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus,
                companionExpandedOverPreemptor = if (shouldClearExpanded) false else state.companionExpandedOverPreemptor,
                isSplitSwapped = if (shouldResetSwap) false else state.isSplitSwapped,
                dismissedIds = nextDismissedIds,
                dismissedOrder = state.dismissedOrder - id
            )
        }
    }

    fun postTransientAlert(alert: IslandPayload.TransientSystemAlert) {
        val current = transientFlow.value
        val accepted = IslandSystemStatePolicy.shouldAcceptTransientPreemption(
            current = current,
            incoming = alert,
            hasActiveExpandedCard = uiState.value is IslandUiState.Expanded
        )
        if (!accepted) return

        transientJob?.cancel()
        transientFlow.value = alert
        controlState.update { state ->
            val prevExpandedWasOldTransient = current != null && current.id != alert.id && state.expandedId == current.id
            if (prevExpandedWasOldTransient) {
                watchdogJob?.cancel()
            }
            state.copy(
                expandedId = if (prevExpandedWasOldTransient) null else state.expandedId,
                requiresKeyboardFocus = if (prevExpandedWasOldTransient) false else state.requiresKeyboardFocus,
                companionExpandedOverPreemptor = if (prevExpandedWasOldTransient) false else state.companionExpandedOverPreemptor,
                dismissedIds = state.dismissedIds - alert.id,
                dismissedOrder = state.dismissedOrder - alert.id
            )
        }
        transientJob = scope.launch {
            delay(alert.durationMillis)
            transientFlow.compareAndSet(alert, null)
        }
    }

    fun enrichActiveTransientAlert(
        otpCode: String,
        transform: (IslandPayload.TransientSystemAlert) -> IslandPayload.TransientSystemAlert
    ) {
        val current = transientFlow.value ?: return
        if (current.copyableText != otpCode) return
        val updated = transform(current)
        if (updated != current) {
            transientFlow.compareAndSet(current, updated)
        }
    }

    fun dismissTransientAlertAfterDelay(delayMs: Long = 1000L) {
        val target = transientFlow.value ?: return
        transientJob?.cancel()
        watchdogJob?.cancel()
        transientJob = scope.launch {
            delay(delayMs)
            if ((uiState.value as? IslandUiState.Expanded)?.payload?.id == target.id) {
                collapseToCompact()
            }
            delay(320L)
            transientFlow.compareAndSet(target, null)
        }
    }

    fun clearTransientAlertIf(predicate: (IslandPayload.TransientSystemAlert) -> Boolean) {
        val current = transientFlow.value ?: return
        if (!predicate(current)) return
        transientJob?.cancel()
        if (transientFlow.compareAndSet(current, null)) {
            if (controlState.value.expandedId == current.id) {
                watchdogJob?.cancel()
            }
            controlState.update { state ->
                val shouldClearExpanded = state.expandedId == current.id
                state.copy(
                    expandedId = if (shouldClearExpanded) null else state.expandedId,
                    requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus,
                    companionExpandedOverPreemptor = if (shouldClearExpanded) false else state.companionExpandedOverPreemptor
                )
            }
        }
    }

    fun expandPayload(id: String, requiresKeyboardFocus: Boolean = false) {
        val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (lastOutsideCollapseRealtimeMs > 0L && now - lastOutsideCollapseRealtimeMs < OUTSIDE_TOUCH_GUARD_MS) {
            return
        }
        shrinkBoundsDelayJob?.cancel()
        heldProfileFloor = null
        if (transientFlow.value?.id == id) {
            transientJob?.cancel()
        }
        controlState.update {
            it.copy(
                expandedId = id,
                requiresKeyboardFocus = requiresKeyboardFocus,
                companionExpandedOverPreemptor = false
            )
        }
        restartWatchdog()
    }

    /**
     * Yalnızca ada şu anda Expanded durumdaysa küçültme işlemini ve 450ms
     * hibrit bounding-box koruma gecikmesini tetikler.
     */
    fun collapseToCompact(fromOutsideTouch: Boolean = false) {
        val currentUi = uiState.value
        if (currentUi !is IslandUiState.Expanded) return

        if (fromOutsideTouch) {
            lastOutsideCollapseRealtimeMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        }

        watchdogJob?.cancel()
        val activeTransient = transientFlow.value
        if (activeTransient != null && currentUi.payload.id == activeTransient.id) {
            transientJob?.cancel()
            transientJob = scope.launch {
                delay(2200L)
                transientFlow.compareAndSet(activeTransient, null)
            }
        }
        val activeCall = callFlow.value
        controlState.update {
            it.copy(
                expandedId = if (activeCall != null && currentUi.payload.id == activeCall.id) {
                    "MIN_${activeCall.id}"
                } else {
                    null
                },
                requiresKeyboardFocus = false,
                companionExpandedOverPreemptor = false
            )
        }
    }

    /**
     * Kullanıcı genişlemiş adaya dokunurken (ACTION_DOWN) 6sn otomatik küçülme sayacını askıya alır,
     * parmağını çektiğinde (ACTION_UP / ACTION_CANCEL) sayacı yeniden başlatır.
     */
    fun onUserTouchInteraction(isTouching: Boolean) {
        val currentUi = uiState.value
        if (currentUi !is IslandUiState.Expanded) return
        if (isTouching) {
            watchdogJob?.cancel()
        } else {
            val payload = currentUi.payload
            if (payload is IslandPayload.IncomingCall) {
                if (payload.isOngoing) {
                    restartWatchdog(CALL_POST_ANSWER_EXPANDED_HOLD_MS)
                }
            } else {
                restartWatchdog()
            }
        }
    }

    fun swapSplitOrder() {
        controlState.update { it.copy(isSplitSwapped = !it.isSplitSwapped) }
    }

    private fun clearNonRingingExpanded(state: ControlState): ControlState {
        val expanded = state.expandedId
        if (expanded == null) {
            return if (state.companionExpandedOverPreemptor || state.requiresKeyboardFocus) {
                state.copy(requiresKeyboardFocus = false, companionExpandedOverPreemptor = false)
            } else {
                state
            }
        }
        val activeCall = callFlow.value
        val keepRingingOrMin = activeCall != null &&
            ((expanded == activeCall.id && !activeCall.isOngoing) || expanded == "MIN_${activeCall.id}")
        if (keepRingingOrMin) {
            return if (state.companionExpandedOverPreemptor) {
                state.copy(companionExpandedOverPreemptor = false)
            } else {
                state
            }
        }
        watchdogJob?.cancel()
        return state.copy(
            expandedId = null,
            requiresKeyboardFocus = false,
            companionExpandedOverPreemptor = false
        )
    }

    fun setSystemForceHidden(hidden: Boolean) {
        controlState.update { state ->
            val entering = hidden && !state.forceHiddenBySystem
            val next = state.copy(forceHiddenBySystem = hidden)
            if (entering) clearNonRingingExpanded(next) else next
        }
    }

    fun setFullscreenHidden(hidden: Boolean) {
        controlState.update { state ->
            val entering = hidden && !state.forceHiddenByFullscreen
            val next = state.copy(forceHiddenByFullscreen = hidden)
            if (entering) clearNonRingingExpanded(next) else next
        }
    }

    fun setNotificationShadeExpanded(expanded: Boolean) {
        controlState.update { state ->
            val entering = expanded && !state.forceHiddenByShade
            val next = state.copy(forceHiddenByShade = expanded)
            if (entering) clearNonRingingExpanded(next) else next
        }
    }

    fun setKeyguardLocked(locked: Boolean) {
        controlState.update { state ->
            val entering = locked && !state.isKeyguardLocked
            val next = state.copy(isKeyguardLocked = locked)
            if (entering) clearNonRingingExpanded(next) else next
        }
    }

    fun setImeVisible(visible: Boolean) {
        val wasVisible = controlState.value.isImeVisible
        if (wasVisible == visible) return
        controlState.update { it.copy(isImeVisible = visible) }
        if (visible) {
            val current = uiState.value
            val isRingingCall = current is IslandUiState.Expanded &&
                current.payload is IslandPayload.IncomingCall &&
                !current.payload.isOngoing
            if (current is IslandUiState.Expanded && !current.requiresKeyboardFocus && !isRingingCall) {
                collapseToCompact()
            }
        }
    }

    fun setIdlePillEnabled(enabled: Boolean) {
        controlState.update { it.copy(showIdlePill = enabled) }
    }

    fun setRendererAttached(attached: Boolean) {
        hasAttachedRenderer = attached
        if (!attached) {
            releaseHeldBoundsIfNeeded()
        }
    }

    fun setSlowMotionActive(slowMo: Boolean) {
        slowMotionActive = slowMo
    }

    /**
     * Called on the exact frame DynamicIslandHost finishes a spring transition (or when
     * ACTION_SCREEN_OFF sleeps the Recomposer) so WindowManager bounds shrink immediately
     * without cutting off an in-flight animation or holding a blind 450ms timer.
     */
    fun onVisualTransitionSettled() {
        releaseHeldBoundsIfNeeded()
    }

    @Synchronized
    private fun releaseHeldBoundsIfNeeded() {
        shrinkBoundsDelayJob?.cancel()
        shrinkBoundsDelayJob = null
        val hadFloor = heldProfileFloor != null
        heldProfileFloor = null
        val intrinsic = lastIntrinsicProfile
        if (hadFloor || _windowBoundsProfile.value != intrinsic) {
            _windowBoundsProfile.value = intrinsic
            controlState.update { it.copy(boundsHoldTick = it.boundsHoldTick + 1L) }
        }
    }

    fun dismissPayload(id: String) {
        watchdogJob?.cancel()
        controlState.update {
            val nextDismissedIds = it.dismissedIds + id
            val shouldResetSwap = it.isSplitSwapped && countActiveRegularPayloads(nextDismissedIds) < 2
            val shouldClearExpanded = it.expandedId == id || it.expandedId == "MIN_$id"
            it.copy(
                dismissedIds = nextDismissedIds,
                dismissedOrder = (it.dismissedOrder - id) + id,
                expandedId = if (shouldClearExpanded) null else it.expandedId,
                requiresKeyboardFocus = false,
                companionExpandedOverPreemptor = if (shouldClearExpanded) false else it.companionExpandedOverPreemptor,
                isSplitSwapped = if (shouldResetSwap) false else it.isSplitSwapped
            )
        }
    }

    private fun livePayloadIds(): Set<String> {
        return buildSet {
            callFlow.value?.id?.let(::add)
            transientFlow.value?.id?.let(::add)
            navigationFlow.value?.id?.let(::add)
            timerFlow.value?.id?.let(::add)
            deliveryFlow.value?.id?.let(::add)
            mediaFlow.value?.id?.let(::add)
            shelfFlow.value?.id?.let(::add)
        }
    }

    fun canRestoreDismissedPayload(): Boolean {
        val live = livePayloadIds()
        return controlState.value.dismissedOrder.any { it in live }
    }

    fun dismissActivePayload(): Boolean {
        return when (val current = uiState.value) {
            is IslandUiState.Expanded -> {
                val activeTransient = transientFlow.value
                if (activeTransient != null && current.payload.id == activeTransient.id) {
                    clearTransientAlertIf { it.id == activeTransient.id }
                } else {
                    dismissPayload(current.payload.id)
                }
                true
            }
            is IslandUiState.Compact -> {
                val activeTransient = transientFlow.value
                if (current.isTransient && activeTransient != null && current.payload.id == activeTransient.id) {
                    clearTransientAlertIf { it.id == activeTransient.id }
                } else {
                    dismissPayload(current.payload.id)
                }
                true
            }
            is IslandUiState.Split -> {
                dismissPayload(current.primary.id)
                true
            }
            IslandUiState.Idle, IslandUiState.Hidden -> false
        }
    }

    fun restoreLastDismissedPayload(): Boolean {
        val live = livePayloadIds()
        val currentOrder = controlState.value.dismissedOrder
        val restoreId = currentOrder.lastOrNull { it in live } ?: run {
            if (currentOrder.isNotEmpty()) {
                controlState.update { state ->
                    state.copy(
                        dismissedIds = state.dismissedIds.filterTo(mutableSetOf()) { it in live },
                        dismissedOrder = emptyList()
                    )
                }
            }
            return false
        }
        controlState.update { state ->
            val prunedOrder = state.dismissedOrder.filter { it in live && it != restoreId }
            val prunedIds = state.dismissedIds.filterTo(mutableSetOf()) { it in live && it != restoreId }
            state.copy(
                dismissedIds = prunedIds,
                dismissedOrder = prunedOrder
            )
        }
        return true
    }

    fun switchToCompanionAndSwapOrder(): Boolean {
        val current = uiState.value as? IslandUiState.Expanded ?: return false
        val companion = current.companionPayload ?: return false
        val regularActiveIds = listOfNotNull(
            navigationFlow.value?.id,
            timerFlow.value?.id,
            deliveryFlow.value?.id,
            mediaFlow.value?.id,
            shelfFlow.value?.id
        ).filter { it !in controlState.value.dismissedIds }
        val shouldSwap = current.payload.id in regularActiveIds && companion.id in regularActiveIds
        shrinkBoundsDelayJob?.cancel()
        heldProfileFloor = null
        controlState.update { state ->
            state.copy(
                expandedId = companion.id,
                requiresKeyboardFocus = false,
                companionExpandedOverPreemptor = !shouldSwap,
                isSplitSwapped = if (shouldSwap) !state.isSplitSwapped else state.isSplitSwapped
            )
        }
        restartWatchdog()
        return true
    }

    internal fun isDemoPayloadId(id: String): Boolean {
        val normalized = id.removePrefix("MIN_")
        return normalized.startsWith("spec_") ||
            normalized.startsWith("state0") ||
            normalized.startsWith("chat_reply_") ||
            normalized.startsWith("ocr_extract_") ||
            normalized.startsWith("screenshot_share_") ||
            normalized.startsWith("meet_join_") ||
            normalized.startsWith("buds_alert_") ||
            normalized.startsWith("ringer_alert_") ||
            normalized.startsWith("nfc_alert_")
    }

    /**
     * MainActivity arka plana geçtiğinde (ON_STOP) yalnızca vitrin/simülasyon kartlarına ait
     * sahte (demo) durumları temizler; gerçek çağrı (`MIN_cellular_call_*`), medya, OTP,
     * donanım ve bildirim durumlarına dokunmaz.
     */
    fun clearDemoPayloads() {
        if (callFlow.value?.let { isDemoPayloadId(it.id) } == true) callFlow.value = null
        if (transientFlow.value?.let { isDemoPayloadId(it.id) } == true) {
            transientJob?.cancel()
            transientFlow.value = null
        }
        if (navigationFlow.value?.let { isDemoPayloadId(it.id) } == true) navigationFlow.value = null
        if (timerFlow.value?.let { isDemoPayloadId(it.id) } == true) timerFlow.value = null
        if (deliveryFlow.value?.let { isDemoPayloadId(it.id) } == true) deliveryFlow.value = null
        if (mediaFlow.value?.let { isDemoPayloadId(it.id) } == true) mediaFlow.value = null
        if (shelfFlow.value?.let { isDemoPayloadId(it.id) } == true) shelfFlow.value = null
        controlState.update { state ->
            val currentExpandedId = state.expandedId
            val shouldClearExpanded = currentExpandedId != null && isDemoPayloadId(currentExpandedId)
            if (shouldClearExpanded) {
                watchdogJob?.cancel()
            }
            val nextDismissedIds = state.dismissedIds.filterNot(::isDemoPayloadId).toSet()
            val shouldResetSwap = state.isSplitSwapped && countActiveRegularPayloads(nextDismissedIds) < 2
            state.copy(
                expandedId = if (shouldClearExpanded) null else state.expandedId,
                requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus,
                companionExpandedOverPreemptor = if (shouldClearExpanded) false else state.companionExpandedOverPreemptor,
                isSplitSwapped = if (shouldResetSwap) false else state.isSplitSwapped,
                dismissedIds = nextDismissedIds,
                dismissedOrder = state.dismissedOrder.filterNot(::isDemoPayloadId)
            )
        }
    }

    /**
     * Erişilebilirlik penceresi bağlanmadan hemen önce düşen gerçek bir geçici uyarı (OTP, şarj vb.)
     * varsa, kullanıcı görmeden süresinin dolmaması için geri sayımı pencere bağlandığında tazeler.
     */
    fun refreshActiveTransientTimerOnRendererAttach() {
        val activeAlert = transientFlow.value ?: return
        if (controlState.value.expandedId == activeAlert.id) return
        transientJob?.cancel()
        transientJob = scope.launch {
            delay(activeAlert.durationMillis)
            transientFlow.compareAndSet(activeAlert, null)
        }
    }

    fun clearAll() {
        transientJob?.cancel()
        watchdogJob?.cancel()
        lastOutsideCollapseRealtimeMs = 0L
        callFlow.value = null
        transientFlow.value = null
        navigationFlow.value = null
        timerFlow.value = null
        deliveryFlow.value = null
        mediaFlow.value = null
        shelfFlow.value = null
        controlState.update {
            ControlState(
                boundsHoldTick = it.boundsHoldTick,
                forceHiddenBySystem = it.forceHiddenBySystem,
                forceHiddenByFullscreen = it.forceHiddenByFullscreen,
                forceHiddenByShade = it.forceHiddenByShade,
                isKeyguardLocked = it.isKeyguardLocked,
                isImeVisible = it.isImeVisible,
                showIdlePill = it.showIdlePill
            )
        }
    }

    private fun restartWatchdog(timeoutMs: Long = EXPANDED_WATCHDOG_TIMEOUT_MS) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            delay(timeoutMs)
            collapseToCompact()
        }
    }

    companion object {
        const val COLLAPSE_WINDOW_HOLD_DELAY_MS = 450L
        const val SAFETY_COLLAPSE_HOLD_TIMEOUT_MS = 2_500L
        const val SAFETY_COLLAPSE_HOLD_SLOW_MO_TIMEOUT_MS = 12_000L
        const val EXPANDED_WATCHDOG_TIMEOUT_MS = 6000L
        const val CALL_POST_ANSWER_EXPANDED_HOLD_MS = 3000L
        private const val OUTSIDE_TOUCH_GUARD_MS = 320L

        /**
         * Servis ve UI bileşenleri arasında paylaşılan varsayılan orkestratör örneği.
         */
        val Default: IslandEventOrchestrator by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            IslandEventOrchestrator()
        }
    }
}
