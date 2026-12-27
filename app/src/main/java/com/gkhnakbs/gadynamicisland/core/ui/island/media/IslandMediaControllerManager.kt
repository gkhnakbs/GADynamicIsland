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
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSession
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
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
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
    private val favoritedTrackKeys = HashSet<String>()
    private var activeControllers: List<MediaController> = emptyList()
    private var primaryController: MediaController? = null
    private var activePlayingSessionToken: MediaSession.Token? = null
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
        activeControllers = emptyList()
        primaryController = null
        activePlayingSessionToken = null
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
        val currentMedia = when (val currentUi = orchestrator.uiState.value) {
            is IslandUiState.Compact ->
                currentUi.payload as? IslandPayload.Media
            is IslandUiState.Expanded ->
                currentUi.payload as? IslandPayload.Media
            is IslandUiState.Split ->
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
        controller?.transportControls?.skipToNext()
    }

    override fun skipToPrevious() {
        val controller = primaryController
        controller?.transportControls?.skipToPrevious()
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

    override fun toggleFavorite() {
        val currentMedia = orchestrator.currentMedia ?: findCurrentMediaPayload() ?: return
        val nextFavorite = !currentMedia.isFavorite

        val controller = primaryController
        if (controller != null) {
            val pkg = controller.packageName.orEmpty()
            val metadata = controller.metadata
            val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: currentMedia.trackTitle
            val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: currentMedia.artistName
            val trackKey = "$pkg|$title|$artist"

            synchronized(favoritedTrackKeys) {
                if (nextFavorite) {
                    favoritedTrackKeys.add(trackKey)
                } else {
                    favoritedTrackKeys.remove(trackKey)
                }
            }

            // 1. Medya oturumunda (Spotify, YT Music, Apple Music vb.) CustomAction varsa tetikle
            val customActions = controller.playbackState?.customActions.orEmpty()
            val favoriteAction = findFavoriteCustomAction(customActions, nextFavorite)
            if (favoriteAction != null) {
                runCatching {
                    controller.transportControls.sendCustomAction(favoriteAction, favoriteAction.extras)
                }
            }

            // 2. Medya oturumu Rating API destekliyorsa (veya fallback olarak) setRating gönder
            runCatching {
                val rating = when (controller.ratingType) {
                    Rating.RATING_THUMB_UP_DOWN -> Rating.newThumbRating(nextFavorite)
                    Rating.RATING_3_STARS -> Rating.newStarRating(Rating.RATING_3_STARS, if (nextFavorite) 3f else 0f)
                    Rating.RATING_4_STARS -> Rating.newStarRating(Rating.RATING_4_STARS, if (nextFavorite) 4f else 0f)
                    Rating.RATING_5_STARS -> Rating.newStarRating(Rating.RATING_5_STARS, if (nextFavorite) 5f else 0f)
                    Rating.RATING_PERCENTAGE -> Rating.newPercentageRating(if (nextFavorite) 100f else 0f)
                    else -> Rating.newHeartRating(nextFavorite)
                }
                controller.transportControls.setRating(rating)
            }
        }

        // Anında (0ms gecikmeyle) Dinamik Ada üzerindeki kalp durumunu güncelle
        orchestrator.updateMedia(
            currentMedia.copy(isFavorite = nextFavorite)
        )
    }

    override fun openSourceApp() {
        val controller = primaryController ?: return
        val sessionPi = controller.sessionActivity
        if (sessionPi != null) {
            val sent = runCatching {
                val options = createBackgroundLaunchBundle()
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

    private fun createBackgroundLaunchBundle(): android.os.Bundle? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                )
                .toBundle()
        } else {
            null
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
        activeControllers = controllers

        for (controller in controllers) {
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    arbitrateAndPublish(activeControllers)
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    arbitrateAndPublish(activeControllers)
                }

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) {
                    arbitrateAndPublish(activeControllers)
                }

                override fun onSessionDestroyed() {
                    activeControllers = activeControllers.filter { it != controller }
                    arbitrateAndPublish(activeControllers)
                }
            }
            runCatching {
                controller.registerCallback(callback, mainHandler)
                registeredCallbacks[controller] = callback
            }
        }

        arbitrateAndPublish(activeControllers)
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
            syncJob?.cancel()
            pauseAutoDismissJob?.cancel()
            activePlayingSessionToken = null
            orchestrator.updateMedia(null)
            return
        }

        val metadata = chosen.metadata
        val playbackState = chosen.playbackState
        val stateCode = playbackState?.state ?: PlaybackState.STATE_NONE

        if (stateCode == PlaybackState.STATE_NONE || stateCode == PlaybackState.STATE_ERROR) {
            syncJob?.cancel()
            pauseAutoDismissJob?.cancel()
            activePlayingSessionToken = null
            orchestrator.updateMedia(null)
            return
        }

        if (stateCode == PlaybackState.STATE_PLAYING) {
            activePlayingSessionToken = chosen.sessionToken
        }

        val isPlaying = stateCode == PlaybackState.STATE_PLAYING ||
            (stateCode == PlaybackState.STATE_BUFFERING && chosen.sessionToken == activePlayingSessionToken)

        if (!isPlaying && (orchestrator.currentMedia == null || chosen.sessionToken != activePlayingSessionToken)) {
            syncJob?.cancel()
            pauseAutoDismissJob?.cancel()
            activePlayingSessionToken = null
            orchestrator.updateMedia(null)
            return
        }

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
            val isFavorite = resolveIsFavorite(
                metadata = metadata,
                playbackState = playbackState,
                trackKey = cachePrefix
            )
            val paletteEntry = paletteCache.getOrExtract(cachePrefix, rawArt)
            val payload = IslandPayload.Media(
                id = "media_$pkg",
                trackTitle = title.ifBlank { "Bilinmeyen Parça" },
                artistName = artist.ifBlank { friendlyAppName },
                albumArt = paletteEntry?.thumbnail,
                isPlaying = isPlaying,
                isFavorite = isFavorite,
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
            if (!isEffectivelySameMediaPayload(orchestrator.currentMedia, payload)) {
                orchestrator.updateMedia(payload)
            }
        }
    }

    private fun resolveIsFavorite(
        metadata: MediaMetadata?,
        playbackState: PlaybackState?,
        trackKey: String
    ): Boolean {
        val userRating = runCatching {
            metadata?.getRating(MediaMetadata.METADATA_KEY_USER_RATING)
        }.getOrNull()
        if (userRating != null && userRating.isRated) {
            return when (userRating.ratingStyle) {
                Rating.RATING_HEART -> userRating.hasHeart()
                Rating.RATING_THUMB_UP_DOWN -> userRating.isThumbUp
                Rating.RATING_3_STARS, Rating.RATING_4_STARS, Rating.RATING_5_STARS ->
                    userRating.starRating >= 3f
                Rating.RATING_PERCENTAGE -> userRating.percentRating >= 50f
                else -> false
            }
        }

        val customActions = playbackState?.customActions.orEmpty()
        for (action in customActions) {
            val id = action.action.lowercase()
            val name = action.name.toString().lowercase()
            val combined = "$id $name"
            if ("unfavorite" in combined ||
                "unlike" in combined ||
                "remove_from_collection" in combined ||
                "remove_from_library" in combined ||
                "heart_on" in combined ||
                "favorite_on" in combined ||
                "thumb_up_on" in combined ||
                "favorilerden çıkar" in combined ||
                "beğeniyi kaldır" in combined
            ) {
                synchronized(favoritedTrackKeys) { favoritedTrackKeys.add(trackKey) }
                return true
            }
        }

        return synchronized(favoritedTrackKeys) { trackKey in favoritedTrackKeys }
    }

    private fun findFavoriteCustomAction(
        customActions: List<PlaybackState.CustomAction>,
        targetFavorite: Boolean
    ): PlaybackState.CustomAction? {
        if (customActions.isEmpty()) return null
        val candidates = customActions.filter { action ->
            val combined = "${action.action} ${action.name}".lowercase()
            val isNegativeThumb = "dislike" in combined || "thumb_down" in combined || "thumbs_down" in combined
            !isNegativeThumb && (
                "like" in combined ||
                    "fav" in combined ||
                    "heart" in combined ||
                    "thumb_up" in combined ||
                    "thumbs_up" in combined ||
                    "thumbsup" in combined ||
                    "collection" in combined ||
                    "library" in combined ||
                    "save" in combined ||
                    "love" in combined ||
                    "star" in combined ||
                    "beğen" in combined ||
                    "begen" in combined ||
                    "favori" in combined ||
                    "kalp" in combined
                )
        }
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()

        return if (targetFavorite) {
            candidates.firstOrNull { action ->
                val c = "${action.action} ${action.name}".lowercase()
                "unfav" !in c && "unlike" !in c && "remove" !in c
            } ?: candidates.first()
        } else {
            candidates.firstOrNull { action ->
                val c = "${action.action} ${action.name}".lowercase()
                "unfav" in c || "unlike" in c || "remove" in c
            } ?: candidates.first()
        }
    }

    internal fun selectPrimaryController(controllers: List<MediaController>): MediaController? {
        if (controllers.isEmpty()) return null
        // 1. Öncelik: Şu anda aktif olarak PLAYING durumunda olan oturum
        controllers.firstOrNull { ctrl ->
            ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
        }?.let { return it }

        // 2. Öncelik: Daha önce PLAYING olmuş ve şu an adada gösterilmekte olan oturum (BUFFERING / PAUSED)
        val activeToken = activePlayingSessionToken
        if (orchestrator.currentMedia != null && activeToken != null) {
            controllers.firstOrNull { ctrl ->
                ctrl.sessionToken == activeToken &&
                    ctrl.metadata != null &&
                    (ctrl.playbackState?.state == PlaybackState.STATE_BUFFERING ||
                        ctrl.playbackState?.state == PlaybackState.STATE_PAUSED)
            }?.let { return it }
        }

        return null
    }

    /**
     * Müzik durdurulduktan 45 saniye sonra ada üzerindeki medya kapsülünü otomatik kapatır.
     */
    private fun scheduleOrCancelPauseTimeout(isPlaying: Boolean) {
        pauseAutoDismissJob?.cancel()
        if (!isPlaying) {
            pauseAutoDismissJob = scope.launch {
                delay(PAUSE_AUTO_DISMISS_TIMEOUT_MS)
                activePlayingSessionToken = null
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
        const val MEDIA_POSITION_DEDUP_TOLERANCE_MS = 500L
        private val DEFAULT_MEDIA_ACCENT = Color(0xFFFF2D55)

        internal fun isEffectivelySameMediaPayload(
            prev: IslandPayload.Media?,
            next: IslandPayload.Media
        ): Boolean {
            if (prev == null) return false
            if (prev.id != next.id ||
                prev.trackTitle != next.trackTitle ||
                prev.artistName != next.artistName ||
                prev.albumArt != next.albumArt ||
                prev.isPlaying != next.isPlaying ||
                prev.isFavorite != next.isFavorite ||
                prev.packageName != next.packageName ||
                prev.audioOutputName != next.audioOutputName ||
                prev.audioRoute != next.audioRoute ||
                prev.durationMs != next.durationMs ||
                prev.playbackSpeed != next.playbackSpeed ||
                prev.accentColor != next.accentColor
            ) {
                return false
            }
            val prevAnchor = MediaTimelineAnchor(
                anchorPositionMs = prev.anchorPositionMs,
                anchorElapsedRealtimeMs = prev.timelineAnchorRealtimeMs,
                durationMs = prev.durationMs,
                playbackSpeed = prev.playbackSpeed,
                isPlaying = prev.isPlaying
            )
            val prevProjectedMs = prevAnchor.computeCurrentPositionMs(next.timelineAnchorRealtimeMs)
            return kotlin.math.abs(prevProjectedMs - next.anchorPositionMs) <= MEDIA_POSITION_DEDUP_TOLERANCE_MS
        }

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
            // API 33+ (TIRAMISU): AudioPolicyManager üzerinden doğrudan aktif medya çıkış cihazını al
            val activeRoutedDevices: List<AudioDeviceInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    audioManager.getAudioDevicesForAttributes(attrs)
                }.getOrNull().orEmpty()
            } else {
                emptyList()
            }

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
