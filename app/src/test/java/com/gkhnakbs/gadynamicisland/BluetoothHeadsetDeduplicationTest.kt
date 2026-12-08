package com.gkhnakbs.gadynamicisland

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.BluetoothAudioEventType
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.BluetoothDeviceSnapshot
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.BluetoothHeadsetAlertDecision
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.BluetoothHeadsetSessionTracker
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothHeadsetDeduplicationTest {

    private fun budsPrimarySnapshot(
        name: String? = "Gökhan's Buds2 Pro",
        isActiveAudioOutput: Boolean = true
    ) = BluetoothDeviceSnapshot(
        address = "B0:54:76:00:8A:A5",
        rawName = name,
        bondState = BluetoothDevice.BOND_BONDED,
        majorDeviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO,
        hasAudioService = true,
        isActiveAudioOutput = isActiveAudioOutput
    )

    private fun budsSecondaryCsipSnapshot(
        name: String? = "Gökhan's Buds2 Pro",
        isActiveAudioOutput: Boolean = true
    ) = BluetoothDeviceSnapshot(
        address = "55:71:E6:00:C1:75",
        rawName = name,
        bondState = BluetoothDevice.BOND_BONDED,
        majorDeviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO,
        hasAudioService = true,
        isActiveAudioOutput = isActiveAudioOutput
    )

    @Test
    fun `samsung galaxy buds dual transport and CSIP second earbud fire dynamic island exactly once`() {
        val tracker = BluetoothHeadsetSessionTracker()
        val published = mutableListOf<IslandPayload.TransientSystemAlert>()

        fun record(decision: BluetoothHeadsetAlertDecision) {
            if (decision is BluetoothHeadsetAlertDecision.PublishAlert) {
                published += decision.alert
            }
        }

        // t = 0ms: Classic BR/EDR (transport = 1) ACL_CONNECTED arrives without battery level
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsPrimarySnapshot(isActiveAudioOutput = false),
                transport = BluetoothDevice.TRANSPORT_BREDR,
                batteryLevel = -1,
                nowMs = 1_000L
            )
        )

        // t = +250ms: HFP reports battery 88% on primary earbud -> First & ONLY Dynamic Island!
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                batteryLevel = 88,
                nowMs = 1_250L
            )
        )

        // t = +1050ms: Headset profile connected
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.PROFILE_STATE_CHANGED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                profileState = BluetoothProfile.STATE_CONNECTED,
                profileTag = "headset",
                nowMs = 2_050L
            )
        )

        // t = +2800ms: Samsung Buds system notification appears; A2DP connects + CSIP 2nd bud (C1:75) connects over LE
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.PROFILE_STATE_CHANGED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                profileState = BluetoothProfile.STATE_CONNECTED,
                profileTag = "a2dp",
                nowMs = 3_800L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsSecondaryCsipSnapshot(isActiveAudioOutput = true),
                transport = BluetoothDevice.TRANSPORT_LE,
                batteryLevel = -1,
                nowMs = 3_840L
            )
        )
        // CSIP 2nd earbud GATT BatteryService reports 82%
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsSecondaryCsipSnapshot(isActiveAudioOutput = true),
                batteryLevel = 82,
                nowMs = 3_860L
            )
        )

        // t = +2970ms: Primary earbud (8A:A5) ALSO connects transport = 2 (LE) + GATT BatteryService
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                transport = BluetoothDevice.TRANSPORT_LE,
                batteryLevel = -1,
                nowMs = 3_970L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                batteryLevel = 88,
                nowMs = 3_990L
            )
        )

        assertEquals("Exactly 1 Dynamic Island alert must be published", 1, published.size)
        assertEquals("Gökhan's Buds2 Pro", published.single().title)
        assertEquals("%88", published.single().badgeText)
        assertTrue(published.single().id.startsWith("hw_bt_"))
    }

    @Test
    fun `reconnect after charging in case waits for fresh battery instead of flashing stale percentage`() {
        val tracker = BluetoothHeadsetSessionTracker()
        val published = mutableListOf<IslandPayload.TransientSystemAlert>()

        fun record(decision: BluetoothHeadsetAlertDecision) {
            if (decision is BluetoothHeadsetAlertDecision.PublishAlert) {
                published += decision.alert
            }
        }

        // Session 1: connects at 65%
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsPrimarySnapshot(),
                transport = BluetoothDevice.TRANSPORT_BREDR,
                nowMs = 1_000L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 65,
                nowMs = 1_300L
            )
        )
        assertEquals(1, published.size)
        assertEquals("%65", published.last().badgeText)

        // Put buds back in case -> full disconnect
        tracker.onBluetoothEvent(
            eventType = BluetoothAudioEventType.ACL_DISCONNECTED,
            device = budsPrimarySnapshot(isActiveAudioOutput = false),
            transport = BluetoothDevice.TRANSPORT_BREDR,
            nowMs = 600_000L
        )

        // Session 2 (30 mins later, charged to 96% in case):
        // ACL_CONNECTED arrives first with batteryLevel = -1 -> must wait for fresh battery, NOT flash stale 65%!
        val aclDecision = tracker.onBluetoothEvent(
            eventType = BluetoothAudioEventType.ACL_CONNECTED,
            device = budsPrimarySnapshot(isActiveAudioOutput = false),
            transport = BluetoothDevice.TRANSPORT_BREDR,
            batteryLevel = -1,
            nowMs = 2_400_000L
        )
        assertTrue(
            "ACL_CONNECTED without battery must schedule short coalescing wait",
            aclDecision is BluetoothHeadsetAlertDecision.SchedulePendingConnectAlert
        )
        assertEquals("Should not have flashed stale 65% immediately", 1, published.size)

        // 300ms later fresh 96% arrives -> publishes ONCE with 96%
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                batteryLevel = 96,
                nowMs = 2_400_300L
            )
        )
        // 3s later LE ACL connects when Samsung notification appears -> suppressed!
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 2_403_300L
            )
        )

        assertEquals("Session 2 must publish exactly 1 new alert", 2, published.size)
        assertEquals("%96", published.last().badgeText)
    }

    @Test
    fun `left and right earbuds with large battery difference do not retrigger connected island mid session`() {
        val tracker = BluetoothHeadsetSessionTracker()
        val published = mutableListOf<IslandPayload.TransientSystemAlert>()

        fun record(decision: BluetoothHeadsetAlertDecision) {
            if (decision is BluetoothHeadsetAlertDecision.PublishAlert) {
                published += decision.alert
            }
        }

        // Right bud connects with 92%
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 92,
                nowMs = 1_000L
            )
        )
        // 4 seconds later Left bud reports 70% (>= 15% difference!)
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsSecondaryCsipSnapshot(),
                batteryLevel = 70,
                nowMs = 5_000L
            )
        )
        // 2 minutes later GATT polls Right bud (90%) and Left bud (68%) again
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 90,
                nowMs = 120_000L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsSecondaryCsipSnapshot(),
                batteryLevel = 68,
                nowMs = 120_500L
            )
        )

        assertEquals(1, published.size)
    }

    @Test
    fun `BLE transport idle disconnect and reconnect while classic audio stays active does not retrigger alert`() {
        val tracker = BluetoothHeadsetSessionTracker()
        val published = mutableListOf<IslandPayload.TransientSystemAlert>()

        fun record(decision: BluetoothHeadsetAlertDecision) {
            if (decision is BluetoothHeadsetAlertDecision.PublishAlert) {
                published += decision.alert
            }
        }

        // Connect both BR/EDR (transport = 1) and LE (transport = 2)
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsPrimarySnapshot(),
                transport = BluetoothDevice.TRANSPORT_BREDR,
                nowMs = 1_000L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 85,
                nowMs = 1_400L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsPrimarySnapshot(),
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 3_800L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsSecondaryCsipSnapshot(),
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 3_900L
            )
        )

        // 15s later: BLE (transport = 2) disconnects to save power while BR/EDR audio stays connected!
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_DISCONNECTED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 19_000L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_DISCONNECTED,
                device = budsSecondaryCsipSnapshot(isActiveAudioOutput = true),
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 19_100L
            )
        )

        // 5 minutes later: Galaxy Wearable app wakes BLE (transport = 2) while user is still listening
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 320_000L
            )
        )
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(isActiveAudioOutput = true),
                batteryLevel = 80,
                nowMs = 320_300L
            )
        )

        assertEquals("BLE GATT wake-up during active audio session must never re-trigger", 1, published.size)
    }

    @Test
    fun `critical low battery thresholds 20 10 and 5 still alert once per threshold during long session`() {
        val tracker = BluetoothHeadsetSessionTracker()
        val published = mutableListOf<IslandPayload.TransientSystemAlert>()

        fun record(decision: BluetoothHeadsetAlertDecision) {
            if (decision is BluetoothHeadsetAlertDecision.PublishAlert) {
                published += decision.alert
            }
        }

        // Initial connect at 35%
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 35,
                nowMs = 1_000L
            )
        )
        assertEquals(1, published.size)

        // Normal drain 30% -> 25% -> no alert
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 25,
                nowMs = 600_000L
            )
        )
        assertEquals(1, published.size)

        // Drops to 20% -> Low battery alert!
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 20,
                nowMs = 900_000L
            )
        )
        assertEquals(2, published.size)
        assertTrue(published.last().subtitle.contains("Düşük Kulaklık Pili"))
        assertEquals("%20", published.last().badgeText)

        // Second CSIP bud also hits 20% a minute later -> suppressed (20% threshold already shown)
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsSecondaryCsipSnapshot(),
                batteryLevel = 20,
                nowMs = 960_000L
            )
        )
        assertEquals(2, published.size)

        // Drops to 10% -> Low battery alert!
        record(
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = budsPrimarySnapshot(),
                batteryLevel = 10,
                nowMs = 1_500_000L
            )
        )
        assertEquals(3, published.size)
        assertEquals("%10", published.last().badgeText)
    }

    @Test
    fun `non audio bluetooth devices like smartwatches tablets and unbonded BLE beacons are ignored`() {
        val tracker = BluetoothHeadsetSessionTracker()

        val watch = BluetoothDeviceSnapshot(
            address = "AA:BB:CC:11:22:33",
            rawName = "Galaxy Watch6 Classic",
            bondState = BluetoothDevice.BOND_BONDED,
            majorDeviceClass = BluetoothClass.Device.Major.WEARABLE,
            hasAudioService = false,
            isActiveAudioOutput = false
        )
        val tablet = BluetoothDeviceSnapshot(
            address = "AA:BB:CC:44:55:66",
            rawName = "Gökhan's Tab S9 FE",
            bondState = BluetoothDevice.BOND_BONDED,
            majorDeviceClass = BluetoothClass.Device.Major.COMPUTER,
            hasAudioService = false,
            isActiveAudioOutput = false
        )
        val unbondedBleRpa = BluetoothDeviceSnapshot(
            address = "77:88:99:00:40:21",
            rawName = null,
            bondState = BluetoothDevice.BOND_NONE,
            majorDeviceClass = BluetoothClass.Device.Major.UNCATEGORIZED,
            hasAudioService = false,
            isActiveAudioOutput = false
        )

        assertEquals(
            BluetoothHeadsetAlertDecision.Ignore,
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
                device = watch,
                batteryLevel = 78,
                nowMs = 1_000L
            )
        )
        assertEquals(
            BluetoothHeadsetAlertDecision.Ignore,
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = tablet,
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 2_000L
            )
        )
        assertEquals(
            BluetoothHeadsetAlertDecision.Ignore,
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = unbondedBleRpa,
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 3_000L
            )
        )
    }

    @Test
    fun `already connected headset seeded on service start does not emit false connected toast on battery poll`() {
        val tracker = BluetoothHeadsetSessionTracker()
        tracker.seedAlreadyConnectedAudioDevice(
            address = "B0:54:76:00:8A:A5",
            rawName = "Gökhan's Buds2 Pro",
            nowMs = 500L
        )

        // 2 minutes later routine battery poll arrives at 84% -> must NOT claim "Bağlandı"!
        val pollDecision = tracker.onBluetoothEvent(
            eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
            device = budsPrimarySnapshot(),
            batteryLevel = 84,
            nowMs = 120_000L
        )
        assertEquals(BluetoothHeadsetAlertDecision.Ignore, pollDecision)

        // Later drops to 20% -> critical low battery alert still works!
        val lowDecision = tracker.onBluetoothEvent(
            eventType = BluetoothAudioEventType.BATTERY_LEVEL_CHANGED,
            device = budsPrimarySnapshot(),
            batteryLevel = 20,
            nowMs = 900_000L
        )
        assertTrue(lowDecision is BluetoothHeadsetAlertDecision.PublishAlert)
    }

    @Test
    fun `LE prefixed and L R suffixed earbud names normalize to single logical headset`() {
        val keyClassic = BluetoothHeadsetSessionTracker.resolveLogicalKey(
            address = "11:22:33:44:55:01",
            rawName = "Bose QC Ultra"
        )
        val keyLe = BluetoothHeadsetSessionTracker.resolveLogicalKey(
            address = "11:22:33:44:55:02",
            rawName = "LE-Bose QC Ultra"
        )
        assertEquals(keyClassic, keyLe)

        val keyLeft = BluetoothHeadsetSessionTracker.resolveLogicalKey(
            address = "AA:BB:CC:DD:EE:01",
            rawName = "Earbuds Pro (L)"
        )
        val keyRight = BluetoothHeadsetSessionTracker.resolveLogicalKey(
            address = "AA:BB:CC:DD:EE:02",
            rawName = "Earbuds Pro (R)"
        )
        assertEquals(keyLeft, keyRight)
    }

    /**
     * Gerçek Samsung S23 kaydı (21:43:18 - 21:43:31): Kulaklık çıkarılırken ACL kopma yayınları gelir ama
     * AudioManager ses çıkışını (bt_a2dp / ble_headset) birkaç yüz ms GEÇ kaldırır. Bu sırada
     * isActiveAudioOutput = true görünse bile oturum kapanmalı ve sonraki bağlanma tekrar adayı açmalıdır.
     */
    private fun runRealSamsungConnectThenDisconnect(
        tracker: BluetoothHeadsetSessionTracker,
        startMs: Long,
        battery: Int,
        published: MutableList<IslandPayload.TransientSystemAlert>
    ) {
        fun record(decision: BluetoothHeadsetAlertDecision) {
            if (decision is BluetoothHeadsetAlertDecision.PublishAlert) {
                published += decision.alert
            }
        }
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.ACL_CONNECTED, budsPrimarySnapshot(isActiveAudioOutput = false), transport = BluetoothDevice.TRANSPORT_BREDR, nowMs = startMs))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.PROFILE_STATE_CHANGED, budsPrimarySnapshot(isActiveAudioOutput = false), profileState = BluetoothProfile.STATE_CONNECTED, profileTag = "headset", nowMs = startMs + 450))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.PROFILE_STATE_CHANGED, budsPrimarySnapshot(isActiveAudioOutput = true), profileState = BluetoothProfile.STATE_CONNECTED, profileTag = "le_audio", nowMs = startMs + 500))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.BATTERY_LEVEL_CHANGED, budsPrimarySnapshot(isActiveAudioOutput = true), batteryLevel = battery, nowMs = startMs + 670))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.ACL_CONNECTED, budsSecondaryCsipSnapshot(isActiveAudioOutput = true), transport = BluetoothDevice.TRANSPORT_LE, nowMs = startMs + 800))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.ACL_CONNECTED, budsPrimarySnapshot(isActiveAudioOutput = true), transport = BluetoothDevice.TRANSPORT_LE, nowMs = startMs + 1_020))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.BATTERY_LEVEL_CHANGED, budsSecondaryCsipSnapshot(isActiveAudioOutput = true), batteryLevel = battery - 4, nowMs = startMs + 1_160))

        // Kulaklık kutuya konuyor: ses çıkışı AudioManager'da hâlâ listeleniyor (isActiveAudioOutput = true)
        val off = startMs + 9_000
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.BATTERY_LEVEL_CHANGED, budsSecondaryCsipSnapshot(isActiveAudioOutput = true), batteryLevel = -1, nowMs = off))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.ACL_DISCONNECTED, budsSecondaryCsipSnapshot(isActiveAudioOutput = true), transport = BluetoothDevice.TRANSPORT_LE, nowMs = off + 20))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.PROFILE_STATE_CHANGED, budsPrimarySnapshot(isActiveAudioOutput = true), profileState = BluetoothProfile.STATE_DISCONNECTED, profileTag = "le_audio", nowMs = off + 2_860))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.ACL_DISCONNECTED, budsPrimarySnapshot(isActiveAudioOutput = true), transport = BluetoothDevice.TRANSPORT_LE, nowMs = off + 2_880))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.ACL_DISCONNECTED, budsPrimarySnapshot(isActiveAudioOutput = true), transport = BluetoothDevice.TRANSPORT_BREDR, nowMs = off + 3_000))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.PROFILE_STATE_CHANGED, budsPrimarySnapshot(isActiveAudioOutput = true), profileState = BluetoothProfile.STATE_DISCONNECTED, profileTag = "headset", nowMs = off + 3_045))
        // Samsung kopma anında son bilinen pil yüzdesini geç yayınlayabilir -> oturumu yeniden AÇMAMALI
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.BATTERY_LEVEL_CHANGED, budsPrimarySnapshot(isActiveAudioOutput = true), batteryLevel = battery, nowMs = off + 3_067))
        record(tracker.onBluetoothEvent(BluetoothAudioEventType.PROFILE_STATE_CHANGED, budsPrimarySnapshot(isActiveAudioOutput = false), profileState = BluetoothProfile.STATE_DISCONNECTED, profileTag = "a2dp", nowMs = off + 3_098))
    }

    @Test
    fun `every real reconnect shows island exactly once even when audio output removal lags behind ACL disconnect`() {
        val tracker = BluetoothHeadsetSessionTracker()
        val published = mutableListOf<IslandPayload.TransientSystemAlert>()

        runRealSamsungConnectThenDisconnect(tracker, startMs = 100_000L, battery = 90, published = published)
        assertEquals("1st connect -> exactly 1 alert", 1, published.size)

        runRealSamsungConnectThenDisconnect(tracker, startMs = 130_000L, battery = 89, published = published)
        assertEquals("2nd connect must show island again", 2, published.size)

        runRealSamsungConnectThenDisconnect(tracker, startMs = 160_000L, battery = 88, published = published)
        assertEquals("3rd connect must show island again", 3, published.size)
        assertEquals("%88", published.last().badgeText)
    }

    @Test
    fun `pending connect timeout publishes once for classic audio without battery but ignores bare BLE GATT link`() {
        val tracker = BluetoothHeadsetSessionTracker()

        // 1. Bare BLE GATT connection without audio profile or battery -> timeout must NOT publish
        val bleOnlyDecision = tracker.onBluetoothEvent(
            eventType = BluetoothAudioEventType.ACL_CONNECTED,
            device = budsSecondaryCsipSnapshot(isActiveAudioOutput = false),
            transport = BluetoothDevice.TRANSPORT_LE,
            nowMs = 1_000L
        )
        assertTrue(bleOnlyDecision is BluetoothHeadsetAlertDecision.SchedulePendingConnectAlert)
        val bleKey = (bleOnlyDecision as BluetoothHeadsetAlertDecision.SchedulePendingConnectAlert).logicalKey
        assertEquals(
            BluetoothHeadsetAlertDecision.Ignore,
            tracker.onPendingConnectTimeout(
                logicalKey = bleKey,
                isActiveAudioOutput = false,
                nowMs = 2_600L
            )
        )

        // 2. Classic speaker without battery service -> timeout publishes once, subsequent events suppressed
        val speaker = BluetoothDeviceSnapshot(
            address = "CC:DD:EE:11:22:33",
            rawName = "JBL Flip 6",
            bondState = BluetoothDevice.BOND_BONDED,
            majorDeviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO,
            hasAudioService = true,
            isActiveAudioOutput = true
        )
        val speakerAcl = tracker.onBluetoothEvent(
            eventType = BluetoothAudioEventType.ACL_CONNECTED,
            device = speaker,
            transport = BluetoothDevice.TRANSPORT_BREDR,
            nowMs = 5_000L
        )
        val speakerKey = (speakerAcl as BluetoothHeadsetAlertDecision.SchedulePendingConnectAlert).logicalKey
        val timeoutDecision = tracker.onPendingConnectTimeout(
            logicalKey = speakerKey,
            isActiveAudioOutput = true,
            nowMs = 6_600L
        )
        assertTrue(timeoutDecision is BluetoothHeadsetAlertDecision.PublishAlert)
        val alert = (timeoutDecision as BluetoothHeadsetAlertDecision.PublishAlert).alert
        assertEquals("JBL Flip 6", alert.title)
        assertEquals("BT", alert.badgeText)

        // Late BLE link on the same speaker must NOT fire a second alert
        assertEquals(
            BluetoothHeadsetAlertDecision.Ignore,
            tracker.onBluetoothEvent(
                eventType = BluetoothAudioEventType.ACL_CONNECTED,
                device = speaker,
                transport = BluetoothDevice.TRANSPORT_LE,
                nowMs = 8_000L
            )
        )
    }
}
