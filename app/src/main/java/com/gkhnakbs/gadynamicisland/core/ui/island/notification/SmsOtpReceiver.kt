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
            senderTitle = senderLabel
        )
    }

    companion object {
        private val BRACKETED_BRAND_PREFIX_REGEX = Regex(
            """^\s*\[([A-Za-zÇĞİÖŞÜçğıöşü0-9 .&-]{2,22})]"""
        )
        private val COLON_BRAND_PREFIX_REGEX = Regex(
            """^\s*([A-Za-zÇĞİÖŞÜçğıöşü][A-Za-zÇĞİÖŞÜçğıöşü0-9 .&-]{1,20})\s*:\s+"""
        )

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

            val bracketBrand = BRACKETED_BRAND_PREFIX_REGEX.find(body)?.groupValues?.getOrNull(1)?.trim()
            if (!bracketBrand.isNullOrEmpty() && bracketBrand.any { it.isLetter() }) {
                return bracketBrand
            }

            val colonBrand = COLON_BRAND_PREFIX_REGEX.find(body)?.groupValues?.getOrNull(1)?.trim()
            if (!colonBrand.isNullOrEmpty() &&
                colonBrand.any { it.isLetter() } &&
                !colonBrand.contains("kod", ignoreCase = true) &&
                !colonBrand.contains("sifre", ignoreCase = true) &&
                !colonBrand.contains("şifre", ignoreCase = true) &&
                !colonBrand.contains("code", ignoreCase = true) &&
                !colonBrand.contains("otp", ignoreCase = true) &&
                !colonBrand.contains("pin", ignoreCase = true)
            ) {
                return colonBrand
            }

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
