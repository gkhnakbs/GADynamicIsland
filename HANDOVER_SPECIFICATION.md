# Android Jetpack Compose Dynamic Island — Kapsamlı Proje Devir Dokümanı (Handover Specification)

Bu doküman, Android ekosisteminde çalışan, 120Hz akıcılıkta ve pil dostu (boşta %0 CPU/GPU) bir **Dynamic Island (Ada Arayüzü)** sistem katmanı geliştirmek üzere alınan tüm mimari kararları, tamamlanan teknik modülleri, mevcut durumu ve sıradaki iş listesini içermektedir. Projeyi devralacak yapay zekanın veya kıdemli Android mühendisinin doğrudan uygulamaya devam edebilmesi için hazırlanmıştır.

---

## 1. Temel Proje Özeti ve Mühendislik Felsefesi

* **Hedef:** iOS Dynamic Island deneyimini Android ekosistemine uyarlamak; mevcut üçüncü parti uygulamaların yaptığı pencere takılmalarını (Jank), IPC darboğazlarını ve arka plan pil sızıntılarını tamamen ortadan kaldırmak.
* **Platform Gereksinimleri:**
  * **Min SDK:** Android 12 (API 31 - Temel `RenderEffect` ve `DisplayCutout`)
  * **Target/Compile SDK:** Android 15 / 16 (API 35-36 - `Notification.ProgressStyle` ve `shortCriticalText` desteği)
  * **UI Araç Seti:** Jetpack Compose (Phase-skipping, `drawWithCache`, `layout` modifier)
  * **Asenkron Yapı:** Kotlin Coroutines & `StateFlow`
* **Temel Felsefe:**
  1. **Sıfır IPC Takılması:** Genişleme/küçülme animasyonları sırasında asla her karede `WindowManager.updateViewLayout()` çağrılmaz (Hibrit Bounding-Box tekniği).
  2. **Boşta Sıfır Tüketim (%0 FrameClock):** Ada gizliyken veya ekran kapalıyken Compose'un `MonotonicFrameClock` döngüsü `Lifecycle.State.CREATED` durumuna çekilerek uyutulur.
  3. **Faz Atlama (Phase-Skipping):** Sık değişen veriler (medya dalgası, sayaç, rota mesafesi) Composition fazını atlar; doğrudan Layout veya Draw fazında GPU üzerinden işlenir (0 Recomposition).

---

## 2. Alınan Mimari Kararlar ve Sistem Kısıtlamaları

### A. Pencere ve Servis Katmanı (Window & Overlay)
* **Pencere Tipi:** Standart `TYPE_APPLICATION_OVERLAY` yerine `AccessibilityService` tabanlı `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` seçildi.
  * *Gerekçe:* Durum çubuğunun (Status Bar) ve fiziksel kamera deliğinin (`DisplayCutout`) üzerine çizim yapabilmek için tek yetkili katmandır.
* **Bayraklar (Flags):**
  * `FLAG_LAYOUT_IN_SCREEN` ve `FLAG_LAYOUT_NO_LIMITS`: Pencerenin `y = 0` fiziksel pikseline oturması sağlandı.
  * `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`: Sistemin pencereyi kamera deliğinden kaçırması engellendi.
  * `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_WATCH_OUTSIDE_TOUCH`: Sistem bildirim panelinin ve durum çubuğu hareketlerinin kilitlenmesi önlendi. Metin girişi gerekmedikçe odak sisteme bırakılır.
* **Özel Yaşam Döngüsü (`OverlayLifecycleOwner`):** Servise bağlı sahte `RESUMED` döngüsü yerine; ada boşta (`Hidden`) veya ekran kapalı (`ACTION_SCREEN_OFF`) iken `CREATED` durumuna inen, ada aktifken `RESUMED` olan özel bir `LifecycleOwner` kurulması kararlaştırıldı.

### B. IPC ve Boyutlandırma Stratejisi (Hibrit Bounding-Box)
* **Büyüme (Expand):** Kullanıcı tıkladığında pencere `WindowManager.LayoutParams` ile *animasyon başlamadan hemen önce* maksimum boyuta (`EXPANDED_CARD` ~372x196 dp) açılır. Compose içindeki yay (spring) animasyonu bu geniş kutunun içinde 120Hz GPU çizimiyle çalışır.
* **Küçülme (Collapse):** Kullanıcı adayı kapattığında pencere boyutu anında küçültülmez; yay animasyonunun ekran kenarında kesilmemesi (clipping) için **350ms gecikme (watchdog delay)** sonrasında `COMPACT_PILL` boyutuna çekilir.

### C. Tasarım Sistemi ve Görsel Kimlik
* **OLED Tam Siyah (`#000000`):** Donanımsal kamera deliğini kusursuz maskelemek için adanın zemin rengi istisnasız tam siyahtır.
* **Sınır ve Derinlik:** Karanlık duvar kağıtlarında adanın kaybolmaması için 1px iç kontur (`#2A2A2E` -> `#121214` lineer degrade).
* **Köşe Eğrileri:** iOS doğallığı için standart dairesel yaylar yerine **Continuous Squircle (Süper Elips)** eğrileri kullanılır.
* **Dinamik Renk Enjeksiyonu:** Albüm kapağından çıkarılan renkler asla zemin rengi yapılmaz; sadece ses dalgaları, sayaçlar ve ilerleme çubuğu dolgularında parlama (ambient/accent) efekti olarak kullanılır.

---

## 3. Tamamlanan Modüller ve Teknik Kod Tabanı

### Modül 1: Notch Shelf (Çentik Sepeti / Pano & Dosya Havuzu)
* **Kalıcı Dosya Önbelleği (`ShelfStorageManager`):** Dış uygulamalardan (`ACTION_SEND` veya sürükleme ile) gelen geçici `content://` URI izinlerinin ölmesini engellemek için görseller doğrudan `cacheDir/notch_shelf` dizinine kopyalanır ve 160x160 Software Bitmap thumbnail üretilir. Dışarı aktarılırken kendi `FileProvider` URI'mız üzerinden servis edilir.
* **Uygulamalar Arası Sürükle-Bırak (Global Drag & Drop):**
  * **Drag IN (`dragAndDropTarget`):** Kullanıcı Chrome veya Galeri'de bir öğeyi tuttuğu anda adanın bunu algılayıp otomatik genişlemesi sağlandı.
  * **Drag OUT (`dragAndDropSource`):** Adadan WhatsApp veya Gmail'e sürükleme yapabilmek için `View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ` bayrakları bağlandı.
* **Android 10+ Pano (Clipboard) Çözümü ("Focus-Pulse"):** Arka plan servislerinin panoyu okumasını engelleyen güvenlik kısıtlaması, kopyalama anında penceredeki `FLAG_NOT_FOCUSABLE` bayrağının 20-30ms süreyle kaldırılıp, odak kazanıldığı karede panonun okunup bayrağın derhal geri yüklenmesiyle aşıldı.

### Modül 2: Zengin Bildirim ve Navigasyon Motoru (`RichNotificationParser`)
* **Sıfır Tahsisli İkon Önbelleği (`NotificationIconCache`):** Google Maps gibi her saniye bildirim güncelleyen servislerin GC baskısı yaratmasını önlemek için O(1) piksel-örnekleme hash algoritmasıyla çalışan 24 elemanlık `LruCache<String, ImageBitmap>` kuruldu.
* **Google Maps Ayrıştırıcısı:** Mesafeyi (`"250 m"`), yönlendirme metnini (`"Atatürk Blv."`), kalan süreyi (`"14 dk"`), varış saatini (`"19:45"`) Regex desenleriyle ayrıştıran; `extras` boşsa `RemoteViews` View hiyerarşisinden kazıma (fallback scraping) yapan yapı kuruldu.
* **Android 15 / 16 `ProgressStyle` Desteği:** Sistem Bundle anahtarları (`android.progressSegments`, `android.progressPoints`, `android.progressTrackerIcon`, `android.shortCriticalText`) çözümlendi.
* **Semantik Aşama Motoru:** `EXTRA_PROGRESS` göndermeyen yerel teslimat uygulamalarının (Getir, Yemeksepeti, Trendyol Go) metinlerinden (*"Hazırlanıyor"*, *"Yolda"*, *"Kapıda"*) otomatik 4 segmentli ilerleme çubuğu türeten mekanizma eklendi.
* **İçerik İmzası Debounce:** `IslandNotificationListenerService` içinde içerik hash'i hesaplanarak gereksiz `StateFlow` tetiklemeleri engellendi.

### Modül 3: Durum Makinesi ve Öncelik Orkestratörü (`IslandEventOrchestrator`)
* **Öncelik Ağırlıkları:**
  `CRITICAL_CALL (100)` > `TRANSIENT_ALERT (90)` > `NAVIGATION (75)` > `TIMER_CHRONO (65)` > `LIVE_DELIVERY (50)` > `MEDIA_PLAYBACK (35)` > `NOTCH_SHELF (15)`.
* **Çoklu Görev Çözümleme (`Split Metaball`):** Birden fazla devam eden görev olduğunda en yüksek iki öncelikli görevi `IslandUiState.Split(primary, secondary)` durumuna bağlar.
* **Geçici Uyarı Araya Girme (`Preemption`):** Şarj, Bluetooth kulaklık veya OTP kodu geldiğinde mevcut durumu 3.5 saniye ezer, süre bitince önceki duruma kesintisiz döner.
* **Watchdog Sayacı:** Genişlemiş modda (`Expanded`) 6 saniyelik hareketsizlikte otomatik küçülme sayacı çalışır; kullanıcı karta dokunurken sayaç askıya alınır.
* **WindowManager Gecikmeli Küçültme:** Compose yay animasyonu bitene kadar pencere boyutu 350ms boyunca geniş tutulur.

### Modül 4: Medya Oturumu ve OLED Palette Entegrasyonu (`IslandMediaControllerManager`)
* **Sıfır-Polling Zaman Çapası (`MediaTimelineAnchor`):** Şarkı çalarken her saniye Coroutine çalıştırmak yerine; konum, sistem zaman damgası (`elapsedRealtime`) ve oynatma hızı saklanır. Gerçek zamanlı şarkı süresi sadece çizim katmanında matematiksel ekstrapolasyon ile hesaplanır (%0 arka plan polling).
* **OLED Kontrast Korumalı Palette Önbelleği (`AlbumArtPaletteCache`):**
  * Hardware Bitmap çökmeleri önlenerek kapaklar 112x112 Software Bitmap'e küçültülür.
  * Çıkarılan rengin HSL uzayında doygunluğu (%55+) ve parlaklığı (%58 - %75) OLED tam siyah zemin üzerinde parlayacak şekilde otomatik optimize edilir (Luminance Clamping).
* **Çoklu Oturum Hakemi (Arbitration):** Sistemdeki tüm medya oturumları taranır; `PLAYING` olan oturum öncelik kazanır. Müzik durdurulduktan 45 saniye sonra ada üzerindeki medya kapsülü otomatik kapatılır.
* **Compose Çizim Fazı Waveform:** 4 çubuklu ekolayzır, Recomposition olmadan `drawWithCache` ve `withFrameMillis` (30 FPS sınırlı) kullanılarak doğrudan GPU üzerinde çizilir.

---

## 4. Mevcut Teknik Durum Özeti

| Bileşen / Katman | Durum | Açıklama |
| :--- | :--- | :--- |
| **Öncelik Kuyruğu ve Durum Makinesi** | **Tamamlandı** | `IslandEventOrchestrator` tüm çakışmaları, öncelikleri ve zamanlayıcıları yönetiyor. |
| **Bildirim Ayrıştırıcı (Maps & Delivery)** | **Tamamlandı** | Android 15/16 ProgressStyle, Regex ayrıştırma ve ikon önbelleği hazır. |
| **Medya Oturumu & Renk Çıkarımı** | **Tamamlandı** | `MediaSessionManager`, sıfır-polling zaman çapası ve OLED Palette hazır. |
| **Notch Shelf (Global Sürükle-Bırak)** | **Tamamlandı** | Dosya önbelleği, Global Drag In/Out ve Focus-Pulse pano okuyucu hazır. |
| **AGSL Sıvı Ayrışma (Metaball Shader)** | *Bekliyor* | `IslandUiState.Split` için Android 13+ GPU shader kodu yazılmalı. |
| **AccessibilityService Ana Barındırıcı** | *Bekliyor* | `OverlayLifecycleOwner`, `DisplayCutout` kalibrasyonu ve dokunma penceresi entegrasyonu yazılmalı. |
| **Donanım Algılayıcıları (Torch, Watt)** | *Bekliyor* | Kademeli el feneri (API 33+), şarj Watt hesabı ve Bluetooth kulaklık pili yazılmalı. |

---

## 5. Devralan Mühendis / Yapay Zeka İçin Sıradaki İş Listesi (Backlog)

Projeyi devralan yapay zekanın sırasıyla üretmesi gereken 4 ana geliştirme adımı:

### Adım 1: AGSL Sıvı Ayrışma (Split Metaball) Shader Modülü
* **Görev:** `IslandUiState.Split` durumunda sol ana kapsül ile sağdaki küçük damlanın birbirinden sıvı gibi kopup birleşmesi efektini kodlamak.
* **Gereksinimler:**
  * Android 13+ (API 33+) için `RenderEffect.createRuntimeShaderEffect` kullanan AGSL kodu (SDF - Signed Distance Field daireler ve `smoothstep` alfa eşikleme).
  * Android 12 için `RenderEffect.createBlurEffect` + `ColorMatrixColorFilter` (alfa keskinleştirme) geri dönüş (fallback) katmanı.
  * Bileşenin `graphicsLayer` üzerinde Compose ile bağlanması.

### Adım 2: `AccessibilityService` ve `OverlayLifecycleOwner` Barındırıcısı
* **Görev:** ComposeView'u ekrana basan ve yaşam döngüsünü kontrol eden ana servis altyapısını kurmak.
* **Gereksinimler:**
  * `LifecycleRegistry` ve `SavedStateRegistryController` uygulayan `OverlayLifecycleOwner`.
  * `DisplayCutout.boundingRects` üzerinden kamera deliğinin X, Y koordinatlarını okuma ve OEM sapmaları için kullanıcı kalibrasyon ofsetleri (0.5dp kaydırıcılar).
  * `ACTION_OUTSIDE` dokunuşlarını yakalayan ve durum çubuğu hareketleriyle çakışmayan dokunma dinleyicisi.
  * Ekran kapandığında (`Intent.ACTION_SCREEN_OFF`) yaşam döngüsünü anında `CREATED` durumuna çekme.

### Adım 3: Donanım Olayları Dinleyicisi (Hardware Telemetry)
* **Görev:** Sistemsel donanım olaylarını yakalayıp `IslandPayload.TransientSystemAlert` olarak orkestratöre iletmek.
* **Gereksinimler:**
  * **Kademeli El Feneri:** API 33+ `CameraManager.turnOnTorchWithStrengthLevel(cameraId, level)` ile adadan kaydırarak fener gücü ayarlama.
  * **Şarj Telemetrisi:** `Intent.ACTION_POWER_CONNECTED` anında `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW` ile anlık Watt hesabı.
  * **Bluetooth Kulaklık:** `"android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"` yayını ile TWS kulaklığın kendi pil yüzdesini yakalama.

### Adım 4: Compose UI Kart Tasarımlarının Tamamlanması
* **Görev:** `IslandStateContent` altında `Expanded` durumundaki tam kartları tasarlamak:
  * Medya Kontrol Kartı (Radyal renk parlaması, şarkı sözü alanı, seekbar).
  * Gelen Arama Kartı (Cevapla/Reddet aksiyonları, süre sayacı).
  * Çok Segmentli Navigasyon / Kargo Kartı.

---

## 6. Kritik Uyarılar ve Kaçınılması Gereken Hatalar ("Do Not Touch")

1. **ClipData İçine Asla Bitmap Koyma:** Notch Shelf üzerinden veri taşırken `ClipData.Item` içine ham `Bitmap` konulmamalıdır; Android IPC Binder sınırı 1MB'dır ve `TransactionTooLargeException` servisi çökertir. Her zaman `FileProvider` URI'si kullanılmalıdır.
2. **Medya Zamanlayıcısı Kurma:** Medya ilerlemesi için `while(isPlaying) { delay(1000) }` döngüsü yazılmamalıdır; zaman hesabı `MediaTimelineAnchor.computeCurrentPositionMs()` formülü ile Layout/Draw anında yapılmalıdır.
3. **Pencereyi Her Karede Güncelleme:** Animasyon anında `WindowManager.updateViewLayout` çağrısı yapılmamalıdır. Genişleme başlamadan önce pencere büyütülmeli, animasyon Compose içinde 120Hz çalışmalıdır.
4. **Hardware Bitmap Üzerinde Palette Çalıştırma:** Kapağın `Config.HARDWARE` olup olmadığı her zaman kontrol edilmeli ve `Software Bitmap`'e dönüştürülüp 112x112'ye küçültülmelidir.