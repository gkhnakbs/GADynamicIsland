package com.gkhnakbs.gadynamicisland.benchmark

import android.os.SystemClock
import android.util.Log
import androidx.test.uiautomator.UiDevice

/**
 * Saves, applies, verifies, and restores physical-device benchmark environment settings:
 * accessibility service state, refresh rate, animation scales, stay-on, battery & thermal state.
 * Fails loudly when preconditions are violated instead of hiding errors.
 */
object DeviceEnvironmentController {
    private const val TAG = "ISLAND_BENCH_ENV"
    const val TARGET_PACKAGE = "com.gkhnakbs.gadynamicisland"
    const val A11Y_SERVICE_COMPONENT =
        "$TARGET_PACKAGE/.core.ui.island.service.IslandAccessibilityService"
    const val A11Y_SERVICE_FULL_COMPONENT =
        "$TARGET_PACKAGE/com.gkhnakbs.gadynamicisland.core.ui.island.service.IslandAccessibilityService"
    const val NLS_COMPONENT =
        "$TARGET_PACKAGE/com.gkhnakbs.gadynamicisland.core.ui.island.notification.IslandNotificationListenerService"
    const val BENCH_ACTIVITY_COMPONENT =
        "$TARGET_PACKAGE/.benchmark.IslandBenchmarkActivity"

    private data class SavedSettings(
        val accessibilityEnabled: String,
        val enabledAccessibilityServices: String,
        val hadTargetNotificationListener: Boolean,
        val peakRefreshRate: String,
        val minRefreshRate: String,
        val refreshRateMode: String,
        val animatorDurationScale: String,
        val windowAnimationScale: String,
        val transitionAnimationScale: String,
        val stayOnWhilePluggedIn: String
    )

    private var saved: SavedSettings? = null

    fun saveAndApply(device: UiDevice) {
        if (saved == null) {
            saved = SavedSettings(
                accessibilityEnabled = readSetting(device, "secure", "accessibility_enabled"),
                enabledAccessibilityServices = readSetting(device, "secure", "enabled_accessibility_services"),
                hadTargetNotificationListener = isTargetNotificationListenerEnabled(device),
                peakRefreshRate = readSetting(device, "system", "peak_refresh_rate"),
                minRefreshRate = readSetting(device, "system", "min_refresh_rate"),
                refreshRateMode = readSetting(device, "secure", "refresh_rate_mode"),
                animatorDurationScale = readSetting(device, "global", "animator_duration_scale"),
                windowAnimationScale = readSetting(device, "global", "window_animation_scale"),
                transitionAnimationScale = readSetting(device, "global", "transition_animation_scale"),
                stayOnWhilePluggedIn = readSetting(device, "global", "stay_on_while_plugged_in")
            )
            Log.i(TAG, "Saved device settings: $saved")
        }

        // Control screen wake state, animation scales, and 120 Hz refresh rate target
        device.executeShellCommand("svc power stayon true")
        device.executeShellCommand("input keyevent KEYCODE_WAKEUP")
        device.executeShellCommand("wm dismiss-keyguard")
        device.executeShellCommand("settings put global animator_duration_scale 1.0")
        device.executeShellCommand("settings put global window_animation_scale 1.0")
        device.executeShellCommand("settings put global transition_animation_scale 1.0")
        device.executeShellCommand("settings put secure refresh_rate_mode 1")
        device.executeShellCommand("settings put system peak_refresh_rate 120.0")
        device.executeShellCommand("settings put system min_refresh_rate 120.0")
        excludeTargetNotificationListener(device)

        verifyDeviceHealthAndDisplay(device)
    }

    private fun isTargetNotificationListenerEnabled(device: UiDevice): Boolean {
        val setting = readSetting(device, "secure", "enabled_notification_listeners")
        if (setting.contains(TARGET_PACKAGE)) return true
        val dump = device.executeShellCommand("dumpsys notification --noredact")
        return dump.contains(NLS_COMPONENT)
    }

    private fun excludeTargetNotificationListener(device: UiDevice) {
        device.executeShellCommand("cmd notification disallow_listener $NLS_COMPONENT")
    }

    fun verifyDeviceHealthAndDisplay(device: UiDevice) {
        val batteryDump = device.executeShellCommand("dumpsys battery")
        val level = Regex("""level:\s*(\d+)""").find(batteryDump)?.groupValues?.get(1)?.toIntOrNull()
        val tempTenths = Regex("""temperature:\s*(\d+)""").find(batteryDump)?.groupValues?.get(1)?.toIntOrNull()
        val usbPowered = batteryDump.contains("USB powered: true") || batteryDump.contains("AC powered: true")

        val thermalDump = device.executeShellCommand("dumpsys thermalservice")
        val thermalStatus = Regex("""Thermal Status:\s*(\d+)""").find(thermalDump)?.groupValues?.get(1)?.toIntOrNull()

        val displayDump = device.executeShellCommand("dumpsys display")
        val activeRenderRate = Regex("""mActiveRenderFrameRate=([0-9.]+)""")
            .find(displayDump)?.groupValues?.get(1)?.toDoubleOrNull()
        val activeModeId = Regex("""mActiveModeId=(\d+)""")
            .find(displayDump)?.groupValues?.get(1)?.toIntOrNull()

        Log.i(
            TAG,
            "Health: battery=$level% temp=${tempTenths?.div(10.0)}C usb=$usbPowered " +
                "thermalStatus=$thermalStatus activeModeId=$activeModeId renderRate=${activeRenderRate}Hz"
        )

        check(level == null || level >= 20) {
            "Battery too low for trustworthy benchmark: $level%"
        }
        check(thermalStatus == null || thermalStatus == 0) {
            "Device is thermally throttled (Thermal Status: $thermalStatus)"
        }
        check(activeRenderRate == null || activeRenderRate >= 119.0) {
            "Display did not lock to 120 Hz (mActiveRenderFrameRate=$activeRenderRate)"
        }
    }

    fun enableAccessibilityService(device: UiDevice) {
        val current = readSetting(device, "secure", "enabled_accessibility_services")
        val cleaned = if (current == "null" || current.isBlank()) "" else current.trim()
        val parts = cleaned.split(":").filter { it.isNotBlank() }.toMutableSet()
        val alreadyEnabled = parts.contains(A11Y_SERVICE_COMPONENT) || parts.contains(A11Y_SERVICE_FULL_COMPONENT)
        if (!alreadyEnabled) {
            parts.add(A11Y_SERVICE_COMPONENT)
            val joined = parts.joinToString(":")
            device.executeShellCommand("settings put secure enabled_accessibility_services $joined")
        }
        device.executeShellCommand("settings put secure accessibility_enabled 1")
    }

    fun isAccessibilityServiceBound(device: UiDevice): Boolean {
        val dump = device.executeShellCommand("dumpsys accessibility")
        val boundLines = dump.lineSequence().filter { it.contains("Bound services:") }.joinToString("\n")
        return boundLines.contains("IslandAccessibilityService")
    }

    fun isOverlayWindowAttached(device: UiDevice): Boolean {
        val windows = device.executeShellCommand("dumpsys window windows")
        val blocks = windows.split(Regex("""Window #\d+"""))
        return blocks.any { block ->
            block.contains(TARGET_PACKAGE) &&
                (block.contains("ACCESSIBILITY_OVERLAY") || block.contains("ty=2032"))
        }
    }

    fun ensureServiceBoundAndActivityForeground(device: UiDevice, timeoutMs: Long = 10_000L) {
        excludeTargetNotificationListener(device)
        enableAccessibilityService(device)
        val launchOutput = device.executeShellCommand("am start -W -n $BENCH_ACTIVITY_COMPONENT")
        check(!launchOutput.contains("Error:") && !launchOutput.contains("Exception")) {
            "Failed to launch $BENCH_ACTIVITY_COMPONENT: $launchOutput"
        }

        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var bound = false
        var overlayWindow = false
        while (SystemClock.elapsedRealtime() < deadline) {
            bound = isAccessibilityServiceBound(device)
            overlayWindow = isOverlayWindowAttached(device)
            if (bound && overlayWindow) {
                return
            }
            if (!bound) {
                // Re-assert setting once in case a previous force-stop just completed clearing it
                enableAccessibilityService(device)
            }
            SystemClock.sleep(200L)
        }
        throw AssertionError(
            "IslandAccessibilityService precondition failed after ${timeoutMs}ms: " +
                "bound=$bound, overlayWindow=$overlayWindow"
        )
    }

    fun restore(device: UiDevice) {
        val s = saved ?: return
        try {
            restoreSetting(device, "secure", "enabled_accessibility_services", s.enabledAccessibilityServices)
            restoreSetting(device, "secure", "accessibility_enabled", s.accessibilityEnabled)
            if (s.hadTargetNotificationListener) {
                device.executeShellCommand("cmd notification allow_listener $NLS_COMPONENT")
            }
            restoreSetting(device, "system", "peak_refresh_rate", s.peakRefreshRate)
            restoreSetting(device, "system", "min_refresh_rate", s.minRefreshRate)
            restoreSetting(device, "secure", "refresh_rate_mode", s.refreshRateMode)
            restoreSetting(device, "global", "animator_duration_scale", s.animatorDurationScale)
            restoreSetting(device, "global", "window_animation_scale", s.windowAnimationScale)
            restoreSetting(device, "global", "transition_animation_scale", s.transitionAnimationScale)
            restoreSetting(device, "global", "stay_on_while_plugged_in", s.stayOnWhilePluggedIn)
            Log.i(TAG, "Restored original device settings.")
        } finally {
            saved = null
        }
    }

    private fun readSetting(device: UiDevice, namespace: String, key: String): String {
        return device.executeShellCommand("settings get $namespace $key").trim()
    }

    private fun restoreSetting(device: UiDevice, namespace: String, key: String, original: String) {
        if (original.isBlank() || original == "null") {
            device.executeShellCommand("settings delete $namespace $key")
        } else {
            device.executeShellCommand("settings put $namespace $key $original")
        }
    }
}
