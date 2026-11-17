package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.app.Notification
import android.content.ComponentName
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.media.IslandMediaControllerManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Sistem bildirimlerini dinleyen, İçerik İmzası Debounce (Content Signature Hash) ile
 * gereksiz StateFlow tetiklemelerini engelleyen ve MediaSessionManager köprüsünü başlatan servis.
 */
class IslandNotificationListenerService : NotificationListenerService() {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default.limitedParallelism(1)
    )
    private val parser = RichNotificationParser()
    private var mediaControllerManager: IslandMediaControllerManager? = null

    // sbn.key -> İçerik İmzası (Content Signature Hash)
    private val signatureDebounceMap = ConcurrentHashMap<String, Int>()

    // sbn.key -> Hangi orkestratör kanalına yazıldığı (Bildirim silindiğinde temizlemek için)
    private val activeKeySlotMap = ConcurrentHashMap<String, PayloadSlot>()

    private enum class PayloadSlot {
        CALL, NAVIGATION, TIMER, DELIVERY, TRANSIENT
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val component = ComponentName(this, IslandNotificationListenerService::class.java)
        val mediaManager = IslandMediaControllerManager(
            context = applicationContext,
            orchestrator = IslandServiceBridge.orchestrator
        ).also {
            it.start(component)
        }
        mediaControllerManager = mediaManager
        IslandServiceBridge.bindMediaTransportActions(mediaManager)
        IslandServiceBridge.setNotificationListenerConnected(true)

        // Bağlandığında mevcut aktif bildirimleri bir kez tara
        serviceScope.launch {
            val currentNotifications = runCatching { activeNotifications }.getOrNull().orEmpty()
            for (sbn in currentNotifications) {
                processPostedNotification(sbn)
            }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        IslandServiceBridge.setNotificationListenerConnected(false)
        IslandServiceBridge.bindMediaTransportActions(null)
        mediaControllerManager?.stop()
        mediaControllerManager = null
        signatureDebounceMap.clear()
        activeKeySlotMap.clear()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        // Medya bildirimleri doğrudan IslandMediaControllerManager tarafından ele alınır
        val template = notification.extras?.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        if (template.contains("MediaStyle")) return

        val key = sbn.key ?: return
        val signature = computeContentSignature(notification)

        // İçerik İmzası Debounce: İçerik birebir aynıysa yeniden ayrıştırma ve StateFlow tetikleme yapma
        val previousSignature = signatureDebounceMap.put(key, signature)
        if (previousSignature != null && previousSignature == signature) {
            return
        }

        serviceScope.launch {
            processPostedNotification(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        signatureDebounceMap.remove(key)
        val slot = activeKeySlotMap.remove(key) ?: return
        val orchestrator = IslandServiceBridge.orchestrator

        when (slot) {
            PayloadSlot.CALL -> {
                if (!activeKeySlotMap.containsValue(PayloadSlot.CALL)) {
                    orchestrator.updateCall(null)
                }
            }
            PayloadSlot.NAVIGATION -> orchestrator.updateNavigation(null)
            PayloadSlot.TIMER -> orchestrator.updateTimer(null)
            PayloadSlot.DELIVERY -> orchestrator.updateDelivery(null)
            PayloadSlot.TRANSIENT -> Unit
        }
    }

    private fun processPostedNotification(sbn: StatusBarNotification) {
        val key = sbn.key ?: "${sbn.packageName}_${sbn.id}"
        val parsed = parser.parse(applicationContext, sbn) ?: return
        val orchestrator = IslandServiceBridge.orchestrator

        when (parsed) {
            is IslandPayload.IncomingCall -> {
                activeKeySlotMap[key] = PayloadSlot.CALL
                val existingCall = orchestrator.currentCall
                val isDeviceRinging = parser.isSystemCallRinging(applicationContext)

                val mergedCall = when {
                    existingCall != null && !existingCall.isOngoing && isDeviceRinging && parsed.isOngoing -> {
                        // Telefon hâlâ çalarken yan/yardımcı bir çağrı bildirimi gelirse gelen arama durumunu koru
                        existingCall.copy(
                            callerName = parsed.callerName.ifEmpty { existingCall.callerName },
                            avatar = parsed.avatar ?: existingCall.avatar,
                            acceptIntent = parsed.acceptIntent ?: existingCall.acceptIntent,
                            declineIntent = parsed.declineIntent ?: existingCall.declineIntent,
                            speakerIntent = parsed.speakerIntent ?: existingCall.speakerIntent,
                            isOngoing = false,
                            callStartEpochMillis = 0L,
                            autoExpandOnArrival = true
                        )
                    }
                    existingCall != null && existingCall.isOngoing && !isDeviceRinging -> {
                        // Görüşme zaten aktif/başlatılmışsa asla tekrar Gelen Arama'ya (Expanded) döndürme
                        val startEpoch = when {
                            existingCall.callStartEpochMillis > 0L -> existingCall.callStartEpochMillis
                            parsed.callStartEpochMillis > 0L -> System.currentTimeMillis()
                            else -> 0L
                        }
                        parsed.copy(
                            isOngoing = true,
                            isSpeakerphoneOn = existingCall.isSpeakerphoneOn,
                            callStartEpochMillis = startEpoch,
                            statusText = if (existingCall.isSpeakerphoneOn) "Hoparlör Açık" else parsed.statusText,
                            speakerIntent = parsed.speakerIntent ?: existingCall.speakerIntent,
                            autoExpandOnArrival = false
                        )
                    }
                    existingCall != null && parsed.isOngoing -> {
                        val startEpoch = when {
                            !existingCall.isOngoing -> System.currentTimeMillis()
                            existingCall.callStartEpochMillis > 0L -> existingCall.callStartEpochMillis
                            else -> parsed.callStartEpochMillis
                        }
                        parsed.copy(
                            isSpeakerphoneOn = existingCall.isSpeakerphoneOn,
                            callStartEpochMillis = startEpoch,
                            statusText = if (existingCall.isSpeakerphoneOn) "Hoparlör Açık" else parsed.statusText,
                            speakerIntent = parsed.speakerIntent ?: existingCall.speakerIntent,
                            autoExpandOnArrival = false
                        )
                    }
                    else -> parsed
                }

                val justTransitionedToOngoing = existingCall != null && !existingCall.isOngoing && mergedCall.isOngoing
                orchestrator.updateCall(mergedCall)
                if (justTransitionedToOngoing || (existingCall != null && existingCall.isOngoing && mergedCall.isOngoing)) {
                    IslandServiceBridge.onOngoingCallNotificationUpdated(applicationContext, mergedCall)
                }
                if (justTransitionedToOngoing) {
                    orchestrator.collapseToCompact()
                }
            }

            is IslandPayload.Navigation -> {
                activeKeySlotMap[key] = PayloadSlot.NAVIGATION
                orchestrator.updateNavigation(parsed)
            }

            is IslandPayload.Timer -> {
                activeKeySlotMap[key] = PayloadSlot.TIMER
                orchestrator.updateTimer(parsed)
            }

            is IslandPayload.Delivery -> Unit /* Geçici olarak devre dışı bırakıldı
            {
                activeKeySlotMap[key] = PayloadSlot.DELIVERY
                orchestrator.updateDelivery(parsed)
            }
            */

            is IslandPayload.TransientSystemAlert -> {
                activeKeySlotMap[key] = PayloadSlot.TRANSIENT
                orchestrator.postTransientAlert(parsed)
            }

            is IslandPayload.Media, is IslandPayload.NotchShelf -> Unit
        }
    }

    /**
     * Sıfır nesne tahsisi ile (Zero-Allocation) bildirim içeriğinin tam sayı imzasını üretir.
     */
    internal fun computeContentSignature(notification: Notification): Int {
        val extras: Bundle = notification.extras ?: Bundle.EMPTY
        var hash = notification.category?.hashCode() ?: 0
        hash = 31 * hash + (notification.tickerText?.hashCode() ?: 0)
        hash = 31 * hash + (extras.getCharSequence(Notification.EXTRA_TITLE)?.hashCode() ?: 0)
        hash = 31 * hash + (extras.getCharSequence(Notification.EXTRA_TEXT)?.hashCode() ?: 0)
        hash = 31 * hash + (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.hashCode() ?: 0)
        hash = 31 * hash + (extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.hashCode() ?: 0)
        hash = 31 * hash + (extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.hashCode() ?: 0)
        hash = 31 * hash + (extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.hashCode() ?: 0)
        hash = 31 * hash + (extras.getCharSequence(RichNotificationParser.KEY_SHORT_CRITICAL_TEXT)?.hashCode() ?: 0)
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messages.isNullOrEmpty()) {
            val lastBundle = messages.lastOrNull() as? Bundle
            hash = 31 * hash + (lastBundle?.getCharSequence("text")?.hashCode() ?: 0)
            hash = 31 * hash + messages.size
        }
        hash = 31 * hash + extras.getInt(Notification.EXTRA_PROGRESS, -1)
        hash = 31 * hash + extras.getInt(Notification.EXTRA_PROGRESS_MAX, -1)
        hash = 31 * hash + extras.getInt(Notification.EXTRA_CALL_TYPE, -1)
        hash = 31 * hash + extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false).hashCode()
        hash = 31 * hash + (notification.actions?.size ?: 0)
        hash = 31 * hash + notification.`when`.hashCode()
        return hash
    }

    override fun onDestroy() {
        super.onDestroy()
        IslandServiceBridge.setNotificationListenerConnected(false)
        IslandServiceBridge.bindMediaTransportActions(null)
        mediaControllerManager?.destroy()
        mediaControllerManager = null
        serviceScope.cancel()
    }
}
