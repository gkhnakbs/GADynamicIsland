package com.gkhnakbs.gadynamicisland.core.ui.island.hardware

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.core.TorchControlActions
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

@Immutable
data class TorchTelemetryState(
    val cameraId: String? = null,
    val isAvailable: Boolean = false,
    val isEnabled: Boolean = false,
    val currentLevel: Int = 1,
    val maxLevel: Int = 1,
    val supportsStrengthControl: Boolean = false
) {
    val strengthFraction: Float
        get() = if (!isEnabled) {
            0f
        } else if (maxLevel <= 1) {
            1f
        } else {
            (currentLevel.toFloat() / maxLevel.toFloat()).coerceIn(0f, 1f)
        }
}

/**
 * Kademeli El Feneri Kontrolcüsü (TorchStrengthController):
 * - Android 13+ (API 33+) cihazlarda CameraManager.turnOnTorchWithStrengthLevel(cameraId, level)
 *   API'sini kullanarak adadan kaydırma hareketiyle fener gücünü kademeli ayarlar.
 * - Android 12 (API 31-32) cihazlarda standart setTorchMode(cameraId, enabled) geri dönüşü (fallback) sağlar.
 * - Kaydırıcı sürüklenirken yalnızca ayrık (discrete) tam sayı seviyesi değiştiğinde donanım IPC
 *   çağrısı yaparak Camera HAL darboğazını önler.
 */
class TorchStrengthController(
    context: Context,
    private val orchestrator: IslandEventOrchestrator
) : TorchControlActions {
    private val appContext = context.applicationContext
    private val cameraManager: CameraManager? = appContext.getSystemService(CameraManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _stateFlow = MutableStateFlow(TorchTelemetryState())
    val stateFlow: StateFlow<TorchTelemetryState> = _stateFlow.asStateFlow()

    private var isRegistered = false
    private var suppressNextSystemAlert = false

    private fun updateState(newState: TorchTelemetryState) {
        _stateFlow.value = newState
        IslandServiceBridge.updateTorchState(newState)
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            val current = _stateFlow.value
            if (cameraId != current.cameraId) return
            val wasEnabled = current.isEnabled
            val updated = current.copy(
                isEnabled = enabled,
                currentLevel = if (enabled) current.currentLevel.coerceAtLeast(1) else current.currentLevel
            )
            updateState(updated)

            if (enabled != wasEnabled) {
                if (suppressNextSystemAlert) {
                    suppressNextSystemAlert = false
                } else {
                    publishTorchTransientAlert(updated)
                }
            }
        }

        override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
            val current = _stateFlow.value
            if (cameraId != current.cameraId) return
            val clamped = newStrengthLevel.coerceIn(1, current.maxLevel.coerceAtLeast(1))
            if (current.currentLevel == clamped && current.isEnabled) return

            val updated = current.copy(
                isEnabled = true,
                currentLevel = clamped
            )
            updateState(updated)
        }
    }

    fun start() {
        val manager = cameraManager ?: return
        if (isRegistered) return
        val resolved = resolvePrimaryFlashCamera(manager)
        updateState(resolved)
        if (resolved.isAvailable) {
            runCatching {
                manager.registerTorchCallback(torchCallback, mainHandler)
                isRegistered = true
            }
        }
    }

    fun stop() {
        val manager = cameraManager ?: return
        if (!isRegistered) return
        runCatching {
            manager.unregisterTorchCallback(torchCallback)
        }
        isRegistered = false
    }

    /**
     * Feneri açıp kapatır ve durumu orkestratöre bildirir.
     */
    override fun setTorchEnabled(enabled: Boolean, showIslandAlert: Boolean) {
        val current = _stateFlow.value
        val camId = current.cameraId
        val manager = cameraManager
        if (!current.isAvailable || camId == null || manager == null) {
            // Emülatör / flaşsız cihazlarda simülasyon desteği
            val simulated = current.copy(
                isEnabled = enabled,
                maxLevel = current.maxLevel.coerceAtLeast(5),
                currentLevel = if (enabled) current.currentLevel.coerceIn(1, 5) else 1,
                supportsStrengthControl = true
            )
            updateState(simulated)
            if (showIslandAlert) publishTorchTransientAlert(simulated)
            return
        }

        suppressNextSystemAlert = !showIslandAlert
        runCatching {
            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && current.supportsStrengthControl) {
                val targetLevel = current.currentLevel.coerceIn(1, current.maxLevel)
                manager.turnOnTorchWithStrengthLevel(camId, targetLevel)
            } else {
                manager.setTorchMode(camId, enabled)
            }
        }.onFailure {
            suppressNextSystemAlert = false
        }
    }

    /**
     * Adadaki kaydırıcıdan [0f..1f] aralığında gelen değeri ayrık (discrete) donanım seviyesine
     * dönüştürür; yalnızca tam sayı seviyesi değiştiğinde Camera HAL IPC çağrısı yapar.
     */
    override fun setTorchStrengthFraction(fraction: Float) {
        val clampedFraction = fraction.coerceIn(0f, 1f)
        if (clampedFraction <= 0.02f) {
            setTorchEnabled(enabled = false, showIslandAlert = false)
            return
        }

        val current = _stateFlow.value
        val effectiveMax = current.maxLevel.coerceAtLeast(5)
        val targetLevel = (clampedFraction * effectiveMax).roundToInt().coerceIn(1, effectiveMax)

        // Seviye değişmediyse ve fener zaten açıksa gereksiz IPC çağrısı yapma
        if (current.isEnabled && current.currentLevel == targetLevel) return

        val camId = current.cameraId
        val manager = cameraManager
        if (!current.isAvailable || camId == null || manager == null) {
            updateState(
                current.copy(
                    isEnabled = true,
                    maxLevel = effectiveMax,
                    currentLevel = targetLevel,
                    supportsStrengthControl = true
                )
            )
            return
        }

        suppressNextSystemAlert = true
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && current.supportsStrengthControl) {
                manager.turnOnTorchWithStrengthLevel(camId, targetLevel)
                updateState(current.copy(isEnabled = true, currentLevel = targetLevel))
            } else {
                if (!current.isEnabled) {
                    manager.setTorchMode(camId, true)
                }
                updateState(current.copy(isEnabled = true, currentLevel = targetLevel))
            }
        }.onFailure {
            suppressNextSystemAlert = false
        }
    }

    override fun triggerTorchIslandCard() {
        val current = _stateFlow.value
        if (!current.isEnabled) {
            setTorchEnabled(enabled = true, showIslandAlert = false)
        }
        publishTorchTransientAlert(_stateFlow.value.copy(isEnabled = true))
    }

    private fun publishTorchTransientAlert(state: TorchTelemetryState) {
        val pct = (state.strengthFraction * 100f).roundToInt()
        val badge = if (state.isEnabled) "%$pct" else "Kapalı"
        val subtitle = if (!state.isEnabled) {
            "El feneri kapatıldı"
        } else if (state.supportsStrengthControl) {
            "Seviye ${state.currentLevel}/${state.maxLevel} • Kaydırarak ayarla"
        } else {
            "El feneri açık"
        }

        orchestrator.postTransientAlert(
            IslandPayload.TransientSystemAlert(
                id = TORCH_ALERT_ID,
                title = "El Feneri",
                subtitle = subtitle,
                badgeText = badge,
                durationMillis = 4500L,
                accentColor = TORCH_ACCENT_COLOR
            )
        )
    }

    private fun resolvePrimaryFlashCamera(manager: CameraManager): TorchTelemetryState {
        return runCatching {
            val ids = manager.cameraIdList
            var bestId: String? = null
            var bestCharacteristics: CameraCharacteristics? = null

            for (id in ids) {
                val chars = manager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue

                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (bestId == null || facing == CameraCharacteristics.LENS_FACING_BACK) {
                    bestId = id
                    bestCharacteristics = chars
                    if (facing == CameraCharacteristics.LENS_FACING_BACK) break
                }
            }

            if (bestId == null || bestCharacteristics == null) {
                return@runCatching TorchTelemetryState(isAvailable = false)
            }

            var maxLevel = 1
            var defaultLevel = 1
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                maxLevel = (bestCharacteristics.get(
                    CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL
                ) ?: 1).coerceAtLeast(1)
                defaultLevel = (bestCharacteristics.get(
                    CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL
                ) ?: maxLevel).coerceIn(1, maxLevel)
            }

            TorchTelemetryState(
                cameraId = bestId,
                isAvailable = true,
                isEnabled = false,
                currentLevel = defaultLevel,
                maxLevel = maxLevel,
                supportsStrengthControl = maxLevel > 1
            )
        }.getOrDefault(TorchTelemetryState(isAvailable = false))
    }

    companion object {
        const val TORCH_ALERT_ID = "hw_torch_control"
        val TORCH_ACCENT_COLOR = Color(0xFFFFD60A)
    }
}
