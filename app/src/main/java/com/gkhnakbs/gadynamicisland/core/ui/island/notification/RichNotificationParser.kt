package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyManager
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
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()?.trim().orEmpty()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim().orEmpty()
        val messagingText = extractLatestMessagingText(extras)
        val messagingSender = extractLatestMessagingSender(extras)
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

        // 1. Kritik Gelen / Aktif Arama (CATEGORY_CALL veya CallStyle)
        if (isIncomingCallNotification(notification, extras)) {
            val avatar = iconCache.getOrLoad(context, pkg, largeIcon)
            val actions = notification.actions.orEmpty()

            // Android 12+ (API 31+) Notification.CallStyle standart PendingIntent anahtarları
            val styleAnswerIntent = resolvePendingIntentExtra(extras, Notification.EXTRA_ANSWER_INTENT)
            val styleDeclineIntent = resolvePendingIntentExtra(extras, Notification.EXTRA_DECLINE_INTENT)
            val styleHangUpIntent = resolvePendingIntentExtra(extras, Notification.EXTRA_HANG_UP_INTENT)

            val actionDecline = actions.firstOrNull { isDeclineAction(it.title?.toString()) }?.actionIntent
            val actionAccept = actions.firstOrNull { isAcceptAction(it.title?.toString()) }?.actionIntent
            val actionSpeaker = actions.firstOrNull { isSpeakerAction(it.title?.toString()) }?.actionIntent

            val declineIntent = styleDeclineIntent
                ?: styleHangUpIntent
                ?: actionDecline
                ?: actions.firstOrNull()?.actionIntent

            val fallbackAcceptAction = if (actions.size >= 2 && actionDecline != null) {
                actions.firstOrNull { action ->
                    val label = action.title?.toString()
                    action.actionIntent != null &&
                        action.actionIntent != declineIntent &&
                        !isDeclineAction(label) &&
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

            val callType = extras.getInt(Notification.EXTRA_CALL_TYPE, -1)
            val showChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
            val hasExplicitAnswer = styleAnswerIntent != null || actionAccept != null
            val isDeviceRinging = isSystemCallRinging(context)
            val isDeviceInActiveCall = isSystemCallOffHook(context)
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
                appName = resolveAppLabel(context, pkg),
                statusText = statusText,
                isOngoing = isOngoing,
                isSpeakerphoneOn = false,
                callStartEpochMillis = callStartEpoch,
                avatar = avatar,
                acceptIntent = acceptIntent,
                declineIntent = declineIntent,
                contentIntent = notification.contentIntent ?: notification.fullScreenIntent,
                speakerIntent = actionSpeaker,
                autoExpandOnArrival = !isOngoing
            )
        }

        // 2. Navigasyon (Google Maps, Yandex, Waze veya CATEGORY_NAVIGATION)
        if (isNavigationNotification(pkg, notification.category)) {
            val navScraped = if (subText.isEmpty() || scrapedTurnIcon == null) {
                if (scrapedContent.allTexts.isNotEmpty() && scrapedContent.primaryIcon != null) {
                    scrapedContent
                } else {
                    scrapeRemoteViews(context, pkg, notification)
                }
            } else {
                scrapedContent
            }
            val turnIcon = scrapedTurnIcon ?: navScraped.primaryIcon ?: iconCache.getOrLoad(context, pkg, largeIcon)
            val extraScrapedText = navScraped.allTexts.drop(2).joinToString(" • ")
            val effectiveSubText = listOf(subText, infoText, summaryText, extraScrapedText)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            return parseNavigationPayload(
                id = id,
                title = title,
                body = effectiveBody,
                subText = effectiveSubText,
                shortCriticalText = shortCriticalText,
                turnIcon = turnIcon,
                contentIntent = notification.contentIntent
            )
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
                isPaused = false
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
        if (otpCode != null) {
            val appIcon = iconCache.getOrLoad(context, pkg, largeIcon)
            val appLabel = resolveAppLabel(context, pkg)
            val senderLabel = resolveMessageSenderLabel(
                title = title,
                conversationTitle = conversationTitle,
                messagingSender = messagingSender,
                subText = subText,
                appLabel = appLabel
            )
            return IslandPayload.TransientSystemAlert(
                id = id,
                title = senderLabel,
                subtitle = "Doğrulama Kodu • Dokunarak kopyala",
                badgeText = otpCode,
                icon = appIcon,
                durationMillis = 10_000L,
                copyableText = otpCode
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

        // Manevra mesafesi: Önce shortCriticalText, yoksa Regex ile "250 m" / "1,4 km"
        val distanceMatch = DISTANCE_REGEX.find(title)?.value
            ?: DISTANCE_REGEX.find(body)?.value
            ?: shortCriticalText.takeIf { DISTANCE_REGEX.containsMatchIn(it) }
            ?: title.takeIf { it.length <= 10 }.orEmpty()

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

    private fun isIncomingCallNotification(notification: Notification, extras: Bundle): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) return true
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        if (template.contains("CallStyle")) return true
        return extras.containsKey("android.callType")
    }

    private fun isNavigationNotification(pkg: String, category: String?): Boolean {
        if (category == Notification.CATEGORY_NAVIGATION) return true
        return pkg in NAVIGATION_PACKAGES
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
    private fun extractLatestMessagingSender(extras: Bundle): String {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messages.isNullOrEmpty()) {
            for (i in messages.indices.reversed()) {
                val bundle = messages[i] as? Bundle ?: continue
                val senderPerson = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    bundle.getParcelable("sender_person", Person::class.java)
                } else {
                    bundle.getParcelable("sender_person") as? Person
                }
                val personName = senderPerson?.name?.toString()?.trim().orEmpty()
                if (personName.isNotEmpty()) return personName

                val senderText = bundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
                if (senderText.isNotEmpty()) return senderText
            }
        }
        return ""
    }

    internal fun resolveMessageSenderLabel(
        title: String,
        conversationTitle: String = "",
        messagingSender: String = "",
        subText: String = "",
        appLabel: String = ""
    ): String {
        val cleanTitle = title.trim()
        val cleanSender = messagingSender.trim()
        val cleanConv = conversationTitle.trim()
        val cleanSub = subText.trim()
        return when {
            cleanSender.isNotEmpty() && (cleanTitle.isEmpty() || isGenericMessagingHeader(cleanTitle, appLabel)) -> cleanSender
            cleanTitle.isNotEmpty() && !isGenericMessagingHeader(cleanTitle, appLabel) -> cleanTitle
            cleanConv.isNotEmpty() -> cleanConv
            cleanSender.isNotEmpty() -> cleanSender
            cleanSub.isNotEmpty() -> cleanSub
            cleanTitle.isNotEmpty() -> cleanTitle
            appLabel.isNotEmpty() -> appLabel
            else -> "Mesaj"
        }
    }

    private fun isGenericMessagingHeader(header: String, appLabel: String): Boolean {
        val norm = normalizeForOtpSearch(header)
        if (appLabel.isNotBlank() && norm == normalizeForOtpSearch(appLabel)) return true
        return norm == "mesaj" ||
            norm == "mesajlar" ||
            norm == "messages" ||
            norm == "yeni mesaj" ||
            norm == "new message" ||
            norm == "sms" ||
            norm.startsWith("dogrulama kodu")
    }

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

    private fun findBestOtpCandidateInText(sourceText: String): String? {
        val normalizedSource = normalizeForOtpSearch(sourceText)
        val keywordPositions = OTP_KEYWORD_REGEX.findAll(normalizedSource)
            .map { it.range }
            .toList()

        // Tarih aralıklarını (ör. 08.11.2026 veya 2026-11-08) önceden işaretle
        val excludedRanges = ArrayList<IntRange>(4)
        DATE_PATTERN_REGEX.findAll(normalizedSource).forEach { excludedRanges.add(it.range) }
        DECIMAL_AMOUNT_REGEX.findAll(normalizedSource).forEach { excludedRanges.add(it.range) }

        var bestCode: String? = null
        var bestScore = Int.MIN_VALUE

        for (match in OTP_CANDIDATE_REGEX.findAll(sourceText)) {
            val range = match.range
            if (excludedRanges.any { range.first <= it.last && it.first <= range.last }) {
                continue
            }

            // G-591024 veya 482-910 veya 482910 formatından yalnızca rakamları çıkar
            val cleanDigits = match.value.filter { it.isDigit() }
            if (cleanDigits.length !in 4..8) continue

            // Operatör B-kodu (B001, B002, B016, M001) veya telefon/kart numarası parçası kontrolü
            val prefixStart = (range.first - 2).coerceAtLeast(0)
            val immediatePrefix = normalizedSource.substring(prefixStart, range.first)
            if (OPERATOR_CODE_PREFIX_REGEX.containsMatchIn(immediatePrefix + cleanDigits)) {
                continue
            }

            val windowBeforeStart = (range.first - 24).coerceAtLeast(0)
            val contextBefore = normalizedSource.substring(windowBeforeStart, range.first)
            val windowAfterEnd = (range.last + 1 + 24).coerceAtMost(normalizedSource.length)
            val contextAfter = normalizedSource.substring((range.last + 1).coerceAtMost(normalizedSource.length), windowAfterEnd)

            // Para birimi (TL, TRY, USD, EUR, ₺, $, €) ile biten veya başlayan tutarları kesin olarak ele
            if (CURRENCY_AFTER_REGEX.containsMatchIn(contextAfter) ||
                CURRENCY_BEFORE_REGEX.containsMatchIn(contextBefore)
            ) {
                continue
            }

            var score = when (cleanDigits.length) {
                6 -> 30
                5 -> 20
                4 -> 12
                else -> 10
            }

            // Tireli veya G- ön ekli gerçek OTP formatlarına ("G-591024", "482-910") ekstra puan
            if (match.value.startsWith("G-", ignoreCase = true) || match.value.contains('-')) {
                score += 25
            }

            // Kart son 4 hanesi ("sonu 4512", "4512 ile biten", "4512 nolu") cezası
            if (CARD_OR_ORDER_CONTEXT_BEFORE_REGEX.containsMatchIn(contextBefore) ||
                CARD_OR_ORDER_CONTEXT_AFTER_REGEX.containsMatchIn(contextAfter)
            ) {
                score -= 55
            }

            // Anahtar kelimelere ("verification", "code", "parola", "sifre", "otp", "kod") yakınlık puanı
            for (kwRange in keywordPositions) {
                val distAfterKeyword = range.first - kwRange.last
                val distBeforeKeyword = kwRange.first - range.last
                when {
                    distAfterKeyword in 0..28 -> score += 50
                    distBeforeKeyword in 0..24 -> score += 42
                    distAfterKeyword in 29..60 -> score += 20
                }
            }

            if (score > bestScore && score > 0) {
                bestScore = score
                bestCode = cleanDigits
            }
        }

        return bestCode
    }

    internal fun normalizeForOtpSearch(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '\u0307' -> continue // Combining dot above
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
    private fun isSystemCallOffHook(context: Context): Boolean {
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
            combined.contains("incoming call") ||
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

    internal fun isSpeakerAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = normalizeForOtpSearch(label)
        return l.contains("hoparlor") || l.contains("speaker") || l.contains("ses cikisi") || l.contains("audio")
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

        private val TURKISH_LOCALE = Locale.forLanguageTag("tr-TR")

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

        // Kullanıcının belirttiği anahtar kelimeler ("verification", "code", "parola", "şifre", "otp", "kod", "sifre")
        // ve Türkçe çekim eklerini (kodunuz, şifreniz, parolanız vb.) yakalayan normalize edilmiş Regex:
        private val OTP_KEYWORD_REGEX = Regex(
            """\b(?:verification|code(?:s)?|passcode|parola\w*|sifre\w*|otp|kod(?:u|un|unuz|lar\w*)?|dogrulama|onay\s+kod\w*|guvenlik\s+kod\w*)\b"""
        )
        private val OTP_STRONG_AUTH_REGEX = Regex(
            """\b(?:verification|otp|passcode|dogrulama|tek\s+kullanim\w*|3d\s*secure|giris|login|iki\s+asamali|2fa)\b"""
        )
        private val OTP_NEGATIVE_CONTEXT_REGEX = Regex(
            """\b(?:indirim\s+kod\w*|promosyon\s+kod\w*|kupon\s+kod\w*|kampanya\s+kod\w*|hata\s+kod\w*|error\s+code|posta\s+kod\w*|zip\s*code|barkod)\b"""
        )
        private val OTP_CANDIDATE_REGEX = Regex(
            """\b(?:[Gg]-\d{4,8}|\d{3}-\d{3}|\d{4,8})\b"""
        )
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

        private val NAVIGATION_PACKAGES = setOf(
            "com.google.android.apps.maps",
            "com.waze",
            "ru.yandex.yandexnavi",
            "ru.yandex.yandexmaps",
            "com.here.app.maps"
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
