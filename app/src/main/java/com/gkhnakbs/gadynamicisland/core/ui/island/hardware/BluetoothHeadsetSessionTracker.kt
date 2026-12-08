package com.gkhnakbs.gadynamicisland.core.ui.island.hardware

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import java.util.Locale

enum class BluetoothAudioEventType {
    ACL_CONNECTED,
    ACL_DISCONNECTED,
    BATTERY_LEVEL_CHANGED,
    PROFILE_STATE_CHANGED
}

@Immutable
data class BluetoothDeviceSnapshot(
    val address: String,
    val rawName: String?,
    val bondState: Int = BluetoothDevice.BOND_BONDED,
    val majorDeviceClass: Int? = BluetoothClass.Device.Major.AUDIO_VIDEO,
    val hasAudioService: Boolean = false,
    val hasAudioUuid: Boolean = false,
    val isActiveAudioOutput: Boolean = false
)

sealed interface BluetoothHeadsetAlertDecision {
    data object Ignore : BluetoothHeadsetAlertDecision

    data class PublishAlert(
        val logicalKey: String,
        val alert: IslandPayload.TransientSystemAlert
    ) : BluetoothHeadsetAlertDecision

    data class SchedulePendingConnectAlert(
        val logicalKey: String,
        val delayMs: Long = BluetoothHeadsetSessionTracker.PENDING_BATTERY_WAIT_MS
    ) : BluetoothHeadsetAlertDecision

    data class CancelPendingConnectAlert(
        val logicalKey: String
    ) : BluetoothHeadsetAlertDecision
}

/**
 * Samsung Galaxy Buds (Dual-Transport BR/EDR + LE ve CSIP çift MAC adresli sağ/sol kulaklıklar),
 * AirPods, Bose ("LE-..." ön ekli) ve klasik Bluetooth ses cihazları için tekil oturum hakemi.
 *
 * Aynı fiziksel kulaklık bağlandığında:
 * 1. Klasik ses kanalı (transport=1), BLE GATT kanalı (transport=2) ve ikinci CSIP kulaklık birimi
 *    tek bir mantıksal kimlikte (logicalKey) birleştirilir.
 * 2. Her gerçek bağlantı oturumunda (kutudan çıkarıp kulağa takma) Dinamik Ada tam olarak BİR KEZ açılır;
 *    2-4 saniye sonra gelen Samsung sistem bildirimi/GATT bağlantısı veya sol-sağ pil farkı ikinci kez ada açmaz.
 * 3. Kulaklık bağlıyken BLE kanalı güç tasarrufu için kapanıp tekrar açılsa bile klasik ses çıkışı sürdüğü
 *    sürece sahte "Bağlandı" bildirimi üretilmez.
 */
class BluetoothHeadsetSessionTracker {

    private class HeadsetSession(
        val logicalKey: String,
        var displayName: String
    ) {
        val activeLinks = LinkedHashSet<String>()
        val alertedLowThresholds = HashSet<Int>()
        var isConnected: Boolean = false
        var connectionAlertPublished: Boolean = false
        var pendingConnectAlertScheduled: Boolean = false
        var lastKnownBattery: Int? = null
        var lastFullDisconnectAtMs: Long = UNSET_TIME
        var hadPublishedInPreviousSession: Boolean = false
        var lastAlertPublishedAtMs: Long = UNSET_TIME
    }

    private val sessions = HashMap<String, HeadsetSession>()
    private val macToLogicalKey = HashMap<String, String>()
    private var mostRecentNamedKey: String? = null
    private var mostRecentNamedConnectAtMs: Long = UNSET_TIME

    @Synchronized
    fun seedAlreadyConnectedAudioDevice(
        address: String,
        rawName: String?,
        nowMs: Long
    ) {
        val normalizedAddress = normalizeMac(address)
        val logicalKey = resolveOrBindLogicalKeyLocked(normalizedAddress, rawName, nowMs)
        val displayName = cleanDisplayName(rawName)
        val session = sessions.getOrPut(logicalKey) {
            HeadsetSession(logicalKey = logicalKey, displayName = displayName)
        }
        if (displayName != DEFAULT_HEADSET_LABEL) {
            session.displayName = displayName
        }
        session.activeLinks.add("seeded:$normalizedAddress")
        session.isConnected = true
        session.connectionAlertPublished = true
        session.pendingConnectAlertScheduled = false
        session.lastAlertPublishedAtMs = nowMs
    }

    @Synchronized
    fun onBluetoothEvent(
        eventType: BluetoothAudioEventType,
        device: BluetoothDeviceSnapshot,
        transport: Int = BluetoothDevice.TRANSPORT_AUTO,
        batteryLevel: Int = -1,
        profileState: Int = -1,
        profileTag: String = "",
        nowMs: Long
    ): BluetoothHeadsetAlertDecision {
        if (!isEligibleAudioDevice(device, eventType)) {
            return BluetoothHeadsetAlertDecision.Ignore
        }

        val normalizedAddress = normalizeMac(device.address)
        val logicalKey = resolveOrBindLogicalKeyLocked(normalizedAddress, device.rawName, nowMs)
        val cleanedName = cleanDisplayName(device.rawName)

        val session = sessions.getOrPut(logicalKey) {
            HeadsetSession(logicalKey = logicalKey, displayName = cleanedName)
        }
        if (cleanedName != DEFAULT_HEADSET_LABEL) {
            session.displayName = cleanedName
            mostRecentNamedKey = logicalKey
            if (eventType != BluetoothAudioEventType.ACL_DISCONNECTED) {
                mostRecentNamedConnectAtMs = nowMs
            }
        }

        return when (eventType) {
            BluetoothAudioEventType.ACL_DISCONNECTED -> {
                handleAclDisconnectedLocked(session, normalizedAddress, transport, device.isActiveAudioOutput, nowMs)
            }

            BluetoothAudioEventType.PROFILE_STATE_CHANGED -> {
                handleProfileStateChangedLocked(
                    session = session,
                    address = normalizedAddress,
                    profileState = profileState,
                    profileTag = profileTag,
                    isActiveAudioOutput = device.isActiveAudioOutput,
                    nowMs = nowMs
                )
            }

            BluetoothAudioEventType.ACL_CONNECTED -> {
                handleAclConnectedLocked(
                    session = session,
                    address = normalizedAddress,
                    transport = transport,
                    batteryLevel = batteryLevel,
                    nowMs = nowMs
                )
            }

            BluetoothAudioEventType.BATTERY_LEVEL_CHANGED -> {
                handleBatteryLevelChangedLocked(
                    session = session,
                    address = normalizedAddress,
                    batteryLevel = batteryLevel,
                    nowMs = nowMs
                )
            }
        }
    }

    @Synchronized
    fun onPendingConnectTimeout(
        logicalKey: String,
        isActiveAudioOutput: Boolean,
        nowMs: Long
    ): BluetoothHeadsetAlertDecision {
        val session = sessions[logicalKey] ?: return BluetoothHeadsetAlertDecision.Ignore
        session.pendingConnectAlertScheduled = false

        if (!session.isConnected || session.connectionAlertPublished) {
            return BluetoothHeadsetAlertDecision.Ignore
        }

        val hasClassicOrProfileAudio = session.activeLinks.any { link ->
            link.startsWith("profile:") ||
                link.startsWith("seeded:") ||
                link.endsWith(":${BluetoothDevice.TRANSPORT_BREDR}")
        }

        // Yalnızca çıplak bir BLE GATT bağlantısı (transport=2) açılmış ama ses çıkışı veya pil raporu yoksa
        // sahte kulaklık bildirimi gösterme; gerçek ses kanalı bağlanırsa o an gösterilebilsin.
        if (!isActiveAudioOutput && !hasClassicOrProfileAudio) {
            return BluetoothHeadsetAlertDecision.Ignore
        }

        session.connectionAlertPublished = true
        session.lastAlertPublishedAtMs = nowMs

        val knownPct = session.lastKnownBattery
        val alert = if (knownPct != null && knownPct in 0..100) {
            if (knownPct <= 20) {
                markLowThresholdsAlerted(session, knownPct)
            }
            buildHeadsetBatteryAlert(
                logicalKey = session.logicalKey,
                title = session.displayName,
                batteryPercent = knownPct,
                isInitialConnection = true
            )
        } else {
            IslandPayload.TransientSystemAlert(
                id = "hw_bt_${session.logicalKey}",
                title = session.displayName,
                subtitle = "Bağlandı • Ses Çıkışı Aktif",
                badgeText = "BT",
                durationMillis = 3500L,
                accentColor = ACCENT_CONNECTED_CYAN
            )
        }
        return BluetoothHeadsetAlertDecision.PublishAlert(session.logicalKey, alert)
    }

    @Synchronized
    fun resolveKnownAddressesForKey(logicalKey: String): Set<String> {
        return macToLogicalKey.entries
            .asSequence()
            .filter { it.value == logicalKey }
            .map { it.key }
            .toSet()
    }

    private fun ensureConnectedSessionLocked(session: HeadsetSession, nowMs: Long) {
        if (!session.isConnected) {
            val isRapidLinkFlap = session.lastFullDisconnectAtMs != UNSET_TIME &&
                (nowMs - session.lastFullDisconnectAtMs) in 0 until LINK_FLAP_GUARD_MS &&
                session.hadPublishedInPreviousSession

            session.isConnected = true
            if (isRapidLinkFlap) {
                session.connectionAlertPublished = true
            } else {
                session.connectionAlertPublished = false
                session.pendingConnectAlertScheduled = false
                session.alertedLowThresholds.clear()
            }
        }
    }

    private fun handleAclConnectedLocked(
        session: HeadsetSession,
        address: String,
        transport: Int,
        batteryLevel: Int,
        nowMs: Long
    ): BluetoothHeadsetAlertDecision {
        ensureConnectedSessionLocked(session, nowMs)
        session.activeLinks.add("acl:$address:$transport")

        if (batteryLevel in 0..100) {
            session.lastKnownBattery = batteryLevel
        }

        if (session.connectionAlertPublished) {
            return BluetoothHeadsetAlertDecision.Ignore
        }

        if (batteryLevel in 0..100) {
            session.connectionAlertPublished = true
            session.pendingConnectAlertScheduled = false
            session.lastAlertPublishedAtMs = nowMs
            if (batteryLevel <= 20) {
                markLowThresholdsAlerted(session, batteryLevel)
            }
            return BluetoothHeadsetAlertDecision.PublishAlert(
                logicalKey = session.logicalKey,
                alert = buildHeadsetBatteryAlert(
                    logicalKey = session.logicalKey,
                    title = session.displayName,
                    batteryPercent = batteryLevel,
                    isInitialConnection = true
                )
            )
        }

        if (!session.pendingConnectAlertScheduled) {
            session.pendingConnectAlertScheduled = true
            return BluetoothHeadsetAlertDecision.SchedulePendingConnectAlert(
                logicalKey = session.logicalKey,
                delayMs = PENDING_BATTERY_WAIT_MS
            )
        }
        return BluetoothHeadsetAlertDecision.Ignore
    }

    private fun handleBatteryLevelChangedLocked(
        session: HeadsetSession,
        address: String,
        batteryLevel: Int,
        nowMs: Long
    ): BluetoothHeadsetAlertDecision {
        if (batteryLevel !in 0..100) {
            return BluetoothHeadsetAlertDecision.Ignore
        }

        ensureConnectedSessionLocked(session, nowMs)
        if (session.activeLinks.isEmpty()) {
            session.activeLinks.add("battery:$address")
        }
        session.lastKnownBattery = batteryLevel

        // 1. Bu bağlantı oturumunda henüz başlangıç bildirimi yayınlanmadıysa HFP/GATT taze pil yüzdesiyle yayınla
        if (!session.connectionAlertPublished) {
            session.connectionAlertPublished = true
            session.pendingConnectAlertScheduled = false
            session.lastAlertPublishedAtMs = nowMs
            if (batteryLevel <= 20) {
                markLowThresholdsAlerted(session, batteryLevel)
            }
            return BluetoothHeadsetAlertDecision.PublishAlert(
                logicalKey = session.logicalKey,
                alert = buildHeadsetBatteryAlert(
                    logicalKey = session.logicalKey,
                    title = session.displayName,
                    batteryPercent = batteryLevel,
                    isInitialConnection = true
                )
            )
        }

        // 2. Oturum zaten açık ve başlangıç bildirimi gösterildiyse:
        // Sol/sağ CSIP kulaklık pil farklarında veya normal %1 azalmalarda ASLA tekrar ada açma;
        // yalnızca gerçek kritik düşük pil eşiklerine (%20, %10, %5) ilk kez inildiğinde uyar.
        val isPastInitialSettlement = session.lastAlertPublishedAtMs == UNSET_TIME ||
            (nowMs - session.lastAlertPublishedAtMs) >= POST_CONNECT_LOW_BATTERY_GUARD_MS

        if (isPastInitialSettlement &&
            batteryLevel in CRITICAL_LOW_THRESHOLDS &&
            batteryLevel !in session.alertedLowThresholds
        ) {
            markLowThresholdsAlerted(session, batteryLevel)
            session.lastAlertPublishedAtMs = nowMs
            return BluetoothHeadsetAlertDecision.PublishAlert(
                logicalKey = session.logicalKey,
                alert = buildHeadsetBatteryAlert(
                    logicalKey = session.logicalKey,
                    title = session.displayName,
                    batteryPercent = batteryLevel,
                    isInitialConnection = false
                )
            )
        }

        return BluetoothHeadsetAlertDecision.Ignore
    }

    private fun handleProfileStateChangedLocked(
        session: HeadsetSession,
        address: String,
        profileState: Int,
        profileTag: String,
        isActiveAudioOutput: Boolean,
        nowMs: Long
    ): BluetoothHeadsetAlertDecision {
        val tag = profileTag.ifBlank { "audio" }
        when (profileState) {
            BluetoothProfile.STATE_CONNECTED -> {
                ensureConnectedSessionLocked(session, nowMs)
                session.activeLinks.remove("battery:$address")
                session.activeLinks.add("profile:$tag:$address")
                if (!session.connectionAlertPublished && !session.pendingConnectAlertScheduled) {
                    session.pendingConnectAlertScheduled = true
                    return BluetoothHeadsetAlertDecision.SchedulePendingConnectAlert(
                        logicalKey = session.logicalKey,
                        delayMs = PENDING_BATTERY_WAIT_MS
                    )
                }
            }

            BluetoothProfile.STATE_DISCONNECTED -> {
                session.activeLinks.remove("profile:$tag:$address")
                session.activeLinks.remove("seeded:$address")
                return finalizeDisconnectIfNoActiveLinksLocked(session, isActiveAudioOutput, nowMs)
            }
        }
        return BluetoothHeadsetAlertDecision.Ignore
    }

    private fun handleAclDisconnectedLocked(
        session: HeadsetSession,
        address: String,
        transport: Int,
        isActiveAudioOutput: Boolean,
        nowMs: Long
    ): BluetoothHeadsetAlertDecision {
        when (transport) {
            BluetoothDevice.TRANSPORT_LE -> {
                // Yalnızca BLE kanalı kapandı; klasik BR/EDR ses bağlantısı ve profiller korunur!
                session.activeLinks.remove("acl:$address:${BluetoothDevice.TRANSPORT_LE}")
                session.activeLinks.remove("profile:le_audio:$address")
            }

            BluetoothDevice.TRANSPORT_BREDR -> {
                session.activeLinks.remove("acl:$address:${BluetoothDevice.TRANSPORT_BREDR}")
                session.activeLinks.remove("acl:$address:${BluetoothDevice.TRANSPORT_AUTO}")
                session.activeLinks.remove("profile:a2dp:$address")
                session.activeLinks.remove("profile:headset:$address")
                session.activeLinks.remove("battery:$address")
                session.activeLinks.remove("seeded:$address")
            }

            else -> {
                session.activeLinks.removeAll { link ->
                    link.startsWith("acl:$address:") ||
                        link.endsWith(":$address")
                }
            }
        }
        return finalizeDisconnectIfNoActiveLinksLocked(session, isActiveAudioOutput, nowMs)
    }

    private fun finalizeDisconnectIfNoActiveLinksLocked(
        session: HeadsetSession,
        isActiveAudioOutput: Boolean,
        nowMs: Long
    ): BluetoothHeadsetAlertDecision {
        val hasRealRemainingLink = session.activeLinks.any { !it.startsWith("battery:") }
        if (hasRealRemainingLink || isActiveAudioOutput) {
            return BluetoothHeadsetAlertDecision.Ignore
        }

        session.activeLinks.clear()
        val wasPending = session.pendingConnectAlertScheduled
        session.hadPublishedInPreviousSession = session.connectionAlertPublished
        session.isConnected = false
        session.connectionAlertPublished = false
        session.pendingConnectAlertScheduled = false
        session.lastFullDisconnectAtMs = nowMs

        return if (wasPending) {
            BluetoothHeadsetAlertDecision.CancelPendingConnectAlert(session.logicalKey)
        } else {
            BluetoothHeadsetAlertDecision.Ignore
        }
    }

    private fun markLowThresholdsAlerted(session: HeadsetSession, triggeredLevel: Int) {
        for (threshold in CRITICAL_LOW_THRESHOLDS) {
            if (threshold >= triggeredLevel) {
                session.alertedLowThresholds.add(threshold)
            }
        }
    }

    private fun resolveOrBindLogicalKeyLocked(
        normalizedAddress: String,
        rawName: String?,
        nowMs: Long
    ): String {
        val normalizedName = normalizeHeadsetNameForKey(rawName)
        if (normalizedName != null) {
            val key = "name:$normalizedName"
            macToLogicalKey[normalizedAddress] = key
            return key
        }

        macToLogicalKey[normalizedAddress]?.let { cachedKey ->
            return cachedKey
        }

        val recentNamed = mostRecentNamedKey
        if (recentNamed != null &&
            mostRecentNamedConnectAtMs != UNSET_TIME &&
            (nowMs - mostRecentNamedConnectAtMs) in 0..GENERIC_BURST_MERGE_WINDOW_MS
        ) {
            return recentNamed
        }

        val fallbackKey = "mac:$normalizedAddress"
        macToLogicalKey[normalizedAddress] = fallbackKey
        return fallbackKey
    }

    companion object {
        const val PENDING_BATTERY_WAIT_MS = 1_450L
        private const val LINK_FLAP_GUARD_MS = 3_500L
        private const val POST_CONNECT_LOW_BATTERY_GUARD_MS = 15_000L
        private const val GENERIC_BURST_MERGE_WINDOW_MS = 12_000L
        private const val UNSET_TIME = -1L
        private const val DEFAULT_HEADSET_LABEL = "Bluetooth Kulaklık"

        private val CRITICAL_LOW_THRESHOLDS = listOf(20, 10, 5)
        private val ACCENT_CONNECTED_CYAN = Color(0xFF64D2FF)
        private val ACCENT_LOW_BATTERY_CORAL = Color(0xFFFF453A)

        private val LE_PREFIX_REGEX = Regex("^(?i)le[-_\\s]+")
        private val EARBUD_SIDE_SUFFIX_REGEX = Regex(
            "(?i)\\s*(?:\\([lr]\\)|\\[[lr]]|[-–]\\s*[lr]|\\b(?:left|right|sol|sağ)\\b)\\s*$"
        )
        private val WHITESPACE_REGEX = Regex("\\s+")

        private val EXPLICIT_AUDIO_NAME_KEYWORDS = listOf(
            "buds",
            "airpods",
            "earbud",
            "earphone",
            "headphone",
            "headset",
            "kulaklık",
            "kulaklik",
            "freebuds",
            "soundcore",
            "speaker",
            "hoparlör",
            "hoparlor",
            "wf-",
            "wh-",
            "wi-",
            "jabra",
            "bose",
            "jbl",
            "marshall",
            "beats",
            "sennheiser",
            "anker",
            "nothing ear",
            "enco",
            "airdots",
            "haylou",
            "qcy",
            "edifier"
        )

        private val EXPLICIT_NON_AUDIO_NAME_KEYWORDS = listOf(
            "watch",
            "saat",
            "band",
            "ring",
            "fit",
            "tag",
            "smarttag",
            "s pen",
            "spen",
            "stylus",
            "mouse",
            "keyboard",
            "klavye",
            "gamepad",
            "controller",
            "tab s",
            "ipad",
            "macbook",
            "laptop"
        )

        fun resolveLogicalKey(address: String, rawName: String?): String {
            val normalizedName = normalizeHeadsetNameForKey(rawName)
            return if (normalizedName != null) {
                "name:$normalizedName"
            } else {
                "mac:${normalizeMac(address)}"
            }
        }

        internal fun normalizeHeadsetNameForKey(rawName: String?): String? {
            val cleaned = cleanDisplayName(rawName)
            if (cleaned == DEFAULT_HEADSET_LABEL) return null
            val lower = cleaned.lowercase(Locale.ROOT)
            if (lower == "unknown" || lower == "bluetooth" || lower == "wireless device") {
                return null
            }
            return lower
        }

        internal fun cleanDisplayName(rawName: String?): String {
            val trimmed = rawName?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT_HEADSET_LABEL
            val withoutLePrefix = trimmed.replace(LE_PREFIX_REGEX, "")
            val withoutSideSuffix = withoutLePrefix.replace(EARBUD_SIDE_SUFFIX_REGEX, "")
            val collapsed = withoutSideSuffix.replace(WHITESPACE_REGEX, " ").trim()
            return collapsed.ifEmpty { DEFAULT_HEADSET_LABEL }
        }

        internal fun isEligibleAudioDevice(
            device: BluetoothDeviceSnapshot,
            eventType: BluetoothAudioEventType
        ): Boolean {
            if (device.isActiveAudioOutput) return true

            // Eşleşmemiş (BOND_NONE) rastgele BLE tarama/RPA işaretçilerini (beacon) kesin olarak reddet
            if (device.bondState == BluetoothDevice.BOND_NONE) {
                return false
            }

            val lowerName = device.rawName?.lowercase(Locale.ROOT).orEmpty()
            val hasNonAudioKeyword = EXPLICIT_NON_AUDIO_NAME_KEYWORDS.any { lowerName.contains(it) }
            val hasAudioKeyword = EXPLICIT_AUDIO_NAME_KEYWORDS.any { lowerName.contains(it) }

            if (hasNonAudioKeyword && !hasAudioKeyword) {
                return false
            }

            if (device.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                device.hasAudioService ||
                device.hasAudioUuid ||
                hasAudioKeyword
            ) {
                return true
            }

            // Akıllı saat, bilgisayar, telefon, fare/klavye, sağlık ve görüntüleme cihazlarını dışla
            when (device.majorDeviceClass) {
                BluetoothClass.Device.Major.WEARABLE,
                BluetoothClass.Device.Major.COMPUTER,
                BluetoothClass.Device.Major.PHONE,
                BluetoothClass.Device.Major.PERIPHERAL,
                BluetoothClass.Device.Major.IMAGING,
                BluetoothClass.Device.Major.HEALTH,
                BluetoothClass.Device.Major.TOY,
                BluetoothClass.Device.Major.NETWORKING -> return false
            }

            // İzin eksikliği veya saf BLE ses cihazı (UNCATEGORIZED/MISC) durumunda yalnızca eşleşmiş cihazların
            // pil veya ses profili olaylarını kabul et
            return device.bondState == BluetoothDevice.BOND_BONDED &&
                (eventType == BluetoothAudioEventType.BATTERY_LEVEL_CHANGED ||
                    eventType == BluetoothAudioEventType.PROFILE_STATE_CHANGED)
        }

        internal fun buildHeadsetBatteryAlert(
            logicalKey: String,
            title: String,
            batteryPercent: Int,
            isInitialConnection: Boolean
        ): IslandPayload.TransientSystemAlert {
            val clampedPct = batteryPercent.coerceIn(0, 100)
            val isLowBattery = clampedPct <= 20
            val accent = if (isLowBattery) ACCENT_LOW_BATTERY_CORAL else ACCENT_CONNECTED_CYAN
            val subtitle = when {
                isLowBattery -> "Düşük Kulaklık Pili • %$clampedPct"
                isInitialConnection -> "Bağlandı • Kulaklık Pili %$clampedPct"
                else -> "Kulaklık Pili • %$clampedPct"
            }
            return IslandPayload.TransientSystemAlert(
                id = "hw_bt_$logicalKey",
                title = title,
                subtitle = subtitle,
                badgeText = "%$clampedPct",
                durationMillis = 3500L,
                accentColor = accent
            )
        }

        private fun normalizeMac(address: String): String {
            return address.trim().ifEmpty { "UNKNOWN_BT" }.uppercase(Locale.ROOT)
        }
    }
}
