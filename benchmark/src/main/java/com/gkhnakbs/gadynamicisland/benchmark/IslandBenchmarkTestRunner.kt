package com.gkhnakbs.gadynamicisland.benchmark

import android.app.UiAutomation
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import androidx.test.uiautomator.Configurator

/**
 * Custom instrumentation runner that prevents UiAutomation from suppressing
 * IslandAccessibilityService while Macrobenchmark executes.
 */
class IslandBenchmarkTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        Configurator.getInstance().uiAutomationFlags =
            Configurator.getInstance().uiAutomationFlags or
                UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        super.onCreate(arguments)
    }

    override fun getUiAutomation(): UiAutomation {
        return super.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    }

    override fun getUiAutomation(flags: Int): UiAutomation {
        return super.getUiAutomation(flags or UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    }
}
