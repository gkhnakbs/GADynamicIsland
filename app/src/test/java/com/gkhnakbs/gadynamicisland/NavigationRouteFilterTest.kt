package com.gkhnakbs.gadynamicisland

import android.app.Notification
import com.gkhnakbs.gadynamicisland.core.ui.island.notification.RichNotificationParser
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRouteFilterTest {

    private val parser = RichNotificationParser()

    @Test
    fun `samsung screen recorder with CATEGORY_NAVIGATION is strictly rejected`() {
        // Gerçek Samsung SM-S911B ekran kaydı bildirimi:
        // pkg=com.samsung.android.app.smartcapture, channel=CHANNEL_ID_RECORDING_SCREEN,
        // category=navigation, flags=ONGOING_EVENT|ONLY_ALERT_ONCE, groupKey=screen_recorder_group_key
        val accepted = parser.isActiveMapRouteNotification(
            pkg = "com.samsung.android.app.smartcapture",
            category = Notification.CATEGORY_NAVIGATION,
            notificationFlags = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_ONLY_ALERT_ONCE,
            channelId = "CHANNEL_ID_RECORDING_SCREEN",
            groupKey = "screen_recorder_group_key",
            title = "Ekran kaydediliyor",
            body = "00:14"
        )
        assertFalse("Screen recorder must never be treated as map navigation", accepted)
    }

    @Test
    fun `non-map system or recorder apps abusing CATEGORY_NAVIGATION are rejected`() {
        assertFalse(
            parser.isActiveMapRouteNotification(
                pkg = "com.android.systemui",
                category = Notification.CATEGORY_NAVIGATION,
                notificationFlags = Notification.FLAG_ONGOING_EVENT,
                title = "Screen recording",
                body = "00:42"
            )
        )
        assertFalse(
            parser.isActiveMapRouteNotification(
                pkg = "com.sec.android.app.voicenote",
                category = Notification.CATEGORY_NAVIGATION,
                notificationFlags = Notification.FLAG_ONGOING_EVENT,
                title = "Ses kaydediliyor",
                body = "01:20"
            )
        )
    }

    @Test
    fun `google maps non-ongoing review and traffic notifications are rejected`() {
        // Aktif rota olmayan (AUTO_CANCEL, ONGOING_EVENT bayrağı olmayan) Google Maps bildirimleri
        assertFalse(
            parser.isActiveMapRouteNotification(
                pkg = "com.google.android.apps.maps",
                category = Notification.CATEGORY_STATUS,
                notificationFlags = Notification.FLAG_AUTO_CANCEL,
                title = "500 m yakınınızdaki mekan nasıldı?",
                body = "Yorum yazarak diğer kullanıcılara yardımcı olun"
            )
        )
        assertFalse(
            parser.isActiveMapRouteNotification(
                pkg = "com.google.android.apps.maps",
                category = Notification.CATEGORY_NAVIGATION,
                notificationFlags = Notification.FLAG_AUTO_CANCEL,
                title = "Ev yönüne trafik normal",
                body = "Tahmini süre 22 dk"
            )
        )
    }

    @Test
    fun `map app ongoing offline download location sharing and waze idle notifications are rejected`() {
        // Çevrimdışı harita indirme
        assertFalse(
            parser.isActiveMapRouteNotification(
                pkg = "com.google.android.apps.maps",
                category = Notification.CATEGORY_PROGRESS,
                notificationFlags = Notification.FLAG_ONGOING_EVENT,
                title = "Çevrimdışı harita indiriliyor",
                body = "İstanbul • 140 MB"
            )
        )
        // Konum paylaşımı
        assertFalse(
            parser.isActiveMapRouteNotification(
                pkg = "com.google.android.apps.maps",
                category = Notification.CATEGORY_STATUS,
                notificationFlags = Notification.FLAG_ONGOING_EVENT,
                title = "Konum paylaşımı aktif",
                body = "Konumunuz paylaşılıyor"
            )
        )
        // Waze arka planda boşta (aktif rota yok)
        assertFalse(
            parser.isActiveMapRouteNotification(
                pkg = "com.waze",
                category = Notification.CATEGORY_SERVICE,
                notificationFlags = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE,
                title = "Waze çalışıyor",
                body = "Haritaya dönmek için dokunun",
                actionLabels = listOf("Kapat")
            )
        )
    }

    @Test
    fun `genuine active routes in Google Maps Yandex Navi and Waze are consistently accepted`() {
        // Google Maps aktif rota
        assertTrue(
            parser.isActiveMapRouteNotification(
                pkg = "com.google.android.apps.maps",
                category = Notification.CATEGORY_NAVIGATION,
                notificationFlags = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE,
                title = "250 m",
                body = "Atatürk Blv. yönüne sağa dönün",
                subText = "14 dk · 8,4 km · 21:15 varış",
                actionLabels = listOf("Çıkış")
            )
        )
        // Google Maps rota yeniden hesaplanıyor anı
        assertTrue(
            parser.isActiveMapRouteNotification(
                pkg = "com.google.android.apps.maps",
                category = Notification.CATEGORY_NAVIGATION,
                notificationFlags = Notification.FLAG_ONGOING_EVENT,
                title = "Rota yeniden hesaplanıyor...",
                subText = "12 dk · 6,1 km",
                actionLabels = listOf("Navigasyondan çık")
            )
        )
        // Yandex Navi aktif rota
        assertTrue(
            parser.isActiveMapRouteNotification(
                pkg = "ru.yandex.yandexnavi",
                category = Notification.CATEGORY_NAVIGATION,
                notificationFlags = Notification.FLAG_ONGOING_EVENT,
                title = "400 m",
                body = "Sola dönün",
                subText = "18 dk • 21:30"
            )
        )
        // Waze aktif rota
        assertTrue(
            parser.isActiveMapRouteNotification(
                pkg = "com.waze",
                category = Notification.CATEGORY_NAVIGATION,
                notificationFlags = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE,
                title = "600 m - Düz devam edin",
                body = "Bağdat Cd. • 11 dk (21:20)"
            )
        )
    }

    @Test
    fun `dismissed navigation clears dismissed state after route ends so next route shows consistently`() {
        val orchestrator = IslandEventOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val mapKey = "0|com.google.android.apps.maps|1|null|10150"
        val firstRoute = IslandPayload.Navigation(
            id = mapKey,
            maneuverDistance = "300 m",
            instruction = "Sağa dönün"
        )

        orchestrator.updateNavigation(firstRoute)
        assertTrue(orchestrator.uiState.value is IslandUiState.Compact)

        // Kullanıcı X butonu ile mevcut rotayı gizler -> aynı rotanın ara güncellemeleri gizli kalır
        orchestrator.dismissPayload(mapKey)
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)
        orchestrator.updateNavigation(firstRoute.copy(maneuverDistance = "200 m"))
        assertEquals(IslandUiState.Hidden, orchestrator.uiState.value)

        // Rota biter (bildirim kalkar -> updateNavigation(null)) ve daha sonra YENİ bir rota başlar
        orchestrator.updateNavigation(null)
        val secondRoute = IslandPayload.Navigation(
            id = mapKey,
            maneuverDistance = "500 m",
            instruction = "D100 yönüne ilerleyin"
        )
        orchestrator.updateNavigation(secondRoute)
        assertTrue(
            "Next route session reusing same notification key must appear on Dynamic Island",
            orchestrator.uiState.value is IslandUiState.Compact
        )
    }
}
