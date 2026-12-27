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
        val forceHiddenBySystem: Boolean = false, // Yatay ekran (Landscape)
        val forceHiddenByFullscreen: Boolean = false, // Tam ekran video / immersive mod
        val showIdlePill: Boolean = false
    )

    private val controlState = MutableStateFlow(ControlState(showIdlePill = initialShowIdlePill))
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

        if (ctrl.forceHiddenBySystem || ctrl.forceHiddenByFullscreen) {
            shrinkBoundsDelayJob?.cancel()
            heldProfileFloor = null
            lastIntrinsicProfile = WindowBoundsProfile.ZERO_HIDDEN
            _windowBoundsProfile.value = WindowBoundsProfile.ZERO_HIDDEN
            return@combine IslandUiState.Hidden
        }

        // 1. Kritik Arama Kontrolü
        if (call != null && call.id !in ctrl.dismissedIds) {
            val minimized = ctrl.expandedId == "MIN_${call.id}"
            return@combine if (!minimized && (call.autoExpandOnArrival || ctrl.expandedId == call.id)) {
                val bounds = resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CALL_PILL)
                val companion = if (call.isOngoing) activeList.firstOrNull { it.id != call.id } else null
                IslandUiState.Expanded(
                    payload = call,
                    requiresKeyboardFocus = ctrl.requiresKeyboardFocus,
                    windowProfile = bounds,
                    companionPayload = companion
                )
            } else {
                val bounds = resolveEffectiveBounds(compactBoundsProfileFor(call))
                IslandUiState.Compact(call, windowProfile = bounds)
            }
        }

        // 2. Geçici Sistem Uyarısı (3.5 sn Preemption)
        if (transient != null && transient.id !in ctrl.dismissedIds) {
            return@combine if (ctrl.expandedId == transient.id) {
                val expandedProfile = if (
                    transient.id.startsWith(IslandPayload.TransientSystemAlert.CHARGING_ALERT_ID_PREFIX)
                ) {
                    WindowBoundsProfile.EXPANDED_CHARGE_CARD
                } else {
                    WindowBoundsProfile.EXPANDED_CARD
                }
                val bounds = resolveEffectiveBounds(expandedProfile)
                IslandUiState.Expanded(
                    payload = transient,
                    requiresKeyboardFocus = ctrl.requiresKeyboardFocus,
                    windowProfile = bounds,
                    companionPayload = activeList.firstOrNull { it.id != transient.id }
                )
            } else {
                val bounds = resolveEffectiveBounds(compactBoundsProfileFor(transient))
                IslandUiState.Compact(transient, isTransient = true, windowProfile = bounds)
            }
        }

        // 3. Global Sürükle-Bırak (Notch Shelf Drag IN algılandığında otomatik genişleme)
        if (shelf != null && shelf.isDragOverActive) {
            resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CARD)
            return@combine IslandUiState.Expanded(shelf, requiresKeyboardFocus = false)
        }

        if (activeList.isEmpty()) {
            return@combine if (ctrl.showIdlePill) {
                resolveEffectiveBounds(WindowBoundsProfile.IDLE_PILL)
                IslandUiState.Idle
            } else {
                resolveEffectiveBounds(WindowBoundsProfile.ZERO_HIDDEN)
                IslandUiState.Hidden
            }
        }

        // 5. Kullanıcı Tarafından Genişletilmiş (Expanded) Görev Varsa
        if (ctrl.expandedId != null) {
            activeList.find { it.id == ctrl.expandedId }?.let { target ->
                resolveEffectiveBounds(WindowBoundsProfile.EXPANDED_CARD)
                val companion = if (activeList.size >= 2) {
                    activeList.firstOrNull { it.id != target.id }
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
        if (activeList.size >= 2) {
            val (primary, secondary) = if (ctrl.isSplitSwapped) {
                activeList[1] to activeList[0]
            } else {
                activeList[0] to activeList[1]
            }
            val bounds = resolveEffectiveBounds(WindowBoundsProfile.SPLIT_METABALL)
            return@combine IslandUiState.Split(primary, secondary, bounds)
        }

        // 7. Tek Aktif Görev -> COMPACT PILL
        val singlePayload = activeList.first()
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
                        requiresKeyboardFocus = if (clearExpanded) false else state.requiresKeyboardFocus
                    )
                }
            }
            if (!call.isOngoing && call.autoExpandOnArrival && (prev == null || prev.id != call.id)) {
                // Yeni gelen (henüz yanıtlanmamış) aramalarda önceki çağrıdan kalan MIN_ veya dismissed durumunu sıfırla
                controlState.update { state ->
                    state.copy(
                        expandedId = if (state.expandedId == "MIN_${call.id}") null else state.expandedId,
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
                dismissedIds = state.dismissedIds - answeredCall.id
            )
        }
        restartWatchdog(CALL_POST_ANSWER_EXPANDED_HOLD_MS)
    }

    fun updateNavigation(nav: IslandPayload.Navigation?) {
        val prev = navigationFlow.value
        navigationFlow.value = nav
        if (nav == null && prev != null) {
            controlState.update { state ->
                val shouldClearExpanded = state.expandedId == prev.id
                state.copy(
                    expandedId = if (shouldClearExpanded) null else state.expandedId,
                    requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus,
                    dismissedIds = state.dismissedIds - prev.id,
                    dismissedOrder = state.dismissedOrder - prev.id
                )
            }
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

    private fun pruneRemovedPayloadId(id: String) {
        controlState.update { state ->
            val shouldClearExpanded = state.expandedId == id || state.expandedId == "MIN_$id"
            val hadDismissed = id in state.dismissedIds || id in state.dismissedOrder
            if (!shouldClearExpanded && !hadDismissed) return@update state
            state.copy(
                expandedId = if (shouldClearExpanded) null else state.expandedId,
                requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus,
                dismissedIds = state.dismissedIds - id,
                dismissedOrder = state.dismissedOrder - id
            )
        }
    }

    fun postTransientAlert(alert: IslandPayload.TransientSystemAlert) {
        transientJob?.cancel()
        transientFlow.value = alert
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
        transientJob?.cancel()
        watchdogJob?.cancel()
        transientJob = scope.launch {
            delay(delayMs)
            collapseToCompact()
            delay(320L)
            transientFlow.value = null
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
                    requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus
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
                requiresKeyboardFocus = requiresKeyboardFocus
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
                requiresKeyboardFocus = false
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

    fun setSystemForceHidden(hidden: Boolean) {
        controlState.update { it.copy(forceHiddenBySystem = hidden) }
    }

    fun setFullscreenHidden(hidden: Boolean) {
        controlState.update { it.copy(forceHiddenByFullscreen = hidden) }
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
            it.copy(
                dismissedIds = it.dismissedIds + id,
                dismissedOrder = (it.dismissedOrder - id) + id,
                expandedId = if (it.expandedId == id || it.expandedId == "MIN_$id") null else it.expandedId,
                requiresKeyboardFocus = false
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
            state.copy(
                expandedId = if (shouldClearExpanded) null else state.expandedId,
                requiresKeyboardFocus = if (shouldClearExpanded) false else state.requiresKeyboardFocus,
                dismissedIds = state.dismissedIds.filterNot(::isDemoPayloadId).toSet()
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
