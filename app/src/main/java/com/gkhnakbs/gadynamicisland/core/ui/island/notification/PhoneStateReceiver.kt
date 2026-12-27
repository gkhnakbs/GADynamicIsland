package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge

/**
 * Doğrudan Telephony katmanından (`ACTION_PHONE_STATE_CHANGED`) gelen gelen ve giden hücresel
 * arama sinyallerini bildirim oluşmasını beklemeden dinleyen birincil çağrı yakalayıcısı.
 *
 * Neden Kaynaktan Yakalama (Direct Source Capture)?
 * 1. Giden aramalarda (`IDLE -> OFFHOOK`) kullanıcı tam ekran Telefon uygulamasındayken OEM Dialer
 *    (Samsung One UI / Google Dialer) çoğu zaman durum çubuğu bildirimi yayınlamaz; bu alıcı
 *    giden aramayı ve aranan numarayı doğrudan modem/Telecom katmanından yakalar.
 * 2. Gelen aramalarda (`RINGING`) kilit ekranı, Do Not Disturb veya tam ekran arama ekranı bildirim
 *    gizlese bile arayan numarayı yakalayıp rehberden (`CallContactLookupResolver`) kişi adını
 *    ve avatarını çözer.
 * 3. Android 9+ cihazlarda `PHONE_STATE` yayını biri numarasız (`null`), diğeri numaralı olmak
 *    üzere iki kez tetiklenir; `DirectCallSessionArbiter` bu yayınları ve `NotificationListener`
 *    olaylarını tek bir kararlı çağrı oturumunda tekilleştirir.
 */
class PhoneStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) {
            return
        }

        val callState = when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_RINGING -> TelephonyManager.CALL_STATE_RINGING
            TelephonyManager.EXTRA_STATE_OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
            TelephonyManager.EXTRA_STATE_IDLE -> TelephonyManager.CALL_STATE_IDLE
            else -> return
        }

        @Suppress("DEPRECATION")
        val phoneNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val subscriptionId = DirectCallSessionArbiter.extractSubscriptionId(intent)

        IslandServiceBridge.onDirectTelephonyCallState(
            context = context.applicationContext ?: context,
            callState = callState,
            rawPhoneNumber = phoneNumber,
            isInitialCallback = false,
            subscriptionId = subscriptionId
        )
    }
}
