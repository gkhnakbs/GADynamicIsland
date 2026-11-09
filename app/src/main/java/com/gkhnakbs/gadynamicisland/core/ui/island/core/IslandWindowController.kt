package com.gkhnakbs.gadynamicisland.core.ui.island.core

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Display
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
    val centerX: Int = 0,                 // Ekran ortasına göre X sapması (px)
    val topY: Int = 0,                    // Üst kenardan boşluk (px)
    val widthPx: Int = 96,
    val heightPx: Int = 96,
    val widthDp: Float = 32f,             // Kamera deliği genişliği (dp)
    val compactHeightDp: Float = 38f,     // Cihazın statusBar ve kamera deliğine göre dinamik Compact yüksekliği (dp)
    val compactWidthDp: Float = 172f,     // Cihaz ekran genişliğine göre dar Compact genişliği (dp)
    val wideCompactWidthDp: Float = 248f, // Aktif görüşme ve OTP kodları için geniş Compact genişliği (dp)
    val splitWidthDp: Float = 220f,       // Cihaz ekran genişliğine göre dinamik Split genişliği (dp)
    val expandedWidthDp: Float = 364f,    // Tam ekran genişliği - yatay padding (fillMaxWidth + padding) (dp)
    val statusBarClearanceDp: Float = 42f // Genişletilmiş kart içi üst kamera/statusBar boşluğu (dp)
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
    private var currentUntouchable: Boolean = true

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
        windowAnimations = 0
        flags = BASE_COMPACT_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        runCatching {
            val privateFlagsField = WindowManager.LayoutParams::class.java.getDeclaredField("privateFlags")
            privateFlagsField.isAccessible = true
            privateFlagsField.setInt(this, privateFlagsField.getInt(this) or PRIVATE_FLAG_NO_MOVE_ANIMATION)
        }
    }

    companion object {
        private const val PRIVATE_FLAG_NO_MOVE_ANIMATION = 0x00000040
        private const val EXPANDED_HORIZONTAL_MARGIN_DP = 14f
        private const val EXPANDED_BASE_WINDOW_HEIGHT_DP = 192

        private const val BASE_COMPACT_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        private const val BASE_EXPANDED_FLAGS =
            BASE_COMPACT_FLAGS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH

        /**
         * Cihazın gerçek DisplayCutout (cutoutPath + boundingRectTop), WindowInsets.Type.statusBars()
         * ve ekran genişliği metriklerini okuyarak her telefonda kamera deliğini %100 örten, status bar ile
         * aynı hizada duran ve genişliği ekran genişliğine göre (fillMaxWidth + padding) ölçeklenen
         * CutoutGeometry nesnesini hesaplar.
         */
        fun computeCutoutGeometry(
            context: Context,
            windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)
        ): CutoutGeometry {
            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            fun dpPx(dp: Float): Int = (dp * density).roundToInt()

            val displayManager = context.getSystemService(DisplayManager::class.java)
            val defaultDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            val maxWindowMetrics = runCatching { windowManager?.maximumWindowMetrics }.getOrNull()

            val cutout = defaultDisplay?.cutout
                ?: maxWindowMetrics?.windowInsets?.displayCutout

            val topRect = cutout?.boundingRectTop?.takeIf { !it.isEmpty }
            val primaryRect: Rect? = topRect ?: cutout?.boundingRects?.firstOrNull()

            val screenWidthPx = maxWindowMetrics?.bounds?.width()
                ?.takeIf { it > 0 }
                ?: context.resources.displayMetrics.widthPixels
            val screenWidthDp = (screenWidthPx / density).coerceAtLeast(320f)

            val statusBarInsetPx = maxWindowMetrics?.windowInsets
                ?.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                )?.top
                ?.takeIf { it > 0 }
                ?: run {
                    val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
                    if (resId > 0) context.resources.getDimensionPixelSize(resId) else dpPx(36f)
                }

            // API 31+ cutoutPath: Kamera deliğinin gerçek dairesel sınırlarını (top > 0, bottom) verir.
            // (Ör. Pixel 9 Pro XL'de boundingRectTop [0..159] iken cutoutPath [52.5..146.5] dairesidir).
            val pathBounds = RectF()
            val hasExactLensPath = runCatching {
                val p = cutout?.cutoutPath
                if (p != null) {
                    p.computeBounds(pathBounds, true)
                    !pathBounds.isEmpty && pathBounds.height() > dpPx(8f)
                } else {
                    false
                }
            }.getOrDefault(false)

            // Genişletilmiş görünüm: fillMaxWidth + yatay padding (ekranın sol ve sağından 14.dp boşluk)
            val expandedWidthDp = (screenWidthDp - (EXPANDED_HORIZONTAL_MARGIN_DP * 2f))
                .coerceAtLeast(280f)

            if (primaryRect != null && !primaryRect.isEmpty && screenWidthPx > 0) {
                val cutoutCenter = if (hasExactLensPath) {
                    pathBounds.centerX().roundToInt()
                } else {
                    primaryRect.centerX()
                }
                val rawOffsetFromCenter = cutoutCenter - (screenWidthPx / 2)
                val offsetFromScreenCenter = if (kotlin.math.abs(rawOffsetFromCenter) <= dpPx(4f)) {
                    0
                } else {
                    rawOffsetFromCenter
                }

                val holeWidthPx = if (hasExactLensPath) {
                    pathBounds.width().roundToInt().coerceAtLeast(primaryRect.width())
                } else {
                    primaryRect.width()
                }
                val cutoutWidthDp = ((holeWidthPx / density) + 8f).coerceIn(28f, 120f)

                val statusBarBottomPx = maxOf(
                    statusBarInsetPx,
                    cutout?.safeInsetTop ?: 0,
                    primaryRect.bottom
                )

                val topY: Int
                val compactHeightPx: Int

                if (hasExactLensPath && pathBounds.top > dpPx(2f)) {
                    // Kamera dairesinin altından status bar bitimine kadar olan simetrik çerçeve payı (en az 4.5dp)
                    val bottomRimPx = (statusBarBottomPx - pathBounds.bottom)
                        .coerceIn(dpPx(4.5f).toFloat(), dpPx(7f).toFloat())
                    topY = (pathBounds.top - bottomRimPx).roundToInt().coerceAtLeast(dpPx(3f))
                    val targetBottomY = maxOf(
                        statusBarBottomPx,
                        (pathBounds.bottom + bottomRimPx).roundToInt()
                    )
                    compactHeightPx = (targetBottomY - topY).coerceIn(dpPx(36f), dpPx(56f))
                } else {
                    // cutoutPath yoksa: primaryRect.top > 0 ise üstten 3.5dp pay bırak,
                    // alt kenarı ise hem statusBarBottomPx hem de primaryRect.bottom + 4.5dp altına indir
                    topY = if (primaryRect.top > dpPx(3f)) {
                        (primaryRect.top - dpPx(3.5f)).coerceIn(dpPx(3f), dpPx(8f))
                    } else {
                        dpPx(4f)
                    }
                    val targetBottomY = maxOf(
                        statusBarBottomPx,
                        primaryRect.bottom + dpPx(4.5f)
                    )
                    compactHeightPx = (targetBottomY - topY).coerceIn(dpPx(36f), dpPx(56f))
                }

                val compactHeightDp = (compactHeightPx / density).coerceIn(36f, 54f)
                val compactWidthDp = maxOf(
                    screenWidthDp * 0.42f,
                    cutoutWidthDp + compactHeightDp * 2.0f + 36f
                ).coerceIn(160f, 196f)
                val wideCompactWidthDp = (compactWidthDp + 68f)
                    .coerceIn(244f, (expandedWidthDp - 24f).coerceAtLeast(244f))
                val splitWidthDp = compactWidthDp + 10f + compactHeightDp
                val statusBarClearanceDp = (compactHeightDp + 6f).coerceAtLeast(34f)

                return CutoutGeometry(
                    centerX = offsetFromScreenCenter,
                    topY = topY,
                    widthPx = holeWidthPx,
                    heightPx = compactHeightPx,
                    widthDp = cutoutWidthDp,
                    compactHeightDp = compactHeightDp,
                    compactWidthDp = compactWidthDp,
                    wideCompactWidthDp = wideCompactWidthDp,
                    splitWidthDp = splitWidthDp,
                    expandedWidthDp = expandedWidthDp,
                    statusBarClearanceDp = statusBarClearanceDp
                )
            } else {
                val topY = dpPx(5f)
                val compactHeightPx = (statusBarInsetPx - topY).coerceIn(dpPx(36f), dpPx(48f))
                val compactHeightDp = (compactHeightPx / density).coerceIn(36f, 48f)
                val compactWidthDp = (screenWidthDp * 0.42f).coerceIn(160f, 192f)
                val wideCompactWidthDp = (compactWidthDp + 68f)
                    .coerceIn(244f, (expandedWidthDp - 24f).coerceAtLeast(244f))
                val splitWidthDp = compactWidthDp + 10f + compactHeightDp
                return CutoutGeometry(
                    centerX = 0,
                    topY = topY,
                    widthPx = dpPx(32f),
                    heightPx = compactHeightPx,
                    widthDp = 32f,
                    compactHeightDp = compactHeightDp,
                    compactWidthDp = compactWidthDp,
                    wideCompactWidthDp = wideCompactWidthDp,
                    splitWidthDp = splitWidthDp,
                    expandedWidthDp = expandedWidthDp,
                    statusBarClearanceDp = (compactHeightDp + 6f).coerceAtLeast(34f)
                )
            }
        }
    }

    init {
        // Servis bağlandığı ilk karede WindowMetrics üzerinden kamera deliğini senkron oku
        detectDisplayCutout(null)
    }

    fun attachView(composeView: View) {
        if (isViewAttached) return
        detectDisplayCutout(composeView)
        windowManager.addView(composeView, layoutParams)
        isViewAttached = true

        // Görünüm eklendikten hemen sonra fiziksel kamera deliği (DisplayCutout) koordinatlarını doğrula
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
     * Fiziksel kamera deliğinin (DisplayCutout) ekran üzerindeki tam koordinatlarını hesaplar.
     *
     * ÖNEMLİ: rootView.rootWindowInsets KULLANILMAZ; çünkü daraltılmış (ör. 192.dp genişliğinde)
     * bir erişilebilirlik penceresinde rootWindowInsets pencere-içi (window-local) koordinat döner
     * ve ekran merkezinden çıkarıldığında adayı sola (-288px vb.) kaydırır.
     * Bunun yerine her zaman tam ekran (global display) koordinat uzayındaki Display.getCutout()
     * ve maximumWindowMetrics kullanılır.
     */
    fun detectDisplayCutout(rootView: View? = null) {
        val newGeometry = computeCutoutGeometry(context, windowManager)

        val geometryChanged = cutoutGeometry != newGeometry
        cutoutGeometry = newGeometry
        IslandServiceBridge.updateCutoutGeometry(newGeometry)

        val activeProfile = currentProfile
        if (geometryChanged && isViewAttached && rootView != null && activeProfile != null && activeProfile != WindowBoundsProfile.ZERO_HIDDEN) {
            when (activeProfile) {
                WindowBoundsProfile.COMPACT_PILL -> {
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthDp = newGeometry.compactWidthDp.roundToInt(),
                        heightDp = newGeometry.compactHeightDp.roundToInt(),
                        watchOutsideTouch = false,
                        focusable = false,
                        untouchable = currentUntouchable,
                        centerOnScreen = false
                    )
                }
                WindowBoundsProfile.COMPACT_WIDE_PILL -> {
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthDp = newGeometry.wideCompactWidthDp.roundToInt(),
                        heightDp = newGeometry.compactHeightDp.roundToInt(),
                        watchOutsideTouch = false,
                        focusable = false,
                        untouchable = currentUntouchable,
                        centerOnScreen = false
                    )
                }
                WindowBoundsProfile.SPLIT_METABALL -> {
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthDp = newGeometry.splitWidthDp.roundToInt(),
                        heightDp = newGeometry.compactHeightDp.roundToInt(),
                        watchOutsideTouch = false,
                        focusable = false,
                        untouchable = currentUntouchable,
                        centerOnScreen = false
                    )
                }
                WindowBoundsProfile.EXPANDED_CARD -> {
                    val dynamicExpandedHeightDp = EXPANDED_BASE_WINDOW_HEIGHT_DP + newGeometry.statusBarClearanceDp.roundToInt()
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthDp = newGeometry.expandedWidthDp.roundToInt(),
                        heightDp = dynamicExpandedHeightDp,
                        watchOutsideTouch = true,
                        focusable = currentFocusable,
                        untouchable = currentUntouchable,
                        centerOnScreen = true
                    )
                }
                WindowBoundsProfile.ZERO_HIDDEN -> Unit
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
        requiresKeyboardFocus: Boolean = false,
        isUntouchable: Boolean = false
    ) {
        if (!isViewAttached) return
        val effectiveFocusable = profile == WindowBoundsProfile.EXPANDED_CARD && requiresKeyboardFocus
        val effectiveUntouchable = profile == WindowBoundsProfile.ZERO_HIDDEN || isUntouchable
        if (currentProfile == profile &&
            currentFocusable == effectiveFocusable &&
            currentUntouchable == effectiveUntouchable
        ) {
            return
        }

        currentProfile = profile
        currentFocusable = effectiveFocusable
        currentUntouchable = effectiveUntouchable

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
                val geom = cutoutGeometry
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthDp = geom.compactWidthDp.roundToInt(),
                    heightDp = geom.compactHeightDp.roundToInt(),
                    watchOutsideTouch = false,
                    focusable = false,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = false
                )
            }

            WindowBoundsProfile.COMPACT_WIDE_PILL -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthDp = geom.wideCompactWidthDp.roundToInt(),
                    heightDp = geom.compactHeightDp.roundToInt(),
                    watchOutsideTouch = false,
                    focusable = false,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = false
                )
            }

            WindowBoundsProfile.SPLIT_METABALL -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthDp = geom.splitWidthDp.roundToInt(),
                    heightDp = geom.compactHeightDp.roundToInt(),
                    watchOutsideTouch = false,
                    focusable = false,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = false
                )
            }

            WindowBoundsProfile.EXPANDED_CARD -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                val dynamicExpandedHeightDp = EXPANDED_BASE_WINDOW_HEIGHT_DP + geom.statusBarClearanceDp.roundToInt()
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthDp = geom.expandedWidthDp.roundToInt(),
                    heightDp = dynamicExpandedHeightDp,
                    watchOutsideTouch = true,
                    focusable = effectiveFocusable,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = true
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
        focusable: Boolean,
        untouchable: Boolean = false,
        centerOnScreen: Boolean = false
    ) {
        layoutParams.width = dpToPx(widthDp)
        layoutParams.height = dpToPx(heightDp)
        layoutParams.x = if (centerOnScreen) {
            userOffsetXInPx
        } else {
            cutoutGeometry.centerX + userOffsetXInPx
        }
        layoutParams.y = cutoutGeometry.topY + userOffsetYInPx

        val baseFlags = if (watchOutsideTouch) BASE_EXPANDED_FLAGS else BASE_COMPACT_FLAGS
        var resolvedFlags = if (focusable) {
            baseFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            baseFlags
        }
        if (untouchable) {
            resolvedFlags = resolvedFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        layoutParams.flags = resolvedFlags

        windowManager.updateViewLayout(composeView, layoutParams)
        composeView.requestApplyInsets()
    }

    private fun dpToPx(dp: Int): Int = (dp * density).roundToInt()
}
