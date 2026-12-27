package com.gkhnakbs.gadynamicisland

import android.os.BatteryManager
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.HardwareTelemetryManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.extractCompactChargingLabel
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.formatChargingPercentBadge
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.isChargingTransientAlert
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.resolveChargingBatteryPercent
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.usesWideCompactWidth
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeStitchDesignSpecTest {

    @Test
    fun `computeChargingTelemetry uses Stitch green concise Turkish titles and percentage badge`() {
        val normal = HardwareTelemetryManager.computeChargingTelemetry(
            currentNowRaw = 2_000_000, // 2A (µA)
            voltageRaw = 4200,         // 4.2V (mV) -> ~8.4W
            pluggedType = BatteryManager.BATTERY_PLUGGED_AC,
            batteryLevel = 84,
            batteryScale = 100,
            chargeTimeRemainingMs = 28L * 60_000L
        )
        assertEquals("Şarj Oluyor", normal.title)
        assertEquals("Dolmasına 28 dk", normal.subtitle)
        assertEquals("84%", normal.badgeText)
        assertEquals(84, normal.batteryPercent)
        assertEquals(ObsidianColors.ChargingGreen, normal.accentColor)

        val fast = HardwareTelemetryManager.computeChargingTelemetry(
            currentNowRaw = 4_200_000, // 4.2A -> ~17.6W
            voltageRaw = 4200,
            pluggedType = BatteryManager.BATTERY_PLUGGED_AC,
            batteryLevel = 62,
            batteryScale = 100
        )
        assertEquals("Hızlı Şarj", fast.title)
        assertEquals("18W Güç", fast.subtitle)
        assertEquals("62%", fast.badgeText)
        assertEquals(ObsidianColors.ChargingGreen, fast.accentColor)

        val superFast = HardwareTelemetryManager.computeChargingTelemetry(
            currentNowRaw = 9_000_000, // 9A -> ~45W
            voltageRaw = 5000,
            pluggedType = BatteryManager.BATTERY_PLUGGED_AC,
            batteryLevel = 45,
            batteryScale = 100
        )
        assertEquals("Süper Şarj", superFast.title)
        assertEquals("45W Güç", superFast.subtitle)
        assertEquals("45%", superFast.badgeText)
        assertEquals(ObsidianColors.ChargingGreen, superFast.accentColor)

        val wireless = HardwareTelemetryManager.computeChargingTelemetry(
            currentNowRaw = 0,
            voltageRaw = 4200,
            pluggedType = BatteryManager.BATTERY_PLUGGED_WIRELESS,
            batteryLevel = 55,
            batteryScale = 100
        )
        assertEquals("Kablosuz Şarj", wireless.title)
        assertEquals("10W Güç", wireless.subtitle)
        assertEquals("55%", wireless.badgeText)
        assertEquals(ObsidianColors.ChargingGreen, wireless.accentColor)

        val full = HardwareTelemetryManager.computeChargingTelemetry(
            currentNowRaw = 1_000_000,
            voltageRaw = 4400,
            pluggedType = BatteryManager.BATTERY_PLUGGED_AC,
            batteryLevel = 100,
            batteryScale = 100,
            chargeTimeRemainingMs = 5L * 60_000L
        )
        assertEquals("Şarj Dolu", full.title)
        assertEquals("Tam dolu", full.subtitle)
        assertEquals("100%", full.badgeText)
        assertEquals(ObsidianColors.ChargingGreen, full.accentColor)
    }

    @Test
    fun `formatChargeTimeRemaining handles minutes hours exact hours full and fallback watts`() {
        assertEquals(
            "Dolmasına 28 dk",
            HardwareTelemetryManager.formatChargeTimeRemaining(28L * 60_000L, 84, 25)
        )
        assertEquals(
            "Dolmasına 1 sa 15 dk",
            HardwareTelemetryManager.formatChargeTimeRemaining(75L * 60_000L, 40, 18)
        )
        assertEquals(
            "Dolmasına 2 sa",
            HardwareTelemetryManager.formatChargeTimeRemaining(120L * 60_000L, 20, 15)
        )
        assertEquals(
            "Tam dolu",
            HardwareTelemetryManager.formatChargeTimeRemaining(10L * 60_000L, 100, 5)
        )
        assertEquals(
            "25W Güç",
            HardwareTelemetryManager.formatChargeTimeRemaining(-1L, 70, 25)
        )
    }

    @Test
    fun `buildChargingAlert keeps hw_charge prefix sets batteryPercent and uses wide compact pill`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val snapshot = HardwareTelemetryManager.computeChargingTelemetry(
            currentNowRaw = 2_000_000,
            voltageRaw = 4200,
            batteryLevel = 84,
            batteryScale = 100,
            chargeTimeRemainingMs = 28L * 60_000L
        )
        val alert = HardwareTelemetryManager.buildChargingAlert(snapshot)

        assertTrue(alert.id.startsWith(HardwareTelemetryManager.CHARGING_ALERT_ID_PREFIX))
        assertEquals(84, alert.batteryPercent)
        assertTrue(isChargingTransientAlert(alert))
        assertTrue(usesWideCompactWidth(alert))
        assertFalse(orchestrator.isDemoPayloadId(alert.id))
    }

    @Test
    fun `charging label and percent helpers support batteryPercent and legacy badge fallback`() {
        val charging = IslandPayload.TransientSystemAlert(
            id = "hw_charge_1",
            title = "Şarj Oluyor",
            subtitle = "Dolmasına 28 dk",
            badgeText = "84%",
            batteryPercent = 84
        )
        assertEquals("Şarj Oluyor", extractCompactChargingLabel(charging))
        assertEquals(84, resolveChargingBatteryPercent(charging))
        assertEquals("84%", formatChargingPercentBadge(charging))

        val full = charging.copy(badgeText = "100%", batteryPercent = 100)
        assertEquals("Şarj Dolu", extractCompactChargingLabel(full))
        assertEquals(100, resolveChargingBatteryPercent(full))
        assertEquals("100%", formatChargingPercentBadge(full))

        val legacy = charging.copy(badgeText = "%73", batteryPercent = null)
        assertEquals(73, resolveChargingBatteryPercent(legacy))
        assertEquals("73%", formatChargingPercentBadge(legacy))
        assertEquals("Şarj Oluyor", extractCompactChargingLabel(legacy))
    }

    @Test
    fun `orchestrator uses COMPACT_WIDE_PILL and EXPANDED_CHARGE_CARD and clears only charging alerts`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val chargeAlert = HardwareTelemetryManager.buildChargingAlert(
            snapshot = HardwareTelemetryManager.computeChargingTelemetry(
                currentNowRaw = 2_000_000,
                voltageRaw = 4200,
                batteryLevel = 84,
                batteryScale = 100,
                chargeTimeRemainingMs = 28L * 60_000L
            ),
            id = "hw_charge_test_1"
        )

        orchestrator.postTransientAlert(chargeAlert)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertEquals(WindowBoundsProfile.COMPACT_WIDE_PILL, orchestrator.uiState.value.windowProfile)
        assertEquals(WindowBoundsProfile.COMPACT_WIDE_PILL, orchestrator.windowBoundsProfile.value)

        orchestrator.expandPayload(chargeAlert.id)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)
        assertEquals(WindowBoundsProfile.EXPANDED_CHARGE_CARD, orchestrator.uiState.value.windowProfile)
        assertEquals(WindowBoundsProfile.EXPANDED_CHARGE_CARD, orchestrator.windowBoundsProfile.value)

        orchestrator.collapseToCompact()
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertEquals(WindowBoundsProfile.EXPANDED_CHARGE_CARD, orchestrator.windowBoundsProfile.value)

        val deadline = System.currentTimeMillis() + IslandEventOrchestrator.COLLAPSE_WINDOW_HOLD_DELAY_MS + 1000L
        while (orchestrator.windowBoundsProfile.value != WindowBoundsProfile.COMPACT_WIDE_PILL &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(25L)
        }
        assertEquals(WindowBoundsProfile.COMPACT_WIDE_PILL, orchestrator.windowBoundsProfile.value)
        assertEquals(WindowBoundsProfile.COMPACT_WIDE_PILL, orchestrator.uiState.value.windowProfile)

        // Clearing charging alert from Expanded state hides island cleanly
        orchestrator.expandPayload(chargeAlert.id)
        assertTrue(orchestrator.uiState.value is IslandUiState.Expanded)
        orchestrator.clearTransientAlertIf { it.id.startsWith(HardwareTelemetryManager.CHARGING_ALERT_ID_PREFIX) }
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)

        // Clearing charging alert must not clear unrelated alerts (e.g. OTP)
        val otpAlert = IslandPayload.TransientSystemAlert(
            id = "sms_otp_77",
            title = "GARANTI",
            subtitle = "Doğrulama Kodu",
            badgeText = "482910",
            copyableText = "482910"
        )
        orchestrator.postTransientAlert(otpAlert)
        orchestrator.clearTransientAlertIf { it.id.startsWith(HardwareTelemetryManager.CHARGING_ALERT_ID_PREFIX) }
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        assertEquals("sms_otp_77", (orchestrator.uiState.value as IslandUiState.Compact).payload.id)

        // Clearing charging alert from Compact state hides island cleanly
        orchestrator.postTransientAlert(chargeAlert)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)
        orchestrator.clearTransientAlertIf { it.id.startsWith(HardwareTelemetryManager.CHARGING_ALERT_ID_PREFIX) }
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
    }

    @Test
    fun `computeExpandedChargeTotalHeightDp keeps 88dp base and scales for tall cutouts`() {
        assertEquals(88f, ObsidianMetrics.computeExpandedChargeTotalHeightDp(32f), 0.001f)
        assertEquals(88f, ObsidianMetrics.computeExpandedChargeTotalHeightDp(36f), 0.001f)
        assertEquals(88f, ObsidianMetrics.computeExpandedChargeTotalHeightDp(40f), 0.001f)
        assertEquals(98f, ObsidianMetrics.computeExpandedChargeTotalHeightDp(54f), 0.001f)
    }
}
