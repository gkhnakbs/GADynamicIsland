package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingCallSpeakerTest {

    private val parser = RichNotificationParser()

    @Test
    fun `cellular call answered via TelecomManager does not fire startActivity acceptIntent`() {
        // TelecomManager.acceptRingingCall başarılı olduğunda acceptIntent (InCallActivity startActivity)
        // tetiklenmemelidir; aksi halde tam ekran arama arayüzü açılıp Ongoing bildirimindeki Hoparlör
        // aksiyonunu bastırır.
        assertFalse(
            IslandServiceBridge.shouldSendAcceptIntentOnAnswer(
                isSystemCellularRinging = true,
                telecomAcceptSucceeded = true
            )
        )
        // VoIP aramalarında (WhatsApp vb.) veya Telecom başarısız olduğunda acceptIntent kullanılmalıdır
        assertTrue(
            IslandServiceBridge.shouldSendAcceptIntentOnAnswer(
                isSystemCellularRinging = false,
                telecomAcceptSucceeded = false
            )
        )
        assertTrue(
            IslandServiceBridge.shouldSendAcceptIntentOnAnswer(
                isSystemCellularRinging = true,
                telecomAcceptSucceeded = false
            )
        )
    }

    @Test
    fun `isSpeakerAction recognizes localized and stateful earpiece or bluetooth route labels`() {
        assertTrue(parser.isSpeakerAction("Hoparlör"))
        assertTrue(parser.isSpeakerAction("Speaker"))
        assertTrue(parser.isSpeakerAction("Turn off speaker"))
        assertTrue(parser.isSpeakerAction("Ahize"))
        assertTrue(parser.isSpeakerAction("Earpiece"))
        assertTrue(parser.isSpeakerAction("Telefon"))
        assertTrue(parser.isSpeakerAction("Bluetooth"))
    }

    @Test
    fun `resolveCallSpeakerActionIndex finds audio route slot even when showing connected headset name`() {
        // Bluetooth kulaklık bağlıyken ses çıkışı butonunda cihaz adı ("Galaxy Buds3 Pro") yazabilir:
        // [0] "Sonlandır", [1] "Galaxy Buds3 Pro", [2] "Sessize Al"
        val idx = parser.resolveCallSpeakerActionIndex(
            actionLabels = listOf("Sonlandır", "Galaxy Buds3 Pro", "Sessize Al"),
            isOngoing = true
        )
        assertEquals(1, idx)
    }

    @Test
    fun `isRemoteSpeakerViewCandidate matches Samsung mini-controller speaker views and rejects end or mute`() {
        assertTrue(
            parser.isRemoteSpeakerViewCandidate(
                idEntryName = "sec_mini_controller_speaker_button",
                contentDescription = null
            )
        )
        assertTrue(
            parser.isRemoteSpeakerViewCandidate(
                idEntryName = "voice_btn_2",
                contentDescription = "Hoparlörü aç"
            )
        )
        assertTrue(
            parser.isRemoteSpeakerViewCandidate(
                idEntryName = "voice_btn_2",
                contentDescription = "Hoparlörü kapat"
            )
        )
        assertFalse(
            parser.isRemoteSpeakerViewCandidate(
                idEntryName = "sec_mini_controller_end_call",
                contentDescription = "Aramayı sonlandır"
            )
        )
        assertFalse(
            parser.isRemoteSpeakerViewCandidate(
                idEntryName = "sec_mini_controller_mute",
                contentDescription = "Mikrofonu kapat"
            )
        )
    }
}
