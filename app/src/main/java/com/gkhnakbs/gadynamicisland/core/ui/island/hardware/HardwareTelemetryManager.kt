package com.gkhnakbs.gadynamicisland.core.ui.island.hardware

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Immutable
data class ChargingTelemetrySnapshot(
    val wattage: Float,
    val batteryPercent: Int,
    val title: String,
    val subtitle: String,
    val badgeText: String,
    val accentColor: Color
)

/**
 * Adım 3: Donanım Olayları Dinleyicisi (HardwareTelemetryManager):
 * 1. Şarj Telemetrisi: Intent.ACTION_POWER_CONNECTED anında BatteryManager.BATTERY_PROPERTY_CURRENT_NOW
 *    ve voltaj değerlerinden OEM birim farklarını (µA vs mA, mV vs V) normalize ederek anlık Watt hesaplar.
 * 2. Bluetooth TWS Kulaklık: "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" yayını ile
 *    kulaklığın kendi pil yüzdesini yakalar ve gereksiz tekrarları (debounce) filtreler.
 * 3. Kademeli El Feneri: TorchStrengthController ile API 33+ turnOnTorchWithStrengthLevel kontrolünü yönetir.
 */
class HardwareTelemetryManager(
    private val context: Context,
    private val orchestrator: IslandEventOrchestrator,
    val torchController: TorchStrengthController = TorchStrengthController(context, orchestrator),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val batteryManager: BatteryManager? = context.getSystemService(BatteryManager::class.java)
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var isReceiverRegistered = false
    private var powerSampleJob: Job? = null

    @Volatile
    private var lastReportedRingerMode: Int = -1

    // Cihaz MAC Adresi -> Son bildirilen pil yüzdesi (Gereksiz yayın tekrarlarını önlemek için)
    private val lastReportedBtBatteryMap = ConcurrentHashMap<String, Int>()

    private val hardwareReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    handlePowerConnected()
                }

                Intent.ACTION_POWER_DISCONNECTED -> {
                    powerSampleJob?.cancel()
                }

                ACTION_BLUETOOTH_BATTERY_LEVEL_CHANGED -> {
                    handleBluetoothBatteryChanged(intent, isNewConnection = false)
                }

                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    handleBluetoothBatteryChanged(intent, isNewConnection = true)
                }

                AudioManager.RINGER_MODE_CHANGED_ACTION,
                ACTION_INTERNAL_RINGER_MODE_CHANGED -> {
                    handleRingerModeChanged(intent, isInitialStickyBroadcast)
                }
            }
        }
    }

    fun start() {
        torchController.start()
        if (isReceiverRegistered) return

        lastReportedRingerMode = runCatching { audioManager?.ringerMode ?: -1 }.getOrDefault(-1)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(ACTION_BLUETOOTH_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(ACTION_INTERNAL_RINGER_MODE_CHANGED)
        }

        // Sistem donanım yayınlarını alabilmek için RECEIVER_EXPORTED bayrağı kullanılır
        runCatching {
            ContextCompat.registerReceiver(
                context,
                hardwareReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            isReceiverRegistered = true
        }
    }

    fun stop() {
        torchController.stop()
        powerSampleJob?.cancel()
        if (!isReceiverRegistered) return
        runCatching { context.unregisterReceiver(hardwareReceiver) }
        isReceiverRegistered = false
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    private fun handlePowerConnected() {
        powerSampleJob?.cancel()
        powerSampleJob = scope.launch {
            // USB-PD / PPS hızlı şarj akım müzakeresinin oturması için 350ms bekle
            delay(350L)
            val snapshot = sampleCurrentChargingState()
            orchestrator.postTransientAlert(
                IslandPayload.TransientSystemAlert(
                    id = "hw_charge_${System.currentTimeMillis()}",
                    title = snapshot.title,
                    subtitle = snapshot.subtitle,
                    badgeText = snapshot.badgeText,
                    durationMillis = 3800L,
                    accentColor = snapshot.accentColor
                )
            )
        }
    }

    fun sampleCurrentChargingState(): ChargingTelemetrySnapshot {
        return sampleCurrentChargingState(context, batteryManager)
    }

    /**
     * OEM birim farklılıklarını (µA vs mA, mV vs V) ve USB-PD adaptör müzakere değerlerini
     * normalize ederek anlık Watt hesabını saf (pure) matematiksel olarak gerçekleştirir.
     */
    internal fun computeChargingTelemetry(
        currentNowRaw: Int,
        voltageRaw: Int,
        maxCurrentUa: Int = 0,
        maxVoltageUv: Int = 0,
        pluggedType: Int = BatteryManager.BATTERY_PLUGGED_AC,
        batteryLevel: Int = 80,
        batteryScale: Int = 100
    ): ChargingTelemetrySnapshot = Companion.computeChargingTelemetry(
        currentNowRaw = currentNowRaw,
        voltageRaw = voltageRaw,
        maxCurrentUa = maxCurrentUa,
        maxVoltageUv = maxVoltageUv,
        pluggedType = pluggedType,
        batteryLevel = batteryLevel,
        batteryScale = batteryScale
    )

    @Suppress("DEPRECATION")
    private fun handleBluetoothBatteryChanged(intent: Intent, isNewConnection: Boolean) {
        val batteryLevel = intent.getIntExtra(EXTRA_BLUETOOTH_BATTERY_LEVEL, -1)
        if (batteryLevel !in 0..100 && !isNewConnection) return

        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

        val address = runCatching { device?.address }.getOrNull() ?: "unknown_bt"
        if (!isNewConnection && !shouldPublishBluetoothBatteryAlert(address, batteryLevel)) {
            return
        }
        if (batteryLevel in 0..100) {
            lastReportedBtBatteryMap[address] = batteryLevel
        }

        val deviceName = resolveSafeBluetoothDeviceName(device)
        val effectivePct = if (batteryLevel in 0..100) {
            batteryLevel
        } else {
            lastReportedBtBatteryMap[address] ?: return
        }

        val isLowBattery = effectivePct <= 20
        val accent = if (isLowBattery) Color(0xFFFF453A) else Color(0xFF64D2FF)
        val subtitle = if (isLowBattery) {
            "Düşük Kulaklık Pili • %$effectivePct"
        } else {
            "Bağlandı • Kulaklık Pili %$effectivePct"
        }

        orchestrator.postTransientAlert(
            IslandPayload.TransientSystemAlert(
                id = "hw_bt_$address",
                title = deviceName,
                subtitle = subtitle,
                badgeText = "%$effectivePct",
                durationMillis = 3500L,
                accentColor = accent
            )
        )
    }

    /**
     * Aynı kulaklık için her %1 değişimde bildirim spamlamamak adına:
     * Yalnızca ilk kez raporlandığında veya kritik pil eşiklerine (%20, %10, %5)
     * düşüldüğünde uyarı tetikler.
     */
    internal fun shouldPublishBluetoothBatteryAlert(address: String, newLevel: Int): Boolean {
        if (newLevel !in 0..100) return false
        val previous = lastReportedBtBatteryMap[address]
        if (previous == null) return true
        if (previous == newLevel) return false

        // Kritik düşük pil eşikleri
        if (newLevel in listOf(20, 10, 5) && previous > newLevel) return true
        // Şarj kutusundan çıkarılıp belirgin artış olduğunda (>= %15 fark)
        if (abs(newLevel - previous) >= 15) return true
        return false
    }

    private fun resolveSafeBluetoothDeviceName(device: BluetoothDevice?): String {
        if (device == null) return "Bluetooth Kulaklık"
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return "Bluetooth Kulaklık"

        return runCatching {
            val alias = device.alias
            (alias ?: device.name)?.takeIf { it.isNotBlank() } ?: "Bluetooth Kulaklık"
        }.getOrDefault("Bluetooth Kulaklık")
    }

    internal fun handleRingerModeChanged(intent: Intent, isSticky: Boolean) {
        val newMode = intent.getIntExtra(
            AudioManager.EXTRA_RINGER_MODE,
            runCatching { audioManager?.ringerMode ?: -1 }.getOrDefault(-1)
        )
        if (newMode != AudioManager.RINGER_MODE_SILENT &&
            newMode != AudioManager.RINGER_MODE_VIBRATE &&
            newMode != AudioManager.RINGER_MODE_NORMAL
        ) {
            return
        }
        val previous = lastReportedRingerMode
        lastReportedRingerMode = newMode
        if (isSticky || previous == -1 || previous == newMode) {
            return
        }
        orchestrator.postTransientAlert(buildRingerModeAlert(newMode))
    }

    internal fun buildRingerModeAlert(ringerMode: Int): IslandPayload.TransientSystemAlert {
        return Companion.buildRingerModeAlert(ringerMode)
    }

    companion object {
        const val ACTION_BLUETOOTH_BATTERY_LEVEL_CHANGED =
            "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BLUETOOTH_BATTERY_LEVEL =
            "android.bluetooth.device.extra.BATTERY_LEVEL"
        const val ACTION_INTERNAL_RINGER_MODE_CHANGED =
            "android.media.INTERNAL_RINGER_MODE_CHANGED_ACTION"

        fun buildRingerModeAlert(ringerMode: Int): IslandPayload.TransientSystemAlert {
            return when (ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> IslandPayload.TransientSystemAlert(
                    id = "hw_ringer_silent",
                    title = "Sessiz Mod",
                    subtitle = "Zil ve bildirim sesleri susturuldu",
                    badgeText = "Sessiz",
                    durationMillis = 3000L,
                    accentColor = ObsidianColors.AccentCoral
                )
                AudioManager.RINGER_MODE_VIBRATE -> IslandPayload.TransientSystemAlert(
                    id = "hw_ringer_vibrate",
                    title = "Titreşim Modu",
                    subtitle = "Aramalar ve bildirimler titreşimde",
                    badgeText = "Titreşim",
                    durationMillis = 3000L,
                    accentColor = ObsidianColors.AccentAmber
                )
                else -> IslandPayload.TransientSystemAlert(
                    id = "hw_ringer_normal",
                    title = "Sesli Mod",
                    subtitle = "Zil ve bildirim sesleri açık",
                    badgeText = "Sesli",
                    durationMillis = 3000L,
                    accentColor = ObsidianColors.AccentEmerald
                )
            }
        }

        private const val EXTRA_MAX_CHARGING_CURRENT = "max_charging_current"
        private const val EXTRA_MAX_CHARGING_VOLTAGE = "max_charging_voltage"

        fun sampleCurrentChargingState(
            context: Context,
            batteryManager: BatteryManager? = context.getSystemService(BatteryManager::class.java)
        ): ChargingTelemetrySnapshot {
            val stickyBattery = runCatching {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()

            val level = stickyBattery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 50) ?: 50
            val scale = stickyBattery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val voltageRaw = stickyBattery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4200) ?: 4200
            val plugged = stickyBattery?.getIntExtra(
                BatteryManager.EXTRA_PLUGGED,
                BatteryManager.BATTERY_PLUGGED_AC
            ) ?: BatteryManager.BATTERY_PLUGGED_AC
            val maxChargingCurrentUa = stickyBattery?.getIntExtra(EXTRA_MAX_CHARGING_CURRENT, 0) ?: 0
            val maxChargingVoltageUv = stickyBattery?.getIntExtra(EXTRA_MAX_CHARGING_VOLTAGE, 0) ?: 0

            val currentNowRaw = runCatching {
                batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
            }.getOrDefault(0)

            return computeChargingTelemetry(
                currentNowRaw = currentNowRaw,
                voltageRaw = voltageRaw,
                maxCurrentUa = maxChargingCurrentUa,
                maxVoltageUv = maxChargingVoltageUv,
                pluggedType = plugged,
                batteryLevel = level,
                batteryScale = scale
            )
        }

        internal fun computeChargingTelemetry(
            currentNowRaw: Int,
            voltageRaw: Int,
            maxCurrentUa: Int = 0,
            maxVoltageUv: Int = 0,
            pluggedType: Int = BatteryManager.BATTERY_PLUGGED_AC,
            batteryLevel: Int = 80,
            batteryScale: Int = 100
        ): ChargingTelemetrySnapshot {
            val batteryPct = if (batteryScale > 0) {
                ((batteryLevel * 100f) / batteryScale.toFloat()).roundToInt().coerceIn(0, 100)
            } else {
                batteryLevel.coerceIn(0, 100)
            }

            // 1. Pil Hücre Voltajı Normalizasyonu (mV -> V)
            val cellVolts = when {
                voltageRaw > 100 -> voltageRaw / 1000f
                voltageRaw in 3..25 -> voltageRaw.toFloat()
                else -> 4.2f
            }

            // 2. Anlık Akım Normalizasyonu (µA vs mA -> Amper)
            val absCurrent = abs(currentNowRaw)
            val currentAmps = when {
                absCurrent >= 50_000 -> absCurrent / 1_000_000f // Mikroamper (µA)
                absCurrent in 100..49_999 -> absCurrent / 1_000f // Miliamper (mA)
                else -> 0f
            }

            val cellWatts = cellVolts * currentAmps

            // 3. USB-PD / Adaptör Müzakere Gücü (varsa)
            val adapterWatts = if (maxCurrentUa > 0 && maxVoltageUv > 0) {
                (maxCurrentUa / 1_000_000f) * (maxVoltageUv / 1_000_000f)
            } else {
                0f
            }

            val fallbackWatts = when (pluggedType) {
                BatteryManager.BATTERY_PLUGGED_USB -> 2.5f
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> 10.0f
                else -> 15.0f
            }

            val rawWatts = max(cellWatts, adapterWatts)
            val effectiveWatts = (if (rawWatts >= 1.0f) rawWatts else fallbackWatts).coerceIn(1.0f, 240.0f)
            val roundedWatts = effectiveWatts.roundToInt()

            val (title, accent) = when {
                effectiveWatts >= 25f -> "Süper Hızlı Şarj" to Color(0xFF0A84FF)
                effectiveWatts >= 15f -> "Hızlı Şarj" to Color(0xFF30D158)
                pluggedType == BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Kablosuz Şarj" to Color(0xFF5E5CE6)
                else -> "Şarj Oluyor" to Color(0xFF32D74B)
            }

            return ChargingTelemetrySnapshot(
                wattage = effectiveWatts,
                batteryPercent = batteryPct,
                title = title,
                subtitle = "${roundedWatts}W Güç • Pil %$batteryPct",
                badgeText = "%$batteryPct",
                accentColor = accent
            )
        }
    }
}
