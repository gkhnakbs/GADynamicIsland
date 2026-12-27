package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload

/**
 * Doğrudan Telephony katmanından (SMS_RECEIVED) gelen ham SMS PDU'larını dinleyen birincil
 * OTP yakalayıcısı.
 *
 * Neden Kaynaktan Yakalama (Direct Source Capture)?
 * 1. Android 15 / 16 / 17 (API 35-37) "Sensitive Notification Protection" mekanizması, içinde OTP
 *    bulunan SMS bildirimlerini üçüncü parti NotificationListenerService'lere gönderirken metni
 *    gizleyip ("Sensitive notification content hidden") kodu silebilmektedir.
 * 2. Kullanıcı o anda Mesajlar uygulamasının içindeyken veya akıllı saat (Wearable) bildirim
 *    susturması aktifken bildirim hiç oluşmasa bile SMS_RECEIVED yayını doğrudan modem/IMS
 *    katmanından ham metinle ulaşır.
 * 3. Çok parçalı (multi-part) banka SMS'lerini tek gövdede birleştirir ve bildirim dinleyicisiyle
 *    IslandServiceBridge üzerinden tekilleştirilmiş (deduplicated) olarak çalışır.
 */
class SmsOtpReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            return
        }

        val messages = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        }.getOrNull()
        if (messages.isNullOrEmpty()) return

        val bodyBuilder = StringBuilder()
        var rawOriginatingAddress = ""

        for (sms in messages) {
            if (sms == null) continue
            if (rawOriginatingAddress.isEmpty()) {
                rawOriginatingAddress = sms.displayOriginatingAddress?.trim().orEmpty()
            }
            val part = sms.displayMessageBody ?: sms.messageBody
            if (!part.isNullOrEmpty()) {
                bodyBuilder.append(part)
            }
        }

        val fullBody = bodyBuilder.toString().trim()
        if (fullBody.isEmpty()) return

        val senderLabel = formatSmsSenderLabel(rawOriginatingAddress, fullBody)
        val parser = RichNotificationParser()
        val otpCode = parser.extractOtpCodeIfPresent(senderLabel, fullBody) ?: return

        IslandServiceBridge.postOtpAlertFromDirectSms(
            otpCode = otpCode,
            senderTitle = senderLabel,
            context = context.applicationContext ?: context,
            rawOriginatingAddress = rawOriginatingAddress
        )
    }

    companion object {
        private val BRACKETED_BRAND_PREFIX_REGEX = Regex(
            """^\s*\[([A-Za-zÇĞİÖŞÜçğıöşü0-9 .&-]{2,22})]"""
        )
        private val COLON_BRAND_PREFIX_REGEX = Regex(
            """^\s*([A-Za-zÇĞİÖŞÜçğıöşü][A-Za-zÇĞİÖŞÜçğıöşü0-9 .&-]{1,20})\s*:\s+"""
        )
        private val LEADING_OTP_BRAND_REGEX = Regex(
            """^\s*(?:<#>\s*)?([A-Za-zÇĞİÖŞÜçğıöşü][A-Za-zÇĞİÖŞÜçğıöşü0-9.&'-]{1,22}(?:\s+[A-Za-zÇĞİÖŞÜçğıöşü0-9.&'-]{1,18}){0,2}?)\s+(?:doğrulama|dogrulama|onay|giriş|giris|güvenlik|guvenlik|mobil\s+giriş|mobil\s+giris|kodunuz\w*|şifreniz\w*|sifreniz\w*|parolanız\w*|parolaniz\w*|verification\s+code|login\s+code|security\s+code|one[\s-]?time|otp\b|için\s+(?:geçici\s+)?(?:pin|şifre|sifre|kod))""",
            RegexOption.IGNORE_CASE
        )
        private val ENGLISH_IS_YOUR_BRAND_REGEX = Regex(
            """\bis\s+your\s+([A-Za-z0-9][A-Za-z0-9 .&'-]{1,20}?)\s+(?:account\s+)?(?:verification|security|login|one[\s-]?time)\b""",
            RegexOption.IGNORE_CASE
        )
        private val ENGLISH_YOUR_ACCOUNT_BRAND_REGEX = Regex(
            """^\s*Your\s+([A-Za-z0-9][A-Za-z0-9 .&'-]{1,20}?)\s+(?:account\s+)?(?:verification|security|login|one[\s-]?time)\b""",
            RegexOption.IGNORE_CASE
        )
        private val GENERIC_BRAND_STOPWORDS = setOf(
            "bu", "tek", "gecici", "yeni", "mobil", "uygulama", "hesap", "hesabiniz",
            "islem", "isleminiz", "dogrulama", "onay", "giris", "guvenlik", "kod",
            "kodu", "kodunuz", "kodunuzu", "sifre", "sifreniz", "parola", "parolaniz",
            "otp", "pin", "code", "verification", "login", "security", "your", "the",
            "use", "enter", "please", "lutfen", "sayin", "degerli", "musterimiz",
            "mesaj", "mesajlar", "messages", "sms", "yeni mesaj"
        )

        /**
         * SMS gövdesindeki kurum/uygulama adını ayıklar (ör. `[Ziraat Bankası]`,
         * `"Instagram doğrulama kodunuz..."`, `"Your Microsoft account one-time..."`).
         */
        internal fun extractBrandFromBody(body: String): String? {
            val trimmed = body.trim()
            if (trimmed.isEmpty()) return null

            val bracketBrand = BRACKETED_BRAND_PREFIX_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (isValidExtractedBrand(bracketBrand)) return bracketBrand!!

            val colonBrand = COLON_BRAND_PREFIX_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (isValidExtractedBrand(colonBrand)) return colonBrand!!

            val leadingBrand = LEADING_OTP_BRAND_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (isValidExtractedBrand(leadingBrand)) return leadingBrand!!

            val isYourBrand = ENGLISH_IS_YOUR_BRAND_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (isValidExtractedBrand(isYourBrand)) return isYourBrand!!

            val yourAccountBrand = ENGLISH_YOUR_ACCOUNT_BRAND_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (isValidExtractedBrand(yourAccountBrand)) return yourAccountBrand!!

            return null
        }

        private fun isValidExtractedBrand(raw: String?): Boolean {
            val clean = raw?.trim()?.trimEnd('.', ',', ':', ';', '-', '!') ?: return false
            if (clean.length !in 2..24) return false
            if (!clean.any { it.isLetter() }) return false
            val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty() || words.size > 3) return false
            val fullNorm = RichNotificationParser.normalizeAsciiTr(clean)
            if (fullNorm in GENERIC_BRAND_STOPWORDS) return false
            return words.none { RichNotificationParser.normalizeAsciiTr(it) in GENERIC_BRAND_STOPWORDS }
        }

        /**
         * Alfanümerik SMS başlıklarını ("GARANTI", "EDEVLET", "TRENDYOL") doğrudan korur;
         * kısa kod ("3340") veya numara geldiğinde mesaj başında kurum başlığı varsa onu ayıklar.
         */
        internal fun formatSmsSenderLabel(originatingAddress: String, body: String): String {
            val cleanAddr = originatingAddress.trim()
            val hasLetters = cleanAddr.any { it.isLetter() }
            if (hasLetters) {
                return cleanAddr
            }

            extractBrandFromBody(body)?.let { return it }

            return cleanAddr.ifEmpty { "SMS" }
        }

        internal fun buildDirectSmsOtpPayload(
            otpCode: String,
            senderTitle: String,
            id: String = "sms_otp_${System.currentTimeMillis()}"
        ): IslandPayload.TransientSystemAlert {
            return IslandPayload.TransientSystemAlert(
                id = id,
                title = senderTitle.ifBlank { "SMS" },
                subtitle = "Doğrulama Kodu • Dokunarak kopyala",
                badgeText = otpCode,
                icon = null,
                durationMillis = 10_000L,
                copyableText = otpCode
            )
        }
    }
}
