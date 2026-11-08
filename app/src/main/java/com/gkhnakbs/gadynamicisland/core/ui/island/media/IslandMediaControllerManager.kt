package com.gkhnakbs.gadynamicisland.core.ui.island.media

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import com.gkhnakbs.gadynamicisland.core.ui.island.core.MediaTransportActions
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.AudioOutputRoute
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Medya Oturumu ve OLED Palette Entegrasyonu (IslandMediaControllerManager):
 * - Sistemdeki tüm medya oturumlarını tarar; PLAYING olan oturuma öncelik verir (Arbitration).
 * - Sıfır-Polling Zaman Çapası (MediaTimelineAnchor) ile arka planda döngü kurmadan zamanı takip eder.
 * - AlbumArtPaletteCache ile Hardware Bitmap çökmelerini önler ve OLED kontrastlı (L: %58-%75, S: %55+)
 *   vurgu rengi üretir.
 * - AudioManager üzerinden gerçek aktif ses çıkış rotasını (Hoparlör, Bluetooth, Kablolu Kulaklık) takip eder.
 * - Müzik durdurulduktan 45 saniye sonra ada üzerindeki medya kapsülünü otomatik kapatır.
 */
class IslandMediaControllerManager(
    private val context: Context,
    private val orchestrator: IslandEventOrchestrator,
    val paletteCache: AlbumArtPaletteCache = AlbumArtPaletteCache(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) : MediaTransportActions {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSessionManager: MediaSessionManager? = null
    private var audioManager: AudioManager? = null
    private var listenerComponent: ComponentName? = null
    private var isStarted = false

    private val registeredCallbacks = HashMap<MediaController, MediaController.Callback>()
    private var primaryController: MediaController? = null
    private var pauseAutoDismissJob: Job? = null
    private var syncJob: Job? = null

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        onSessionsUpdated(controllers.orEmpty())
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioRouteOrSession()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioRouteOrSession()
        }
    }

    fun start(notificationListenerComponent: ComponentName) {
        if (isStarted) return
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return
        val audioMgr = context.getSystemService(AudioManager::class.java)
        mediaSessionManager = manager
        audioManager = audioMgr
        listenerComponent = notificationListenerComponent

        runCatching {
            audioMgr?.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        }

        runCatching {
            manager.addOnActiveSessionsChangedListener(
                activeSessionsListener,
                notificationListenerComponent,
                mainHandler
            )
            val initialControllers = manager.getActiveSessions(notificationListenerComponent)
            onSessionsUpdated(initialControllers)
            isStarted = true
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        pauseAutoDismissJob?.cancel()
        syncJob?.cancel()
        runCatching {
            audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
        }
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener)
        }
        clearControllerCallbacks()
        primaryController = null
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    override fun togglePlayPause() {
        val controller = primaryController
        if (controller != null) {
            val state = controller.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                controller.transportControls.pause()
            } else {
                controller.transportControls.play()
            }
            return
        }

        // Aktif sistem oturumu yoksa (Simülasyon modu) mevcut Media payload durumunu tersine çevir
        val currentUi = orchestrator.uiState.value
        val currentMedia = when (currentUi) {
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Compact ->
                currentUi.payload as? IslandPayload.Media
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Expanded ->
                currentUi.payload as? IslandPayload.Media
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Split ->
                (currentUi.primary as? IslandPayload.Media) ?: (currentUi.secondary as? IslandPayload.Media)
            else -> null
        } ?: return

        val now = SystemClock.elapsedRealtime()
        val currentAnchor = MediaTimelineAnchor(
            anchorPositionMs = currentMedia.anchorPositionMs,
            anchorElapsedRealtimeMs = currentMedia.timelineAnchorRealtimeMs,
            durationMs = currentMedia.durationMs,
            playbackSpeed = currentMedia.playbackSpeed,
            isPlaying = currentMedia.isPlaying
        )
        val frozenPosMs = currentAnchor.computeCurrentPositionMs(now)
        val nextPlaying = !currentMedia.isPlaying
        val updatedMedia = currentMedia.copy(
            isPlaying = nextPlaying,
            anchorPositionMs = frozenPosMs,
            timelineAnchorRealtimeMs = now,
            progressFraction = currentAnchor.computeProgressFraction(now)
        )
        orchestrator.updateMedia(updatedMedia)
        scheduleOrCancelPauseTimeout(nextPlaying)
    }

    override fun skipToNext() {
        val controller = primaryController
        if (controller != null) {
            controller.transportControls.skipToNext()
        }
    }

    override fun skipToPrevious() {
        val controller = primaryController
        if (controller != null) {
            controller.transportControls.skipToPrevious()
        }
    }

    override fun seekToFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val controller = primaryController
        if (controller != null) {
            val rawDuration = (controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                .coerceAtLeast(0L)
            if (rawDuration > 0L) {
                val targetPosMs = (rawDuration * clamped).toLong()
                runCatching {
                    controller.transportControls.seekTo(targetPosMs)
                }
                updateActiveMediaOptimisticSeek(targetPosMs, rawDuration, clamped)
                return
            }
        }
        val currentMedia = findCurrentMediaPayload() ?: return
        val effectiveDuration = if (currentMedia.durationMs > 0L) currentMedia.durationMs else 230_000L
        val targetPosMs = (effectiveDuration * clamped).toLong()
        updateActiveMediaOptimisticSeek(targetPosMs, effectiveDuration, clamped)
    }

    override fun openSourceApp() {
        val controller = primaryController ?: return
        val sessionPi = controller.sessionActivity
        if (sessionPi != null) {
            val sent = runCatching {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
                sessionPi.send(context, 0, null, null, null, null, options)
                true
            }.getOrElse {
                runCatching {
                    sessionPi.send()
                    true
                }.getOrDefault(false)
            }
            if (sent) return
        }

        val pkg = controller.packageName.orEmpty()
        if (pkg.isNotBlank()) {
            runCatching {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                if (launchIntent != null) {
                    context.startActivity(launchIntent)
                }
            }
        }
    }

    private fun findCurrentMediaPayload(): IslandPayload.Media? {
        return when (val currentUi = orchestrator.uiState.value) {
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Compact ->
                currentUi.payload as? IslandPayload.Media
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Expanded ->
                currentUi.payload as? IslandPayload.Media
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Split ->
                (currentUi.primary as? IslandPayload.Media) ?: (currentUi.secondary as? IslandPayload.Media)
            else -> null
        }
    }

    private fun updateActiveMediaOptimisticSeek(
        targetPosMs: Long,
        durationMs: Long,
        clampedFraction: Float
    ) {
        val currentMedia = findCurrentMediaPayload() ?: return
        val now = SystemClock.elapsedRealtime()
        orchestrator.updateMedia(
            currentMedia.copy(
                anchorPositionMs = targetPosMs,
                timelineAnchorRealtimeMs = now,
                durationMs = durationMs,
                progressFraction = clampedFraction
            )
        )
    }

    private fun onSessionsUpdated(controllers: List<MediaController>) {
        clearControllerCallbacks()

        for (controller in controllers) {
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    arbitrateAndPublish(controllers)
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    arbitrateAndPublish(controllers)
                }

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) {
                    arbitrateAndPublish(controllers)
                }

                override fun onSessionDestroyed() {
                    arbitrateAndPublish(controllers.filter { it != controller })
                }
            }
            runCatching {
                controller.registerCallback(callback, mainHandler)
                registeredCallbacks[controller] = callback
            }
        }

        arbitrateAndPublish(controllers)
    }

    private fun refreshAudioRouteOrSession() {
        val activeList = registeredCallbacks.keys.toList()
        if (activeList.isNotEmpty()) {
            arbitrateAndPublish(activeList)
            return
        }
        // Aktif sistem oturumu yoksa ama simülasyon medyasındaysa aktif ses çıkış rotasını güncelle
        val currentUi = orchestrator.uiState.value
        val currentMedia = when (currentUi) {
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Compact ->
                currentUi.payload as? IslandPayload.Media
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Expanded ->
                currentUi.payload as? IslandPayload.Media
            is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Split ->
                (currentUi.primary as? IslandPayload.Media) ?: (currentUi.secondary as? IslandPayload.Media)
            else -> null
        } ?: return

        val (route, outputName) = sampleActiveAudioOutput(context)
        if (currentMedia.audioRoute != route || currentMedia.audioOutputName != outputName) {
            orchestrator.updateMedia(
                currentMedia.copy(
                    audioRoute = route,
                    audioOutputName = outputName
                )
            )
        }
    }

    /**
     * Çoklu Oturum Hakemi (Arbitration):
     * Sistemdeki tüm medya oturumlarını tarar; PLAYING veya BUFFERING olan oturum öncelik kazanır.
     */
    private fun arbitrateAndPublish(controllers: List<MediaController>) {
        val chosen = selectPrimaryController(controllers)
        primaryController = chosen

        if (chosen == null) {
            pauseAutoDismissJob?.cancel()
            orchestrator.updateMedia(null)
            return
        }

        val metadata = chosen.metadata
        val playbackState = chosen.playbackState
        val stateCode = playbackState?.state ?: PlaybackState.STATE_NONE

        if (stateCode == PlaybackState.STATE_NONE || stateCode == PlaybackState.STATE_ERROR) {
            pauseAutoDismissJob?.cancel()
            orchestrator.updateMedia(null)
            return
        }

        val isPlaying = stateCode == PlaybackState.STATE_PLAYING ||
            stateCode == PlaybackState.STATE_BUFFERING

        scheduleOrCancelPauseTimeout(isPlaying)

        val pkg = chosen.packageName.orEmpty()
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""

        if (title.isBlank() && artist.isBlank()) {
            return
        }

        val durationMs = (metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val rawPositionMs = (playbackState?.position ?: 0L).coerceAtLeast(0L)
        val anchorRealtimeMs = playbackState?.lastPositionUpdateTime?.takeIf { it > 0L }
            ?: SystemClock.elapsedRealtime()
        val speed = playbackState?.playbackSpeed?.takeIf { it > 0f } ?: 1f

        val anchor = MediaTimelineAnchor(
            anchorPositionMs = rawPositionMs,
            anchorElapsedRealtimeMs = anchorRealtimeMs,
            durationMs = durationMs,
            playbackSpeed = speed,
            isPlaying = isPlaying
        )

        val rawArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val (audioRoute, audioOutputName) = sampleActiveAudioOutput(
            context = context,
            audioAttributes = chosen.playbackInfo.audioAttributes
        )
        val friendlyAppName = resolveFriendlyAppName(context, pkg)

        syncJob?.cancel()
        syncJob = scope.launch {
            val cachePrefix = "$pkg|$title|$artist"
            val paletteEntry = paletteCache.getOrExtract(cachePrefix, rawArt)
            val payload = IslandPayload.Media(
                id = "media_$pkg",
                trackTitle = title.ifBlank { "Bilinmeyen Parça" },
                artistName = artist.ifBlank { friendlyAppName },
                albumArt = paletteEntry?.thumbnail,
                isPlaying = isPlaying,
                progressFraction = anchor.computeProgressFraction(),
                packageName = friendlyAppName,
                audioOutputName = audioOutputName,
                audioRoute = audioRoute,
                timelineAnchorRealtimeMs = anchor.anchorElapsedRealtimeMs,
                anchorPositionMs = anchor.anchorPositionMs,
                durationMs = anchor.durationMs,
                playbackSpeed = anchor.playbackSpeed,
                accentColor = paletteEntry?.oledAccentColor ?: DEFAULT_MEDIA_ACCENT
            )
            orchestrator.updateMedia(payload)
        }
    }

    internal fun selectPrimaryController(controllers: List<MediaController>): MediaController? {
        if (controllers.isEmpty()) return null
        // 1. Öncelik: Şu anda aktif olarak PLAYING veya BUFFERING durumunda olan oturum
        controllers.firstOrNull { ctrl ->
            val st = ctrl.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        }?.let { return it }

        // 2. Öncelik: PAUSED durumunda olup geçerli metadata içeren en son oturum
        controllers.firstOrNull { ctrl ->
            ctrl.playbackState?.state == PlaybackState.STATE_PAUSED && ctrl.metadata != null
        }?.let { return it }

        return controllers.firstOrNull { it.metadata != null }
    }

    /**
     * Müzik durdurulduktan 45 saniye sonra ada üzerindeki medya kapsülünü otomatik kapatır.
     */
    private fun scheduleOrCancelPauseTimeout(isPlaying: Boolean) {
        pauseAutoDismissJob?.cancel()
        if (!isPlaying) {
            pauseAutoDismissJob = scope.launch {
                delay(PAUSE_AUTO_DISMISS_TIMEOUT_MS)
                orchestrator.updateMedia(null)
            }
        }
    }

    private fun clearControllerCallbacks() {
        for ((controller, callback) in registeredCallbacks) {
            runCatching { controller.unregisterCallback(callback) }
        }
        registeredCallbacks.clear()
    }

    companion object {
        const val PAUSE_AUTO_DISMISS_TIMEOUT_MS = 45_000L
        private val DEFAULT_MEDIA_ACCENT = Color(0xFFFF2D55)

        private val DEFAULT_MEDIA_ATTRIBUTES: AudioAttributes by lazy(LazyThreadSafetyMode.NONE) {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        }

        /**
         * Sistemin o anki aktif medya ses çıkış rotasını (Hoparlör, Bluetooth veya Kablolu Kulaklık)
         * ve cihaz adını tespit eder.
         */
        fun sampleActiveAudioOutput(
            context: Context,
            audioAttributes: AudioAttributes? = null
        ): Pair<AudioOutputRoute, String> {
            val audioManager = context.getSystemService(AudioManager::class.java)
                ?: return AudioOutputRoute.SPEAKER to "Hoparlör"

            val attrs = audioAttributes ?: DEFAULT_MEDIA_ATTRIBUTES
            // API 33+ (minSdk = 34): AudioPolicyManager üzerinden doğrudan aktif medya çıkış cihazını al
            val activeRoutedDevices: List<AudioDeviceInfo> = runCatching {
                audioManager.getAudioDevicesForAttributes(attrs)
            }.getOrNull().orEmpty()

            if (activeRoutedDevices.isNotEmpty()) {
                classifyAudioDeviceList(activeRoutedDevices)?.let { return it }
            }

            // Fallback: Bağlı tüm çıkış cihazlarını kontrol et
            val allOutputDevices = runCatching {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }.getOrNull().orEmpty()

            return classifyAudioDeviceList(allOutputDevices)
                ?: (AudioOutputRoute.SPEAKER to "Hoparlör")
        }

        private fun classifyAudioDeviceList(
            devices: List<AudioDeviceInfo>
        ): Pair<AudioOutputRoute, String>? {
            // 1. Aktif Bluetooth çıkış cihazı var mı?
            val btDevice = devices.firstOrNull { device ->
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_BLE_SPEAKER,
                    AudioDeviceInfo.TYPE_BLE_BROADCAST,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_HEARING_AID -> true
                    else -> false
                }
            }
            if (btDevice != null) {
                return AudioOutputRoute.BLUETOOTH to sanitizeDeviceProductName(btDevice, "Bluetooth")
            }

            // 2. Aktif kablolu veya USB kulaklık var mı?
            val wiredDevice = devices.firstOrNull { device ->
                when (device.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY -> true
                    else -> false
                }
            }
            if (wiredDevice != null) {
                return AudioOutputRoute.HEADPHONES to sanitizeDeviceProductName(wiredDevice, "Kulaklık")
            }

            // 3. Dahili hoparlör veya ahize
            val speakerDevice = devices.firstOrNull { device ->
                device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE ||
                    device.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            }
            if (speakerDevice != null) {
                return AudioOutputRoute.SPEAKER to "Hoparlör"
            }

            return null
        }

        private fun sanitizeDeviceProductName(
            device: AudioDeviceInfo,
            fallback: String
        ): String {
            val raw = device.productName?.toString()?.trim().orEmpty()
            if (raw.isEmpty()) return fallback
            if (raw.equals(Build.MODEL, ignoreCase = true) ||
                raw.equals(Build.DEVICE, ignoreCase = true) ||
                raw.contains('.')
            ) {
                return fallback
            }
            return raw
        }

        /**
         * Ham paket adını (ör. "com.spotify.music") kullanıcı dostu uygulama adına ("Spotify") çevirir.
         */
        fun resolveFriendlyAppName(context: Context, packageName: String): String {
            if (packageName.isBlank()) return "Medya"
            val lower = packageName.lowercase()
            when {
                "spotify" in lower -> return "Spotify"
                "youtube.music" in lower || "apps.youtube.music" in lower -> return "YT Music"
                "youtube" in lower -> return "YouTube"
                "apple.android.music" in lower -> return "Apple Music"
                "deezer" in lower -> return "Deezer"
                "tidal" in lower -> return "Tidal"
                "soundcloud" in lower -> return "SoundCloud"
            }
            val pm = context.packageManager
            val appLabel = runCatching {
                val appInfo = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(appInfo).toString().trim()
            }.getOrNull()
            if (!appLabel.isNullOrBlank() && !appLabel.contains('.')) {
                return appLabel
            }
            return packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
