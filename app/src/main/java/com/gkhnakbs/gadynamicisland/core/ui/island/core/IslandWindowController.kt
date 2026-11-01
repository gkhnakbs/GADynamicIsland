package com.gkhnakbs.gadynamicisland.core.ui.island.core

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.runtime.Immutable
import androidx.lifecycle.Lifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

@Immutable
data class CutoutGeometry(
    val centerX: Int = 0, // Ekran ortasına göre X sapması (px)
    val topY: Int = 0,    // Üst kenardan boşluk (px)
    val widthPx: Int = 96,
    val heightPx: Int = 96,
    val widthDp: Float = 32f
)

/**
 * Her animasyon karesinde IPC (updateViewLayout) çağrısı yapmayı önleyen Hibrit Bounding-Box yöneticisi.
 * Kamera deliğinin (DisplayCutout) koordinatlarını otomatik bulur ve yalnızca durum profili
 * (WindowBoundsProfile) veya odak durumu değiştiğinde pencere boyutunu günceller.
 */
class IslandWindowController(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private val density: Float
        get() = context.resources.displayMetrics.density

    private var isViewAttached = false
    private var currentProfile: WindowBoundsProfile? = null
    private var currentFocusable: Boolean = false

    private val _cutoutGeometryFlow = MutableStateFlow(
        CutoutGeometry(
            centerX = 0,
            topY = dpToPx(6),
            widthPx = dpToPx(32),
            heightPx = dpToPx(32),
            widthDp = 32f
        )
    )
    val cutoutGeometryFlow: StateFlow<CutoutGeometry> = _cutoutGeometryFlow.asStateFlow()

    var cutoutGeometry: CutoutGeometry
        get() = _cutoutGeometryFlow.value
        private set(value) {
            _cutoutGeometryFlow.value = value
        }

    // Kullanıcı ince ayar (kalibrasyon) ofsetleri (0.5dp hassasiyet desteği)
    var userOffsetXInPx: Int = 0
    var userOffsetYInPx: Int = 0

    val layoutParams = WindowManager.LayoutParams().apply {
        type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        format = PixelFormat.TRANSLUCENT
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        width = 0
        height = 0
        flags = BASE_COMPACT_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    companion object {
        private const val BASE_COMPACT_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        private const val BASE_EXPANDED_FLAGS =
            BASE_COMPACT_FLAGS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    }

    fun attachView(composeView: View) {
        if (isViewAttached) return
        windowManager.addView(composeView, layoutParams)
        isViewAttached = true

        // Görünüm eklendikten hemen sonra fiziksel kamera deliği (DisplayCutout) koordinatlarını oku
        composeView.post {
            detectDisplayCutout(composeView)
        }
    }

    fun detachView(composeView: View) {
        if (!isViewAttached) return
        runCatching { windowManager.removeViewImmediate(composeView) }
        isViewAttached = false
        currentProfile = null
        currentFocusable = false
    }

    /**
     * Fiziksel kamera deliğinin ekran üzerindeki tam koordinatlarını hesaplar.
     */
    fun detectDisplayCutout(rootView: View) {
        val insets: WindowInsets = rootView.rootWindowInsets ?: return
        val cutout = insets.displayCutout

        val topRect = cutout?.boundingRectTop?.takeIf { !it.isEmpty }
        val primaryRect: Rect? = topRect ?: cutout?.boundingRects?.firstOrNull()

        val newGeometry = if (primaryRect != null && !primaryRect.isEmpty) {
            val screenWidth = windowManager.currentWindowMetrics.bounds.width()
            val cutoutCenter = primaryRect.centerX()
            val offsetFromScreenCenter = cutoutCenter - (screenWidth / 2)
            val widthPx = primaryRect.width()

            CutoutGeometry(
                centerX = offsetFromScreenCenter,
                topY = primaryRect.top.coerceAtLeast(dpToPx(4)),
                widthPx = widthPx,
                heightPx = primaryRect.height(),
                widthDp = (widthPx / density).coerceIn(20f, 120f)
            )
        } else {
            // Cihazda raporlanan kesit yoksa varsayılan üst-orta hizalama
            CutoutGeometry(
                centerX = 0,
                topY = dpToPx(6),
                widthPx = dpToPx(32),
                heightPx = dpToPx(32),
                widthDp = 32f
            )
        }

        val geometryChanged = cutoutGeometry != newGeometry
        cutoutGeometry = newGeometry

        if (geometryChanged && isViewAttached && currentProfile != null && currentProfile != WindowBoundsProfile.ZERO_HIDDEN) {
            val targetX = newGeometry.centerX + userOffsetXInPx
            val targetY = newGeometry.topY + userOffsetYInPx
            if (layoutParams.x != targetX || layoutParams.y != targetY) {
                layoutParams.x = targetX
                layoutParams.y = targetY
                windowManager.updateViewLayout(rootView, layoutParams)
            }
        }
    }

    /**
     * IslandServiceBridge üzerinden gelen piksel (px) cinsinden X/Y kalibrasyon ofsetlerini
     * anlık olarak uygular.
     */
    fun updateUserOffsetsInPx(composeView: View?, offsetXPx: Int, offsetYPx: Int) {
        if (userOffsetXInPx == offsetXPx && userOffsetYInPx == offsetYPx) return
        userOffsetXInPx = offsetXPx
        userOffsetYInPx = offsetYPx

        if (isViewAttached && composeView != null && currentProfile != null && currentProfile != WindowBoundsProfile.ZERO_HIDDEN) {
            layoutParams.x = cutoutGeometry.centerX + userOffsetXInPx
            layoutParams.y = cutoutGeometry.topY + userOffsetYInPx
            windowManager.updateViewLayout(composeView, layoutParams)
        }
    }

    /**
     * OEM sapmaları için 0.5dp hassasiyetinde kullanıcı kalibrasyon ofsetlerini günceller.
     */
    fun updateUserCalibrationDp(composeView: View?, offsetXDp: Float, offsetYDp: Float) {
        updateUserOffsetsInPx(
            composeView = composeView,
            offsetXPx = (offsetXDp * density).roundToInt(),
            offsetYPx = (offsetYDp * density).roundToInt()
        )
    }

    /**
     * Sadece WindowBoundsProfile veya klavye odak ihtiyacı değiştiğinde tek bir IPC çağrısı yapar.
     */
    fun applyBoundsProfile(
        composeView: View,
        lifecycleOwner: OverlayLifecycleOwner,
        profile: WindowBoundsProfile,
        requiresKeyboardFocus: Boolean = false
    ) {
        if (!isViewAttached) return
        val effectiveFocusable = profile == WindowBoundsProfile.EXPANDED_CARD && requiresKeyboardFocus
        if (currentProfile == profile && currentFocusable == effectiveFocusable) return

        currentProfile = profile
        currentFocusable = effectiveFocusable

        when (profile) {
            WindowBoundsProfile.ZERO_HIDDEN -> {
                lifecycleOwner.moveToState(Lifecycle.State.CREATED)
                composeView.visibility = View.GONE
                layoutParams.width = 0
                layoutParams.height = 0
                layoutParams.flags = BASE_COMPACT_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                windowManager.updateViewLayout(composeView, layoutParams)
            }

            WindowBoundsProfile.COMPACT_PILL -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthDp = 176,
                    heightDp = 40,
                    watchOutsideTouch = false,
                    focusable = false
                )
            }

            WindowBoundsProfile.SPLIT_METABALL -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthDp = 240,
                    heightDp = 42,
                    watchOutsideTouch = false,
                    focusable = false
                )
            }

            WindowBoundsProfile.EXPANDED_CARD -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthDp = 372,
                    heightDp = 196,
                    watchOutsideTouch = true,
                    focusable = effectiveFocusable
                )
            }
        }
    }

    /**
     * Android 10+ Pano (Clipboard) "Focus-Pulse" çözümü için pencereye 20-30ms odak kazandırıp geri alır.
     */
    fun setTemporaryFocusPulse(composeView: View, enableFocus: Boolean) {
        if (!isViewAttached) return
        val baseFlags = if (currentProfile == WindowBoundsProfile.EXPANDED_CARD) {
            BASE_EXPANDED_FLAGS
        } else {
            BASE_COMPACT_FLAGS
        }
        val shouldBeFocusable = enableFocus || currentFocusable
        val newFlags = if (shouldBeFocusable) {
            baseFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            baseFlags
        }
        if (layoutParams.flags != newFlags) {
            layoutParams.flags = newFlags
            windowManager.updateViewLayout(composeView, layoutParams)
        }
    }

    private fun updateDimensionsAndFlags(
        composeView: View,
        widthDp: Int,
        heightDp: Int,
        watchOutsideTouch: Boolean,
        focusable: Boolean
    ) {
        layoutParams.width = dpToPx(widthDp)
        layoutParams.height = dpToPx(heightDp)
        layoutParams.x = cutoutGeometry.centerX + userOffsetXInPx
        layoutParams.y = cutoutGeometry.topY + userOffsetYInPx

        val baseFlags = if (watchOutsideTouch) BASE_EXPANDED_FLAGS else BASE_COMPACT_FLAGS
        layoutParams.flags = if (focusable) {
            baseFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            baseFlags
        }

        windowManager.updateViewLayout(composeView, layoutParams)
    }

    private fun dpToPx(dp: Int): Int = (dp * density).roundToInt()
}
