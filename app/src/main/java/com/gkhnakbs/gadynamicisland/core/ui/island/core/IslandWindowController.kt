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
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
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
    val idleWidthDp: Float = 126f,        // Cihazın kamera deliği ve ekran genişliğine göre Idle hap genişliği (dp)
    val compactHeightDp: Float = 37f,     // Cihazın statusBar ve kamera deliğine göre dinamik Compact/Idle yüksekliği (dp)
    val compactWidthDp: Float = 228f,     // Cihaz ekran genişliğine göre dar Compact genişliği (dp)
    val wideCompactWidthDp: Float = 268f, // Aktif görüşme ve OTP kodları için geniş Compact genişliği (dp)
    val splitWidthDp: Float = 273f,       // Cihaz ekran genişliğine göre dinamik Split genişliği (dp)
    val expandedWidthDp: Float = 368f,    // Tam ekran genişliği - 22dp (screenWidth - 11dp * 2) (dp)
    val expandedCallWidthDp: Float = 372f,// Genişletilmiş arama kapsülü genişliği (10.dp kenar boşluğu) (dp)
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
    private var isWarmupPassActive = false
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
        private const val EXPANDED_HORIZONTAL_MARGIN_DP = 11f
        private const val EXPANDED_CALL_HORIZONTAL_MARGIN_DP = 10f
        private const val EXPANDED_CALL_WINDOW_WIDTH_BUFFER_DP = 20f
        private const val EXPANDED_BASE_WINDOW_HEIGHT_DP = 176
        private const val EXPANDED_CALL_WINDOW_BUFFER_DP = 14f
        private const val EXPANDED_CHARGE_WINDOW_BUFFER_DP = 14f

        /**
         * Zero-jump windowing: keeps WindowManager layoutParams.x fixed at center (0 + userOffset)
         * so off-center cutouts never jump horizontally at WM transition boundaries.
         * When cutoutCenterX == 0 (centered lens), zero extra window width is added.
         */
        internal fun resolveZeroJumpWindowWidthPx(
            contentWidthPx: Int,
            cutoutCenterX: Int,
            screenWidthPx: Int
        ): Int {
            val extra = kotlin.math.abs(cutoutCenterX) * 2
            val maxW = if (screenWidthPx > 0) screenWidthPx else (contentWidthPx + extra)
            return (contentWidthPx + extra).coerceIn(
                contentWidthPx.coerceAtLeast(0),
                maxW.coerceAtLeast(contentWidthPx.coerceAtLeast(0))
            )
        }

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

            val statusBarInsetPx = maxWindowMetrics?.windowInsets
                ?.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                )?.top
                ?.takeIf { it > 0 }
                ?: run {
                    val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
                    if (resId > 0) context.resources.getDimensionPixelSize(resId) else dpPx(36f)
                }

            val topRect = cutout?.boundingRectTop?.takeIf { !it.isEmpty }
            val primaryRect: Rect? = topRect ?: cutout?.boundingRects?.firstOrNull { rect ->
                !rect.isEmpty && rect.top < statusBarInsetPx && rect.bottom <= statusBarInsetPx * 2
            }

            val screenWidthPx = maxWindowMetrics?.bounds?.width()
                ?.takeIf { it > 0 }
                ?: context.resources.displayMetrics.widthPixels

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

            return computeCutoutGeometryFromMetrics(
                density = density,
                screenWidthPx = screenWidthPx,
                statusBarInsetPx = statusBarInsetPx,
                safeInsetTop = cutout?.safeInsetTop ?: 0,
                hasCutoutRect = primaryRect != null && !primaryRect.isEmpty,
                cutoutLeft = primaryRect?.left ?: 0,
                cutoutTop = primaryRect?.top ?: 0,
                cutoutRight = primaryRect?.right ?: 0,
                cutoutBottom = primaryRect?.bottom ?: 0,
                hasExactLensPath = hasExactLensPath,
                pathLeft = pathBounds.left,
                pathTop = pathBounds.top,
                pathRight = pathBounds.right,
                pathBottom = pathBounds.bottom
            )
        }

        internal fun computeCutoutGeometryFromMetrics(
            density: Float,
            screenWidthPx: Int,
            statusBarInsetPx: Int,
            safeInsetTop: Int = 0,
            hasCutoutRect: Boolean = false,
            cutoutLeft: Int = 0,
            cutoutTop: Int = 0,
            cutoutRight: Int = 0,
            cutoutBottom: Int = 0,
            hasExactLensPath: Boolean = false,
            pathLeft: Float = 0f,
            pathTop: Float = 0f,
            pathRight: Float = 0f,
            pathBottom: Float = 0f
        ): CutoutGeometry {
            val safeDensity = density.coerceAtLeast(1f)
            fun dpPx(dp: Float): Int = (dp * safeDensity).roundToInt()
            val screenWidthDp = (screenWidthPx / safeDensity).coerceAtLeast(320f)

            // Genişletilmiş görünüm: fillMaxWidth + yatay padding (ekranın sol ve sağından 14.dp boşluk)
            val expandedWidthDp = (screenWidthDp - (EXPANDED_HORIZONTAL_MARGIN_DP * 2f))
                .coerceAtLeast(280f)
            // Genişletilmiş arama kapsülü: ekran kenarlarına 10.dp mesafeye kadar uzanarak status bar'ı örter
            val expandedCallWidthDp = (screenWidthDp - (EXPANDED_CALL_HORIZONTAL_MARGIN_DP * 2f))
                .coerceAtLeast(296f)

            val primaryWidth = cutoutRight - cutoutLeft
            if (hasCutoutRect && primaryWidth > 0 && cutoutBottom > cutoutTop && screenWidthPx > 0) {
                val pathWidth = pathRight - pathLeft
                val pathHeight = pathBottom - pathTop
                // Waterfall (kavisli yan kenar) veya çoklu kesimlerin cutoutPath birleşik sınırlarını
                // tüm ekrana yaymasını önlemek için path'in üst kesimle uyumlu olduğunu doğrula:
                val isSanitizedLensPath = hasExactLensPath &&
                    pathWidth > 0f &&
                    pathHeight > dpPx(8f) &&
                    pathWidth <= primaryWidth * 1.5f + dpPx(12f) &&
                    pathBottom <= maxOf(cutoutBottom, statusBarInsetPx) + dpPx(12f)

                val cutoutCenter = if (isSanitizedLensPath) {
                    ((pathLeft + pathRight) * 0.5f).roundToInt()
                } else {
                    (cutoutLeft + cutoutRight) / 2
                }
                val rawOffsetFromCenter = cutoutCenter - (screenWidthPx / 2)
                val isCornerCutout = kotlin.math.abs(rawOffsetFromCenter) > (screenWidthPx * 0.20f)

                val holeWidthPx = if (isSanitizedLensPath) {
                    pathWidth.roundToInt().coerceAtLeast(primaryWidth)
                } else {
                    primaryWidth
                }
                val cutoutWidthDp = if (isCornerCutout) {
                    28f
                } else {
                    ((holeWidthPx / safeDensity) + 8f).coerceIn(28f, 120f)
                }

                val statusBarBottomPx = maxOf(
                    statusBarInsetPx,
                    safeInsetTop,
                    cutoutBottom
                )

                val topY: Int
                val compactHeightPx: Int

                val hasFloatingLensPath = isSanitizedLensPath && pathTop > dpPx(2f)
                val hasFloatingCutoutRect = cutoutTop > dpPx(2f)

                if (hasFloatingLensPath || hasFloatingCutoutRect) {
                    // Kamera deliğinin üst kenardan kopuk gerçek dairesel/kapsül sınırları biliniyor (ör. Pixel 9/10 Pro)
                    val lensTop = if (hasFloatingLensPath) pathTop else cutoutTop.toFloat()
                    val lensBottom = if (hasFloatingLensPath) pathBottom else cutoutBottom.toFloat()
                    val lensCenterY = (lensTop + lensBottom) * 0.5f
                    val lensHalfHeight = (lensBottom - lensTop) * 0.5f

                    val minHalfHeight = lensHalfHeight + dpPx(4.5f)
                    val maxHalfHeight = lensHalfHeight + dpPx(7f)
                    val statusAlignedHalf = (statusBarBottomPx - lensCenterY)
                        .coerceIn(minHalfHeight, maxHalfHeight)
                    val maxTopSafeHalf = (lensCenterY - dpPx(2.5f)).coerceAtLeast(minHalfHeight)

                    val resolvedHalfPx = statusAlignedHalf
                        .coerceAtMost(maxTopSafeHalf)
                        .roundToInt()
                        .coerceIn(dpPx(14f), dpPx(28f))

                    compactHeightPx = resolvedHalfPx * 2
                    topY = (lensCenterY - resolvedHalfPx).roundToInt().coerceAtLeast(dpPx(2f))
                } else if (holeWidthPx <= dpPx(105f)) {
                    // Üst kenardan (top = 0) uzatılmış dikdörtgen punch-hole veya damla kesim:
                    // Hem Samsung One UI (cutoutBottom == statusBarInsetPx) hem de Xiaomi/OnePlus/Moto
                    // (cutoutBottom < statusBarInsetPx, delik altında dar biten kesim) kalıplarını birleşik çözer.
                    val effectiveCutoutBottom =
                        if (isSanitizedLensPath && pathBottom > dpPx(8f) && pathBottom < cutoutBottom) {
                            pathBottom.roundToInt()
                        } else {
                            cutoutBottom
                        }
                    val estimatedLensHeightPx = if (holeWidthPx <= dpPx(44f)) {
                        holeWidthPx.toFloat()
                    } else {
                        kotlin.math.min(holeWidthPx.toFloat(), effectiveCutoutBottom * 0.62f)
                    }
                    val belowCutoutToStatusBarPx =
                        (statusBarBottomPx - effectiveCutoutBottom).coerceAtLeast(0)
                    val desiredStatusBottomMargin =
                        (statusBarBottomPx - estimatedLensHeightPx).coerceAtLeast(0f) * 0.45f
                    val internalBottomMargin = (desiredStatusBottomMargin - belowCutoutToStatusBarPx)
                        .coerceIn(0f, (effectiveCutoutBottom - estimatedLensHeightPx).coerceAtLeast(0f))

                    val estimatedLensBottom = effectiveCutoutBottom - internalBottomMargin
                    val estimatedLensTop = (estimatedLensBottom - estimatedLensHeightPx).coerceAtLeast(0f)
                    val estimatedLensCenterY = estimatedLensBottom - estimatedLensHeightPx * 0.5f

                    val defaultMinTopGapPx = dpPx(2.5f).coerceAtLeast(6)
                    val minTopGapPx = (estimatedLensTop - dpPx(3f))
                        .roundToInt()
                        .coerceIn(dpPx(2f), defaultMinTopGapPx)

                    val minLensHalf = estimatedLensHeightPx * 0.5f + dpPx(4f)
                    val minCutoutCoverHalf = if (effectiveCutoutBottom < statusBarBottomPx) {
                        (effectiveCutoutBottom + dpPx(3.5f) - estimatedLensCenterY)
                            .coerceAtLeast(minLensHalf)
                    } else {
                        minLensHalf
                    }
                    val maxTopHalf = (estimatedLensCenterY - minTopGapPx)
                        .coerceAtLeast(dpPx(14f).toFloat())
                    val maxBottomHalf = (statusBarBottomPx - estimatedLensCenterY)
                        .coerceAtLeast(dpPx(14f).toFloat())
                    val maxSymmetricHalf = kotlin.math.min(maxTopHalf, maxBottomHalf)

                    val resolvedHalfPx = dpPx(18f).toFloat()
                        .coerceIn(
                            minCutoutCoverHalf.coerceAtMost(maxSymmetricHalf),
                            maxSymmetricHalf
                        )
                        .roundToInt()
                        .coerceIn(dpPx(14f), dpPx(26f))

                    compactHeightPx = resolvedHalfPx * 2
                    topY = (estimatedLensCenterY - resolvedHalfPx)
                        .roundToInt()
                        .coerceAtLeast(minTopGapPx)
                } else {
                    // Geniş fiziksel çentik (wide bezel notch): üst çerçeveye bitişik çentiği tamamen ört
                    topY = dpPx(3f)
                    val targetBottomY = maxOf(
                        statusBarBottomPx,
                        cutoutBottom + dpPx(3.5f)
                    )
                    compactHeightPx = (targetBottomY - topY).coerceIn(dpPx(32f), dpPx(56f))
                }

                val compactHeightDp = (compactHeightPx / safeDensity).coerceIn(28f, 54f)
                val idleWidthDp = maxOf(
                    ObsidianMetrics.IdleBaseWidth.value,
                    cutoutWidthDp + 32f
                ).coerceIn(
                    ObsidianMetrics.IdleMinWidth.value,
                    minOf(ObsidianMetrics.IdleMaxWidth.value, screenWidthDp * 0.34f)
                )
                val compactWidthDp = maxOf(
                    screenWidthDp * 0.54f,
                    cutoutWidthDp + compactHeightDp * 2.0f + 48f
                ).coerceIn(
                    ObsidianMetrics.CompactMinWidth.value,
                    minOf(ObsidianMetrics.CompactMaxWidth.value, (screenWidthDp - 144f).coerceAtLeast(ObsidianMetrics.CompactMinWidth.value))
                )

                val maxHorizontalShift =
                    ((screenWidthPx - dpPx(compactWidthDp)) / 2 - dpPx(12f)).coerceAtLeast(0)
                val offsetFromScreenCenter = when {
                    isCornerCutout -> 0
                    kotlin.math.abs(rawOffsetFromCenter) <= dpPx(4f) -> 0
                    else -> rawOffsetFromCenter.coerceIn(-maxHorizontalShift, maxHorizontalShift)
                }
                val wideCompactWidthDp = maxOf(compactWidthDp + 36f, 268f)
                    .coerceIn(264f, (expandedWidthDp - 20f).coerceAtLeast(264f))
                val splitWidthDp = compactWidthDp + ObsidianMetrics.SplitGap.value + compactHeightDp
                val clearanceFromTopDp = (statusBarBottomPx - topY) / safeDensity
                val statusBarClearanceDp =
                    (maxOf(compactHeightDp, clearanceFromTopDp) + 6f).coerceAtLeast(34f)

                return CutoutGeometry(
                    centerX = offsetFromScreenCenter,
                    topY = topY,
                    widthPx = holeWidthPx,
                    heightPx = compactHeightPx,
                    widthDp = cutoutWidthDp,
                    idleWidthDp = idleWidthDp,
                    compactHeightDp = compactHeightDp,
                    compactWidthDp = compactWidthDp,
                    wideCompactWidthDp = wideCompactWidthDp,
                    splitWidthDp = splitWidthDp,
                    expandedWidthDp = expandedWidthDp,
                    expandedCallWidthDp = expandedCallWidthDp,
                    statusBarClearanceDp = statusBarClearanceDp
                )
            } else {
                val centerY = statusBarInsetPx * 0.5f
                val minTopGapPx = dpPx(2.5f).coerceAtLeast(6)
                val maxHalf = (centerY - minTopGapPx).coerceAtLeast(dpPx(14f).toFloat())
                val resolvedHalfPx = dpPx(18.5f).toFloat()
                    .coerceAtMost(maxHalf)
                    .roundToInt()
                    .coerceIn(dpPx(14f), dpPx(24f))
                val compactHeightPx = resolvedHalfPx * 2
                val topY = (centerY - resolvedHalfPx).roundToInt().coerceAtLeast(minTopGapPx)
                val compactHeightDp = (compactHeightPx / safeDensity).coerceIn(28f, 48f)
                val idleWidthDp = ObsidianMetrics.IdleBaseWidth.value
                    .coerceIn(ObsidianMetrics.IdleMinWidth.value, minOf(ObsidianMetrics.IdleMaxWidth.value, screenWidthDp * 0.34f))
                val compactWidthDp = (screenWidthDp * 0.54f)
                    .coerceIn(ObsidianMetrics.CompactMinWidth.value, ObsidianMetrics.CompactMaxWidth.value)
                val wideCompactWidthDp = maxOf(compactWidthDp + 36f, 268f)
                    .coerceIn(264f, (expandedWidthDp - 20f).coerceAtLeast(264f))
                val splitWidthDp = compactWidthDp + ObsidianMetrics.SplitGap.value + compactHeightDp
                val clearanceFromTopDp = (statusBarInsetPx - topY) / safeDensity
                return CutoutGeometry(
                    centerX = 0,
                    topY = topY,
                    widthPx = dpPx(32f),
                    heightPx = compactHeightPx,
                    widthDp = 32f,
                    idleWidthDp = idleWidthDp,
                    compactHeightDp = compactHeightDp,
                    compactWidthDp = compactWidthDp,
                    wideCompactWidthDp = wideCompactWidthDp,
                    splitWidthDp = splitWidthDp,
                    expandedWidthDp = expandedWidthDp,
                    expandedCallWidthDp = expandedCallWidthDp,
                    statusBarClearanceDp = (maxOf(compactHeightDp, clearanceFromTopDp) + 6f).coerceAtLeast(34f)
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
        isWarmupPassActive = false
        composeView.alpha = 1f
        runCatching { windowManager.removeViewImmediate(composeView) }
        isViewAttached = false
        currentProfile = null
        currentFocusable = false
    }

    /**
     * İlk servis bağlantısında Compose ağacı, Geist fontları ve RenderEffect katmanlarını
     * kullanıcıya hiç görünmeden (alpha = 0f, 1x1 px, dokunulamaz) 2 VSYNC karesi ısıtır.
     */
    fun beginInvisibleWarmupPass(composeView: View, lifecycleOwner: OverlayLifecycleOwner) {
        if (!isViewAttached) return
        if (currentProfile != null && currentProfile != WindowBoundsProfile.ZERO_HIDDEN) return

        isWarmupPassActive = true
        composeView.alpha = 0f
        composeView.visibility = View.VISIBLE
        layoutParams.width = 1
        layoutParams.height = 1
        layoutParams.x = cutoutGeometry.centerX + userOffsetXInPx
        layoutParams.y = cutoutGeometry.topY + userOffsetYInPx
        layoutParams.flags = BASE_COMPACT_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
        windowManager.updateViewLayout(composeView, layoutParams)
    }

    /**
     * Görünmez ön-ısıtma tamamlandığında gerçek bir ada olayı yoksa pencereyi
     * %0 Pil uyku moduna (CREATED, View.GONE, 0x0) geri alır.
     */
    fun completeInvisibleWarmupPass(composeView: View, lifecycleOwner: OverlayLifecycleOwner) {
        if (!isWarmupPassActive) return
        isWarmupPassActive = false
        composeView.alpha = 1f

        if (currentProfile == null || currentProfile == WindowBoundsProfile.ZERO_HIDDEN) {
            currentProfile = WindowBoundsProfile.ZERO_HIDDEN
            currentFocusable = false
            currentUntouchable = true
            lifecycleOwner.moveToState(Lifecycle.State.CREATED)
            composeView.visibility = View.GONE
            layoutParams.width = 0
            layoutParams.height = 0
            layoutParams.flags = BASE_COMPACT_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            windowManager.updateViewLayout(composeView, layoutParams)
        }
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
                WindowBoundsProfile.IDLE_PILL -> {
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthPx = (newGeometry.idleWidthDp * density).roundToInt(),
                        heightPx = newGeometry.heightPx,
                        watchOutsideTouch = false,
                        focusable = false,
                        untouchable = currentUntouchable,
                        centerOnScreen = false
                    )
                }
                WindowBoundsProfile.COMPACT_PILL -> {
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthPx = (newGeometry.compactWidthDp * density).roundToInt(),
                        heightPx = newGeometry.heightPx,
                        watchOutsideTouch = false,
                        focusable = false,
                        untouchable = currentUntouchable,
                        centerOnScreen = false
                    )
                }
                WindowBoundsProfile.COMPACT_WIDE_PILL -> {
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthPx = (newGeometry.wideCompactWidthDp * density).roundToInt(),
                        heightPx = newGeometry.heightPx,
                        watchOutsideTouch = false,
                        focusable = false,
                        untouchable = currentUntouchable,
                        centerOnScreen = false
                    )
                }
                WindowBoundsProfile.SPLIT_METABALL -> {
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthPx = (newGeometry.splitWidthDp * density).roundToInt(),
                        heightPx = newGeometry.heightPx,
                        watchOutsideTouch = false,
                        focusable = false,
                        untouchable = currentUntouchable,
                        centerOnScreen = false
                    )
                }
                WindowBoundsProfile.EXPANDED_CALL_PILL -> {
                    val callExpandedWidthPx = ((newGeometry.expandedCallWidthDp +
                        EXPANDED_CALL_WINDOW_WIDTH_BUFFER_DP) * density).roundToInt()
                    val callExpandedHeightPx = ((ObsidianMetrics.computeExpandedCallTotalHeightDp(
                        newGeometry.compactHeightDp
                    ) + EXPANDED_CALL_WINDOW_BUFFER_DP) * density).roundToInt()
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthPx = callExpandedWidthPx,
                        heightPx = callExpandedHeightPx,
                        watchOutsideTouch = true,
                        focusable = currentFocusable,
                        untouchable = currentUntouchable,
                        centerOnScreen = true
                    )
                }
                WindowBoundsProfile.EXPANDED_CHARGE_CARD -> {
                    val chargeExpandedHeightPx = ((ObsidianMetrics.computeExpandedChargeTotalHeightDp(
                        newGeometry.compactHeightDp
                    ) + EXPANDED_CHARGE_WINDOW_BUFFER_DP) * density).roundToInt()
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthPx = (newGeometry.expandedWidthDp * density).roundToInt(),
                        heightPx = chargeExpandedHeightPx,
                        watchOutsideTouch = true,
                        focusable = currentFocusable,
                        untouchable = currentUntouchable,
                        centerOnScreen = true
                    )
                }
                WindowBoundsProfile.EXPANDED_CARD -> {
                    val dynamicExpandedHeightPx =
                        ((EXPANDED_BASE_WINDOW_HEIGHT_DP + newGeometry.statusBarClearanceDp) * density).roundToInt()
                    updateDimensionsAndFlags(
                        composeView = rootView,
                        widthPx = (newGeometry.expandedWidthDp * density).roundToInt(),
                        heightPx = dynamicExpandedHeightPx,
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
        val effectiveFocusable = (
            profile == WindowBoundsProfile.EXPANDED_CARD ||
                profile == WindowBoundsProfile.EXPANDED_CALL_PILL ||
                profile == WindowBoundsProfile.EXPANDED_CHARGE_CARD
            ) && requiresKeyboardFocus
        val effectiveUntouchable = profile == WindowBoundsProfile.ZERO_HIDDEN || isUntouchable
        if (isWarmupPassActive) {
            if (profile == WindowBoundsProfile.ZERO_HIDDEN) {
                currentProfile = WindowBoundsProfile.ZERO_HIDDEN
                currentFocusable = false
                currentUntouchable = true
                return
            }
            // Ön-ısıtma sırasında gerçek bir ada durumu gelirse hemen ön-ısıtmayı sonlandır ve göster
            isWarmupPassActive = false
            composeView.alpha = 1f
        } else if (currentProfile == profile &&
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

            WindowBoundsProfile.IDLE_PILL -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthPx = (geom.idleWidthDp * density).roundToInt(),
                    heightPx = geom.heightPx,
                    watchOutsideTouch = false,
                    focusable = false,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = false
                )
            }

            WindowBoundsProfile.COMPACT_PILL -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthPx = (geom.compactWidthDp * density).roundToInt(),
                    heightPx = geom.heightPx,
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
                    widthPx = (geom.wideCompactWidthDp * density).roundToInt(),
                    heightPx = geom.heightPx,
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
                    widthPx = (geom.splitWidthDp * density).roundToInt(),
                    heightPx = geom.heightPx,
                    watchOutsideTouch = false,
                    focusable = false,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = false
                )
            }

            WindowBoundsProfile.EXPANDED_CALL_PILL -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                val callExpandedWidthPx = ((geom.expandedCallWidthDp +
                    EXPANDED_CALL_WINDOW_WIDTH_BUFFER_DP) * density).roundToInt()
                val callExpandedHeightPx = ((ObsidianMetrics.computeExpandedCallTotalHeightDp(
                    geom.compactHeightDp
                ) + EXPANDED_CALL_WINDOW_BUFFER_DP) * density).roundToInt()
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthPx = callExpandedWidthPx,
                    heightPx = callExpandedHeightPx,
                    watchOutsideTouch = true,
                    focusable = effectiveFocusable,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = true
                )
            }

            WindowBoundsProfile.EXPANDED_CHARGE_CARD -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                val chargeExpandedHeightPx = ((ObsidianMetrics.computeExpandedChargeTotalHeightDp(
                    geom.compactHeightDp
                ) + EXPANDED_CHARGE_WINDOW_BUFFER_DP) * density).roundToInt()
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthPx = (geom.expandedWidthDp * density).roundToInt(),
                    heightPx = chargeExpandedHeightPx,
                    watchOutsideTouch = true,
                    focusable = effectiveFocusable,
                    untouchable = effectiveUntouchable,
                    centerOnScreen = true
                )
            }

            WindowBoundsProfile.EXPANDED_CARD -> {
                composeView.visibility = View.VISIBLE
                lifecycleOwner.moveToState(Lifecycle.State.RESUMED)
                val geom = cutoutGeometry
                val dynamicExpandedHeightPx =
                    ((EXPANDED_BASE_WINDOW_HEIGHT_DP + geom.statusBarClearanceDp) * density).roundToInt()
                updateDimensionsAndFlags(
                    composeView = composeView,
                    widthPx = (geom.expandedWidthDp * density).roundToInt(),
                    heightPx = dynamicExpandedHeightPx,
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
        val baseFlags = if (
            currentProfile == WindowBoundsProfile.EXPANDED_CARD ||
            currentProfile == WindowBoundsProfile.EXPANDED_CALL_PILL ||
            currentProfile == WindowBoundsProfile.EXPANDED_CHARGE_CARD
        ) {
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
        widthPx: Int,
        heightPx: Int,
        watchOutsideTouch: Boolean,
        focusable: Boolean,
        untouchable: Boolean = false,
        centerOnScreen: Boolean = false
    ) {
        val screenWidthPx = context.resources.displayMetrics.widthPixels
        layoutParams.width = if (centerOnScreen) {
            widthPx
        } else {
            resolveZeroJumpWindowWidthPx(
                contentWidthPx = widthPx,
                cutoutCenterX = cutoutGeometry.centerX,
                screenWidthPx = screenWidthPx
            )
        }
        layoutParams.height = heightPx
        // Zero-jump windowing: layoutParams.x never jumps between cutoutCenterX and 0;
        // off-center cutouts animate horizontally inside Compose .layout {} phase.
        layoutParams.x = userOffsetXInPx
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
