package com.gkhnakbs.gadynamicisland.benchmark

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandPreferences
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandMotionTuning
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Benchmark-only deterministic scenario controller.
 * Lives exclusively in app/src/benchmark/ and is never compiled into release builds.
 *
 * Waits on real state signals (IslandServiceBridge, IslandDiagnostics morph sequence flows,
 * overlay View dimensions/visibility, and Choreographer frame callbacks) instead of fixed sleeps.
 */
object IslandBenchmarkDriver {
    const val BENCHMARK_PACKAGE = "com.gkhnakbs.gadynamicisland.benchmark"
    const val ACTION_PREPARE = "com.gkhnakbs.gadynamicisland.BENCH_PREPARE"
    const val ACTION_RUN = "com.gkhnakbs.gadynamicisland.BENCH_RUN"
    const val ACTION_QUERY = "com.gkhnakbs.gadynamicisland.BENCH_QUERY"
    const val ACTION_RESET = "com.gkhnakbs.gadynamicisland.BENCH_RESET"
    const val ACTION_SET_SLOW_MO = "com.gkhnakbs.gadynamicisland.BENCH_SET_SLOW_MO"
    const val ACTION_DEMO = "com.gkhnakbs.gadynamicisland.BENCH_DEMO"
    const val ACTION_BENCH_SIGNAL = "com.gkhnakbs.gadynamicisland.BENCH_SIGNAL"

    const val SCENARIO_EXPAND_COLLAPSE = "expand_collapse_morph"
    const val SCENARIO_INTERRUPT_MID_FLIGHT = "interrupt_mid_flight_morph"
    const val SCENARIO_STEADY_MEDIA = "steady_expanded_media"
    const val SCENARIO_STEADY_TIMER = "steady_expanded_timer"
    const val SCENARIO_SPLIT_MERGE_DETACH = "split_merge_detach"
    const val SCENARIO_GESTURE_TOUCH_DRAG_DISMISS = "gesture_touch_drag_dismiss"
    const val SCENARIO_RAPID_EVENT_BURST = "rapid_event_burst_arbitration"
    const val SCENARIO_IDLE = "idle"
    const val SCENARIO_IDLE_PILL = "idle_pill"

    private const val MORPH_CYCLES = 4
    private const val INTERRUPT_DELAY_MS = 85L
    private const val STEADY_DURATION_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null

    private fun createMediaPayload(): IslandPayload.Media {
        val nowRealtime = SystemClock.elapsedRealtime()
        return IslandPayload.Media(
            id = "spec_bench_media",
            trackTitle = "Starboy",
            artistName = "The Weeknd & Daft Punk",
            isPlaying = true,
            progressFraction = 0.35f,
            timelineAnchorRealtimeMs = nowRealtime,
            anchorPositionMs = 80_500L,
            durationMs = 230_000L,
            packageName = "Spotify",
            accentColor = ObsidianColors.PrimaryContainer
        )
    }

    private fun createNavPayload(): IslandPayload.Navigation = IslandPayload.Navigation(
        id = "spec_bench_nav",
        maneuverDistance = "250 m",
        instruction = "Atatürk Blv. yönünde sağa dönün",
        etaText = "12 dk",
        remainingDistance = "4,2 km",
        arrivalTime = "22:30"
    )

    private fun createTimerPayload(): IslandPayload.Timer = IslandPayload.Timer(
        id = "spec_bench_timer",
        label = "Pomodoro Odak",
        targetEpochMillis = System.currentTimeMillis() + 300_000L,
        isCountDown = true,
        isPaused = false
    )

    fun prepare(context: Context, scenario: String, runId: String) {
        val appContext = context.applicationContext
        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                IslandDiagnostics.isEnabled = true
                IslandDiagnostics.reset()
                ensureOverlayReady()

                val orchestrator = IslandServiceBridge.orchestrator
                val media = createMediaPayload()
                val timer = createTimerPayload()

                when (scenario) {
                    SCENARIO_EXPAND_COLLAPSE, SCENARIO_SPLIT_MERGE_DETACH, SCENARIO_INTERRUPT_MID_FLIGHT,
                    SCENARIO_GESTURE_TOUCH_DRAG_DISMISS, SCENARIO_RAPID_EVENT_BURST -> {
                        orchestrator.setSystemForceHidden(false)
                        orchestrator.setFullscreenHidden(false)
                        orchestrator.setNotificationShadeExpanded(false)
                        orchestrator.setKeyguardLocked(false)
                        orchestrator.setImeVisible(false)
                        if (scenario == SCENARIO_GESTURE_TOUCH_DRAG_DISMISS || scenario == SCENARIO_RAPID_EVENT_BURST) {
                            IslandPreferences.setLongPressExpandHintShown(appContext, true)
                            orchestrator.setIdlePillEnabled(true)
                        }
                        orchestrator.updateCall(null)
                        orchestrator.updateNavigation(null)
                        orchestrator.updateDelivery(null)
                        orchestrator.updateShelf(null)
                        orchestrator.updateTimer(null)
                        val currentState = orchestrator.uiState.value
                        val alreadyCompactMedia =
                            currentState is IslandUiState.Compact && currentState.payload.id == media.id
                        if (!alreadyCompactMedia) {
                            val seq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.updateMedia(media)
                            if (currentState is IslandUiState.Expanded) {
                                orchestrator.collapseToCompact()
                            } else if (currentState is IslandUiState.Split) {
                                orchestrator.updateNavigation(null)
                            }
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            awaitHostMorphAfter(seq, timeoutMs = 4_000L)
                        }
                        awaitOverlayCondition(timeoutMs = 2_000L) { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 }
                    }

                    SCENARIO_STEADY_MEDIA -> {
                        orchestrator.updateCall(null)
                        orchestrator.updateNavigation(null)
                        orchestrator.updateDelivery(null)
                        orchestrator.updateShelf(null)
                        orchestrator.updateTimer(null)
                        val wasAlreadyExpandedMedia =
                            (orchestrator.uiState.value as? IslandUiState.Expanded)?.payload?.id == media.id
                        if (!wasAlreadyExpandedMedia) {
                            val seq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.updateMedia(media)
                            orchestrator.expandPayload(media.id)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Expanded && it.payload.id == media.id }
                            awaitHostMorphAfter(seq, timeoutMs = 4_000L)
                        }
                        // Hold the 6s auto-collapse watchdog while Perfetto starts & during the 3s steady window
                        orchestrator.onUserTouchInteraction(isTouching = true)
                        awaitOverlayCondition(timeoutMs = 2_000L) { it.visibility == View.VISIBLE && it.width > 0 && it.height > 200 }
                    }

                    SCENARIO_STEADY_TIMER -> {
                        orchestrator.updateCall(null)
                        orchestrator.updateNavigation(null)
                        orchestrator.updateDelivery(null)
                        orchestrator.updateShelf(null)
                        orchestrator.updateMedia(null)
                        val wasAlreadyExpandedTimer =
                            (orchestrator.uiState.value as? IslandUiState.Expanded)?.payload?.id == timer.id
                        if (!wasAlreadyExpandedTimer) {
                            val seq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.updateTimer(timer)
                            orchestrator.expandPayload(timer.id)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Expanded && it.payload.id == timer.id }
                            awaitHostMorphAfter(seq, timeoutMs = 4_000L)
                        }
                        // Hold the 6s auto-collapse watchdog while Perfetto starts & during the 3s steady window
                        orchestrator.onUserTouchInteraction(isTouching = true)
                        awaitOverlayCondition(timeoutMs = 2_000L) { it.visibility == View.VISIBLE && it.width > 0 && it.height > 200 }
                    }

                    SCENARIO_IDLE -> {
                        orchestrator.setIdlePillEnabled(false)
                        if (orchestrator.uiState.value !is IslandUiState.Hidden) {
                            orchestrator.clearAll()
                        }
                        awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Hidden }
                        awaitOverlayCondition(timeoutMs = 3_000L) {
                            it.visibility == View.GONE && it.width == 0 && it.height == 0
                        }
                    }

                    SCENARIO_IDLE_PILL -> {
                        orchestrator.setIdlePillEnabled(true)
                        if (orchestrator.uiState.value !is IslandUiState.Idle) {
                            val seq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.clearAll()
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Idle }
                            awaitHostMorphAfter(seq, timeoutMs = 4_000L)
                        }
                        awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Idle }
                        awaitOverlayCondition(timeoutMs = 3_000L) {
                            it.visibility == View.VISIBLE && it.width > 0 && it.height > 0
                        }
                    }

                    else -> error("Unknown benchmark scenario: $scenario")
                }

                awaitFrames(2)
                IslandDiagnostics.reset()
                sendSignal(
                    context = appContext,
                    phase = "READY",
                    status = "OK",
                    runId = runId,
                    scenario = scenario,
                    overlayDrawnFrames = 0,
                    completedTransitions = 0,
                    errorMessage = null
                )
            } catch (tce: TimeoutCancellationException) {
                sendSignal(
                    context = appContext,
                    phase = "READY",
                    status = "ERROR",
                    runId = runId,
                    scenario = scenario,
                    overlayDrawnFrames = 0,
                    completedTransitions = 0,
                    errorMessage = "TimeoutCancellationException: ${tce.message}"
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                sendSignal(
                    context = appContext,
                    phase = "READY",
                    status = "ERROR",
                    runId = runId,
                    scenario = scenario,
                    overlayDrawnFrames = 0,
                    completedTransitions = 0,
                    errorMessage = "${t::class.java.simpleName}: ${t.message}"
                )
            }
        }
    }

    fun run(context: Context, scenario: String, runId: String) {
        val appContext = context.applicationContext
        activeJob?.cancel()
        activeJob = scope.launch {
            val drawnFrames = AtomicInteger(0)
            var attachedView: View? = null
            var drawListener: ViewTreeObserver.OnDrawListener? = null
            try {
                ensureOverlayReady()
                val overlay = IslandDiagnostics.overlayViewRef?.get()
                    ?: error("Overlay View reference is null")
                attachedView = overlay
                drawListener = ViewTreeObserver.OnDrawListener {
                    drawnFrames.incrementAndGet()
                }
                overlay.viewTreeObserver.addOnDrawListener(drawListener)

                IslandDiagnostics.isEnabled = true
                IslandDiagnostics.reset()

                val orchestrator = IslandServiceBridge.orchestrator
                var completedTransitions = 0

                when (scenario) {
                    SCENARIO_EXPAND_COLLAPSE -> {
                        val media = (orchestrator.uiState.value as? IslandUiState.Compact)?.payload as? IslandPayload.Media
                            ?: error("Expected Compact Media before expand_collapse_morph, got ${orchestrator.uiState.value}")
                        repeat(MORPH_CYCLES) {
                            val expandSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.expandPayload(media.id)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Expanded && it.payload.id == media.id }
                            awaitHostMorphAfter(expandSeq, timeoutMs = 4_000L)
                            awaitFrames(2)
                            completedTransitions += 1

                            val collapseSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.collapseToCompact()
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            awaitHostMorphAfter(collapseSeq, timeoutMs = 4_000L)
                            awaitFrames(2)
                            completedTransitions += 1
                        }
                    }

                    SCENARIO_INTERRUPT_MID_FLIGHT -> {
                        val media = (orchestrator.uiState.value as? IslandUiState.Compact)?.payload as? IslandPayload.Media
                            ?: error("Expected Compact Media before interrupt_mid_flight_morph, got ${orchestrator.uiState.value}")
                        repeat(MORPH_CYCLES) { cycle ->
                            // 1) Expand -> interrupt mid-flight -> Collapse
                            orchestrator.expandPayload(media.id)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Expanded && it.payload.id == media.id }
                            delay(INTERRUPT_DELAY_MS)
                            check(IslandDiagnostics.isHostMorphRunning.value) {
                                "Cycle $cycle: expected host morph running ${INTERRUPT_DELAY_MS}ms into expand before interrupting"
                            }
                            val collapseSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.collapseToCompact()
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            awaitHostMorphAfter(collapseSeq, timeoutMs = 4_000L)
                            awaitFrames(2)
                            check(!IslandDiagnostics.isHostMorphRunning.value) {
                                "Cycle $cycle: host morph flag stuck after interrupted collapse"
                            }
                            val collapsedH = overlay.height
                            check(collapsedH in 1..180) {
                                "Cycle $cycle: unexpected collapsed overlay height=$collapsedH"
                            }
                            completedTransitions += 1

                            // 2) Full expand -> Collapse -> interrupt mid-flight -> Re-Expand -> clean Collapse
                            val expSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.expandPayload(media.id)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Expanded && it.payload.id == media.id }
                            awaitHostMorphAfter(expSeq, timeoutMs = 4_000L)
                            awaitOverlayCondition(timeoutMs = 2_000L) { it.height > 200 }

                            orchestrator.collapseToCompact()
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            delay(INTERRUPT_DELAY_MS)
                            check(IslandDiagnostics.isHostMorphRunning.value) {
                                "Cycle $cycle: expected host morph running ${INTERRUPT_DELAY_MS}ms into collapse before re-expanding"
                            }
                            val reExpSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.expandPayload(media.id)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Expanded && it.payload.id == media.id }
                            awaitHostMorphAfter(reExpSeq, timeoutMs = 4_000L)
                            awaitFrames(2)
                            check(!IslandDiagnostics.isHostMorphRunning.value) {
                                "Cycle $cycle: host morph flag stuck after interrupted re-expand"
                            }
                            val reExpandedH = overlay.height
                            check(reExpandedH > 200) {
                                "Cycle $cycle: unexpected re-expanded overlay height=$reExpandedH"
                            }
                            completedTransitions += 1

                            val settleCollapseSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.collapseToCompact()
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            awaitHostMorphAfter(settleCollapseSeq, timeoutMs = 4_000L)
                            awaitFrames(2)
                        }
                        val finalState = orchestrator.uiState.value
                        check(finalState is IslandUiState.Compact && finalState.payload.id == media.id) {
                            "Expected final state Compact:${media.id}, got $finalState"
                        }
                        check(!IslandDiagnostics.isHostMorphRunning.value) {
                            "Expected host morph idle at end of interrupt_mid_flight_morph"
                        }
                    }

                    SCENARIO_STEADY_MEDIA -> {
                        val state = orchestrator.uiState.value
                        check(state is IslandUiState.Expanded && state.payload is IslandPayload.Media) {
                            "Expected Expanded Media for steady_expanded_media, got $state"
                        }
                        delay(STEADY_DURATION_MS)
                        val endState = orchestrator.uiState.value
                        check(endState is IslandUiState.Expanded && endState.payload is IslandPayload.Media) {
                            "State changed unexpectedly during steady_expanded_media: $endState"
                        }
                    }

                    SCENARIO_STEADY_TIMER -> {
                        val state = orchestrator.uiState.value
                        check(state is IslandUiState.Expanded && state.payload is IslandPayload.Timer) {
                            "Expected Expanded Timer for steady_expanded_timer, got $state"
                        }
                        delay(STEADY_DURATION_MS)
                        val endState = orchestrator.uiState.value
                        check(endState is IslandUiState.Expanded && endState.payload is IslandPayload.Timer) {
                            "State changed unexpectedly during steady_expanded_timer: $endState"
                        }
                    }

                    SCENARIO_SPLIT_MERGE_DETACH -> {
                        val startState = orchestrator.uiState.value
                        check(startState is IslandUiState.Compact && startState.payload is IslandPayload.Media) {
                            "Expected Compact Media before split_merge_detach, got $startState"
                        }
                        val nav = createNavPayload()
                        repeat(MORPH_CYCLES) {
                            val detachHostSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            val detachSplitSeq = IslandDiagnostics.splitMorphCompletedSeq.value
                            orchestrator.updateNavigation(nav)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Split }
                            awaitHostMorphAfter(detachHostSeq, timeoutMs = 4_000L)
                            awaitSplitMorphAfter(detachSplitSeq, timeoutMs = 4_000L)
                            awaitFrames(2)
                            completedTransitions += 1

                            val mergeHostSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                            val mergeSplitSeq = IslandDiagnostics.splitMorphCompletedSeq.value
                            orchestrator.updateNavigation(null)
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact }
                            awaitHostMorphAfter(mergeHostSeq, timeoutMs = 4_000L)
                            awaitSplitMorphAfter(mergeSplitSeq, timeoutMs = 4_000L)
                            awaitFrames(2)
                            completedTransitions += 1
                        }
                    }

                    SCENARIO_GESTURE_TOUCH_DRAG_DISMISS -> {
                        val media = (orchestrator.uiState.value as? IslandUiState.Compact)?.payload as? IslandPayload.Media
                            ?: error("Expected Compact Media before gesture_touch_drag_dismiss, got ${orchestrator.uiState.value}")
                        val density = overlay.resources.displayMetrics.density.coerceAtLeast(1f)
                        val overlayWidthCompact = overlay.width.coerceAtLeast(1)
                        val startY = overlay.height.coerceAtLeast(1) * 0.5f

                        suspend fun awaitStep(label: String, block: suspend () -> Unit) {
                            try {
                                block()
                            } catch (t: TimeoutCancellationException) {
                                error(
                                    "$label timed out (uiState=${describeUiState(orchestrator.uiState.value)}, " +
                                        "hostMorphRunning=${IslandDiagnostics.isHostMorphRunning.value}, " +
                                        "hostSeq=${IslandDiagnostics.hostMorphCompletedSeq.value}, " +
                                        "overlay=${overlay.width}x${overlay.height}): ${t.message}"
                                )
                            }
                        }

                        // 1) Horizontal drag right on Compact -> dismiss to Idle
                        val dismissSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                        dispatchSyntheticDrag(
                            view = overlay,
                            startX = overlay.width * 0.5f,
                            startY = startY,
                            endX = overlay.width * 0.5f + (76f * density),
                            endY = startY,
                            steps = 12
                        )
                        awaitStep("step1_dismiss") {
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Idle }
                            awaitHostMorphAfter(dismissSeq, timeoutMs = 4_000L)
                            awaitOverlayCondition(timeoutMs = 2_000L) {
                                it.width in 1..(overlayWidthCompact - 20).coerceAtLeast(1)
                            }
                        }
                        awaitFrames(2)
                        completedTransitions += 1

                        // 2) Horizontal drag left on Idle -> restore Compact Media
                        val restoreSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                        val idleStartY = overlay.height.coerceAtLeast(1) * 0.5f
                        dispatchSyntheticDrag(
                            view = overlay,
                            startX = overlay.width * 0.5f,
                            startY = idleStartY,
                            endX = overlay.width * 0.5f - (76f * density),
                            endY = idleStartY,
                            steps = 12
                        )
                        awaitStep("step2_restore") {
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            awaitHostMorphAfter(restoreSeq, timeoutMs = 4_000L)
                        }
                        awaitFrames(2)
                        completedTransitions += 1

                        // 3) Expand Media, then swipe UP to collapse
                        val expandSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                        orchestrator.expandPayload(media.id)
                        awaitStep("step3_expand") {
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Expanded && it.payload.id == media.id }
                            awaitHostMorphAfter(expandSeq, timeoutMs = 4_000L)
                            awaitOverlayCondition(timeoutMs = 2_000L) { it.height > 200 }
                        }
                        completedTransitions += 1

                        val collapseSeq = IslandDiagnostics.hostMorphCompletedSeq.value
                        val expStartY = overlay.height * 0.48f
                        dispatchSyntheticDrag(
                            view = overlay,
                            startX = overlay.width * 0.5f,
                            startY = expStartY,
                            endX = overlay.width * 0.5f,
                            endY = expStartY - (56f * density),
                            steps = 12
                        )
                        awaitStep("step4_swipe_up_collapse") {
                            awaitUiState(timeoutMs = 3_000L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            awaitHostMorphAfter(collapseSeq, timeoutMs = 4_000L)
                        }
                        awaitFrames(2)
                        completedTransitions += 1
                    }

                    SCENARIO_RAPID_EVENT_BURST -> {
                        val orchestrator = IslandServiceBridge.orchestrator
                        val media = createMediaPayload()
                        val nav = createNavPayload()
                        val timer = createTimerPayload()
                        val otp = IslandPayload.TransientSystemAlert(
                            id = "sms_otp_bench",
                            title = "Banka",
                            subtitle = "Doğrulama Kodu",
                            badgeText = "482910",
                            copyableText = "482910",
                            durationMillis = 4_000L
                        )
                        val hint = IslandPayload.TransientSystemAlert(
                            id = "hint_bench_ignored",
                            title = "İpucu",
                            subtitle = "Basılı tutun",
                            badgeText = "İpucu",
                            durationMillis = 2_000L
                        )
                        try {
                            // 1. Media + Nav -> Split
                            orchestrator.updateNavigation(nav)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Split }
                            completedTransitions += 1
                            awaitFrames(4)

                            // 2. Timer preemption over Media/Nav
                            orchestrator.updateTimer(timer)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Split && it.primary.id == nav.id }
                            completedTransitions += 1
                            awaitFrames(4)

                            // 3. Transient OTP burst + rejected low-urgency hint
                            orchestrator.postTransientAlert(otp)
                            orchestrator.postTransientAlert(hint)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Compact && it.payload.id == otp.id }
                            completedTransitions += 1
                            awaitFrames(4)

                            // 4. Expand + IME auto-collapse
                            orchestrator.expandPayload(otp.id, requiresKeyboardFocus = false)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Expanded && it.payload.id == otp.id }
                            orchestrator.setImeVisible(true)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Compact && it.payload.id == otp.id }
                            orchestrator.setImeVisible(false)
                            completedTransitions += 1
                            awaitFrames(4)

                            // 5. Notification shade hide & restore
                            orchestrator.setNotificationShadeExpanded(true)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Hidden }
                            orchestrator.setNotificationShadeExpanded(false)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Compact && it.payload.id == otp.id }
                            completedTransitions += 1
                            awaitFrames(4)

                            // 6. Fullscreen hide & restore
                            orchestrator.setFullscreenHidden(true)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Hidden }
                            orchestrator.setFullscreenHidden(false)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Compact && it.payload.id == otp.id }
                            completedTransitions += 1
                            awaitFrames(4)

                            // 7. Clear burst extras and return to settled Compact:Media
                            val seq = IslandDiagnostics.hostMorphCompletedSeq.value
                            orchestrator.clearTransientAlertIf { it.id == otp.id }
                            orchestrator.updateNavigation(null)
                            orchestrator.updateTimer(null)
                            orchestrator.updateMedia(media)
                            awaitUiState(timeoutMs = 2_500L) { it is IslandUiState.Compact && it.payload.id == media.id }
                            awaitHostMorphAfter(seq, timeoutMs = 4_000L)
                            completedTransitions += 1
                            awaitFrames(2)
                        } finally {
                            orchestrator.setSystemForceHidden(false)
                            orchestrator.setFullscreenHidden(false)
                            orchestrator.setNotificationShadeExpanded(false)
                            orchestrator.setKeyguardLocked(false)
                            orchestrator.setImeVisible(false)
                            orchestrator.clearTransientAlertIf { it.id == otp.id }
                            orchestrator.updateNavigation(null)
                            orchestrator.updateTimer(null)
                        }
                    }

                    else -> error("Unsupported RUN scenario: $scenario")
                }

                IslandDiagnostics.logSnapshot(scenario)
                sendSignal(
                    context = appContext,
                    phase = "DONE",
                    status = "OK",
                    runId = runId,
                    scenario = scenario,
                    overlayDrawnFrames = drawnFrames.get(),
                    completedTransitions = completedTransitions,
                    errorMessage = null
                )
            } catch (tce: TimeoutCancellationException) {
                sendSignal(
                    context = appContext,
                    phase = "DONE",
                    status = "ERROR",
                    runId = runId,
                    scenario = scenario,
                    overlayDrawnFrames = drawnFrames.get(),
                    completedTransitions = 0,
                    errorMessage = "TimeoutCancellationException: ${tce.message}"
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                sendSignal(
                    context = appContext,
                    phase = "DONE",
                    status = "ERROR",
                    runId = runId,
                    scenario = scenario,
                    overlayDrawnFrames = drawnFrames.get(),
                    completedTransitions = 0,
                    errorMessage = "${t::class.java.simpleName}: ${t.message}"
                )
            } finally {
                val listener = drawListener
                val view = attachedView
                if (listener != null && view != null) {
                    runCatching {
                        val vto = view.viewTreeObserver
                        if (vto.isAlive) {
                            vto.removeOnDrawListener(listener)
                        }
                    }
                }
            }
        }
    }

    fun reset(context: Context) {
        activeJob?.cancel()
        activeJob = null
        IslandMotionTuning.update { it.copy(slowMotionEnabled = false) }
        IslandServiceBridge.orchestrator.clearAll()
        IslandServiceBridge.orchestrator.setSystemForceHidden(false)
        IslandServiceBridge.orchestrator.setFullscreenHidden(false)
        IslandServiceBridge.orchestrator.setNotificationShadeExpanded(false)
        IslandServiceBridge.orchestrator.setKeyguardLocked(false)
        IslandServiceBridge.orchestrator.setImeVisible(false)
        IslandServiceBridge.orchestrator.setIdlePillEnabled(IslandPreferences.isIdlePillEnabled(context))
        IslandDiagnostics.reset()
        IslandDiagnostics.isEnabled = false
    }

    fun setSlowMotion(enabled: Boolean) {
        IslandMotionTuning.update { it.copy(slowMotionEnabled = enabled) }
        IslandServiceBridge.orchestrator.setSlowMotionActive(enabled)
    }

    fun runDemoCommand(cmd: String) {
        val orchestrator = IslandServiceBridge.orchestrator
        when (cmd) {
            "clear" -> orchestrator.clearAll()
            "idle" -> {
                orchestrator.clearAll()
                orchestrator.setIdlePillEnabled(true)
            }
            "media_compact" -> {
                orchestrator.clearAll()
                orchestrator.updateMedia(createMediaPayload())
            }
            "media_expand" -> {
                val m = orchestrator.currentMedia ?: createMediaPayload().also { orchestrator.updateMedia(it) }
                orchestrator.expandPayload(m.id)
                orchestrator.onUserTouchInteraction(true)
            }
            "collapse" -> orchestrator.collapseToCompact()
            "timer_compact" -> {
                orchestrator.clearAll()
                orchestrator.updateTimer(createTimerPayload())
            }
            "timer_expand" -> {
                val t = createTimerPayload()
                orchestrator.updateTimer(t)
                orchestrator.expandPayload(t.id)
                orchestrator.onUserTouchInteraction(true)
            }
            "nav_compact" -> {
                orchestrator.clearAll()
                orchestrator.updateNavigation(createNavPayload())
            }
            "nav_expand" -> {
                val n = createNavPayload()
                orchestrator.updateNavigation(n)
                orchestrator.expandPayload(n.id)
                orchestrator.onUserTouchInteraction(true)
            }
            "split_attach" -> orchestrator.updateNavigation(createNavPayload())
            "split_detach" -> orchestrator.updateNavigation(null)
            "interrupt_expand_then_collapse" -> {
                val m = orchestrator.currentMedia ?: createMediaPayload().also { orchestrator.updateMedia(it) }
                activeJob?.cancel()
                activeJob = scope.launch {
                    orchestrator.expandPayload(m.id)
                    delay(if (IslandMotionTuning.config.value.slowMotionEnabled) 850L else 85L)
                    orchestrator.collapseToCompact()
                }
            }
            "interrupt_collapse_then_expand" -> {
                val m = orchestrator.currentMedia ?: createMediaPayload().also { orchestrator.updateMedia(it) }
                activeJob?.cancel()
                activeJob = scope.launch {
                    orchestrator.collapseToCompact()
                    delay(if (IslandMotionTuning.config.value.slowMotionEnabled) 850L else 85L)
                    orchestrator.expandPayload(m.id)
                    orchestrator.onUserTouchInteraction(true)
                }
            }
        }
    }

    fun queryJson(): String {
        val overlay = IslandDiagnostics.overlayViewRef?.get()
        val uiState = describeUiState(IslandServiceBridge.orchestrator.uiState.value)
        val connected = IslandServiceBridge.isServiceConnected.value
        val attached = IslandDiagnostics.overlayAttached.value && (overlay?.isAttachedToWindow == true)
        val vis = overlay?.visibility ?: -1
        val w = overlay?.width ?: -1
        val h = overlay?.height ?: -1
        return "{" +
            "\"serviceConnected\":$connected," +
            "\"overlayAttached\":$attached," +
            "\"uiState\":\"$uiState\"," +
            "\"overlayVisibility\":$vis," +
            "\"overlayW\":$w," +
            "\"overlayH\":$h," +
            "\"hostRecomps\":${IslandDiagnostics.hostRecompositions.get()}," +
            "\"compactRecomps\":${IslandDiagnostics.compactRecompositions.get()}," +
            "\"mediaExpRecomps\":${IslandDiagnostics.expandedMediaRecompositions.get()}," +
            "\"timerExpRecomps\":${IslandDiagnostics.expandedTimerRecompositions.get()}," +
            "\"splitRecomps\":${IslandDiagnostics.splitRecompositions.get()}," +
            "\"a11yEvents\":${IslandDiagnostics.accessibilityEventsReceived.get()}" +
            "}"
    }

    private suspend fun ensureOverlayReady() {
        withTimeout(6_000L) {
            IslandServiceBridge.isServiceConnected.first { it }
            IslandDiagnostics.overlayAttached.first { it }
        }
        val overlay = IslandDiagnostics.overlayViewRef?.get()
        check(overlay != null && overlay.isAttachedToWindow) {
            "IslandAccessibilityService overlay View is not attached"
        }
    }

    private suspend fun awaitUiState(timeoutMs: Long, predicate: (IslandUiState) -> Boolean) {
        withTimeout(timeoutMs) {
            IslandServiceBridge.orchestrator.uiState.first(predicate)
        }
    }

    private suspend fun awaitHostMorphAfter(seqBefore: Long, timeoutMs: Long) {
        withTimeout(timeoutMs) {
            IslandDiagnostics.hostMorphCompletedSeq.first { it > seqBefore }
        }
    }

    private suspend fun awaitSplitMorphAfter(seqBefore: Long, timeoutMs: Long) {
        withTimeout(timeoutMs) {
            IslandDiagnostics.splitMorphCompletedSeq.first { it > seqBefore }
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!predicate()) {
            if (SystemClock.elapsedRealtime() > deadline) {
                error("Timed out after ${timeoutMs}ms waiting for condition")
            }
            awaitNextFrame()
        }
    }

    private suspend fun awaitOverlayCondition(timeoutMs: Long, predicate: (View) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val view = IslandDiagnostics.overlayViewRef?.get()
            if (view != null && predicate(view)) return
            if (SystemClock.elapsedRealtime() > deadline) {
                error(
                    "Timed out after ${timeoutMs}ms waiting for overlay condition " +
                        "(vis=${view?.visibility}, w=${view?.width}, h=${view?.height})"
                )
            }
            awaitNextFrame()
        }
    }

    private suspend fun awaitFrames(count: Int) {
        repeat(count.coerceAtLeast(1)) {
            awaitNextFrame()
        }
    }

    private suspend fun dispatchSyntheticDrag(
        view: View,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        steps: Int
    ) {
        val downTime = SystemClock.uptimeMillis()
        val downEv = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        view.dispatchTouchEvent(downEv)
        downEv.recycle()

        var eventTime = downTime
        for (i in 1..steps) {
            awaitNextFrame()
            eventTime = SystemClock.uptimeMillis().coerceAtLeast(eventTime + 1L)
            val t = i.toFloat() / steps.toFloat()
            val x = startX + (endX - startX) * t
            val y = startY + (endY - startY) * t
            val moveEv = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_MOVE, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            view.dispatchTouchEvent(moveEv)
            moveEv.recycle()
        }

        awaitNextFrame()
        val upTime = SystemClock.uptimeMillis().coerceAtLeast(eventTime + 1L)
        val upEv = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, endX, endY, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        view.dispatchTouchEvent(upEv)
        upEv.recycle()
    }

    private suspend fun awaitNextFrame() = suspendCancellableCoroutine<Unit> { cont ->
        val choreographer = Choreographer.getInstance()
        val cb = Choreographer.FrameCallback {
            if (cont.isActive) cont.resume(Unit)
        }
        choreographer.postFrameCallback(cb)
        cont.invokeOnCancellation { choreographer.removeFrameCallback(cb) }
    }

    private fun describePayloadType(payload: IslandPayload): String = when (payload) {
        is IslandPayload.Media -> "Media"
        is IslandPayload.Navigation -> "Navigation"
        is IslandPayload.Timer -> "Timer"
        is IslandPayload.Delivery -> "Delivery"
        is IslandPayload.IncomingCall -> "IncomingCall"
        is IslandPayload.TransientSystemAlert -> "TransientSystemAlert"
        is IslandPayload.NotchShelf -> "NotchShelf"
    }

    private fun describeUiState(state: IslandUiState): String = when (state) {
        IslandUiState.Hidden -> "Hidden"
        IslandUiState.Idle -> "Idle"
        is IslandUiState.Compact -> "Compact:${describePayloadType(state.payload)}"
        is IslandUiState.Split -> "Split:${describePayloadType(state.primary)}+${describePayloadType(state.secondary)}"
        is IslandUiState.Expanded -> "Expanded:${describePayloadType(state.payload)}"
    }

    private fun sendSignal(
        context: Context,
        phase: String,
        status: String,
        runId: String,
        scenario: String,
        overlayDrawnFrames: Int,
        completedTransitions: Int,
        errorMessage: String?
    ) {
        val overlay = IslandDiagnostics.overlayViewRef?.get()
        val intent = Intent(ACTION_BENCH_SIGNAL).apply {
            setPackage(BENCHMARK_PACKAGE)
            putExtra("phase", phase)
            putExtra("status", status)
            putExtra("runId", runId)
            putExtra("scenario", scenario)
            putExtra("serviceConnected", IslandServiceBridge.isServiceConnected.value)
            putExtra("overlayAttached", IslandDiagnostics.overlayAttached.value && (overlay?.isAttachedToWindow == true))
            putExtra("uiState", describeUiState(IslandServiceBridge.orchestrator.uiState.value))
            putExtra("overlayVisibility", overlay?.visibility ?: -1)
            putExtra("overlayW", overlay?.width ?: -1)
            putExtra("overlayH", overlay?.height ?: -1)
            putExtra("overlayDrawnFrames", overlayDrawnFrames)
            putExtra("completedTransitions", completedTransitions)
            putExtra("hostRecomps", IslandDiagnostics.hostRecompositions.get())
            putExtra("compactRecomps", IslandDiagnostics.compactRecompositions.get())
            putExtra("mediaExpRecomps", IslandDiagnostics.expandedMediaRecompositions.get())
            putExtra("timerExpRecomps", IslandDiagnostics.expandedTimerRecompositions.get())
            putExtra("splitRecomps", IslandDiagnostics.splitRecompositions.get())
            putExtra("a11yEvents", IslandDiagnostics.accessibilityEventsReceived.get())
            if (errorMessage != null) {
                putExtra("errorMessage", errorMessage)
            }
        }
        context.sendBroadcast(intent)
    }
}
