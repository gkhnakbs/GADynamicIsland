package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyManager
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.graphics.ImageBitmap
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import java.util.Locale

/**
 * Bildirimleri (Google Maps, Android 15/16 ProgressStyle, Getir/Yemeksepeti/Trendyol Go
 * semantik teslimat aşamaları, Gelen Aramalar, Kronometre ve OTP uyarıları) ayrıştırarak
 * doğrudan @Immutable IslandPayload modellerine dönüştüren motor.
 */
class RichNotificationParser(
    val iconCache: NotificationIconCache = NotificationIconCache()
) {

    /**
     * StatusBarNotification içeriğini öncelik ve kategoriye göre ayrıştırır.
     */
    fun parse(context: Context, sbn: StatusBarNotification): IslandPayload? {
        val notification = sbn.notification ?: return null
        val extras = notification.extras ?: Bundle.EMPTY
        val pkg = sbn.packageName.orEmpty()
        val id = sbn.key ?: "${pkg}_${sbn.id}"

        var title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigTitle = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim().orEmpty()
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        val hiddenConversationTitle = extras.getCharSequence(KEY_HIDDEN_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()?.trim().orEmpty()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim().orEmpty()
        val appLabel = resolveAppLabel(context, pkg)
        val selfDisplayName = resolveMessagingSelfName(extras)
        val messagingText = extractLatestMessagingText(extras)
        val previousMessagingText = extractPreviousMessagingText(extras)
        val messagingSenderInfo = extractLatestMessagingSenderInfo(extras, selfDisplayName, appLabel)
        val peopleListSenderInfo = extractPeopleListSenderInfo(extras, selfDisplayName, appLabel)
        val messagingSender = messagingSenderInfo.name
        val tickerText = notification.tickerText?.toString()?.trim().orEmpty()

        // Android 15 / 16 (API 35-36) shortCriticalText anahtarı
        val shortCriticalText = extras.getCharSequence(KEY_SHORT_CRITICAL_TEXT)?.toString()?.trim().orEmpty()

        var scrapedTurnIcon: ImageBitmap? = null
        var scrapedContent = ScrapedRemoteContent()

        // Extras boşsa RemoteViews View hiyerarşisinden kazıma (Fallback Scraping)
        if (title.isEmpty() && text.isEmpty() && messagingText.isEmpty()) {
            scrapedContent = scrapeRemoteViews(context, pkg, notification)
            title = scrapedContent.firstText
            text = scrapedContent.secondText
            scrapedTurnIcon = scrapedContent.primaryIcon
        }

        if (title.isEmpty() && messagingSender.isNotEmpty()) {
            title = messagingSender
        }
        if (title.isEmpty() && peopleListSenderInfo.name.isNotEmpty()) {
            title = peopleListSenderInfo.name
        }
        if (title.isEmpty() && conversationTitle.isNotEmpty()) {
            title = conversationTitle
        }

        val effectiveBody = when {
            messagingText.isNotEmpty() && bigText.isNotEmpty() && bigText.length > messagingText.length -> bigText
            messagingText.isNotEmpty() -> messagingText
            bigText.isNotEmpty() -> bigText
            text.isNotEmpty() -> text
            else -> tickerText
        }
        val callPerson = resolveCallPerson(extras)
        if (title.isEmpty() && callPerson != null) {
            title = callPerson.name?.toString()?.trim().orEmpty()
        }
        val largeIcon = notification.getLargeIcon() ?: callPerson?.icon ?: notification.smallIcon

        // 0. Ekran / Ses Kaydedici bildirimlerini (ör. Samsung smartcapture category=navigation)
        // kesin olarak dışla ki hiçbir zaman sahte Rota veya Sayaç kartı üretmesin:
        if (isScreenOrMediaRecordingNotification(
                pkg = pkg,
                channelId = notification.channelId,
                groupKey = notification.group,
                title = title,
                body = effectiveBody
            )
        ) {
            return null
        }

        // 1. Kritik Gelen / Aktif Arama (CATEGORY_CALL veya CallStyle)
        if (isIncomingCallNotification(notification, extras, pkg)) {
            val callType = extras.getInt(Notification.EXTRA_CALL_TYPE, -1)
            val isDeviceRinging = isSystemCallRinging(context)
            val isDeviceInActiveCall = isSystemCallOffHook(context)
            if (isMissedCallHistoryNotification(
                    notificationFlags = notification.flags,
                    callType = callType,
                    title = title,
                    body = effectiveBody,
                    subText = subText,
                    isDeviceRinging = isDeviceRinging,
                    isDeviceInActiveCall = isDeviceInActiveCall
                )
            ) {
                return null
            }

            val actions = notification.actions.orEmpty()

            // Android 12+ (API 31+) Notification.CallStyle standart PendingIntent anahtarları
            val styleAnswerIntent = resolvePendingIntentExtra(extras, Notification.EXTRA_ANSWER_INTENT)
            val styleDeclineIntent = resolvePendingIntentExtra(extras, Notification.EXTRA_DECLINE_INTENT)
            val styleHangUpIntent = resolvePendingIntentExtra(extras, Notification.EXTRA_HANG_UP_INTENT)

            val actionDecline = actions.firstOrNull { isDeclineAction(it.title?.toString()) }?.actionIntent
            val actionAccept = actions.firstOrNull { isAcceptAction(it.title?.toString()) }?.actionIntent

            val declineIntent = styleDeclineIntent
                ?: styleHangUpIntent
                ?: actionDecline
                ?: actions.firstOrNull { action ->
                    val label = action.title?.toString()
                    action.actionIntent != null &&
                        !isCallbackOrNonLiveAction(label) &&
                        !isReplyAction(label) &&
                        !isSpeakerAction(label)
                }?.actionIntent

            val fallbackAcceptAction = if (actions.size >= 2 && actionDecline != null) {
                actions.firstOrNull { action ->
                    val label = action.title?.toString()
                    action.actionIntent != null &&
                        action.actionIntent != declineIntent &&
                        !isDeclineAction(label) &&
                        !isCallbackOrNonLiveAction(label) &&
                        !isReplyAction(label) &&
                        !isSpeakerAction(label)
                }?.actionIntent
            } else {
                null
            }

            val acceptIntent = styleAnswerIntent
                ?: actionAccept
                ?: fallbackAcceptAction
                ?: notification.fullScreenIntent
                ?: notification.contentIntent

            val showChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
            val hasExplicitCallControls = styleAnswerIntent != null ||
                styleDeclineIntent != null ||
                styleHangUpIntent != null ||
                actionAccept != null ||
                actionDecline != null
            if (isStaticNonLiveCallNotification(
                    notificationFlags = notification.flags,
                    callType = callType,
                    hasExplicitCallControls = hasExplicitCallControls,
                    hasFullScreenCall = notification.fullScreenIntent != null,
                    showChronometer = showChronometer,
                    isDeviceRinging = isDeviceRinging
                )
            ) {
                return null
            }

            val avatar = resolveCallAvatarBitmap(
                context = context,
                pkg = pkg,
                notification = notification,
                extras = extras,
                callPerson = callPerson
            )
            val hasExplicitAnswer = styleAnswerIntent != null || actionAccept != null
            val isOngoing = inferIsOngoingCall(
                callType = callType,
                hasExplicitAnswer = hasExplicitAnswer,
                showChronometer = showChronometer,
                body = effectiveBody,
                subText = subText,
                title = title,
                isDeviceInActiveCall = isDeviceInActiveCall,
                isDeviceRinging = isDeviceRinging
            )
            val speakerActionIdx = resolveCallSpeakerActionIndex(
                actionLabels = actions.map { it.title?.toString() },
                isOngoing = isOngoing
            )
            val actionSpeaker = actions.getOrNull(speakerActionIdx)?.actionIntent
            val isDialingOutgoing = isOngoing && isOutgoingDialingCall(
                callType = callType,
                hasExplicitAnswer = hasExplicitAnswer,
                showChronometer = showChronometer,
                body = effectiveBody,
                subText = subText,
                title = title,
                isDeviceRinging = isDeviceRinging
            )

            val callStartEpoch = if (isOngoing && !isDialingOutgoing) {
                notification.`when`.takeIf { it > 0L } ?: System.currentTimeMillis()
            } else {
                0L
            }

            val statusText = resolveCallStatusText(
                isOngoing = isOngoing,
                body = effectiveBody,
                subText = subText
            )

            return IslandPayload.IncomingCall(
                id = id,
                callerName = title.ifEmpty { "Gelen Arama" },
                appName = appLabel,
                statusText = statusText,
                isOngoing = isOngoing,
                isSpeakerphoneOn = false,
                callStartEpochMillis = callStartEpoch,
                avatar = avatar,
                acceptIntent = acceptIntent,
                declineIntent = declineIntent,
                contentIntent = notification.contentIntent ?: notification.fullScreenIntent,
                speakerIntent = actionSpeaker,
                isOutgoing = isDialingOutgoing,
                notificationKey = id,
                autoExpandOnArrival = !isOngoing
            )
        }

        // 2. Navigasyon (Yalnızca gerçek bir harita uygulamasında AKTİF ROTA başlatıldığında)
        val isOngoingSession = (notification.flags and (
            Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE
            )) != 0
        if (isOngoingSession && isCandidateNavigationPackage(pkg, notification.category)) {
            val navScraped = if (subText.isEmpty() || scrapedTurnIcon == null || (title.isEmpty() && effectiveBody.isEmpty())) {
                if (scrapedContent.allTexts.isNotEmpty() && scrapedContent.primaryIcon != null) {
                    scrapedContent
                } else {
                    scrapeRemoteViews(context, pkg, notification)
                }
            } else {
                scrapedContent
            }
            val effectiveNavTitle = title.ifEmpty { navScraped.firstText }
            val effectiveNavBody = effectiveBody.ifEmpty { navScraped.secondText }
            val extraScrapedText = navScraped.allTexts.drop(2).joinToString(" • ")
            val effectiveSubText = listOf(subText, infoText, summaryText, extraScrapedText)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            val actionLabels = notification.actions.orEmpty().map { it.title?.toString() }

            if (isActiveMapRouteNotification(
                    pkg = pkg,
                    category = notification.category,
                    notificationFlags = notification.flags,
                    channelId = notification.channelId,
                    groupKey = notification.group,
                    title = effectiveNavTitle,
                    body = effectiveNavBody,
                    subText = effectiveSubText,
                    shortCriticalText = shortCriticalText,
                    actionLabels = actionLabels
                )
            ) {
                val turnIcon = scrapedTurnIcon
                    ?: navScraped.primaryIcon
                    ?: iconCache.getOrLoad(context, pkg, largeIcon)
                return parseNavigationPayload(
                    id = id,
                    title = effectiveNavTitle,
                    body = effectiveNavBody,
                    subText = effectiveSubText,
                    shortCriticalText = shortCriticalText,
                    turnIcon = turnIcon,
                    contentIntent = notification.contentIntent
                )
            }
        }

        // 3. Zamanlayıcı / Kronometre (EXTRA_SHOW_CHRONOMETER)
        val showChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        if (showChronometer && notification.`when` > 0L) {
            val isCountDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, true)
            return IslandPayload.Timer(
                id = id,
                label = title.ifEmpty { effectiveBody.ifEmpty { "Sayaç" } },
                targetEpochMillis = notification.`when`,
                isCountDown = isCountDown,
                isPaused = false,
                contentIntent = notification.contentIntent,
                packageName = pkg
            )
        }

        // 4. OTP / Doğrulama Kodu Geçici Uyarısı (Teslimat kontrolünden ÖNCE çalışır ki
        // alışveriş/kargo uygulamalarından gelen doğrulama kodları kurye takibi sanılmasın)
        val otpCode = extractOtpCodeIfPresent(title, effectiveBody)
            ?: if (tickerText.isNotEmpty() && tickerText != effectiveBody) {
                extractOtpCodeIfPresent(title, tickerText)
            } else {
                null
            }
            ?: if (previousMessagingText.isNotEmpty() && messagingText.isNotEmpty()) {
                // Gönderici "Doğrulama kodunuz:" ve "482910" metinlerini ardışık 2 balon olarak attıysa:
                extractSplitBubbleOtp(previousMessage = previousMessagingText, latestMessage = messagingText)
            } else {
                null
            }
        if (otpCode != null) {
            val otpIconSource = messagingSenderInfo.icon
                ?: peopleListSenderInfo.icon
                ?: notification.getLargeIcon()
                ?: notification.smallIcon.takeUnless { isGenericMessagingAppLabel(appLabel) }
            val appIcon = iconCache.getOrLoad(context, pkg, otpIconSource)
            val inboxOrTickerSender = extractInboxOrTickerSender(extras, tickerText, appLabel)
            val bodyBrand = SmsOtpReceiver.extractBrandFromBody(effectiveBody).orEmpty()
            val senderLabel = resolveMessageSenderLabel(
                title = title,
                conversationTitle = conversationTitle,
                messagingSender = messagingSender,
                subText = subText,
                appLabel = appLabel,
                bigTitle = bigTitle,
                hiddenConversationTitle = hiddenConversationTitle,
                peopleSender = peopleListSenderInfo.name,
                inboxOrTickerSender = inboxOrTickerSender,
                bodyBrand = bodyBrand
            )
            return IslandPayload.TransientSystemAlert(
                id = id,
                title = senderLabel,
                subtitle = "Doğrulama Kodu • Dokunarak kopyala",
                badgeText = otpCode,
                icon = appIcon,
                durationMillis = 10_000L,
                copyableText = otpCode,
                contentIntent = notification.contentIntent,
                packageName = pkg
            )
        }

        // 5. Canlı Teslimat & Android 15/16 ProgressStyle (Reklam bildirimlerinin yanlış algılanmasını önlemek için geçici olarak devre dışı)
        /*
        if (isDeliveryOrProgressNotification(pkg, notification, extras, title, effectiveBody)) {
            val trackerIconObj = resolveProgressTrackerIcon(extras)
            val trackerBitmap = iconCache.getOrLoad(context, pkg, trackerIconObj)
            val appBitmap = iconCache.getOrLoad(context, pkg, largeIcon)

            return parseDeliveryPayload(
                id = id,
                title = title.ifEmpty { resolveAppLabel(context, pkg) },
                body = effectiveBody,
                subText = subText,
                shortCriticalText = shortCriticalText,
                extras = extras,
                appIcon = appBitmap,
                trackerIcon = trackerBitmap
            )
        }
        */

        return null
    }

    /**
     * Google Maps ve navigasyon metinlerinden mesafe ("250 m"), yönlendirme ("Atatürk Blv."),
     * kalan süre ("14 dk") ve varış saatini ("19:45") Regex desenleriyle ayrıştırır.
     */
    internal fun parseNavigationPayload(
        id: String,
        title: String,
        body: String,
        subText: String,
        shortCriticalText: String,
        turnIcon: ImageBitmap? = null,
        contentIntent: android.app.PendingIntent? = null
    ): IslandPayload.Navigation {
        val combined = "$title $body $subText"

        // Manevra mesafesi: Önce title/body/shortCriticalText, yoksa subText içindeki mesafe veya kalan süre
        val distanceMatch = DISTANCE_REGEX.find(title)?.value
            ?: DISTANCE_REGEX.find(body)?.value
            ?: shortCriticalText.takeIf { DISTANCE_REGEX.containsMatchIn(it) }
            ?: DISTANCE_REGEX.find(subText)?.value
            ?: DURATION_REGEX.find(subText)?.value
            ?: DURATION_REGEX.find(combined)?.value
            ?: title.takeIf { it.length in 1..10 }.orEmpty()

        val maneuverDistance = distanceMatch.ifEmpty { "Rota" }

        // Cadde / Yönlendirme metni: Mesafe ifadesini temizleyip kalan ana talimatı al
        val rawInstruction = if (title.contains(maneuverDistance, ignoreCase = true) && body.isNotEmpty()) {
            body
        } else {
            title.replaceFirst(maneuverDistance, "").trim(' ', '-', '•', '·', ':').ifEmpty { body }
        }
        val instruction = rawInstruction.ifEmpty { "Rota üzerinde ilerleyin" }

        // Kalan süre ("14 dk"), kalan toplam mesafe ("8,4 km") ve varış saati ("19:45")
        val durationEta = DURATION_REGEX.find(subText)?.value
            ?: DURATION_REGEX.find(combined)?.value
        val remainingDistance = DISTANCE_REGEX.find(subText)?.value
            ?: DISTANCE_REGEX.findAll(combined)
                .firstOrNull { !it.value.equals(maneuverDistance, ignoreCase = true) }
                ?.value
        val arrivalClock = CLOCK_TIME_REGEX.find(subText)?.value
            ?: CLOCK_TIME_REGEX.find(combined)?.value

        val etaText = when {
            durationEta != null -> durationEta
            arrivalClock != null -> arrivalClock
            shortCriticalText.isNotEmpty() && shortCriticalText != maneuverDistance -> shortCriticalText
            else -> null
        }

        return IslandPayload.Navigation(
            id = id,
            maneuverDistance = maneuverDistance,
            instruction = instruction,
            etaText = etaText,
            remainingDistance = remainingDistance,
            arrivalTime = arrivalClock,
            turnIcon = turnIcon,
            contentIntent = contentIntent
        )
    }

    /**
     * Android 15/16 ProgressStyle Bundle anahtarlarını ve Getir / Yemeksepeti / Trendyol Go
     * semantik aşama motorunu kullanarak 4 segmentli teslimat modeli üretir.
     */
    internal fun parseDeliveryPayload(
        id: String,
        title: String,
        body: String,
        subText: String,
        shortCriticalText: String,
        extras: Bundle?,
        appIcon: ImageBitmap? = null,
        trackerIcon: ImageBitmap? = null
    ): IslandPayload.Delivery {
        val progress = extras?.getInt(Notification.EXTRA_PROGRESS, 0) ?: 0
        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0

        // Android 15/16 ProgressStyle segment kontrolü
        val hasProgressStyleSegments = extras?.containsKey(KEY_PROGRESS_SEGMENTS) == true ||
            extras?.containsKey(KEY_PROGRESS_POINTS) == true

        val explicitFraction = if (progressMax > 0 && progress in 1..progressMax) {
            (progress.toFloat() / progressMax.toFloat()).coerceIn(0.05f, 1f)
        } else {
            null
        }

        val combinedText = "$title $body $subText"
        val finalFraction = explicitFraction ?: inferSemanticDeliveryProgress(combinedText)

        val eta = shortCriticalText.ifEmpty {
            DURATION_REGEX.find(combinedText)?.value
                ?: CLOCK_TIME_REGEX.find(combinedText)?.value
                ?: when {
                    finalFraction >= 0.90f -> "Kapıda"
                    finalFraction >= 0.70f -> "Yolda"
                    finalFraction >= 0.45f -> "Hazırlanıyor"
                    else -> if (hasProgressStyleSegments) "Canlı" else "Alındı"
                }
        }

        return IslandPayload.Delivery(
            id = id,
            title = title,
            statusText = body.ifEmpty { subText.ifEmpty { "Sipariş durumu güncellendi" } },
            shortEtaText = eta,
            progressFraction = finalFraction,
            appIcon = appIcon,
            trackerIcon = trackerIcon
        )
    }

    /**
     * EXTRA_PROGRESS göndermeyen yerel teslimat uygulamalarının (Getir, Yemeksepeti, Trendyol Go)
     * metinlerinden otomatik 4 segmentli ilerleme oranı (0.25f .. 0.95f) türetir.
     */
    internal fun inferSemanticDeliveryProgress(text: String): Float {
        val normalized = text.lowercase(TURKISH_LOCALE)
        return when {
            STAGE_4_KEYWORDS.any { normalized.contains(it) } -> 0.95f
            STAGE_3_KEYWORDS.any { normalized.contains(it) } -> 0.75f
            STAGE_2_KEYWORDS.any { normalized.contains(it) } -> 0.50f
            STAGE_1_KEYWORDS.any { normalized.contains(it) } -> 0.25f
            else -> 0.35f
        }
    }

    /**
     * Standart bildirim extras alanları boş olduğunda RemoteViews View hiyerarşisini
     * güvenli bir şekilde tarayarak TextView metinlerini ve ilk anlamlı ImageView ikonunu kazır.
     */
    @Suppress("DEPRECATION")
    private fun scrapeRemoteViews(
        context: Context,
        packageName: String,
        notification: Notification
    ): ScrapedRemoteContent {
        val remoteViews = notification.bigContentView ?: notification.contentView ?: return ScrapedRemoteContent()
        return runCatching {
            val container = FrameLayout(context)
            val inflated = remoteViews.apply(context, container)
            val texts = ArrayList<String>(4)
            var foundIcon: ImageBitmap? = null

            fun traverse(view: View) {
                if (view.visibility != View.VISIBLE) return
                when (view) {
                    is TextView -> {
                        val str = view.text?.toString()?.trim()
                        if (!str.isNullOrEmpty() && str !in texts) {
                            texts.add(str)
                        }
                    }
                    is ImageView -> {
                        val drawable = view.drawable
                        if (foundIcon == null && drawable != null && (drawable.intrinsicWidth >= 16 || view.width >= 16)) {
                            foundIcon = iconCache.getOrLoadFromDrawable(packageName, drawable)
                        }
                    }
                    is ViewGroup -> {
                        for (i in 0 until view.childCount) {
                            traverse(view.getChildAt(i))
                        }
                    }
                }
            }

            traverse(inflated)
            ScrapedRemoteContent(
                firstText = texts.getOrNull(0).orEmpty(),
                secondText = texts.getOrNull(1).orEmpty(),
                primaryIcon = foundIcon,
                allTexts = texts
            )
        }.getOrDefault(ScrapedRemoteContent())
    }

    private data class ScrapedRemoteContent(
        val firstText: String = "",
        val secondText: String = "",
        val primaryIcon: ImageBitmap? = null,
        val allTexts: List<String> = emptyList()
    )

    internal fun isIncomingCallNotification(
        notification: Notification,
        extras: Bundle,
        packageName: String = ""
    ): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) return true
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        if (template.contains("CallStyle")) return true
        if (extras.containsKey("android.callType")) return true
        if (notification.fullScreenIntent != null && packageName.isNotBlank()) {
            val lowPkg = packageName.trim().lowercase(Locale.ROOT)
            if (lowPkg in DirectCallSessionArbiter.KNOWN_VOIP_PACKAGES) {
                val actions = notification.actions.orEmpty()
                val hasAccept = actions.any { isAcceptAction(it.title?.toString()) }
                val hasDecline = actions.any { isDeclineAction(it.title?.toString()) }
                if (hasAccept && hasDecline) return true
            }
        }
        return false
    }

    internal fun isMissedCallHistoryNotification(
        notificationFlags: Int,
        callType: Int,
        title: String,
        body: String,
        subText: String,
        isDeviceRinging: Boolean,
        isDeviceInActiveCall: Boolean
    ): Boolean {
        val isOngoingFlag = (notificationFlags and (
            Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE
            )) != 0
        if (isOngoingFlag) return false
        if (callType == Notification.CallStyle.CALL_TYPE_INCOMING ||
            callType == Notification.CallStyle.CALL_TYPE_ONGOING ||
            callType == Notification.CallStyle.CALL_TYPE_SCREENING
        ) {
            return false
        }
        val combined = normalizeForOtpSearch("$title $body $subText")
        return POST_CALL_HISTORY_REGEX.containsMatchIn(combined) && !isDeviceRinging
    }

    internal fun isStaticNonLiveCallNotification(
        notificationFlags: Int,
        callType: Int,
        hasExplicitCallControls: Boolean,
        hasFullScreenCall: Boolean,
        showChronometer: Boolean,
        isDeviceRinging: Boolean
    ): Boolean {
        val hasLiveCallFlags = (notificationFlags and (
            Notification.FLAG_ONGOING_EVENT or
                Notification.FLAG_FOREGROUND_SERVICE or
                Notification.FLAG_INSISTENT
            )) != 0
        val isKnownCallStyleType = callType == Notification.CallStyle.CALL_TYPE_INCOMING ||
            callType == Notification.CallStyle.CALL_TYPE_ONGOING ||
            callType == Notification.CallStyle.CALL_TYPE_SCREENING
        return !hasLiveCallFlags &&
            !isKnownCallStyleType &&
            !hasExplicitCallControls &&
            !hasFullScreenCall &&
            !showChronometer &&
            !isDeviceRinging
    }

    internal fun isScreenOrMediaRecordingNotification(
        pkg: String,
        channelId: String?,
        groupKey: String?,
        title: String,
        body: String
    ): Boolean {
        val lowPkg = pkg.lowercase(Locale.ROOT)
        val lowChannel = channelId.orEmpty().lowercase(Locale.ROOT)
        val lowGroup = groupKey.orEmpty().lowercase(Locale.ROOT)
        if (lowPkg.contains("smartcapture") ||
            lowPkg.contains("screenrecorder") ||
            lowPkg.contains("screen_recorder") ||
            lowPkg.contains("voicerecorder") ||
            lowPkg.contains("soundrecorder") ||
            lowPkg.contains("voicenote") ||
            lowChannel.contains("recording_screen") ||
            lowChannel.contains("screen_record") ||
            lowGroup.contains("screen_recorder")
        ) {
            return true
        }
        val normText = normalizeForOtpSearch("$title $body")
        return normText.contains("ekran kaydediliyor") ||
            normText.contains("ekran kaydi") ||
            normText.contains("screen recording") ||
            normText.contains("recording screen")
    }

    private fun isExcludedNonMapPackage(lowPkg: String): Boolean {
        if (lowPkg.isEmpty()) return true
        return EXCLUDED_NON_MAP_PREFIXES.any { prefix ->
            lowPkg == prefix || lowPkg.startsWith("$prefix.")
        }
    }

    internal fun isCandidateNavigationPackage(pkg: String, category: String?): Boolean {
        val lowPkg = pkg.lowercase(Locale.ROOT)
        if (lowPkg in NAVIGATION_PACKAGES) return true
        if (isExcludedNonMapPackage(lowPkg)) return false
        return category == Notification.CATEGORY_NAVIGATION
    }

    internal fun isActiveMapRouteNotification(
        pkg: String,
        category: String?,
        notificationFlags: Int,
        channelId: String? = null,
        groupKey: String? = null,
        title: String = "",
        body: String = "",
        subText: String = "",
        shortCriticalText: String = "",
        actionLabels: List<String?> = emptyList()
    ): Boolean {
        if (isScreenOrMediaRecordingNotification(pkg, channelId, groupKey, title, body)) {
            return false
        }

        // Gerçek aktif navigasyon her zaman ön plan servisi / devam eden (ONGOING) bildirimdir;
        // yorum, mekan önerisi, park yeri veya pasif trafik uyarıları AUTO_CANCEL olup ONGOING değildir.
        val isOngoingSession = (notificationFlags and (
            Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE
            )) != 0
        if (!isOngoingSession) return false

        val lowPkg = pkg.lowercase(Locale.ROOT)
        val isKnownMapApp = lowPkg in NAVIGATION_PACKAGES
        if (!isKnownMapApp) {
            if (isExcludedNonMapPackage(lowPkg)) return false
            if (category != Notification.CATEGORY_NAVIGATION) return false
        }

        val rawCombined = "$title $body $subText $shortCriticalText"
        val normCombined = normalizeForOtpSearch(rawCombined)

        // Harita uygulamalarının aktif rota dışındaki ONGOING bildirimlerini (çevrimdışı harita indirme,
        // canlı konum paylaşımı, boşta arka plan servisi) kesin olarak ele:
        if (NON_ROUTE_MAP_NOISE_REGEX.containsMatchIn(normCombined)) {
            return false
        }

        val hasDistance = DISTANCE_REGEX.containsMatchIn(rawCombined)
        val hasManeuverKeyword = ROUTE_MANEUVER_REGEX.containsMatchIn(normCombined)
        val hasDurationAndArrival = DURATION_REGEX.containsMatchIn(rawCombined) &&
            CLOCK_TIME_REGEX.containsMatchIn(rawCombined)
        val hasExitNavigationAction = actionLabels.any { isExitNavigationAction(it) }

        return if (isKnownMapApp || MAP_PACKAGE_HINT_REGEX.containsMatchIn(lowPkg)) {
            hasDistance || hasManeuverKeyword || hasDurationAndArrival || hasExitNavigationAction
        } else {
            // Bilinmeyen üçüncü parti bir paket CATEGORY_NAVIGATION kullanıyorsa hem fiziksel mesafe
            // hem de açık yönlendirme/manevra ifadesi zorunludur:
            hasDistance && hasManeuverKeyword
        }
    }

    private fun isExitNavigationAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("navigasyondan cik") ||
            l.contains("navigasyonu kapat") ||
            l.contains("navigasyonu durdur") ||
            l.contains("rotayi bitir") ||
            l.contains("yol tarifini kapat") ||
            l.contains("exit navigation") ||
            l.contains("stop navigation") ||
            l.contains("cancel navigation")
    }

    private fun isDeliveryOrProgressNotification(
        pkg: String,
        notification: Notification,
        extras: Bundle,
        title: String,
        body: String
    ): Boolean {
        if (pkg in DELIVERY_PACKAGES) return true
        if (extras.containsKey(KEY_PROGRESS_SEGMENTS) || extras.containsKey(KEY_PROGRESS_POINTS)) return true
        if (notification.category == Notification.CATEGORY_PROGRESS) {
            val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            if (max > 0 && !indeterminate) return true
        }
        val combined = "$title $body".lowercase(TURKISH_LOCALE)
        return DELIVERY_TRIGGER_KEYWORDS.any { combined.contains(it) }
    }

    @Suppress("DEPRECATION")
    private fun resolveProgressTrackerIcon(extras: Bundle): Icon? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(KEY_PROGRESS_TRACKER_ICON, Icon::class.java)
        } else {
            extras.getParcelable(KEY_PROGRESS_TRACKER_ICON) as? Icon
        }
    }

    @Suppress("DEPRECATION")
    private fun extractLatestMessagingText(extras: Bundle): String {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messages.isNullOrEmpty()) {
            val sb = StringBuilder()
            for (i in messages.indices.reversed()) {
                val bundle = messages[i] as? Bundle ?: continue
                val msgText = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (msgText.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(msgText)
                    break
                }
            }
            if (sb.isNotEmpty()) return sb.toString()
        }
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!textLines.isNullOrEmpty()) {
            return textLines.lastOrNull()?.toString()?.trim().orEmpty()
        }
        return ""
    }

    @Suppress("DEPRECATION")
    private fun extractPreviousMessagingText(extras: Bundle): String {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (messages == null || messages.size < 2) return ""
        var seenLatestNonEmpty = false
        for (i in messages.indices.reversed()) {
            val bundle = messages[i] as? Bundle ?: continue
            val msgText = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
            if (msgText.isNotEmpty()) {
                if (!seenLatestNonEmpty) {
                    seenLatestNonEmpty = true
                } else {
                    return msgText
                }
            }
        }
        return ""
    }

    internal fun extractSplitBubbleOtp(previousMessage: String, latestMessage: String): String? {
        if (previousMessage.isBlank() || latestMessage.isBlank()) return null
        if (!OTP_CANDIDATE_REGEX.containsMatchIn(latestMessage)) return null
        val normPrev = normalizeForOtpSearch(previousMessage)
        if (!OTP_KEYWORD_REGEX.containsMatchIn(normPrev)) return null
        if (OTP_NEGATIVE_CONTEXT_REGEX.containsMatchIn(normPrev) &&
            !OTP_STRONG_AUTH_REGEX.containsMatchIn(normPrev)
        ) {
            return null
        }
        return findBestOtpCandidateInText(latestMessage, hasExternalKeywordContext = true)
    }

    private data class ExtractedPersonInfo(
        val name: String = "",
        val icon: Icon? = null
    )

    @Suppress("DEPRECATION")
    private fun resolveCallAvatarBitmap(
        context: Context,
        pkg: String,
        notification: Notification,
        extras: Bundle,
        callPerson: Person?
    ): ImageBitmap? {
        val candidateIcons = ArrayList<Icon>(4)
        callPerson?.icon?.let { candidateIcons.add(it) }
        extractPeopleListSenderInfo(extras, selfDisplayName = "", appLabel = "").icon?.let {
            candidateIcons.add(it)
        }
        extractLatestMessagingSenderInfo(extras, selfDisplayName = "", appLabel = "").icon?.let {
            candidateIcons.add(it)
        }
        notification.getLargeIcon()?.let { candidateIcons.add(it) }

        for (icon in candidateIcons) {
            iconCache.getOrLoad(context, pkg, icon)?.let { return it }
        }

        val bigLargeIconObj = resolveExtraIcon(extras, Notification.EXTRA_LARGE_ICON_BIG)
        if (bigLargeIconObj != null) {
            iconCache.getOrLoad(context, pkg, bigLargeIconObj)?.let { return it }
        }
        val bigLargeBitmap = resolveExtraBitmap(extras, Notification.EXTRA_LARGE_ICON_BIG)
        if (bigLargeBitmap != null) {
            iconCache.getOrLoadFromBitmap(pkg, bigLargeBitmap)?.let { return it }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun resolveExtraIcon(extras: Bundle, key: String): Icon? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(key, Icon::class.java)
            } else {
                extras.getParcelable(key) as? Icon
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun resolveExtraBitmap(extras: Bundle, key: String): Bitmap? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(key, Bitmap::class.java)
            } else {
                extras.getParcelable(key) as? Bitmap
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun resolveMessagingSelfName(extras: Bundle): String {
        val messagingPerson = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
            } else {
                extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON) as? Person
            }
        }.getOrNull()
        val personName = messagingPerson?.name?.toString()?.trim().orEmpty()
        if (personName.isNotEmpty()) return personName
        return extras.getCharSequence("android.selfDisplayName")?.toString()?.trim().orEmpty()
    }

    @Suppress("DEPRECATION")
    private fun extractLatestMessagingSenderInfo(
        extras: Bundle,
        selfDisplayName: String,
        appLabel: String
    ): ExtractedPersonInfo {
        val arrays = listOfNotNull(
            extras.getParcelableArray(Notification.EXTRA_MESSAGES),
            extras.getParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES)
        )
        for (messages in arrays) {
            for (i in messages.indices.reversed()) {
                val bundle = messages[i] as? Bundle ?: continue
                val senderPerson = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        bundle.getParcelable("sender_person", Person::class.java)
                            ?: bundle.getParcelable("person", Person::class.java)
                    } else {
                        (bundle.getParcelable("sender_person") as? Person)
                            ?: (bundle.getParcelable("person") as? Person)
                    }
                }.getOrNull()
                val personName = senderPerson?.name?.toString()?.trim().orEmpty()
                if (personName.isNotEmpty() &&
                    !personName.equals(selfDisplayName, ignoreCase = true) &&
                    !isGenericMessagingHeader(personName, appLabel)
                ) {
                    return ExtractedPersonInfo(name = personName, icon = senderPerson?.icon)
                }

                val senderText = bundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
                if (senderText.isNotEmpty() &&
                    !senderText.equals(selfDisplayName, ignoreCase = true) &&
                    !isGenericMessagingHeader(senderText, appLabel)
                ) {
                    return ExtractedPersonInfo(name = senderText, icon = senderPerson?.icon)
                }
            }
        }
        return ExtractedPersonInfo()
    }

    @Suppress("DEPRECATION")
    private fun extractPeopleListSenderInfo(
        extras: Bundle,
        selfDisplayName: String,
        appLabel: String
    ): ExtractedPersonInfo {
        val people = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
            } else {
                extras.getParcelableArrayList<Person>(Notification.EXTRA_PEOPLE_LIST)
            }
        }.getOrNull().orEmpty()
        for (person in people) {
            val name = person?.name?.toString()?.trim().orEmpty()
            if (name.isNotEmpty() &&
                !name.equals(selfDisplayName, ignoreCase = true) &&
                !isGenericMessagingHeader(name, appLabel)
            ) {
                return ExtractedPersonInfo(name = name, icon = person?.icon)
            }
        }
        val firstIcon = people.firstOrNull { it?.icon != null }?.icon
        return ExtractedPersonInfo(icon = firstIcon)
    }

    private fun extractInboxOrTickerSender(
        extras: Bundle,
        tickerText: String,
        appLabel: String
    ): String {
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!textLines.isNullOrEmpty()) {
            val latestLine = textLines.lastOrNull()
            if (latestLine is Spanned) {
                val spans = latestLine.getSpans(0, latestLine.length, StyleSpan::class.java)
                val boldSpan = spans.firstOrNull { span ->
                    (span.style and Typeface.BOLD) != 0 &&
                        latestLine.getSpanStart(span) == 0 &&
                        latestLine.getSpanEnd(span) in 2..36
                }
                if (boldSpan != null) {
                    val candidate = latestLine.subSequence(0, latestLine.getSpanEnd(boldSpan))
                        .toString()
                        .trim()
                        .trimEnd(':')
                        .trim()
                    if (isUsableSenderPrefix(candidate, appLabel)) {
                        return candidate
                    }
                }
            }
            val lineStr = latestLine?.toString()?.trim().orEmpty()
            extractColonSenderPrefix(lineStr, appLabel)?.let { return it }
        }
        if (tickerText.isNotEmpty()) {
            extractColonSenderPrefix(tickerText, appLabel)?.let { return it }
        }
        return ""
    }

    private fun extractColonSenderPrefix(line: String, appLabel: String): String? {
        val candidate = COLON_SENDER_LINE_REGEX.find(line)?.groupValues?.getOrNull(1)?.trim() ?: return null
        return candidate.takeIf { isUsableSenderPrefix(it, appLabel) }
    }

    private fun isUsableSenderPrefix(candidate: String, appLabel: String): Boolean {
        if (candidate.length !in 2..36) return false
        if (isGenericMessagingHeader(candidate, appLabel)) return false
        val norm = normalizeAsciiTr(candidate)
        return norm !in NON_SENDER_LINE_PREFIXES &&
            !norm.contains("kod") &&
            !norm.contains("sifre") &&
            !norm.contains("code") &&
            !norm.contains("otp") &&
            !norm.contains("dogrulama")
    }

    internal fun resolveMessageSenderLabel(
        title: String,
        conversationTitle: String = "",
        messagingSender: String = "",
        subText: String = "",
        appLabel: String = "",
        bigTitle: String = "",
        hiddenConversationTitle: String = "",
        peopleSender: String = "",
        inboxOrTickerSender: String = "",
        bodyBrand: String = ""
    ): String {
        val cleanTitle = title.trim()
        val cleanSender = messagingSender.trim()
        val cleanPeople = peopleSender.trim()
        val cleanConv = conversationTitle.trim()
        val cleanBigTitle = bigTitle.trim()
        val cleanHiddenConv = hiddenConversationTitle.trim()
        val cleanInboxOrTicker = inboxOrTickerSender.trim()
        val cleanBodyBrand = bodyBrand.trim()
        val cleanSub = subText.trim()

        val isShortNumericTitle = cleanTitle.isNotEmpty() &&
            !cleanTitle.any { it.isLetter() } &&
            cleanTitle.length <= 6

        val candidates = if (isShortNumericTitle && cleanBodyBrand.isNotEmpty()) {
            listOf(
                cleanSender,
                cleanPeople,
                cleanConv,
                cleanHiddenConv,
                cleanBigTitle,
                cleanInboxOrTicker,
                cleanBodyBrand,
                cleanTitle,
                cleanSub
            )
        } else {
            listOf(
                if (cleanTitle.isNotEmpty() && !isGenericMessagingHeader(cleanTitle, appLabel)) cleanTitle else "",
                cleanSender,
                cleanPeople,
                cleanBigTitle,
                cleanConv,
                cleanHiddenConv,
                cleanInboxOrTicker,
                cleanBodyBrand,
                cleanSub
            )
        }

        for (candidate in candidates) {
            if (candidate.isNotEmpty() && !isGenericMessagingHeader(candidate, appLabel)) {
                return candidate
            }
        }

        if (appLabel.isNotBlank() && !isGenericMessagingAppLabel(appLabel)) {
            return appLabel.trim()
        }
        return "SMS"
    }

    internal fun isGenericMessagingHeader(header: String, appLabel: String = ""): Boolean =
        Companion.isGenericMessagingHeader(header, appLabel)

    /**
     * Türkçe ve İngilizce bildirim/SMS metinlerinden ("verification", "code", "parola",
     * "şifre", "otp", "kod", "sifre" anahtar kelimeleri temelinde) tarih, para tutarı,
     * kart son 4 hanesi ve SMS operatör kodlarını (B002 vb.) eleyerek gerçek OTP kodunu ayıklar.
     */
    internal fun extractOtpCodeIfPresent(title: String, body: String): String? {
        val combinedRaw = if (body.isNotBlank()) "$title $body" else title
        if (combinedRaw.isBlank()) return null

        val normalizedCombined = normalizeForOtpSearch(combinedRaw)

        // 1. Anahtar kelime kontrolü ("verification", "code", "parola", "şifre", "otp", "kod", "sifre" + çekimleri)
        val keywordMatches = OTP_KEYWORD_REGEX.findAll(normalizedCombined).toList()
        if (keywordMatches.isEmpty()) return null

        // 2. İndirim/kupon/promosyon/kargo/hata kodu gibi sahte pozitifleri ele (güçlü doğrulama ifadesi yoksa)
        val hasFalsePositiveContext = OTP_NEGATIVE_CONTEXT_REGEX.containsMatchIn(normalizedCombined)
        val hasStrongAuthContext = OTP_STRONG_AUTH_REGEX.containsMatchIn(normalizedCombined)
        if (hasFalsePositiveContext && !hasStrongAuthContext) return null

        // 3. Önce mesaj gövdesinde (body) aday ara (title içindeki "3340" gibi 4 haneli SMS başlıklarını seçmemek için)
        val searchSource = if (body.isNotBlank()) body else title
        return findBestOtpCandidateInText(searchSource)
            ?: if (body.isNotBlank() && title.length > 8) findBestOtpCandidateInText(title) else null
    }

    private fun findBestOtpCandidateInText(
        sourceText: String,
        hasExternalKeywordContext: Boolean = false
    ): String? {
        val normalizedSource = normalizeForOtpSearch(sourceText)
        val keywordPositions = OTP_KEYWORD_REGEX.findAll(normalizedSource)
            .map { it.range }
            .toList()

        // Tarih, saat ve ondalıklı tutar aralıklarını önceden işaretle
        val excludedRanges = ArrayList<IntRange>(6)
        DATE_PATTERN_REGEX.findAll(normalizedSource).forEach { excludedRanges.add(it.range) }
        DECIMAL_AMOUNT_REGEX.findAll(normalizedSource).forEach { excludedRanges.add(it.range) }
        CLOCK_TIME_REGEX.findAll(normalizedSource).forEach { excludedRanges.add(it.range) }

        var bestCode: String? = null
        var bestScore = Int.MIN_VALUE

        for (match in OTP_CANDIDATE_REGEX.findAll(sourceText)) {
            val range = match.range
            if (excludedRanges.any { range.first <= it.last && it.first <= range.last }) {
                continue
            }

            // G-591024, 482-910, 482 910 veya 482910 formatından yalnızca rakamları çıkar
            val cleanDigits = match.value.filter { it.isDigit() }
            if (cleanDigits.length !in 4..8) continue

            // Çağrı merkezi numaralarını (444xxxx, 0850xxxx) kesin olarak ele
            if (CALL_CENTER_NUMBER_REGEX.matches(cleanDigits)) {
                continue
            }

            // Operatör B-kodu (B001, B002, B016, M001) kontrolü
            val prefixStart = (range.first - 2).coerceAtLeast(0)
            val immediatePrefix = normalizedSource.substring(prefixStart, range.first)
            if (OPERATOR_CODE_PREFIX_REGEX.containsMatchIn(immediatePrefix + cleanDigits)) {
                continue
            }

            val windowBeforeStart = (range.first - 24).coerceAtLeast(0)
            val contextBefore = normalizedSource.substring(windowBeforeStart, range.first)
            val afterIdx = (range.last + 1).coerceAtMost(normalizedSource.length)
            val windowAfterEnd = (afterIdx + 24).coerceAtMost(normalizedSource.length)
            val contextAfter = normalizedSource.substring(afterIdx, windowAfterEnd)

            // Boşluklu 3+3 eşleşmesi aslında telefon numarasının parçasıysa (ör. "532 123 45 67") ele
            if (match.value.contains(' ') && PHONE_CONTINUATION_AFTER_REGEX.containsMatchIn(contextAfter)) {
                continue
            }

            // Yıl ifadelerini ("2026 yılı", "2026'da") ele
            if (cleanDigits.length == 4 && cleanDigits.startsWith("20") &&
                YEAR_CONTEXT_AFTER_REGEX.containsMatchIn(contextAfter)
            ) {
                continue
            }

            // Para birimi (TL, TRY, USD, EUR, ₺, $, €) ile biten veya başlayan tutarları kesin olarak ele
            if (CURRENCY_AFTER_REGEX.containsMatchIn(contextAfter) ||
                CURRENCY_BEFORE_REGEX.containsMatchIn(contextBefore)
            ) {
                continue
            }

            var score = when (cleanDigits.length) {
                6 -> 32
                5 -> 22
                4 -> 14
                else -> 12
            }

            // Tireli, boşluklu (3+3) veya G- ön ekli gerçek OTP formatlarına ekstra puan
            if (match.value.startsWith("G-", ignoreCase = true) ||
                match.value.contains('-') ||
                match.value.contains(' ')
            ) {
                score += 25
            }

            // Kart son 4 hanesi veya sipariş/takip numarası cezası
            if (CARD_OR_ORDER_CONTEXT_BEFORE_REGEX.containsMatchIn(contextBefore) ||
                CARD_OR_ORDER_CONTEXT_AFTER_REGEX.containsMatchIn(contextAfter)
            ) {
                score -= 55
            }

            if (hasExternalKeywordContext && keywordPositions.isEmpty()) {
                score += 35
            }

            // Anahtar kelimelere yakınlık puanı
            for (kwRange in keywordPositions) {
                val distAfterKeyword = range.first - kwRange.last
                val distBeforeKeyword = kwRange.first - range.last
                when {
                    distAfterKeyword in 0..32 -> score += 50
                    distBeforeKeyword in 0..24 -> score += 42
                    distAfterKeyword in 33..72 -> score += 20
                }
            }

            if (score > bestScore && score > 0) {
                bestScore = score
                bestCode = cleanDigits
            }
        }

        return bestCode
    }

    internal fun normalizeForOtpSearch(input: String): String = normalizeAsciiTr(input)

    @Suppress("DEPRECATION")
    private fun resolveCallPerson(extras: Bundle): Person? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)
        } else {
            extras.getParcelable(Notification.EXTRA_CALL_PERSON) as? Person
        }
    }

    @Suppress("DEPRECATION")
    private fun resolvePendingIntentExtra(extras: Bundle, key: String): PendingIntent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(key, PendingIntent::class.java)
        } else {
            extras.getParcelable(key) as? PendingIntent
        }
    }

    @Suppress("DEPRECATION")
    internal fun isSystemCallRinging(context: Context): Boolean {
        val telephonyRinging = runCatching {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            tm?.callState == TelephonyManager.CALL_STATE_RINGING
        }.getOrDefault(false)
        if (telephonyRinging) return true

        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.mode == AudioManager.MODE_RINGTONE
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    internal fun isSystemCallOffHook(context: Context): Boolean {
        val telephonyState = runCatching {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            when (tm?.callState) {
                TelephonyManager.CALL_STATE_RINGING -> false
                TelephonyManager.CALL_STATE_OFFHOOK -> true
                else -> null
            }
        }.getOrNull()
        if (telephonyState != null) return telephonyState

        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            when (am?.mode) {
                AudioManager.MODE_RINGTONE -> false
                AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> true
                else -> false
            }
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    internal fun isSystemCellularCallOffHook(context: Context): Boolean {
        return runCatching {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            tm?.callState == TelephonyManager.CALL_STATE_OFFHOOK
        }.getOrDefault(false)
    }

    internal fun inferIsOngoingCall(
        callType: Int,
        hasExplicitAnswer: Boolean,
        showChronometer: Boolean,
        body: String,
        subText: String,
        title: String = "",
        isDeviceInActiveCall: Boolean = true,
        isDeviceRinging: Boolean = false
    ): Boolean {
        if (isDeviceRinging) {
            return false
        }
        if (callType == Notification.CallStyle.CALL_TYPE_INCOMING ||
            callType == Notification.CallStyle.CALL_TYPE_SCREENING
        ) {
            return false
        }
        if (hasExplicitAnswer) {
            return false
        }
        val combined = normalizeForOtpSearch("$title $body $subText")
        val hasExplicitIncomingKeyword = combined.contains("gelen arama") ||
            combined.contains("gelen cagri") ||
            combined.contains("arama bekliyor") ||
            combined.contains("bekleyen arama") ||
            combined.contains("bekleyen cagri") ||
            combined.contains("cagri bekliyor") ||
            combined.contains("incoming call") ||
            combined.contains("call waiting") ||
            combined == "incoming"
        if (hasExplicitIncomingKeyword) {
            return false
        }
        if (callType == Notification.CallStyle.CALL_TYPE_ONGOING) {
            return true
        }
        if (!isDeviceInActiveCall) {
            return false
        }
        if (showChronometer) {
            return true
        }
        return combined.contains("devam eden") ||
            combined.contains("ongoing") ||
            combined.contains("aktif gorusme") ||
            combined.contains("gorusme suruyor") ||
            combined.contains("araniyor") ||
            combined.contains("ariyor") ||
            combined.contains("caliyor") ||
            combined.contains("baglaniyor") ||
            combined.contains("dialing") ||
            combined.contains("calling") ||
            combined.contains("connecting")
    }

    internal fun isOutgoingDialingCall(
        callType: Int,
        hasExplicitAnswer: Boolean,
        showChronometer: Boolean,
        body: String,
        subText: String,
        title: String = "",
        isDeviceRinging: Boolean = false
    ): Boolean {
        if (isDeviceRinging || hasExplicitAnswer || callType == Notification.CallStyle.CALL_TYPE_INCOMING ||
            callType == Notification.CallStyle.CALL_TYPE_SCREENING
        ) {
            return false
        }
        val combined = normalizeForOtpSearch("$title $body $subText")
        if (combined.contains("devam eden") ||
            combined.contains("ongoing") ||
            combined.contains("aktif gorusme") ||
            combined.contains("gorusme suruyor") ||
            CLOCK_TIME_REGEX.matches(body.trim())
        ) {
            return false
        }
        val hasDialingKeyword = combined.contains("araniyor") ||
            combined.contains("ariyor") ||
            combined.contains("caliyor") ||
            combined.contains("baglaniyor") ||
            combined.contains("dialing") ||
            combined.contains("calling") ||
            combined.contains("connecting") ||
            combined.contains("ringing") ||
            combined.contains("bekliyor")
        return !showChronometer || hasDialingKeyword
    }

    internal fun resolveCallStatusText(
        isOngoing: Boolean,
        body: String,
        subText: String
    ): String {
        val cleanBody = body.trim()
        val cleanSub = subText.trim()
        return if (isOngoing) {
            when {
                cleanBody.isNotBlank() && !CLOCK_TIME_REGEX.matches(cleanBody) -> cleanBody
                cleanSub.isNotBlank() && !CLOCK_TIME_REGEX.matches(cleanSub) -> cleanSub
                else -> "Görüşme Aktif"
            }
        } else {
            when {
                cleanBody.isNotBlank() && !CLOCK_TIME_REGEX.matches(cleanBody) -> cleanBody
                cleanSub.isNotBlank() && !CLOCK_TIME_REGEX.matches(cleanSub) -> cleanSub
                else -> "Gelen Arama • Çalıyor..."
            }
        }
    }

    internal fun isAcceptAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("yanitla") || l.contains("kabul") || l.contains("cevapla") ||
            l.contains("answer") || l.contains("accept") || l.contains("katil") ||
            l.contains("join") || l == "ac"
    }

    internal fun isDeclineAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("reddet") || l.contains("kapat") || l.contains("sonlandir") ||
            l.contains("bitir") || l.contains("decline") || l.contains("reject") ||
            l.contains("dismiss") || l.contains("hang up") || l.contains("hangup") ||
            l.contains("end") || l.contains("ayril") || l.contains("leave")
    }

    internal fun isReplyAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("mesaj") || l.contains("sms") || l.contains("reply") || l.contains("message")
    }

    internal fun isCallbackOrNonLiveAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label).trim()
        return l == "ara" ||
            l == "call" ||
            l.contains("geri ara") ||
            l.contains("tekrar ara") ||
            l.contains("call back") ||
            l.contains("callback") ||
            l.contains("redial")
    }

    internal fun isSpeakerAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("hoparlor") ||
            l.contains("speaker") ||
            l.contains("ses cikisi") ||
            l.contains("audio") ||
            l.contains("earpiece") ||
            l.contains("ahize") ||
            l.contains("handset") ||
            l.contains("telefon") ||
            l.contains("phone") ||
            l.contains("bluetooth") ||
            l.contains("kulaklik") ||
            l.contains("loudspeaker") ||
            label.contains("مكبر")
    }

    internal fun isMuteAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("sessiz") ||
            l.contains("mute") ||
            l.contains("mikrofon") ||
            l.contains("mic") ||
            l.contains("sustur")
    }

    internal fun isHoldAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("beklet") ||
            l.contains("hold") ||
            l.contains("devam") ||
            l.contains("resume")
    }

    internal fun resolveCallSpeakerActionIndex(
        actionLabels: List<String?>,
        isOngoing: Boolean
    ): Int {
        val explicitIdx = actionLabels.indexOfFirst { label ->
            if (isOngoing) {
                isSpeakerAction(label) && !isDeclineAction(label) && !isMuteAction(label)
            } else {
                if (label.isNullOrBlank()) {
                    false
                } else {
                    val l = normalizeForOtpSearch(label)
                    l.contains("hoparlor") ||
                        l.contains("speaker") ||
                        l.contains("loudspeaker") ||
                        l.contains("ses cikisi") ||
                        label.contains("مكبر")
                }
            }
        }
        if (explicitIdx >= 0) return explicitIdx

        // Aktif görüşmede ses rotası aksiyonunda bağlı Bluetooth kulaklığın adı ("Galaxy Buds3 Pro" vb.)
        // yazıyorsa Sonlandır / Sessiz / Beklet / Yanıtla / Mesaj dışındaki aksiyonu seç:
        if (isOngoing && actionLabels.size >= 2) {
            return actionLabels.indexOfFirst { label ->
                !label.isNullOrBlank() &&
                    !isDeclineAction(label) &&
                    !isMuteAction(label) &&
                    !isHoldAction(label) &&
                    !isAcceptAction(label) &&
                    !isReplyAction(label)
            }
        }
        return -1
    }

    internal fun isRemoteSpeakerViewCandidate(
        idEntryName: String?,
        contentDescription: String?
    ): Boolean {
        val normId = normalizeForOtpSearch(idEntryName.orEmpty())
        val normDesc = normalizeForOtpSearch(contentDescription.orEmpty())
        val combined = "$normId $normDesc"
        if (combined.isBlank()) return false

        val isNegativeButton = combined.contains("end") ||
            combined.contains("disconnect") ||
            combined.contains("decline") ||
            combined.contains("reject") ||
            combined.contains("hangup") ||
            combined.contains("hang_up") ||
            combined.contains("sonlandir") ||
            (combined.contains("kapat") && (
                combined.contains("mikrofon") ||
                    combined.contains("cagri") ||
                    combined.contains("arama")
                )) ||
            combined.contains("mute") ||
            combined.contains("sessiz") ||
            combined.contains("mikrofon") ||
            combined.contains("record") ||
            combined.contains("kayit") ||
            combined.contains("keypad") ||
            combined.contains("dialpad") ||
            combined.contains("hold") ||
            combined.contains("beklet") ||
            combined.contains("video")
        if (isNegativeButton) return false

        val hasSpeakerId = normId.contains("speaker") ||
            normId.contains("audio_btn") ||
            normId.contains("audio_button") ||
            normId.contains("audio_route") ||
            normId.contains("route_btn") ||
            normId.contains("loud")
        val hasSpeakerDesc = !contentDescription.isNullOrBlank() && isSpeakerAction(contentDescription)
        return hasSpeakerId || hasSpeakerDesc
    }

    private fun resolveAppLabel(context: Context, packageName: String): String {
        if (packageName.isEmpty()) return "Sistem"
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(packageName.substringAfterLast('.'))
    }

    companion object {
        // Android 15 / 16 (API 35-36) Sistem ProgressStyle & Critical Text Bundle Anahtarları
        const val KEY_PROGRESS_SEGMENTS = "android.progressSegments"
        const val KEY_PROGRESS_POINTS = "android.progressPoints"
        const val KEY_PROGRESS_TRACKER_ICON = "android.progressTrackerIcon"
        const val KEY_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
        const val KEY_HIDDEN_CONVERSATION_TITLE = "android.hiddenConversationTitle"

        private val COLON_SENDER_LINE_REGEX = Regex("""^([^:\n]{2,36}):\s+.+""")
        private val GENERIC_MESSAGE_COUNT_REGEX = Regex(
            """^(?:\d+\s+(?:yeni\s+|okunmamis\s+|new\s+|unread\s+)?(?:mesaj\w*|messages?)|(?:mesaj\w*|messages?)\s*\(\d+\))$"""
        )
        private val GENERIC_MESSAGING_HEADERS = setOf(
            "mesaj", "mesajlar", "messages", "google messages", "google mesajlar",
            "samsung messages", "samsung mesajlar", "android messages",
            "xiaomi messages", "mi mesajlar", "yeni mesaj", "yeni mesajlar",
            "new message", "new messages", "sms", "mms", "rcs", "chat", "sohbet",
            "bildirim", "bildirimler", "notification", "notifications",
            "sim 1", "sim 2", "sim1", "sim2", "sistem"
        )
        private val GENERIC_MESSAGING_APP_LABELS = setOf(
            "mesaj", "mesajlar", "messages", "google messages", "google mesajlar",
            "samsung messages", "samsung mesajlar", "android messages",
            "xiaomi messages", "mi mesajlar", "sms", "mms", "sistem"
        )
        private val NON_SENDER_LINE_PREFIXES = setOf(
            "not", "note", "bilgi", "info", "uyari", "warning", "dikkat", "hatirlatma"
        )

        internal fun normalizeAsciiTr(input: String): String {
            val sb = StringBuilder(input.length)
            for (ch in input) {
                when (ch) {
                    '\u0307' -> continue
                    'İ', 'I', 'ı', 'i' -> sb.append('i')
                    'Ş', 'ş' -> sb.append('s')
                    'Ğ', 'ğ' -> sb.append('g')
                    'Ü', 'ü' -> sb.append('u')
                    'Ö', 'ö' -> sb.append('o')
                    'Ç', 'ç' -> sb.append('c')
                    in 'A'..'Z' -> sb.append(ch + 32)
                    else -> sb.append(ch.lowercaseChar())
                }
            }
            return sb.toString()
        }

        internal fun isGenericMessagingAppLabel(appLabel: String): Boolean {
            val norm = normalizeAsciiTr(appLabel.trim())
            return norm.isEmpty() || norm in GENERIC_MESSAGING_APP_LABELS
        }

        internal fun isGenericMessagingHeader(header: String, appLabel: String = ""): Boolean {
            val norm = normalizeAsciiTr(header.trim())
            if (norm.isEmpty()) return true
            if (appLabel.isNotBlank() && norm == normalizeAsciiTr(appLabel.trim())) return true
            if (norm in GENERIC_MESSAGING_HEADERS) return true
            if (GENERIC_MESSAGE_COUNT_REGEX.matches(norm)) return true
            return norm.startsWith("dogrulama kodu") ||
                norm.startsWith("onay kodu") ||
                norm == "verification code" ||
                norm == "tek kullanimlik sifre" ||
                norm == "security code"
        }

        private val TURKISH_LOCALE = Locale.forLanguageTag("tr-TR")

        private val POST_CALL_HISTORY_REGEX = Regex(
            """\b(?:(?:cevapsiz|yanitsiz|kacirilan)(?:\s+\w+){0,3}\s+(?:arama\w*|cagri\w*)|missed(?:\s+\w+){0,3}\s+calls?|(?:arama|cagri|gorusme|toplanti)\s+(?:sonlandi\w*|sona\s+erdi|bitti|kapandi|reddedildi|iptal\s+edildi)|call\s+(?:ended|disconnected|declined|cancelled|canceled|completed|terminated|failed)|baska\s+(?:bir\s+)?cihazda\s+yanitlandi|answered\s+(?:on\s+another\s+device|elsewhere)|sesli\s+mesaj|voicemail)\b"""
        )

        // Ön-derlenmiş (Pre-compiled) Regex Desenleri — Sıfır çalışma zamanı derleme maliyeti
        private val DISTANCE_REGEX = Regex(
            """\b(\d+(?:[.,]\d+)?\s*(?:km|m|ft|mi))\b""",
            RegexOption.IGNORE_CASE
        )
        private val DURATION_REGEX = Regex(
            """\b(\d+\s*(?:sa\.?|saat|hr|h)(?:\s*\d+\s*(?:dk\.?|dakika|min|m))?|\d+\s*(?:dk\.?|dakika|min|sa\.?|saat|hr))\b""",
            RegexOption.IGNORE_CASE
        )
        private val CLOCK_TIME_REGEX = Regex("""\b([01]?\d|2[0-3]):[0-5]\d\b""")

        // Türkçe ve İngilizce OTP / 3D Secure / PIN / Tek Kullanımlık Şifre anahtar kelimeleri
        // (kodunuzu, tek kullanımlık, giriş anahtarınız, PIN, one-time password, 2FA dahil):
        private val OTP_KEYWORD_REGEX = Regex(
            """\b(?:verification|verify|code(?:s)?|passcode\w*|password\w*|pin\b|one[\s-]?time|2fa|auth(?:enticator|entication)?|parola\w*|sifre\w*|otp|kod\w*|dogrulama\w*|onay(?:\s+(?:kod\w*|sifre\w*|numara\w*|parola\w*)|lama\w*|\b)|guvenlik\s+(?:kod\w*|anahtar\w*|numara\w*)|tek\s+kullanim\w*|3d\s*secure|(?:giris|oturum)\s+anahtar\w*)\b"""
        )
        private val OTP_STRONG_AUTH_REGEX = Regex(
            """\b(?:verification|otp|passcode|one[\s-]?time|dogrulama|tek\s+kullanim\w*|3d\s*secure|giris|login|iki\s+asamali|2fa|pin\b)\b"""
        )
        private val OTP_NEGATIVE_CONTEXT_REGEX = Regex(
            """\b(?:indirim\s+kod\w*|promosyon\s+kod\w*|kupon\s+kod\w*|kampanya\s+kod\w*|hata\s+kod\w*|error\s+code|posta\s+kod\w*|zip\s*code|barkod|takip\s+numara\w*|kargo\s+takip)\b"""
        )
        private val OTP_CANDIDATE_REGEX = Regex(
            """\b(?:[Gg]-\d{4,8}|\d{3}[-\s]\d{3}|\d{4}[-\s]\d{4}|\d{4,8})\b"""
        )
        private val CALL_CENTER_NUMBER_REGEX = Regex("""^(?:444\d{4}|0?850\d+)$""")
        private val PHONE_CONTINUATION_AFTER_REGEX = Regex("""^\s+\d{2,4}\b""")
        private val YEAR_CONTEXT_AFTER_REGEX = Regex("""^\s*(?:yil\w*|sene\w*|sezon\w*)""")
        private val DATE_PATTERN_REGEX = Regex(
            """\b(?:\d{1,2}[./-]\d{1,2}[./-]\d{2,4}|\d{4}[./-]\d{1,2}[./-]\d{1,2})\b"""
        )
        private val DECIMAL_AMOUNT_REGEX = Regex(
            """\b\d{1,3}(?:[.,]\d{3})+[.,]\d{2}\b|\b\d+[.,]\d{2}\b"""
        )
        private val OPERATOR_CODE_PREFIX_REGEX = Regex("""^[bm]0\d{2,3}$""")
        private val CURRENCY_AFTER_REGEX = Regex(
            """^\s*(?:tl|try|usd|eur|gbp|lira|kurus|kr\b|₺|\$|€)"""
        )
        private val CURRENCY_BEFORE_REGEX = Regex(
            """(?:₺|\$|€|tl|usd|eur)\s*$"""
        )
        private val CARD_OR_ORDER_CONTEXT_BEFORE_REGEX = Regex(
            """\b(?:sonu|kart\w*|hesap\w*|siparis\s*no\w*|takip\s*no\w*)\s*[:.]?\s*$"""
        )
        private val CARD_OR_ORDER_CONTEXT_AFTER_REGEX = Regex(
            """^\s*(?:ile\s+biten|no['’]?lu|nolu|numarali)"""
        )

        internal val NAVIGATION_PACKAGES = setOf(
            "com.google.android.apps.maps",
            "com.google.android.apps.mapslite",
            "com.waze",
            "ru.yandex.yandexnavi",
            "ru.yandex.yandexmaps",
            "com.here.app.maps",
            "com.huawei.maps.app",
            "app.organicmaps",
            "net.osmand",
            "net.osmand.plus",
            "com.sygic.aura",
            "com.tomtom.gplay.navapp",
            "com.tomtom.amigo",
            "com.mapfactor.navigator",
            "com.basarsoft.yolbil",
            "tr.gov.kgm.yolbil"
        )

        private val EXCLUDED_NON_MAP_PREFIXES = listOf(
            "android",
            "com.android",
            "com.samsung",
            "com.sec",
            "com.miui",
            "com.xiaomi",
            "com.oplus",
            "com.coloros",
            "com.oneplus",
            "com.whatsapp",
            "com.instagram",
            "org.telegram",
            "com.spotify",
            "com.google.android.youtube",
            "com.google.android.gms",
            "com.google.android.dialer",
            "com.strava",
            "com.garmin"
        )

        private val MAP_PACKAGE_HINT_REGEX = Regex(
            """(?:maps|navi|navigation|gps|route|yolbil|osmand|sygic|tomtom|waze)"""
        )

        private val NON_ROUTE_MAP_NOISE_REGEX = Regex(
            """\b(?:cevrimdisi\s+harita\w*|offline\s+map\w*|harita\w*\s+indir\w*|indiriliyor|downloading|harita\w*\s+guncelleniyor|updating\s+map\w*|konum\w*\s+paylas\w*|paylasiliyor|location\s+sharing|sharing\s+(?:your\s+)?location|waze\s+calisiyor|waze\s+is\s+running)\b"""
        )

        private val ROUTE_MANEUVER_REGEX = Regex(
            """\b(?:saga|sola|donun|donus\w*|don\b|duz\s+devam|ilerleyin|ilerle\b|cikis\w*|kavsak\w*|kavsag\w*|yonune|yonunde|hedef\w*|varis|rota\s+yeniden|yeniden\s+hesaplaniyor|gps\s+araniyor|u\s+donusu|serit\w*|otoyol\w*|turn\s+left|turn\s+right|slight\s+left|slight\s+right|sharp\s+left|sharp\s+right|keep\s+left|keep\s+right|continue\s+on|continue\s+straight|head\s+(?:north|south|east|west|toward)|exit\b|roundabout|merge\b|u-turn|rerouting|searching\s+for\s+gps|arriving|eta\b|towards|onto\b)\b"""
        )

        private val DELIVERY_PACKAGES = setOf(
            "com.getir",
            "com.getir.getirfood",
            "com.yemeksepeti.android",
            "com.global.foodpanda.android",
            "com.trendyol.go",
            "tr.com.trendyol.dolap",
            "com.dsmgroup.trendyol",
            "com.migros.sanalmarket",
            "com.migros.hemen",
            "com.ubercab.eats"
        )

        private val STAGE_1_KEYWORDS = listOf(
            "sipariş alındı", "siparişin alındı", "onaylandı", "order received", "confirmed"
        )
        private val STAGE_2_KEYWORDS = listOf(
            "hazırlanıyor", "fırında", "paketleniyor", "preparing", "in the kitchen"
        )
        private val STAGE_3_KEYWORDS = listOf(
            "yolda", "kurye", "dağıtımda", "teslimata çıktı", "on the way", "out for delivery"
        )
        private val STAGE_4_KEYWORDS = listOf(
            "kapıda", "yaklaştı", "varış", "teslim edilmek üzere", "arriving", "at your door"
        )

        private val DELIVERY_TRIGGER_KEYWORDS = listOf(
            "siparişin", "kurye", "teslimat", "hazırlanıyor", "yolda"
        )
    }
}
