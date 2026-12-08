package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.SmsOtpReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpCaptureConsistencyTest {

    private val parser = RichNotificationParser()

    @Test
    fun `extracts spaced 3 plus 3 digit OTP codes from SMS and chat apps`() {
        assertEquals(
            "482910",
            parser.extractOtpCodeIfPresent(
                title = "Instagram",
                body = "Instagram doğrulama kodunuz: 482 910. Kimseyle paylaşmayın."
            )
        )
        assertEquals(
            "739104",
            parser.extractOtpCodeIfPresent(
                title = "WhatsApp",
                body = "WhatsApp kodunuz 739 104"
            )
        )
    }

    @Test
    fun `extracts Turkish inflected kodunuzu tek kullanimlik and anahtar formats`() {
        assertEquals(
            "582910",
            parser.extractOtpCodeIfPresent(
                title = "GARANTI",
                body = "Garanti BBVA mobil giriş için tek kullanımlık numaranız: 582910 B016"
            )
        )
        assertEquals(
            "619402",
            parser.extractOtpCodeIfPresent(
                title = "3340",
                body = "Giriş kodunuzu giriniz: 619402"
            )
        )
        assertEquals(
            "394812",
            parser.extractOtpCodeIfPresent(
                title = "EDEVLET",
                body = "e-Devlet Kapısı giriş anahtarınız: 394812"
            )
        )
    }

    @Test
    fun `extracts PIN 3D Secure and English one-time password formats`() {
        assertEquals(
            "492018",
            parser.extractOtpCodeIfPresent(
                title = "AKBANK",
                body = "Akbank Direkt için geçici PIN: 492018"
            )
        )
        assertEquals(
            "849201",
            parser.extractOtpCodeIfPresent(
                title = "YAPIKREDI",
                body = "TRENDYOL işyerinden 1.450,00 TL tutarındaki işleminiz için 3D Secure: 849201 B002"
            )
        )
        assertEquals(
            "904128",
            parser.extractOtpCodeIfPresent(
                title = "Microsoft",
                body = "Your Microsoft account one-time password is 904128"
            )
        )
    }

    @Test
    fun `ignores Turkish 444 call center numbers card last 4 digits currency and B-codes`() {
        assertEquals(
            "6719",
            parser.extractOtpCodeIfPresent(
                title = "ISBANKASI",
                body = "4512 nolu kartınızla 750 TL işlem için onay şifreniz 6719. İşlem size ait değilse 4440333'ü arayın. B002"
            )
        )
    }

    @Test
    fun `extracts Android SMS Retriever hash-suffixed OTP`() {
        assertEquals(
            "482910",
            parser.extractOtpCodeIfPresent(
                title = "GOOGLE",
                body = "<#> Uygulama doğrulama kodunuz:482910 FA+9qCX9VSu"
            )
        )
    }

    @Test
    fun `rejects non-OTP cargo promo and regular chat messages`() {
        assertNull(
            parser.extractOtpCodeIfPresent(
                title = "Kargo",
                body = "Kargonuz 348219 takip numarasıyla yola çıktı"
            )
        )
        assertNull(
            parser.extractOtpCodeIfPresent(
                title = "Kampanya",
                body = "İndirim kodu ile 2500 TL üzeri alışverişte fırsat"
            )
        )
        assertNull(
            parser.extractOtpCodeIfPresent(
                title = "Ahmet",
                body = "Yarın saat 14:30'da 2026 toplantısında görüşürüz"
            )
        )
    }

    @Test
    fun `split two-bubble OTP extracts code without retriggering on later normal chat reply`() {
        // Gönderici ilk balonda başlığı, ikinci balonda sadece kodu attığında yakalanır:
        assertEquals(
            "582910",
            parser.extractSplitBubbleOtp(
                previousMessage = "Giriş doğrulama kodunuz:",
                latestMessage = "582910"
            )
        )
        // Daha sonra aynı sohbette normal bir mesaj geldiğinde eski OTP tekrar tetiklenmez:
        assertNull(
            parser.extractSplitBubbleOtp(
                previousMessage = "Doğrulama kodunuz: 582910",
                latestMessage = "Tamamdır teşekkürler"
            )
        )
    }

    @Test
    fun `direct SMS sender formatter preserves alphanumeric IDs and extracts brand from shortcodes`() {
        assertEquals(
            "GARANTI",
            SmsOtpReceiver.formatSmsSenderLabel(
                originatingAddress = "GARANTI",
                body = "Şifreniz: 482910 B002"
            )
        )
        assertEquals(
            "Ziraat Bankası",
            SmsOtpReceiver.formatSmsSenderLabel(
                originatingAddress = "4747",
                body = "[Ziraat Bankası] Doğrulama kodunuz: 482910"
            )
        )
        assertEquals(
            "3340",
            SmsOtpReceiver.formatSmsSenderLabel(
                originatingAddress = "3340",
                body = "Şifre: 482910"
            )
        )
    }

    @Test
    fun `dual-source deduplication prevents double alert from SMS_RECEIVED and NotificationListener`() {
        IslandServiceBridge.resetOtpDeduplicationForTest()

        // t=1000ms: Doğrudan SMS_RECEIVED kodu yakalar -> kabul edilir
        assertTrue(IslandServiceBridge.shouldAcceptOtp("582910", nowRealtimeMs = 1000L))
        // t=1350ms: 350ms sonra Samsung Messages bildirimi gelir -> çift tetikleme engellenir
        assertFalse(IslandServiceBridge.shouldAcceptOtp("582910", nowRealtimeMs = 1350L))
        // t=2000ms: Farklı bir OTP kodu gelirse anında kabul edilir
        assertTrue(IslandServiceBridge.shouldAcceptOtp("914028", nowRealtimeMs = 2000L))
        // t=8000ms: Süre penceresi geçtikten sonra "Kodu tekrar gönder" ile aynı kod gelirse kabul edilir
        assertTrue(IslandServiceBridge.shouldAcceptOtp("914028", nowRealtimeMs = 8000L))
    }
}
