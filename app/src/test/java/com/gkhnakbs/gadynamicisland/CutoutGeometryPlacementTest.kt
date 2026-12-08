package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

class CutoutGeometryPlacementTest {

    @Test
    fun `pixel 10 pro floating circular cutoutPath centers island vertically on camera`() {
        // Gerçek emülatör metrikleri: 1344x2992, 480dpi (density=3.0), statusBar=159px
        // cutoutPath: m 719,99.5 a 47,47 0 0 0 -94,0 47,47 0 0 0 94,0 z -> [625, 52.5, 719, 146.5]
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 3.0f,
            screenWidthPx = 1344,
            statusBarInsetPx = 159,
            safeInsetTop = 159,
            hasCutoutRect = true,
            cutoutLeft = 615,
            cutoutTop = 0,
            cutoutRight = 730,
            cutoutBottom = 159,
            hasExactLensPath = true,
            pathLeft = 625f,
            pathTop = 52.5f,
            pathRight = 719f,
            pathBottom = 146.5f
        )

        val islandCenterY = geom.topY + geom.heightPx * 0.5f
        val lensCenterY = 99.5f
        val topRim = 52.5f - geom.topY
        val bottomRim = (geom.topY + geom.heightPx) - 146.5f

        assertTrue(
            "Pixel 10 Pro island center ($islandCenterY) must match lens center ($lensCenterY)",
            abs(islandCenterY - lensCenterY) <= 2.0f
        )
        assertTrue(
            "Pixel 10 Pro top rim ($topRim) and bottom rim ($bottomRim) must be symmetric",
            abs(topRim - bottomRim) <= 3.0f
        )
    }

    @Test
    fun `samsung sm-s911b top-extruded cutout at 420dpi centers island on camera and stays within status bar`() {
        // Gerçek Samsung SM-S911B (Galaxy S23) metrikleri:
        // 1080x2340, Override 420dpi (density=2.625), statusBars=[0,98], boundingRectTop=[510,0,570,98]
        // cutoutSpec dikdörtgen [510,0,570,98]; fiziksel delik çapı 60px, merkezi ~51-52px ([22..82]),
        // status bar ikon/saat konteyneri [14..86] (merkez 50px).
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 2.625f,
            screenWidthPx = 1080,
            statusBarInsetPx = 98,
            safeInsetTop = 98,
            hasCutoutRect = true,
            cutoutLeft = 510,
            cutoutTop = 0,
            cutoutRight = 570,
            cutoutBottom = 98,
            hasExactLensPath = true,
            pathLeft = 510f,
            pathTop = 0f,
            pathRight = 570f,
            pathBottom = 98f
        )

        val islandTop = geom.topY
        val islandBottom = geom.topY + geom.heightPx
        val islandCenterY = islandTop + geom.heightPx * 0.5f
        val physicalCameraTop = 22f
        val physicalCameraBottom = 82f
        val topRim = physicalCameraTop - islandTop
        val bottomRim = islandBottom - physicalCameraBottom

        assertTrue(
            "Samsung S23 islandtop ($islandTop) must float below top bezel (>= 6px)",
            islandTop >= 6
        )
        assertTrue(
            "Samsung S23 island bottom ($islandBottom) must not hang below 98px status bar",
            islandBottom <= 98
        )
        assertTrue(
            "Samsung S23 island center ($islandCenterY) must align with camera/statusBar center (~50-52px)",
            abs(islandCenterY - 51.0f) <= 2.5f
        )
        assertTrue(
            "Samsung S23 top rim ($topRim) and bottom rim ($bottomRim) around camera must be symmetric",
            topRim >= 10f && bottomRim >= 10f && abs(topRim - bottomRim) <= 4.0f
        )
    }

    @Test
    fun `samsung sm-s911b at 480dpi physical density keeps island centered on camera`() {
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 3.0f,
            screenWidthPx = 1080,
            statusBarInsetPx = 98,
            safeInsetTop = 98,
            hasCutoutRect = true,
            cutoutLeft = 510,
            cutoutTop = 0,
            cutoutRight = 570,
            cutoutBottom = 98,
            hasExactLensPath = true,
            pathLeft = 510f,
            pathTop = 0f,
            pathRight = 570f,
            pathBottom = 98f
        )

        val islandBottom = geom.topY + geom.heightPx
        val islandCenterY = geom.topY + geom.heightPx * 0.5f

        assertTrue(
            "Island bottom ($islandBottom) at 480dpi must stay within 98px status bar",
            islandBottom <= 98
        )
        assertTrue(
            "Island center ($islandCenterY) at 480dpi must align with camera/statusBar center (~50-52px)",
            abs(islandCenterY - 51.0f) <= 2.5f
        )
    }

    @Test
    fun `floating boundingRectTop without cutoutPath centers island vertically on rect center`() {
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 2.75f,
            screenWidthPx = 1080,
            statusBarInsetPx = 110,
            safeInsetTop = 110,
            hasCutoutRect = true,
            cutoutLeft = 505,
            cutoutTop = 28,
            cutoutRight = 575,
            cutoutBottom = 98,
            hasExactLensPath = false
        )

        val lensCenterY = (28 + 98) * 0.5f // 63.0f
        val islandCenterY = geom.topY + geom.heightPx * 0.5f
        assertTrue(
            "Floating rect island center ($islandCenterY) must match rect center ($lensCenterY)",
            abs(islandCenterY - lensCenterY) <= 2.0f
        )
    }

    @Test
    fun `xiaomi and oneplus tight lens-bottom cutout covers camera and centers cleanly`() {
        // Xiaomi / OnePlus / Moto kalıbı: boundingRectTop [510, 0 - 570, 78] tam lensin altında biterken
        // statusBarInsetPx = 104px'tir (fiziksel kamera ~[18..78], merkez 48px).
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 2.75f,
            screenWidthPx = 1080,
            statusBarInsetPx = 104,
            safeInsetTop = 78,
            hasCutoutRect = true,
            cutoutLeft = 510,
            cutoutTop = 0,
            cutoutRight = 570,
            cutoutBottom = 78,
            hasExactLensPath = false
        )

        val islandTop = geom.topY
        val islandBottom = geom.topY + geom.heightPx
        val islandCenterY = islandTop + geom.heightPx * 0.5f

        assertTrue(
            "Tight cutout island bottom ($islandBottom) must cover camera bottom (78px) with rim (>= 86px)",
            islandBottom >= 86
        )
        assertTrue(
            "Tight cutout island bottom ($islandBottom) must stay within status bar (104px)",
            islandBottom <= 104
        )
        assertTrue(
            "Tight cutout island center ($islandCenterY) must align with lens center (48px)",
            abs(islandCenterY - 48.0f) <= 2.5f
        )
    }

    @Test
    fun `left corner punch-hole camera does not push island off-screen`() {
        // Pixel 5 / Nothing Phone 1 / Asus Zenfone: sol üst köşe kamera [40, 24 - 104, 88]
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 2.75f,
            screenWidthPx = 1080,
            statusBarInsetPx = 108,
            safeInsetTop = 108,
            hasCutoutRect = true,
            cutoutLeft = 40,
            cutoutTop = 24,
            cutoutRight = 104,
            cutoutBottom = 88,
            hasExactLensPath = true,
            pathLeft = 40f,
            pathTop = 24f,
            pathRight = 104f,
            pathBottom = 88f
        )

        val compactWidthPx = (geom.compactWidthDp * 2.75f).toInt()
        val windowLeftPx = (1080 - compactWidthPx) / 2 + geom.centerX
        val windowRightPx = windowLeftPx + compactWidthPx

        assertTrue(
            "Corner camera island left ($windowLeftPx) and right ($windowRightPx) must stay fully on screen",
            windowLeftPx >= 24 && windowRightPx <= 1080 - 24
        )
    }

    @Test
    fun `waterfall polluted full-width cutoutPath falls back to top primaryRect width`() {
        // Kavisli (waterfall) ekranlarda cutoutPath birleşik sınırlarının [0..1080] dönmesi durumu
        val geom = IslandWindowController.computeCutoutGeometryFromMetrics(
            density = 3.0f,
            screenWidthPx = 1080,
            statusBarInsetPx = 98,
            safeInsetTop = 98,
            hasCutoutRect = true,
            cutoutLeft = 510,
            cutoutTop = 0,
            cutoutRight = 570,
            cutoutBottom = 98,
            hasExactLensPath = true,
            pathLeft = 0f,
            pathTop = 0f,
            pathRight = 1080f,
            pathBottom = 2340f
        )

        assertTrue(
            "Polluted waterfall path must not inflate hole width (${geom.widthPx}) to full screen",
            geom.widthPx == 60
        )
    }
}
