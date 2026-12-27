package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import android.util.Log
import android.view.View
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sıfır varsayılan maliyetli (isEnabled == false) teşhis ve yeniden-bileşim (recomposition) sayaçları.
 * Yalnızca Macrobenchmark senaryoları veya gizli Motion Debug Paneli açıkken artırılır.
 */
object IslandDiagnostics {
    const val LOG_TAG = "ISLAND_BENCH_RECOMP"

    @Volatile
    var isEnabled: Boolean = false

    val hostRecompositions = AtomicInteger(0)
    val compactRecompositions = AtomicInteger(0)
    val expandedMediaRecompositions = AtomicInteger(0)
    val expandedTimerRecompositions = AtomicInteger(0)
    val splitRecompositions = AtomicInteger(0)
    val accessibilityEventsReceived = AtomicInteger(0)

    // Deterministik animasyon/pencere gözlem sinyalleri (sabit sleep yerine gerçek durum bekleme)
    val isHostMorphRunning = MutableStateFlow(false)
    val hostMorphCompletedSeq = MutableStateFlow(0L)
    val isSplitMorphRunning = MutableStateFlow(false)
    val splitMorphCompletedSeq = MutableStateFlow(0L)
    val overlayAttached = MutableStateFlow(false)

    @Volatile
    var overlayViewRef: WeakReference<View>? = null

    fun reset() {
        hostRecompositions.set(0)
        compactRecompositions.set(0)
        expandedMediaRecompositions.set(0)
        expandedTimerRecompositions.set(0)
        splitRecompositions.set(0)
        accessibilityEventsReceived.set(0)
    }

    fun snapshotSummary(label: String = "snapshot"): String {
        return "$label host=${hostRecompositions.get()} " +
            "compact=${compactRecompositions.get()} " +
            "mediaExp=${expandedMediaRecompositions.get()} " +
            "timerExp=${expandedTimerRecompositions.get()} " +
            "split=${splitRecompositions.get()} " +
            "a11yEvents=${accessibilityEventsReceived.get()}"
    }

    fun logSnapshot(label: String) {
        Log.i(LOG_TAG, snapshotSummary(label))
    }
}
