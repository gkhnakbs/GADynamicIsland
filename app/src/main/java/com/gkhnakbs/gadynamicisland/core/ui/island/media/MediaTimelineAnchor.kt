package com.gkhnakbs.gadynamicisland.core.ui.island.media

import android.os.SystemClock
import androidx.compose.runtime.Immutable

/**
 * Sıfır-Polling Zaman Çapası (MediaTimelineAnchor):
 * Şarkı çalarken her saniye Coroutine (while(isPlaying) { delay(1000) }) çalıştırmak yerine;
 * yalnızca son bilinen konum (anchorPositionMs), sistem zaman damgası (anchorElapsedRealtimeMs)
 * ve oynatma hızı (playbackSpeed) saklanır.
 * Gerçek zamanlı şarkı süresi yalnızca çizim (Draw/Layout) katmanında matematiksel
 * ekstrapolasyon ile hesaplanır (%0 arka plan polling).
 */
@Immutable
data class MediaTimelineAnchor(
    val anchorPositionMs: Long = 0L,
    val anchorElapsedRealtimeMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val isPlaying: Boolean = false
) {
    /**
     * Verilen elapsedRealtime zaman damgasına göre anlık medya konumunu (ms)
     * sıfır tahsisli matematiksel ekstrapolasyon ile hesaplar.
     */
    fun computeCurrentPositionMs(
        nowElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    ): Long {
        val safeDuration = durationMs.coerceAtLeast(0L)
        val basePos = anchorPositionMs.coerceAtLeast(0L)

        if (!isPlaying || playbackSpeed == 0f || anchorElapsedRealtimeMs <= 0L) {
            return if (safeDuration > 0L) basePos.coerceAtMost(safeDuration) else basePos
        }

        val elapsedDeltaMs = (nowElapsedRealtimeMs - anchorElapsedRealtimeMs).coerceAtLeast(0L)
        val extrapolatedMs = basePos + (elapsedDeltaMs * playbackSpeed).toLong()
        return if (safeDuration > 0L) {
            extrapolatedMs.coerceIn(0L, safeDuration)
        } else {
            extrapolatedMs.coerceAtLeast(0L)
        }
    }

    /**
     * Anlık ilerleme oranını [0f..1f] aralığında hesaplar.
     */
    fun computeProgressFraction(
        nowElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    ): Float {
        if (durationMs <= 0L) return 0f
        val currentMs = computeCurrentPositionMs(nowElapsedRealtimeMs)
        return (currentMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}
