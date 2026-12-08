package com.gkhnakbs.gadynamicisland

import android.media.AudioManager
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.HardwareTelemetryManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.ObsidianSymbol
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.resolveTransientAlertSymbol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RingerModeSymbolTest {

    @Test
    fun `normal ringer mode resolves to VOLUME_UP symbol`() {
        val alert = HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_NORMAL)
        assertEquals(ObsidianSymbol.VOLUME_UP, resolveTransientAlertSymbol(alert))
    }

    @Test
    fun `vibrate ringer mode resolves to distinct VIBRATION symbol`() {
        val alert = HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_VIBRATE)
        assertEquals(ObsidianSymbol.VIBRATION, resolveTransientAlertSymbol(alert))
    }

    @Test
    fun `silent ringer mode resolves to VOLUME_OFF symbol`() {
        val alert = HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_SILENT)
        assertEquals(ObsidianSymbol.VOLUME_OFF, resolveTransientAlertSymbol(alert))
    }

    @Test
    fun `all three ringer modes produce three distinct symbols`() {
        val normal = resolveTransientAlertSymbol(
            HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_NORMAL)
        )
        val vibrate = resolveTransientAlertSymbol(
            HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_VIBRATE)
        )
        val silent = resolveTransientAlertSymbol(
            HardwareTelemetryManager.buildRingerModeAlert(AudioManager.RINGER_MODE_SILENT)
        )

        assertNotEquals(normal, vibrate)
        assertNotEquals(normal, silent)
        assertNotEquals(vibrate, silent)
    }

    @Test
    fun `demo silent alert resolves to VOLUME_OFF symbol`() {
        val demoSilent = IslandPayload.TransientSystemAlert(
            id = "ringer_alert_123",
            title = "Sessiz Mod",
            subtitle = "Bildirim sesleri susturuldu",
            badgeText = "Açık"
        )
        assertEquals(ObsidianSymbol.VOLUME_OFF, resolveTransientAlertSymbol(demoSilent))
    }
}
