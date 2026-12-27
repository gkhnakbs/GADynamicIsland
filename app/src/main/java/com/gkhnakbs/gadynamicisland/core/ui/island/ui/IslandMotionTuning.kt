package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Gizli Motion Debug Paneli üzerinden canlı ayarlanabilen yay fiziği, boyut ve ağır çekim parametreleri.
 * Phase 3 başlangıç değerleri:
 * - Expand: dampingRatio = 0.75, stiffness = 250
 * - Collapse: dampingRatio = 0.90, stiffness = 320 (genişlemeden daha hızlı ve sakin)
 * - Compact appear / content change: dampingRatio = 0.85, stiffness = 320
 * - Width lead: 24 ms (expand'de genişlik önde, collapse'da yükseklik önde)
 */
@Immutable
data class MotionTuningConfig(
    val expandDamping: Float = 0.75f,
    val expandStiffness: Float = 250f,
    val collapseDamping: Float = 0.90f,
    val collapseStiffness: Float = 320f,
    val compactDamping: Float = 0.85f,
    val compactStiffness: Float = 320f,
    val widthLeadDelayMs: Int = 24,
    val outgoingFadeDurationMs: Int = 100,
    val incomingRevealStartFraction: Float = 0.30f,
    // Off by default to hold 120 Hz budget (measured +5.57..+6.95pp overrun on S23 Ganesh);
    // kept intact & live-tunable (0..12 dp) in the hidden Motion Debug Panel.
    val incomingBlurMaxDp: Float = 0f,
    val compactWidthScale: Float = 1.0f,
    val expandedHeightScale: Float = 1.0f,
    val slowMotionEnabled: Boolean = false
) {
    /**
     * Harmonik osilatörde doğal frekans sqrt(stiffness / mass) olduğundan,
     * dampingRatio değerini bozmadan tam 0.1x hız elde etmek için stiffness * 0.01f uygulanır.
     */
    fun effectiveStiffness(baseStiffness: Float): Float {
        return if (slowMotionEnabled) baseStiffness * SLOW_MOTION_STIFFNESS_MULTIPLIER else baseStiffness
    }

    fun effectiveDurationMs(baseMs: Int): Int {
        val safe = baseMs.coerceAtLeast(0)
        return if (slowMotionEnabled) safe * SLOW_MOTION_TIME_MULTIPLIER else safe
    }

    fun effectiveLeadDelayMs(): Long {
        val safe = widthLeadDelayMs.coerceAtLeast(0)
        return if (slowMotionEnabled) safe * SLOW_MOTION_TIME_MULTIPLIER.toLong() else safe.toLong()
    }

    companion object {
        const val SLOW_MOTION_STIFFNESS_MULTIPLIER = 0.01f
        const val SLOW_MOTION_TIME_MULTIPLIER = 10

        fun isReduceMotionScale(animatorDurationScale: Float): Boolean =
            animatorDurationScale <= 0f
    }
}

object IslandMotionTuning {
    private val _config = MutableStateFlow(MotionTuningConfig())
    val config: StateFlow<MotionTuningConfig> = _config.asStateFlow()

    private val _reduceMotionEnabled = MutableStateFlow(false)
    val reduceMotionEnabled: StateFlow<Boolean> = _reduceMotionEnabled.asStateFlow()

    fun update(transform: (MotionTuningConfig) -> MotionTuningConfig) {
        _config.update(transform)
    }

    fun setReduceMotionEnabled(enabled: Boolean) {
        _reduceMotionEnabled.value = enabled
    }

    fun reset() {
        _config.value = MotionTuningConfig()
    }
}
