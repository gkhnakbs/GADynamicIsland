package com.gkhnakbs.gadynamicisland

import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandTransitionKinematics
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.MotionTuningConfig
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.formatMmSsDecisInto
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.formatMmSsInto
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.isMetaballBridgeActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1PerformanceAndTuningTest {

    @Test
    fun `MotionTuningConfig effectiveStiffness scales by 0_01x in 0_1x slow motion mode`() {
        val normal = MotionTuningConfig(slowMotionEnabled = false)
        assertEquals(340f, normal.effectiveStiffness(340f), 0.001f)
        assertEquals(250f, normal.effectiveStiffness(250f), 0.001f)

        val slowMo = MotionTuningConfig(slowMotionEnabled = true)
        assertEquals(3.4f, slowMo.effectiveStiffness(340f), 0.001f)
        assertEquals(2.5f, slowMo.effectiveStiffness(250f), 0.001f)
    }

    @Test
    fun `formatMmSsInto formats positive negative zero and clamped durations without allocation`() {
        val buf = CharArray(6)

        val lenZero = formatMmSsInto(totalSeconds = 0, negative = false, out = buf)
        assertEquals("00:00", String(buf, 0, lenZero))

        val lenElapsed = formatMmSsInto(totalSeconds = 84, negative = false, out = buf)
        assertEquals("01:24", String(buf, 0, lenElapsed))

        val lenRemaining = formatMmSsInto(totalSeconds = 155, negative = true, out = buf)
        assertEquals("-02:35", String(buf, 0, lenRemaining))

        val lenClamped = formatMmSsInto(totalSeconds = 9999, negative = false, out = buf)
        assertEquals("99:39", String(buf, 0, lenClamped))
    }

    @Test
    fun `formatMmSsDecisInto formats deciseconds cleanly and clamps minutes`() {
        val buf = CharArray(7)

        val lenZero = formatMmSsDecisInto(totalDeciseconds = 0L, out = buf)
        assertEquals("00:00.0", String(buf, 0, lenZero))

        val lenSample = formatMmSsDecisInto(totalDeciseconds = 3007L, out = buf)
        assertEquals("05:00.7", String(buf, 0, lenSample))

        val lenClamped = formatMmSsDecisInto(totalDeciseconds = 70_000L, out = buf)
        assertEquals("99:40.0", String(buf, 0, lenClamped))
    }

    @Test
    fun `isMetaballBridgeActive enables blur only during detach merge or active animation`() {
        val detached = IslandTransitionKinematics.SPLIT_DETACHED_GAP_DP // 8f
        assertFalse(isMetaballBridgeActive(separationGapDp = detached, isAnimating = false))
        assertFalse(isMetaballBridgeActive(separationGapDp = detached - 0.4f, isAnimating = false))
        assertTrue(isMetaballBridgeActive(separationGapDp = detached - 0.6f, isAnimating = false))
        assertTrue(isMetaballBridgeActive(separationGapDp = -10f, isAnimating = false))
        assertTrue(isMetaballBridgeActive(separationGapDp = detached, isAnimating = true))
    }

    @Test
    fun `IslandDiagnostics is disabled by default and resets counters cleanly`() {
        IslandDiagnostics.reset()
        assertFalse(IslandDiagnostics.isEnabled)
        assertEquals(0, IslandDiagnostics.hostRecompositions.get())
        assertEquals(0, IslandDiagnostics.expandedTimerRecompositions.get())

        IslandDiagnostics.hostRecompositions.incrementAndGet()
        IslandDiagnostics.expandedTimerRecompositions.addAndGet(5)
        assertTrue(IslandDiagnostics.snapshotSummary("t").contains("host=1"))
        assertTrue(IslandDiagnostics.snapshotSummary("t").contains("timerExp=5"))

        IslandDiagnostics.reset()
        assertEquals(0, IslandDiagnostics.hostRecompositions.get())
        assertEquals(0, IslandDiagnostics.expandedTimerRecompositions.get())
    }
}
