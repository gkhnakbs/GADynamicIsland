package com.gkhnakbs.gadynamicisland.core.ui.island.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import com.gkhnakbs.gadynamicisland.core.ui.island.core.MediaTransportActions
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
    private var listenerComponent: ComponentName? = null
    private var isStarted = false

    private val registeredCallbacks = HashMap<MediaController, MediaController.Callback>()
    private var primaryController: MediaController? = null
    private var pauseAutoDismissJob: Job? = null
    private var syncJob: Job? = null

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        onSessionsUpdated(controllers.orEmpty())
    }

    fun start(notificationListenerComponent: ComponentName) {
        if (isStarted) return
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return
        mediaSessionManager = manager
        listenerComponent = notificationListenerComponent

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

        syncJob?.cancel()
        syncJob = scope.launch {
            val cachePrefix = "$pkg|$title|$artist"
            val paletteEntry = paletteCache.getOrExtract(cachePrefix, rawArt)
            val payload = IslandPayload.Media(
                id = "media_$pkg",
                trackTitle = title.ifBlank { "Bilinmeyen Parça" },
                artistName = artist.ifBlank { pkg.substringAfterLast('.') },
                albumArt = paletteEntry?.thumbnail,
                isPlaying = isPlaying,
                progressFraction = anchor.computeProgressFraction(),
                packageName = pkg,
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
    }
}
