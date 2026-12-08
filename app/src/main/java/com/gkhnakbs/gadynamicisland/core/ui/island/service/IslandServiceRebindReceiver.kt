package com.gkhnakbs.gadynamicisland.core.ui.island.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge

/**
 * Uygulama her güncellendiğinde (`MY_PACKAGE_REPLACED`), askıdan çıkarıldığında veya cihaz
 * yeniden başlatıldığında (`BOOT_COMPLETED`) Android'in çökme-bekleme (backoff) gecikmesini
 * beklemeden `IslandNotificationListenerService` bağlantısını anında yeniden tetikler.
 */
class IslandServiceRebindReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_UNSUSPENDED -> {
                IslandServiceBridge.ensureNotificationListenerReboundIfPermitted(
                    context = context.applicationContext ?: context,
                    force = true
                )
            }
            else -> return
        }
    }
}
