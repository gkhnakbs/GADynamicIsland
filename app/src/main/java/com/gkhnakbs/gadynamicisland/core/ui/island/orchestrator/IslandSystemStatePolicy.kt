package com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator

import android.content.res.Configuration
import android.view.Surface
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.Immutable

@Immutable
data class SystemWindowState(
    val isLandscapeOrInverted: Boolean = false,
    val isFullscreen: Boolean = false,
    val isKeyguardLocked: Boolean = false,
    val isNotificationShadeExpanded: Boolean = false,
    val isImeVisible: Boolean = false
)

data class WindowBoundsProbe(
    val type: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val isPictureInPicture: Boolean = false
)

@Immutable
data class WindowEvalResult(
    val isFullscreen: Boolean,
    val isNotificationShadeExpanded: Boolean,
    val isImeVisible: Boolean,
    val hasAnyWindow: Boolean
)

/**
 * Phase 5 pure, zero-allocation decision policy for system window states,
 * lock-screen privacy, rotation/inverted-portrait hiding, and transient preemption.
 */
object IslandSystemStatePolicy {
    const val IME_MIN_VISIBLE_HEIGHT_DP = 80f
    const val SHADE_MIN_WIDTH_FRACTION = 0.85f
    const val SHADE_MIN_HEIGHT_FRACTION = 0.40f
    const val FULLSCREEN_APP_MIN_WIDTH_FRACTION = 0.80f

    const val TRANSIENT_URGENCY_HINT = 0
    const val TRANSIENT_URGENCY_STANDARD = 1
    const val TRANSIENT_URGENCY_HIGH = 2

    /**
     * Zero-allocation hot path called on TYPE_WINDOWS_CHANGED.
     * Caller reuses a single IntArray(4) = [left, top, right, bottom].
     */
    fun evaluateWindowFlags(
        displayW: Int,
        displayH: Int,
        density: Float,
        statusBarH: Int,
        isKeyguardLocked: Boolean,
        windowCount: Int,
        outBounds: IntArray,
        fillBoundsAt: (index: Int, out: IntArray) -> Unit,
        typeAt: (index: Int) -> Int,
        isPipAt: (index: Int) -> Boolean
    ): WindowEvalResult {
        if (windowCount <= 0 || displayW <= 0 || displayH <= 0) {
            return WindowEvalResult(
                isFullscreen = false,
                isNotificationShadeExpanded = false,
                isImeVisible = false,
                hasAnyWindow = false
            )
        }

        val minImeHeightPx = (density.coerceAtLeast(1f) * IME_MIN_VISIBLE_HEIGHT_DP).toInt()
        val shadeMinW = (displayW * SHADE_MIN_WIDTH_FRACTION).toInt()
        val shadeMinH = (displayH * SHADE_MIN_HEIGHT_FRACTION).toInt()
        val fullscreenAppMinW = (displayW * FULLSCREEN_APP_MIN_WIDTH_FRACTION).toInt()
        val safeStatusBarH = statusBarH.coerceAtLeast(1)

        var hasTopStatusBar = false
        var hasFullSystemOverlay = false
        var hasFullHeightApp = false
        var hasIme = false

        for (i in 0 until windowCount) {
            if (isPipAt(i)) continue
            fillBoundsAt(i, outBounds)
            val left = outBounds[0]
            val top = outBounds[1]
            val right = outBounds[2]
            val bottom = outBounds[3]
            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0) continue

            when (typeAt(i)) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> {
                    if (height >= minImeHeightPx) {
                        hasIme = true
                    }
                }
                AccessibilityWindowInfo.TYPE_SYSTEM -> {
                    if (top == 0 && bottom in 1..(safeStatusBarH * 2) && width >= displayW / 2) {
                        hasTopStatusBar = true
                    }
                    if (top == 0 && width >= shadeMinW && height >= shadeMinH) {
                        hasFullSystemOverlay = true
                    }
                }
                AccessibilityWindowInfo.TYPE_APPLICATION -> {
                    if (top == 0 && bottom >= displayH - safeStatusBarH && width >= fullscreenAppMinW) {
                        hasFullHeightApp = true
                    }
                }
            }
        }

        // On Android / One UI, Lock Screen (Keyguard) is hosted inside the same full-screen
        // TYPE_SYSTEM NotificationShade window, so gate shade detection with !isKeyguardLocked.
        val isShadeExpanded = !isKeyguardLocked && hasFullSystemOverlay
        val isFullscreen = !isKeyguardLocked && !isShadeExpanded && !hasTopStatusBar && hasFullHeightApp
        return WindowEvalResult(
            isFullscreen = isFullscreen,
            isNotificationShadeExpanded = isShadeExpanded,
            isImeVisible = hasIme,
            hasAnyWindow = true
        )
    }

    /** Convenience overload for unit tests. */
    fun evaluateWindowFlags(
        displayW: Int,
        displayH: Int,
        density: Float,
        statusBarH: Int,
        isKeyguardLocked: Boolean,
        windows: List<WindowBoundsProbe>
    ): WindowEvalResult {
        val scratch = IntArray(4)
        return evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = density,
            statusBarH = statusBarH,
            isKeyguardLocked = isKeyguardLocked,
            windowCount = windows.size,
            outBounds = scratch,
            fillBoundsAt = { idx, out ->
                val w = windows[idx]
                out[0] = w.left
                out[1] = w.top
                out[2] = w.right
                out[3] = w.bottom
            },
            typeAt = { idx -> windows[idx].type },
            isPipAt = { idx -> windows[idx].isPictureInPicture }
        )
    }

    fun shouldForceHideForDisplay(
        orientation: Int,
        rotation: Int,
        hasTopCutout: Boolean,
        hasBottomCutout: Boolean
    ): Boolean {
        if (orientation == Configuration.ORIENTATION_LANDSCAPE) return true
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) return true
        if (rotation == Surface.ROTATION_180 && !hasTopCutout && hasBottomCutout) return true
        return false
    }

    fun isAllowedOnLockScreen(payload: IslandPayload): Boolean {
        return when (payload) {
            is IslandPayload.IncomingCall -> true
            is IslandPayload.TransientSystemAlert -> {
                payload.copyableText.isNullOrBlank() &&
                    (payload.id.startsWith("hw_") || payload.batteryPercent != null)
            }
            is IslandPayload.Media, is IslandPayload.Timer -> true
            is IslandPayload.Navigation,
            is IslandPayload.Delivery,
            is IslandPayload.NotchShelf -> false
        }
    }

    fun transientUrgency(alert: IslandPayload.TransientSystemAlert): Int {
        return when {
            alert.id.startsWith("hint_") -> TRANSIENT_URGENCY_HINT
            !alert.copyableText.isNullOrBlank() ||
                alert.id.startsWith("hw_") ||
                alert.batteryPercent != null -> TRANSIENT_URGENCY_HIGH
            else -> TRANSIENT_URGENCY_STANDARD
        }
    }

    fun shouldAcceptTransientPreemption(
        current: IslandPayload.TransientSystemAlert?,
        incoming: IslandPayload.TransientSystemAlert,
        hasActiveExpandedCard: Boolean
    ): Boolean {
        val incomingUrgency = transientUrgency(incoming)
        if (incomingUrgency == TRANSIENT_URGENCY_HINT && hasActiveExpandedCard) return false
        if (current == null) return true
        return incomingUrgency >= transientUrgency(current)
    }
}
