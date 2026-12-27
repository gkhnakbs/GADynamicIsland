package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.app.Notification
import android.content.ComponentName
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.gkhnakbs.gadynamicisland.core.ui.island.core.CallNotificationActions
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.media.IslandMediaControllerManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sistem bildirimlerini dinleyen, İçerik İmzası Debounce (Content Signature Hash) ile
 * gereksiz StateFlow tetiklemelerini engelleyen ve MediaSessionManager köprüsünü başlatan servis.
 */
class IslandNotificationListenerService : NotificationListenerService(), CallNotificationActions {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default.limitedParallelism(1)
    )
    @OptIn(ExperimentalCoroutinesApi::class)
    private val callScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default.limitedParallelism(1)
    )
    private val parser = RichNotificationParser()
    private var mediaControllerManager: IslandMediaControllerManager? = null

    // sbn.key -> İçerik İmzası (Content Signature Hash)
    private val signatureDebounceMap = ConcurrentHashMap<String, Int>()

    // sbn.key -> Hangi orkestratör kanalına yazıldığı (Bildirim silindiğinde temizlemek için)
    private val activeKeySlotMap = ConcurrentHashMap<String, PayloadSlot>()

    // sbn.key -> Çağrı dışı bildirimlerde "latest-wins" birleştirme kuyruğu
    private val pendingByKey = ConcurrentHashMap<String, StatusBarNotification>()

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
        IslandServiceBridge.bindCallNotificationActions(this)
        IslandServiceBridge.setNotificationListenerConnected(true)

        // Bağlandığında mevcut aktif bildirimleri bir kez tara; Samsung One UI yeniden bağlanma
        // anında liste birkaç yüz ms geç dolabileceğinden ilk tarama boşsa kısa süre sonra tekrar tara.
        serviceScope.launch {
            val currentNotifications = runCatching { activeNotifications }.getOrNull().orEmpty()
            for (sbn in currentNotifications) {
                processPostedNotification(sbn)
            }
            if (activeKeySlotMap.isEmpty()) {
                delay(650L)
                val retryNotifications = runCatching { activeNotifications }.getOrNull().orEmpty()
                for (sbn in retryNotifications) {
                    processPostedNotification(sbn)
                }
            }
            reconcileActiveCallNotifications()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        IslandServiceBridge.setNotificationListenerConnected(false)
        IslandServiceBridge.bindMediaTransportActions(null)
        IslandServiceBridge.bindCallNotificationActions(null)
        mediaControllerManager?.stop()
        mediaControllerManager = null
        signatureDebounceMap.clear()
        activeKeySlotMap.clear()
        pendingByKey.clear()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return

        val notification = sbn.notification ?: return
        val key = sbn.key ?: return
        val extras = notification.extras ?: Bundle.EMPTY
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()

        // Medya bildirimleri veya grup özetleri (FLAG_GROUP_SUMMARY) geldiğinde aynı key
        // daha önce aktif bir arama/navigasyon/sayaç taşıyorduysa hayalet kalıntı bırakmadan temizle:
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            template.contains("MediaStyle")
        ) {
            evictPreviousSlotIfPresent(key)
            return
        }

        val pkg = sbn.packageName.orEmpty()
        val isCallNotification = parser.isIncomingCallNotification(notification, extras, pkg) ||
            activeKeySlotMap[key] == PayloadSlot.CALL
        val isMessageOrOtpChannel = notification.category == Notification.CATEGORY_MESSAGE ||
            extras.containsKey(Notification.EXTRA_MESSAGES) ||
            notification.channelId?.contains("otp", ignoreCase = true) == true
        @Suppress("DEPRECATION")
        val hasCustomMapRemoteViews = pkg in RichNotificationParser.NAVIGATION_PACKAGES &&
            (notification.bigContentView != null || notification.contentView != null)
        if (!isCallNotification && !hasCustomMapRemoteViews && !isMessageOrOtpChannel) {
            val signature = computeContentSignature(notification)
            // İçerik İmzası Debounce: İçerik birebir aynıysa yeniden ayrıştırma ve StateFlow tetikleme yapma
            val previousSignature = signatureDebounceMap.put(key, signature)
            if (previousSignature != null && previousSignature == signature) {
                return
            }
        } else {
            signatureDebounceMap.remove(key)
        }

        if (isCallNotification) {
            // Gelen ve sonlanan arama sinyalleri harita/sohbet kuyruğunu beklemeden ayrı callScope'ta işlenir
            callScope.launch {
                processPostedNotification(sbn)
            }
        } else {
            // Per-key latest-wins conflation: rapid bursts coalesce without stalling or resurrecting removals
            if (signatureDebounceMap.size > 256) {
                signatureDebounceMap.keys.removeAll { !activeKeySlotMap.containsKey(it) }
            }
            val wasPending = pendingByKey.put(key, sbn) != null
            if (!wasPending) {
                serviceScope.launch {
                    val latest = pendingByKey.remove(key) ?: return@launch
                    processPostedNotification(latest)
                }
            }
        }
    }

    private fun evictPreviousSlotIfPresent(key: String) {
        pendingByKey.remove(key)
        signatureDebounceMap.remove(key)
        val previousSlot = activeKeySlotMap.remove(key) ?: return
        val orchestrator = IslandServiceBridge.orchestrator
        when (previousSlot) {
            PayloadSlot.CALL -> {
                callScope.launch {
                    IslandServiceBridge.onCallNotificationRemoved(
                        notificationKey = key,
                        isSystemOffHook = false
                    )
                }
            }
            PayloadSlot.NAVIGATION -> {
                if (!activeKeySlotMap.containsValue(PayloadSlot.NAVIGATION)) {
                    orchestrator.updateNavigation(null)
                }
            }
            PayloadSlot.TIMER -> {
                if (!activeKeySlotMap.containsValue(PayloadSlot.TIMER)) {
                    orchestrator.updateTimer(null)
                }
            }
            PayloadSlot.DELIVERY -> {
                if (!activeKeySlotMap.containsValue(PayloadSlot.DELIVERY)) {
                    orchestrator.updateDelivery(null)
                }
            }
            PayloadSlot.TRANSIENT -> Unit
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        pendingByKey.remove(key)
        signatureDebounceMap.remove(key)
        val slot = activeKeySlotMap.remove(key) ?: return
        val orchestrator = IslandServiceBridge.orchestrator

        when (slot) {
            PayloadSlot.CALL -> {
                // Teams / WhatsApp gibi VoIP uygulamaları aynı anda birden fazla CALL key'i
                // yayınlayabileceği için, her silinen CALL key'i activeVoipByKey'den temizlenmelidir.
                // Yalnızca gerçek hücresel cevaplama el değiştirmesi (Incoming -> Ongoing) sırasında
                // 1400ms koruma uygulanır.
                callScope.launch {
                    val holdForTransition = IslandServiceBridge.isCallAnswerTransitionActive() &&
                        parser.isSystemCellularCallOffHook(applicationContext)
                    IslandServiceBridge.onCallNotificationRemoved(
                        notificationKey = key,
                        isSystemOffHook = holdForTransition
                    )
                    if (holdForTransition) {
                        delay(1400L)
                        if (!parser.isSystemCellularCallOffHook(applicationContext)) {
                            IslandServiceBridge.onCallNotificationRemoved(
                                notificationKey = key,
                                isSystemOffHook = false
                            )
                        }
                    }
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
        val orchestrator = IslandServiceBridge.orchestrator
        val parsed = parser.parse(applicationContext, sbn)
        if (parsed == null) {
            // Harita uygulaması aktif rotayı bitirdiğinde veya Teams/Dialer aynı key üzerinde
            // cevapsız/sonlanan arama özeti yayınladığında önceki kaydı anında temizle:
            val previousSlot = activeKeySlotMap.remove(key)
            when (previousSlot) {
                PayloadSlot.CALL -> {
                    IslandServiceBridge.onCallNotificationRemoved(
                        notificationKey = key,
                        isSystemOffHook = false
                    )
                }
                PayloadSlot.NAVIGATION -> {
                    if (!activeKeySlotMap.containsValue(PayloadSlot.NAVIGATION)) {
                        orchestrator.updateNavigation(null)
                    }
                }
                PayloadSlot.TIMER -> {
                    if (!activeKeySlotMap.containsValue(PayloadSlot.TIMER)) {
                        orchestrator.updateTimer(null)
                    }
                }
                else -> Unit
            }
            return
        }

        when (parsed) {
            is IslandPayload.IncomingCall -> {
                activeKeySlotMap[key] = PayloadSlot.CALL
                IslandServiceBridge.onCallNotificationPosted(
                    context = applicationContext,
                    notificationKey = key,
                    packageName = sbn.packageName.orEmpty(),
                    parsedCall = parsed
                )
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
                if (!parsed.copyableText.isNullOrBlank()) {
                    IslandServiceBridge.postOtpAlertFromNotification(parsed, applicationContext)
                } else {
                    orchestrator.postTransientAlert(parsed)
                }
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
        hash = 31 * hash + notification.flags
        hash = 31 * hash + (notification.actions?.size ?: 0)
        hash = 31 * hash + notification.`when`.hashCode()
        return hash
    }

    override fun reconcileActiveCallNotifications() {
        callScope.launch {
            val currentNotifications = runCatching { activeNotifications }.getOrNull() ?: return@launch
            val liveCallKeys = HashSet<String>(currentNotifications.size)
            for (sbn in currentNotifications) {
                if (sbn.packageName == packageName) continue
                val n = sbn.notification ?: continue
                if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
                val extras = n.extras ?: Bundle.EMPTY
                val pkg = sbn.packageName.orEmpty()
                if (!parser.isIncomingCallNotification(n, extras, pkg)) continue
                val parsed = parser.parse(applicationContext, sbn)
                if (parsed is IslandPayload.IncomingCall) {
                    val k = sbn.key ?: "${pkg}_${sbn.id}"
                    liveCallKeys.add(k)
                    activeKeySlotMap[k] = PayloadSlot.CALL
                }
            }
            val mapIter = activeKeySlotMap.entries.iterator()
            while (mapIter.hasNext()) {
                val entry = mapIter.next()
                if (entry.value == PayloadSlot.CALL && entry.key !in liveCallKeys) {
                    mapIter.remove()
                }
            }
            IslandServiceBridge.reconcileLiveCallNotificationKeys(
                context = applicationContext,
                liveValidCallKeys = liveCallKeys
            )
        }
    }

    @Suppress("DEPRECATION")
    override fun triggerActiveCallSpeakerAction(callId: String?): Boolean {
        val currentNotifications = runCatching { activeNotifications }.getOrNull().orEmpty()
        if (currentNotifications.isEmpty()) return false

        val activeNotifKey = IslandServiceBridge.orchestrator.currentCall?.notificationKey
        val callCandidates = currentNotifications
            .filter { sbn ->
                val n = sbn.notification ?: return@filter false
                parser.isIncomingCallNotification(n, n.extras ?: Bundle.EMPTY, sbn.packageName.orEmpty())
            }
            .sortedByDescending { sbn ->
                sbn.key == callId || (activeNotifKey != null && sbn.key == activeNotifKey)
            }

        for (sbn in callCandidates) {
            val notification = sbn.notification ?: continue

            // 1. Standart Notification.Action (Google Dialer, AOSP, WhatsApp vb.)
            val actions = notification.actions.orEmpty()
            val speakerIdx = parser.resolveCallSpeakerActionIndex(
                actionLabels = actions.map { it.title?.toString() },
                isOngoing = true
            )
            val actionIntent = actions.getOrNull(speakerIdx)?.actionIntent
            if (actionIntent != null &&
                IslandServiceBridge.sendCallPendingIntent(applicationContext, actionIntent)
            ) {
                return true
            }

            // 2. Özel RemoteViews mini-controller (Samsung One UI com.samsung.android.incallui vb.)
            val remoteViewsList = listOfNotNull(
                notification.bigContentView,
                notification.headsUpContentView,
                notification.contentView
            )
            for (rv in remoteViewsList) {
                val clicked = runCatching {
                    val container = FrameLayout(applicationContext)
                    val inflated = rv.apply(applicationContext, container)
                    val speakerView = findClickableRemoteSpeakerView(inflated)
                    speakerView?.performClick() == true
                }.getOrDefault(false)
                if (clicked) return true
            }
        }
        return false
    }

    private fun findClickableRemoteSpeakerView(root: View): View? {
        val entryName = if (root.id != View.NO_ID) {
            runCatching { root.resources.getResourceEntryName(root.id) }.getOrNull()
        } else {
            null
        }
        val desc = root.contentDescription?.toString()
        if (parser.isRemoteSpeakerViewCandidate(entryName, desc)) {
            if (root.hasOnClickListeners()) return root
            val parent1 = root.parent as? View
            if (parent1?.hasOnClickListeners() == true) return parent1
            val parent2 = parent1?.parent as? View
            if (parent2?.hasOnClickListeners() == true) return parent2
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findClickableRemoteSpeakerView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        IslandServiceBridge.setNotificationListenerConnected(false)
        IslandServiceBridge.bindMediaTransportActions(null)
        IslandServiceBridge.bindCallNotificationActions(null)
        mediaControllerManager?.destroy()
        mediaControllerManager = null
        callScope.cancel()
        serviceScope.cancel()
    }
}
