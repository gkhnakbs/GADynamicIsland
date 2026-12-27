package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import kotlin.math.abs
import kotlin.math.sign

/**
 * Pure, zero-allocation gesture physics, rubber-band resistance, threshold hysteresis,
 * and velocity handoff math for Phase 4 tactile interactions.
 */
object IslandGestureKinematics {
    const val TOUCH_DOWN_SCALE: Float = 1.03f
    const val TOUCH_DOWN_FIRST_FRAME_SCALE: Float = 1.012f
    const val TOUCH_DOWN_SPRING_DAMPING: Float = 0.75f
    const val TOUCH_DOWN_SPRING_STIFFNESS: Float = 1400f
    const val TOUCH_RELEASE_SPRING_DAMPING: Float = 0.75f
    const val TOUCH_RELEASE_SPRING_STIFFNESS: Float = 620f
    const val DRAG_SNAPBACK_DAMPING: Float = 0.72f
    const val DRAG_SNAPBACK_STIFFNESS: Float = 420f

    const val COLLAPSE_UP_THRESHOLD_DP: Float = 40f
    const val COLLAPSE_UP_FLING_VELOCITY_DP_PER_SEC: Float = 600f
    const val COLLAPSE_UP_MIN_FLING_DRAG_DP: Float = 12f

    const val DISMISS_HORIZONTAL_THRESHOLD_DP: Float = 56f
    const val DISMISS_HORIZONTAL_FLING_VELOCITY_DP_PER_SEC: Float = 750f
    const val DISMISS_HORIZONTAL_MIN_FLING_DRAG_DP: Float = 20f

    const val HAPTIC_HYSTERESIS_RATIO: Float = 0.70f
    const val MIN_TOUCH_TARGET_DP: Float = 48f

    /**
     * Exact 1:1 tracking inside linearLimitPx, smoothly asymptotic rubber-band resistance
     * beyond linearLimitPx bounded strictly inside (linearLimitPx + maxOvershootPx).
     */
    fun applyRubberBand(
        rawOffsetPx: Float,
        linearLimitPx: Float,
        maxOvershootPx: Float,
        coefficient: Float = 0.55f
    ): Float {
        val safeLinear = linearLimitPx.coerceAtLeast(0f)
        val absRaw = abs(rawOffsetPx)
        if (absRaw <= safeLinear) return rawOffsetPx
        val s = sign(rawOffsetPx)
        if (maxOvershootPx <= 0f) return s * safeLinear
        val safeCoeff = coefficient.coerceAtLeast(0.01f)
        val excess = absRaw - safeLinear
        val damped = (excess * safeCoeff * maxOvershootPx) / (maxOvershootPx + excess * safeCoeff)
        return s * (safeLinear + damped)
    }

    fun shouldTriggerCollapseUp(
        rawDeltaYDp: Float,
        velocityYDpPerSec: Float
    ): Boolean {
        if (rawDeltaYDp <= -COLLAPSE_UP_THRESHOLD_DP) return true
        return rawDeltaYDp <= -COLLAPSE_UP_MIN_FLING_DRAG_DP &&
            velocityYDpPerSec <= -COLLAPSE_UP_FLING_VELOCITY_DP_PER_SEC
    }

    fun shouldTriggerHorizontalDismiss(
        rawDeltaXDp: Float,
        velocityXDpPerSec: Float
    ): Boolean {
        val absDelta = abs(rawDeltaXDp)
        if (absDelta >= DISMISS_HORIZONTAL_THRESHOLD_DP) return true
        return absDelta >= DISMISS_HORIZONTAL_MIN_FLING_DRAG_DP &&
            abs(velocityXDpPerSec) >= DISMISS_HORIZONTAL_FLING_VELOCITY_DP_PER_SEC &&
            sign(rawDeltaXDp) == sign(velocityXDpPerSec)
    }

    fun computeDragCollapseVelocityDpPerSec(
        velocityYPxPerSec: Float,
        density: Float
    ): Float {
        if (!velocityYPxPerSec.isFinite()) return 0f
        val safeDensity = density.coerceAtLeast(1f)
        val dpPerSec = velocityYPxPerSec / safeDensity
        return dpPerSec.coerceIn(-2400f, 0f)
    }

    fun computeDragDismissWidthVelocityDpPerSec(
        velocityXPxPerSec: Float,
        density: Float,
        isRestore: Boolean
    ): Float {
        if (!velocityXPxPerSec.isFinite()) return if (isRestore) 300f else -300f
        val safeDensity = density.coerceAtLeast(1f)
        val magnitude = (abs(velocityXPxPerSec) / safeDensity).coerceIn(300f, 2200f)
        return if (isRestore) magnitude else -magnitude
    }

    /**
     * Rising-edge threshold latch so haptic ticks fire strictly once per threshold crossing
     * and only re-arm after dragging back below (threshold * HAPTIC_HYSTERESIS_RATIO).
     */
    class ThresholdHapticLatch {
        private var armed: Boolean = true

        fun evaluate(absOffsetPx: Float, thresholdPx: Float): Boolean {
            if (thresholdPx <= 0f) return false
            if (armed && absOffsetPx >= thresholdPx) {
                armed = false
                return true
            }
            if (!armed && absOffsetPx < thresholdPx * HAPTIC_HYSTERESIS_RATIO) {
                armed = true
            }
            return false
        }

        fun reset() {
            armed = true
        }
    }
}

/**
 * Crisp haptic ticks reserved exclusively for expand and dismiss/restore thresholds.
 * Respects system haptic settings (never uses deprecated FLAG_IGNORE_GLOBAL_SETTING).
 */
object IslandHaptics {
    private val thresholdTickConstant: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }

    fun performExpandThresholdTick(view: View) {
        view.performHapticFeedback(thresholdTickConstant)
    }

    fun performDismissThresholdTick(view: View) {
        view.performHapticFeedback(thresholdTickConstant)
    }
}

/**
 * Pure Turkish TalkBack semantics builders for all Dynamic Island states and payload types.
 */
object IslandAccessibilitySemantics {
    fun describeState(
        uiState: IslandUiState,
        canRestoreDismissed: Boolean
    ): Pair<String, String> = when (uiState) {
        IslandUiState.Hidden -> "Dinamik Ada gizli" to "Gizli"
        IslandUiState.Idle -> {
            val stateDesc = if (canRestoreDismissed) {
                "Boşta, gizlenen etkinlik geri getirilebilir"
            } else {
                "Boşta"
            }
            "Dinamik Ada" to stateDesc
        }
        is IslandUiState.Compact -> {
            "Dinamik Ada: ${describePayload(uiState.payload)}" to "Kompakt görünüm"
        }
        is IslandUiState.Split -> {
            "Dinamik Ada: ${describePayload(uiState.primary)} ve ${describePayload(uiState.secondary)}" to
                "Bölünmüş görünüm"
        }
        is IslandUiState.Expanded -> {
            "Dinamik Ada: ${describePayload(uiState.payload)}" to "Genişletilmiş görünüm"
        }
    }

    fun describePayload(payload: IslandPayload): String = when (payload) {
        is IslandPayload.Media -> {
            val status = if (payload.isPlaying) "Çalıyor" else "Duraklatıldı"
            val artist = payload.artistName.takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty()
            "Medya: ${payload.trackTitle}$artist, $status"
        }
        is IslandPayload.Navigation -> {
            val dist = payload.maneuverDistance.takeIf { it.isNotBlank() }?.let { "$it, " }.orEmpty()
            val eta = payload.etaText?.takeIf { it.isNotBlank() }?.let { ", kalan süre $it" }.orEmpty()
            "Navigasyon: $dist${payload.instruction}$eta"
        }
        is IslandPayload.IncomingCall -> {
            val kind = if (payload.isOngoing) "Aktif arama" else "Gelen arama"
            "$kind: ${payload.callerName}"
        }
        is IslandPayload.Timer -> {
            val label = payload.label.ifBlank { "Sayaç" }
            val status = if (payload.isPaused) "duraklatıldı" else "çalışıyor"
            "Zamanlayıcı: $label, $status"
        }
        is IslandPayload.Delivery -> {
            "Teslimat: ${payload.title}, ${payload.statusText}, ${payload.shortEtaText}"
        }
        is IslandPayload.TransientSystemAlert -> when {
            !payload.copyableText.isNullOrBlank() -> {
                "Doğrulama kodu: ${payload.title}, ${payload.badgeText}"
            }
            payload.id.startsWith(IslandPayload.TransientSystemAlert.CHARGING_ALERT_ID_PREFIX) -> {
                "Şarj durumu: ${payload.title}, ${payload.badgeText}"
            }
            payload.id == "hw_torch_strength" -> {
                "El feneri: ${payload.badgeText}"
            }
            else -> {
                val badge = payload.badgeText.takeIf { it.isNotBlank() }?.let { ", $it" }.orEmpty()
                "${payload.title}$badge"
            }
        }
        is IslandPayload.NotchShelf -> {
            "Çentik rafı: ${payload.itemsCount} öğe"
        }
    }

    fun describeCompanionChip(companion: IslandPayload): String =
        "Diğer etkinliğe geç: ${describePayload(companion)}"
}
