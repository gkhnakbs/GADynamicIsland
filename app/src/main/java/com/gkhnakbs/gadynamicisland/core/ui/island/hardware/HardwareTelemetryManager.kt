package com.gkhnakbs.gadynamicisland.core.ui.island.hardware

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.core.TelephonyControlActions
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.DirectCallSessionArbiter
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
    val accentColor: Color,
    val chargeTimeRemainingMs: Long = -1L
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
) : TelephonyControlActions {
    private val batteryManager: BatteryManager? = context.getSystemService(BatteryManager::class.java)
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val telephonyManager: TelephonyManager? = context.getSystemService(TelephonyManager::class.java)
    private var isReceiverRegistered = false
    private var isTelephonyCallbackRegistered = false
    private var isCommDeviceListenerRegistered = false
    private var isAudioModeListenerRegistered = false
    private var callStateCallback: TelephonyCallback? = null
    private var commDeviceListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private var audioModeListener: AudioManager.OnModeChangedListener? = null
    private var powerSampleJob: Job? = null

    @Volatile
    private var lastReportedRingerMode: Int = -1

    // Dual-transport (BR/EDR + LE) ve CSIP çift MAC'li kulaklıkları tek mantıksal oturumda birleştiren hakem
    internal val bluetoothSessionTracker = BluetoothHeadsetSessionTracker()

    // logicalKey -> taze pil yüzdesini bekleyen kısa gecikmeli "Bağlandı" işi
    private val pendingBtConnectJobs = ConcurrentHashMap<String, Job>()

    private val hardwareReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    handlePowerConnected()
                }

                Intent.ACTION_POWER_DISCONNECTED -> {
                    powerSampleJob?.cancel()
                    orchestrator.clearTransientAlertIf {
                        it.id.startsWith(CHARGING_ALERT_ID_PREFIX)
                    }
                }

                ACTION_BLUETOOTH_BATTERY_LEVEL_CHANGED -> {
                    handleBluetoothEvent(intent, BluetoothAudioEventType.BATTERY_LEVEL_CHANGED)
                }

                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    handleBluetoothEvent(intent, BluetoothAudioEventType.ACL_CONNECTED)
                }

                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    handleBluetoothEvent(intent, BluetoothAudioEventType.ACL_DISCONNECTED)
                }

                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    handleBluetoothEvent(intent, BluetoothAudioEventType.PROFILE_STATE_CHANGED, profileTag = "a2dp")
                }

                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    handleBluetoothEvent(intent, BluetoothAudioEventType.PROFILE_STATE_CHANGED, profileTag = "headset")
                }

                ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED -> {
                    handleBluetoothEvent(intent, BluetoothAudioEventType.PROFILE_STATE_CHANGED, profileTag = "le_audio")
                }

                AudioManager.RINGER_MODE_CHANGED_ACTION,
                ACTION_INTERNAL_RINGER_MODE_CHANGED -> {
                    handleRingerModeChanged(intent, isInitialStickyBroadcast)
                }

                TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                    handleDirectPhoneStateBroadcast(intent, isInitialStickyBroadcast)
                }
            }
        }
    }

    fun start() {
        torchController.start()
        ensureTelephonyCallbackRegistered()
        registerCommunicationDeviceListener()
        registerAudioModeListener()
        if (isReceiverRegistered) return

        lastReportedRingerMode = runCatching { audioManager?.ringerMode ?: -1 }.getOrDefault(-1)
        seedAlreadyConnectedBluetoothAudio()

        val filter = IntentFilter().apply {
            priority = 999
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(ACTION_BLUETOOTH_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(ACTION_INTERNAL_RINGER_MODE_CHANGED)
            addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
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
        pendingBtConnectJobs.values.forEach { it.cancel() }
        pendingBtConnectJobs.clear()
        if (isTelephonyCallbackRegistered) {
            callStateCallback?.let { cb ->
                runCatching { telephonyManager?.unregisterTelephonyCallback(cb) }
            }
            callStateCallback = null
            isTelephonyCallbackRegistered = false
        }
        if (isCommDeviceListenerRegistered) {
            commDeviceListener?.let { listener ->
                runCatching { audioManager?.removeOnCommunicationDeviceChangedListener(listener) }
            }
            commDeviceListener = null
            isCommDeviceListenerRegistered = false
        }
        if (isAudioModeListenerRegistered) {
            audioModeListener?.let { listener ->
                runCatching { audioManager?.removeOnModeChangedListener(listener) }
            }
            audioModeListener = null
            isAudioModeListenerRegistered = false
        }
        if (!isReceiverRegistered) return
        runCatching { context.unregisterReceiver(hardwareReceiver) }
        isReceiverRegistered = false
    }

    override fun onPhoneStatePermissionGranted() {
        ensureTelephonyCallbackRegistered()
    }

    private fun ensureTelephonyCallbackRegistered() {
        if (isTelephonyCallbackRegistered) return
        val tm = telephonyManager ?: return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val callback = IslandTelephonyCallback()
        runCatching {
            tm.registerTelephonyCallback(context.mainExecutor, callback)
            callStateCallback = callback
            isTelephonyCallbackRegistered = true
        }
    }

    private fun registerCommunicationDeviceListener() {
        if (isCommDeviceListenerRegistered) return
        val am = audioManager ?: return
        val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
            val isSpeaker = device?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            IslandServiceBridge.onHardwareCommunicationSpeakerChanged(isSpeaker)
        }
        runCatching {
            am.addOnCommunicationDeviceChangedListener(context.mainExecutor, listener)
            commDeviceListener = listener
            isCommDeviceListenerRegistered = true
        }
    }

    private fun registerAudioModeListener() {
        if (isAudioModeListenerRegistered) return
        val am = audioManager ?: return
        val listener = AudioManager.OnModeChangedListener { mode ->
            IslandServiceBridge.onSystemAudioModeChanged(context, mode)
        }
        runCatching {
            am.addOnModeChangedListener(context.mainExecutor, listener)
            audioModeListener = listener
            isAudioModeListenerRegistered = true
        }
    }

    private fun handleDirectPhoneStateBroadcast(intent: Intent, isSticky: Boolean) {
        if (isSticky) return
        val callState = when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_RINGING -> TelephonyManager.CALL_STATE_RINGING
            TelephonyManager.EXTRA_STATE_OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
            TelephonyManager.EXTRA_STATE_IDLE -> TelephonyManager.CALL_STATE_IDLE
            else -> return
        }
        @Suppress("DEPRECATION")
        val phoneNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val subscriptionId = DirectCallSessionArbiter.extractSubscriptionId(intent)
        IslandServiceBridge.onDirectTelephonyCallState(
            context = context,
            callState = callState,
            rawPhoneNumber = phoneNumber,
            isInitialCallback = false,
            subscriptionId = subscriptionId
        )
    }

    private inner class IslandTelephonyCallback :
        TelephonyCallback(),
        TelephonyCallback.CallStateListener {

        private var isInitialCallback = true

        override fun onCallStateChanged(state: Int) {
            val initial = isInitialCallback
            isInitialCallback = false
            IslandServiceBridge.onDirectTelephonyCallState(
                context = context,
                callState = state,
                rawPhoneNumber = null,
                isInitialCallback = initial
            )
        }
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
            orchestrator.postTransientAlert(buildChargingAlert(snapshot))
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
        batteryScale: Int = 100,
        chargeTimeRemainingMs: Long = -1L
    ): ChargingTelemetrySnapshot = Companion.computeChargingTelemetry(
        currentNowRaw = currentNowRaw,
        voltageRaw = voltageRaw,
        maxCurrentUa = maxCurrentUa,
        maxVoltageUv = maxVoltageUv,
        pluggedType = pluggedType,
        batteryLevel = batteryLevel,
        batteryScale = batteryScale,
        chargeTimeRemainingMs = chargeTimeRemainingMs
    )

    /**
     * Tüm Bluetooth yayınlarını (ACL bağlantı/kopma, pil, A2DP/HFP/LE Audio profil durumları)
     * tek bir mantıksal kulaklık oturumu hakemine (BluetoothHeadsetSessionTracker) iletir.
     * Böylece Samsung Galaxy Buds gibi çift kanallı / CSIP çift MAC'li kulaklıklar bağlandığında
     * Dinamik Ada yalnızca bir kez açılır.
     */
    private fun handleBluetoothEvent(
        intent: Intent,
        eventType: BluetoothAudioEventType,
        profileTag: String = ""
    ) {
        val device = extractBluetoothDevice(intent) ?: return
        val snapshot = buildBluetoothSnapshot(device) ?: return

        val decision = bluetoothSessionTracker.onBluetoothEvent(
            eventType = eventType,
            device = snapshot,
            transport = intent.getIntExtra(EXTRA_BLUETOOTH_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO),
            batteryLevel = intent.getIntExtra(EXTRA_BLUETOOTH_BATTERY_LEVEL, -1),
            profileState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1),
            profileTag = profileTag,
            nowMs = SystemClock.elapsedRealtime()
        )
        applyBluetoothDecision(decision)
    }

    private fun applyBluetoothDecision(decision: BluetoothHeadsetAlertDecision) {
        when (decision) {
            BluetoothHeadsetAlertDecision.Ignore -> Unit

            is BluetoothHeadsetAlertDecision.PublishAlert -> {
                pendingBtConnectJobs.remove(decision.logicalKey)?.cancel()
                orchestrator.postTransientAlert(decision.alert)
            }

            is BluetoothHeadsetAlertDecision.CancelPendingConnectAlert -> {
                pendingBtConnectJobs.remove(decision.logicalKey)?.cancel()
            }

            is BluetoothHeadsetAlertDecision.SchedulePendingConnectAlert -> {
                val key = decision.logicalKey
                pendingBtConnectJobs.remove(key)?.cancel()
                pendingBtConnectJobs[key] = scope.launch {
                    delay(decision.delayMs)
                    pendingBtConnectJobs.remove(key)
                    val knownAddresses = bluetoothSessionTracker.resolveKnownAddressesForKey(key)
                    val timeoutDecision = bluetoothSessionTracker.onPendingConnectTimeout(
                        logicalKey = key,
                        isActiveAudioOutput = isAnyAddressActiveAudioOutput(knownAddresses),
                        nowMs = SystemClock.elapsedRealtime()
                    )
                    if (timeoutDecision is BluetoothHeadsetAlertDecision.PublishAlert) {
                        orchestrator.postTransientAlert(timeoutDecision.alert)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
        }.getOrNull()
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun buildBluetoothSnapshot(device: BluetoothDevice): BluetoothDeviceSnapshot? {
        val address = runCatching { device.address }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        if (!hasBluetoothConnectPermission()) {
            return BluetoothDeviceSnapshot(
                address = address,
                rawName = null,
                bondState = BluetoothDevice.BOND_BONDED,
                majorDeviceClass = null,
                isActiveAudioOutput = isAnyAddressActiveAudioOutput(setOf(address))
            )
        }
        val rawName = runCatching { device.alias ?: device.name }.getOrNull()
        val bondState = runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_BONDED)
        val btClass = runCatching { device.bluetoothClass }.getOrNull()
        val hasAudioService = btClass != null && (
            btClass.hasService(BluetoothClass.Service.AUDIO) ||
                btClass.hasService(BluetoothClass.Service.RENDER)
            )
        return BluetoothDeviceSnapshot(
            address = address,
            rawName = rawName,
            bondState = bondState,
            majorDeviceClass = btClass?.majorDeviceClass,
            hasAudioService = hasAudioService,
            isActiveAudioOutput = isAnyAddressActiveAudioOutput(setOf(address))
        )
    }

    private fun bluetoothAudioOutputs(): List<AudioDeviceInfo> {
        val outputs = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: return emptyList()
        return outputs.filter { it.type in BLUETOOTH_AUDIO_OUTPUT_TYPES }
    }

    private fun isAnyAddressActiveAudioOutput(addresses: Set<String>): Boolean {
        if (addresses.isEmpty()) return false
        return bluetoothAudioOutputs().any { info ->
            val outAddress = info.address.orEmpty()
            outAddress.isNotBlank() && addresses.any { it.equals(outAddress, ignoreCase = true) }
        }
    }

    /**
     * Servis başladığında zaten bağlı olan Bluetooth ses çıkışlarını oturuma kaydeder; böylece
     * sonraki rutin pil yoklamaları sahte "Bağlandı" bildirimi üretmez.
     */
    private fun seedAlreadyConnectedBluetoothAudio() {
        val now = SystemClock.elapsedRealtime()
        for (info in bluetoothAudioOutputs()) {
            val address = info.address.orEmpty()
            if (address.isBlank()) continue
            bluetoothSessionTracker.seedAlreadyConnectedAudioDevice(
                address = address,
                rawName = info.productName?.toString(),
                nowMs = now
            )
        }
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
        const val ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED =
            "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED"
        const val EXTRA_BLUETOOTH_TRANSPORT = "android.bluetooth.device.extra.TRANSPORT"

        private val BLUETOOTH_AUDIO_OUTPUT_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID
        )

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

        const val CHARGING_ALERT_ID_PREFIX = IslandPayload.TransientSystemAlert.CHARGING_ALERT_ID_PREFIX
        private const val EXTRA_MAX_CHARGING_CURRENT = "max_charging_current"
        private const val EXTRA_MAX_CHARGING_VOLTAGE = "max_charging_voltage"

        fun buildChargingAlert(
            snapshot: ChargingTelemetrySnapshot,
            id: String = "${CHARGING_ALERT_ID_PREFIX}${System.currentTimeMillis()}"
        ): IslandPayload.TransientSystemAlert {
            return IslandPayload.TransientSystemAlert(
                id = id,
                title = snapshot.title,
                subtitle = snapshot.subtitle,
                badgeText = snapshot.badgeText,
                batteryPercent = snapshot.batteryPercent,
                durationMillis = 4000L,
                accentColor = snapshot.accentColor
            )
        }

        internal fun formatChargeTimeRemaining(
            chargeTimeRemainingMs: Long,
            batteryPercent: Int,
            roundedWatts: Int
        ): String {
            return when {
                batteryPercent >= 100 -> "Tam dolu"
                chargeTimeRemainingMs > 0L -> {
                    val totalMinutes = (chargeTimeRemainingMs / 60_000L).coerceAtLeast(1L)
                    if (totalMinutes >= 60L) {
                        val hours = totalMinutes / 60L
                        val minutes = totalMinutes % 60L
                        if (minutes == 0L) "Dolmasına $hours sa" else "Dolmasına $hours sa $minutes dk"
                    } else {
                        "Dolmasına $totalMinutes dk"
                    }
                }
                else -> "${roundedWatts}W Güç"
            }
        }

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
            val chargeTimeRemainingMs = runCatching {
                batteryManager?.computeChargeTimeRemaining() ?: -1L
            }.getOrDefault(-1L)

            return computeChargingTelemetry(
                currentNowRaw = currentNowRaw,
                voltageRaw = voltageRaw,
                maxCurrentUa = maxChargingCurrentUa,
                maxVoltageUv = maxChargingVoltageUv,
                pluggedType = plugged,
                batteryLevel = level,
                batteryScale = scale,
                chargeTimeRemainingMs = chargeTimeRemainingMs
            )
        }

        internal fun computeChargingTelemetry(
            currentNowRaw: Int,
            voltageRaw: Int,
            maxCurrentUa: Int = 0,
            maxVoltageUv: Int = 0,
            pluggedType: Int = BatteryManager.BATTERY_PLUGGED_AC,
            batteryLevel: Int = 80,
            batteryScale: Int = 100,
            chargeTimeRemainingMs: Long = -1L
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

            val title = when {
                batteryPct >= 100 -> "Şarj Dolu"
                effectiveWatts >= 25f -> "Süper Şarj"
                effectiveWatts >= 15f -> "Hızlı Şarj"
                pluggedType == BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Kablosuz Şarj"
                else -> "Şarj Oluyor"
            }
            val subtitle = formatChargeTimeRemaining(
                chargeTimeRemainingMs = chargeTimeRemainingMs,
                batteryPercent = batteryPct,
                roundedWatts = roundedWatts
            )

            return ChargingTelemetrySnapshot(
                wattage = effectiveWatts,
                batteryPercent = batteryPct,
                title = title,
                subtitle = subtitle,
                badgeText = "$batteryPct%",
                accentColor = ObsidianColors.ChargingGreen,
                chargeTimeRemainingMs = chargeTimeRemainingMs
            )
        }
    }
}
