package com.gkhnakbs.gadynamicisland.core.ui.island.notification

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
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
        var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        // Android 15 / 16 (API 35-36) shortCriticalText anahtarı
        val shortCriticalText = extras.getCharSequence(KEY_SHORT_CRITICAL_TEXT)?.toString()?.trim().orEmpty()

        var scrapedTurnIcon: ImageBitmap? = null

        // Extras boşsa RemoteViews View hiyerarşisinden kazıma (Fallback Scraping)
        if (title.isEmpty() && text.isEmpty()) {
            val scraped = scrapeRemoteViews(context, pkg, notification)
            title = scraped.firstText
            text = scraped.secondText
            scrapedTurnIcon = scraped.primaryIcon
        }

        val effectiveBody = bigText.ifEmpty { text }
        val largeIcon = notification.getLargeIcon() ?: notification.smallIcon

        // 1. Kritik Gelen Arama (CATEGORY_CALL veya CallStyle)
        if (isIncomingCallNotification(notification, extras)) {
            val avatar = iconCache.getOrLoad(context, pkg, largeIcon)
            val actions = notification.actions.orEmpty()
            val declineIntent = actions.firstOrNull { isDeclineAction(it.title?.toString()) }?.actionIntent
                ?: actions.firstOrNull()?.actionIntent
            val acceptIntent = actions.firstOrNull { isAcceptAction(it.title?.toString()) }?.actionIntent
                ?: actions.getOrNull(1)?.actionIntent
                ?: notification.contentIntent

            return IslandPayload.IncomingCall(
                id = id,
                callerName = title.ifEmpty { "Gelen Arama" },
                appName = resolveAppLabel(context, pkg),
                avatar = avatar,
                acceptIntent = acceptIntent,
                declineIntent = declineIntent
            )
        }

        // 2. Navigasyon (Google Maps, Yandex, Waze veya CATEGORY_NAVIGATION)
        if (isNavigationNotification(pkg, notification.category)) {
            val turnIcon = scrapedTurnIcon ?: iconCache.getOrLoad(context, pkg, largeIcon)
            return parseNavigationPayload(
                id = id,
                title = title,
                body = effectiveBody,
                subText = subText,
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

        // 4. Canlı Teslimat & Android 15/16 ProgressStyle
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

        // 5. OTP / Doğrulama Kodu Geçici Uyarısı (Preemption)
        val otpCode = extractOtpCodeIfPresent(title, effectiveBody)
        if (otpCode != null) {
            val appIcon = iconCache.getOrLoad(context, pkg, notification.smallIcon)
            return IslandPayload.TransientSystemAlert(
                id = id,
                title = "Doğrulama Kodu",
                subtitle = title.ifEmpty { resolveAppLabel(context, pkg) },
                badgeText = otpCode,
                icon = appIcon,
                durationMillis = 5000L
            )
        }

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

        // Kalan süre ("14 dk") veya varış saati ("19:45")
        val durationEta = DURATION_REGEX.find(subText)?.value
            ?: DURATION_REGEX.find(combined)?.value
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
                when (view) {
                    is TextView -> {
                        val str = view.text?.toString()?.trim()
                        if (!str.isNullOrEmpty() && str !in texts) {
                            texts.add(str)
                        }
                    }
                    is ImageView -> {
                        if (foundIcon == null && view.drawable != null && view.width >= 24) {
                            foundIcon = iconCache.getOrLoadFromDrawable(packageName, view.drawable)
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
                primaryIcon = foundIcon
            )
        }.getOrDefault(ScrapedRemoteContent())
    }

    private data class ScrapedRemoteContent(
        val firstText: String = "",
        val secondText: String = "",
        val primaryIcon: ImageBitmap? = null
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

    private fun extractOtpCodeIfPresent(title: String, body: String): String? {
        val combined = "$title $body"
        val lower = combined.lowercase(TURKISH_LOCALE)
        if (OTP_KEYWORDS.none { lower.contains(it) }) return null
        return OTP_CODE_REGEX.find(combined)?.value
    }

    private fun isAcceptAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = label.lowercase(TURKISH_LOCALE)
        return l.contains("yanıtla") || l.contains("kabul") || l.contains("cevapla") ||
            l.contains("answer") || l.contains("accept")
    }

    private fun isDeclineAction(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val l = label.lowercase(TURKISH_LOCALE)
        return l.contains("reddet") || l.contains("kapat") || l.contains("decline") ||
            l.contains("reject") || l.contains("dismiss")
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
            """\b(\d+\s*(?:dk\.?|dakika|sa\.?|saat|min|hr))\b""",
            RegexOption.IGNORE_CASE
        )
        private val CLOCK_TIME_REGEX = Regex("""\b([01]?\d|2[0-3]):[0-5]\d\b""")
        private val OTP_CODE_REGEX = Regex("""\b\d{4,8}\b""")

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

        private val OTP_KEYWORDS = listOf(
            "doğrulama", "onay kodu", "güvenlik kodu", "şifre", "verification", "otp", "passcode"
        )
    }
}
