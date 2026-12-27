package com.gkhnakbs.gadynamicisland.benchmark

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class DynamicIslandMacrobenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun expandCollapseMorph() = runMacroScenario(
        scenario = SCENARIO_EXPAND_COLLAPSE,
        expectedTransitions = 8,
        minOverlayFrames = 120,
        metrics = listOf(FrameTimingMetric())
    )

    @Test
    fun interruptMidFlightMorph() = runMacroScenario(
        scenario = SCENARIO_INTERRUPT_MID_FLIGHT,
        expectedTransitions = 8,
        minOverlayFrames = 120,
        metrics = listOf(FrameTimingMetric()),
        expectedFinalUiState = "Compact:Media"
    )

    @Test
    fun steadyExpandedMedia() = runMacroScenario(
        scenario = SCENARIO_STEADY_MEDIA,
        expectedTransitions = 0,
        minOverlayFrames = 35,
        metrics = listOf(FrameTimingMetric())
    )

    @Test
    fun steadyExpandedTimer() = runMacroScenario(
        scenario = SCENARIO_STEADY_TIMER,
        expectedTransitions = 0,
        minOverlayFrames = 20,
        metrics = listOf(FrameTimingMetric())
    )

    @Test
    fun splitMergeDetach() = runMacroScenario(
        scenario = SCENARIO_SPLIT_MERGE_DETACH,
        expectedTransitions = 8,
        minOverlayFrames = 100,
        metrics = listOf(FrameTimingMetric())
    )

    @Test
    fun gestureTouchDragDismiss() = runMacroScenario(
        scenario = SCENARIO_GESTURE_TOUCH_DRAG_DISMISS,
        expectedTransitions = 4,
        minOverlayFrames = 60,
        metrics = listOf(FrameTimingMetric()),
        expectedFinalUiState = "Compact:Media"
    )

    @Test
    fun rapidEventBurstArbitration() = runMacroScenario(
        scenario = SCENARIO_RAPID_EVENT_BURST,
        expectedTransitions = 7,
        minOverlayFrames = 20,
        metrics = listOf(FrameTimingMetric()),
        expectedFinalUiState = "Compact:Media"
    )

    @Test
    fun idleAccessibilityBound() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val framesList = mutableListOf<Int>()
        val cpuMsList = mutableListOf<Double>()
        val a11yEventsList = mutableListOf<Int>()
        val clkTck = readClkTck(device)

        repeat(ITERATIONS) { iter ->
            DeviceEnvironmentController.ensureServiceBoundAndActivityForeground(device)

            val prepRunId = "idle_prep_${iter}_${UUID.randomUUID()}"
            val ready = awaitBroadcastSignal(prepRunId, phase = "READY", timeoutSec = 10L) {
                sendAppCommand(device, ACTION_PREPARE, SCENARIO_IDLE, prepRunId)
            }
            assertSignalOk(ready, SCENARIO_IDLE, "READY")
            assertEquals("Hidden", ready.getStringExtra("uiState"))
            assertEquals(0, ready.getIntExtra("overlayW", -1))
            assertEquals(0, ready.getIntExtra("overlayH", -1))

            // Allow one clean settle window after gfxinfo reset
            device.executeShellCommand("dumpsys gfxinfo $TARGET_PACKAGE reset")
            val pidBefore = readTargetPid(device)
            assertTrue("Target process must be alive during idle test", pidBefore > 0)
            val cpuTicksBefore = readProcessCpuTicks(device, pidBefore)
            val queryBefore = queryAppJson(device)
            val a11yBefore = extractJsonInt(queryBefore, "a11yEvents")

            SystemClock.sleep(IDLE_DURATION_MS)

            val pidAfter = readTargetPid(device)
            assertEquals("Target process restarted during idle test", pidBefore, pidAfter)
            assertTrue(
                "IslandAccessibilityService unbound during idle iter $iter",
                DeviceEnvironmentController.isAccessibilityServiceBound(device)
            )
            val queryAfter = queryAppJson(device)
            assertTrue("Expected Hidden state after idle, got $queryAfter", queryAfter.contains("\"uiState\":\"Hidden\""))
            assertTrue("Expected overlayW=0 after idle, got $queryAfter", queryAfter.contains("\"overlayW\":0"))
            assertTrue("Expected overlayH=0 after idle, got $queryAfter", queryAfter.contains("\"overlayH\":0"))

            val cpuTicksAfter = readProcessCpuTicks(device, pidAfter)
            val gfxInfo = device.executeShellCommand("dumpsys gfxinfo $TARGET_PACKAGE")
            val totalFrames = Regex("""Total frames rendered:\s*(\d+)""")
                .find(gfxInfo)?.groupValues?.get(1)?.toIntOrNull()
                ?: throw AssertionError("Could not parse Total frames rendered from gfxinfo:\n$gfxInfo")
            val cpuMs = (cpuTicksAfter - cpuTicksBefore).coerceAtLeast(0L) * 1000.0 / clkTck.toDouble()
            val a11yDelta = (extractJsonInt(queryAfter, "a11yEvents") - a11yBefore).coerceAtLeast(0)

            framesList.add(totalFrames)
            cpuMsList.add(cpuMs)
            a11yEventsList.add(a11yDelta)

            Log.i(
                IDLE_LOG_TAG,
                "iter=$iter durationMs=$IDLE_DURATION_MS frames=$totalFrames cpuMs=${"%.2f".format(cpuMs)} a11yEvents=$a11yDelta pid=$pidAfter"
            )
        }

        val summary = buildIdleSummaryJson(framesList, cpuMsList, a11yEventsList, clkTck)
        Log.i(IDLE_LOG_TAG, "SUMMARY $summary")
        writeIdleSummaryFile(summary)
    }

    @Test
    fun idlePillVisibleBound() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val framesList = mutableListOf<Int>()
        val cpuMsList = mutableListOf<Double>()
        val a11yEventsList = mutableListOf<Int>()
        val clkTck = readClkTck(device)

        repeat(ITERATIONS) { iter ->
            DeviceEnvironmentController.ensureServiceBoundAndActivityForeground(device)

            val prepRunId = "idle_pill_prep_${iter}_${UUID.randomUUID()}"
            val ready = awaitBroadcastSignal(prepRunId, phase = "READY", timeoutSec = 10L) {
                sendAppCommand(device, ACTION_PREPARE, SCENARIO_IDLE_PILL, prepRunId)
            }
            assertSignalOk(ready, SCENARIO_IDLE_PILL, "READY")
            assertEquals("Idle", ready.getStringExtra("uiState"))
            assertTrue("Idle pill overlayW must be > 0", ready.getIntExtra("overlayW", -1) > 0)
            assertTrue("Idle pill overlayH must be > 0", ready.getIntExtra("overlayH", -1) > 0)

            device.executeShellCommand("dumpsys gfxinfo $TARGET_PACKAGE reset")
            val pidBefore = readTargetPid(device)
            assertTrue("Target process must be alive during idle pill test", pidBefore > 0)
            val cpuTicksBefore = readProcessCpuTicks(device, pidBefore)
            val queryBefore = queryAppJson(device)
            val a11yBefore = extractJsonInt(queryBefore, "a11yEvents")

            SystemClock.sleep(IDLE_DURATION_MS)

            val pidAfter = readTargetPid(device)
            assertEquals("Target process restarted during idle pill test", pidBefore, pidAfter)
            assertTrue(
                "IslandAccessibilityService unbound during idle pill iter $iter",
                DeviceEnvironmentController.isAccessibilityServiceBound(device)
            )
            val queryAfter = queryAppJson(device)
            assertTrue("Expected Idle state after idle pill window, got $queryAfter", queryAfter.contains("\"uiState\":\"Idle\""))
            assertTrue("Expected overlayW>0 after idle pill window, got $queryAfter", extractJsonInt(queryAfter, "overlayW") > 0)

            val cpuTicksAfter = readProcessCpuTicks(device, pidAfter)
            val gfxInfo = device.executeShellCommand("dumpsys gfxinfo $TARGET_PACKAGE")
            val totalFrames = Regex("""Total frames rendered:\s*(\d+)""")
                .find(gfxInfo)?.groupValues?.get(1)?.toIntOrNull()
                ?: throw AssertionError("Could not parse Total frames rendered from gfxinfo:\n$gfxInfo")
            val cpuMs = (cpuTicksAfter - cpuTicksBefore).coerceAtLeast(0L) * 1000.0 / clkTck.toDouble()
            val a11yDelta = (extractJsonInt(queryAfter, "a11yEvents") - a11yBefore).coerceAtLeast(0)

            framesList.add(totalFrames)
            cpuMsList.add(cpuMs)
            a11yEventsList.add(a11yDelta)

            Log.i(
                IDLE_PILL_LOG_TAG,
                "iter=$iter durationMs=$IDLE_DURATION_MS frames=$totalFrames cpuMs=${"%.2f".format(cpuMs)} a11yEvents=$a11yDelta pid=$pidAfter"
            )
        }

        val summary = buildIdleSummaryJson(framesList, cpuMsList, a11yEventsList, clkTck)
        Log.i(IDLE_PILL_LOG_TAG, "SUMMARY $summary")
    }

    @Phase1TraceOnly
    @Test
    fun tabularDigitsCanvasMediaTrace() = runMacroScenario(
        scenario = SCENARIO_STEADY_MEDIA,
        expectedTransitions = 0,
        minOverlayFrames = 35,
        metrics = listOf(
            FrameTimingMetric(),
            TraceSectionMetric("TabularDigitsCanvas.draw", mode = TraceSectionMetric.Mode.Average),
            TraceSectionMetric("TabularDigitsCanvas.draw", mode = TraceSectionMetric.Mode.Sum)
        )
    )

    @Phase1TraceOnly
    @Test
    fun tabularDigitsCanvasTimerTrace() = runMacroScenario(
        scenario = SCENARIO_STEADY_TIMER,
        expectedTransitions = 0,
        minOverlayFrames = 20,
        metrics = listOf(
            FrameTimingMetric(),
            TraceSectionMetric("TabularDigitsCanvas.draw", mode = TraceSectionMetric.Mode.Average),
            TraceSectionMetric("TabularDigitsCanvas.draw", mode = TraceSectionMetric.Mode.Sum)
        )
    )

    private fun runMacroScenario(
        scenario: String,
        expectedTransitions: Int,
        minOverlayFrames: Int,
        metrics: List<androidx.benchmark.macro.Metric>,
        expectedFinalUiState: String? = null
    ) {
        val currentIter = intArrayOf(0)
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = metrics,
            compilationMode = CompilationMode.Full(),
            iterations = ITERATIONS,
            startupMode = null,
            setupBlock = {
                DeviceEnvironmentController.ensureServiceBoundAndActivityForeground(device)
                val prepRunId = "${scenario}_prep_${currentIter[0]}_${UUID.randomUUID()}"
                val ready = awaitBroadcastSignal(prepRunId, phase = "READY", timeoutSec = 10L) {
                    sendAppCommand(device, ACTION_PREPARE, scenario, prepRunId)
                }
                assertSignalOk(ready, scenario, "READY")
            }
        ) {
            val runId = "${scenario}_run_${currentIter[0]}_${UUID.randomUUID()}"
            val done = awaitBroadcastSignal(runId, phase = "DONE", timeoutSec = 20L) {
                sendAppCommand(device, ACTION_RUN, scenario, runId)
            }
            assertSignalOk(done, scenario, "DONE")

            val transitions = done.getIntExtra("completedTransitions", -1)
            val overlayFrames = done.getIntExtra("overlayDrawnFrames", -1)
            val uiState = done.getStringExtra("uiState")
            assertEquals("Unexpected transition count for $scenario iter ${currentIter[0]}", expectedTransitions, transitions)
            if (expectedFinalUiState != null) {
                assertEquals("Unexpected final uiState for $scenario iter ${currentIter[0]}", expectedFinalUiState, uiState)
            }
            assertTrue(
                "Too few overlay frames captured for $scenario iter ${currentIter[0]}: " +
                    "overlayFrames=$overlayFrames < min=$minOverlayFrames (uiState=$uiState)",
                overlayFrames >= minOverlayFrames
            )
            assertTrue(
                "Service disconnected during $scenario iter ${currentIter[0]}",
                done.getBooleanExtra("serviceConnected", false)
            )
            assertTrue(
                "Overlay detached during $scenario iter ${currentIter[0]}",
                done.getBooleanExtra("overlayAttached", false)
            )

            Log.i(
                RECOMP_LOG_TAG,
                "scenario=$scenario iter=${currentIter[0]} overlayFrames=$overlayFrames transitions=$transitions " +
                    "uiState=$uiState host=${done.getIntExtra("hostRecomps", -1)} " +
                    "compact=${done.getIntExtra("compactRecomps", -1)} " +
                    "mediaExp=${done.getIntExtra("mediaExpRecomps", -1)} " +
                    "timerExp=${done.getIntExtra("timerExpRecomps", -1)} " +
                    "split=${done.getIntExtra("splitRecomps", -1)} " +
                    "a11yEvents=${done.getIntExtra("a11yEvents", -1)}"
            )
            currentIter[0] += 1
        }
    }

    private fun assertSignalOk(intent: Intent, scenario: String, phase: String) {
        val status = intent.getStringExtra("status")
        if (status != "OK") {
            val msg = intent.getStringExtra("errorMessage") ?: "unknown error"
            throw AssertionError("Scenario $scenario phase $phase failed: status=$status error=$msg")
        }
    }

    private fun sendAppCommand(device: UiDevice, action: String, scenario: String, runId: String) {
        val cmd = "am broadcast -a $action -n $CONTROLLER_COMPONENT " +
            "--es scenario $scenario --es runId $runId"
        val out = device.executeShellCommand(cmd)
        check(!out.contains("Exception") && out.contains("Broadcast completed")) {
            "Broadcast failed for $cmd: $out"
        }
    }

    private fun queryAppJson(device: UiDevice): String {
        val cmd = "am broadcast -a $ACTION_QUERY -n $CONTROLLER_COMPONENT"
        val out = device.executeShellCommand(cmd)
        val match = Regex("""data="(.+)"""").find(out)
            ?: throw AssertionError("Failed to parse query result from: $out")
        return match.groupValues[1]
    }

    private fun readTargetPid(device: UiDevice): Int {
        return device.executeShellCommand("pidof $TARGET_PACKAGE").trim()
            .split(Regex("""\s+""")).firstOrNull()?.toIntOrNull() ?: -1
    }

    private fun readProcessCpuTicks(device: UiDevice, pid: Int): Long {
        val stat = device.executeShellCommand("cat /proc/$pid/stat").trim()
        val afterComm = stat.substringAfterLast(") ")
        val fields = afterComm.split(Regex("""\s+"""))
        // After comm (field 2), index 0 is state (field 3), so utime (14) = 11, stime (15) = 12
        val utime = fields.getOrNull(11)?.toLongOrNull()
            ?: throw AssertionError("Failed to parse utime from /proc/$pid/stat: $stat")
        val stime = fields.getOrNull(12)?.toLongOrNull()
            ?: throw AssertionError("Failed to parse stime from /proc/$pid/stat: $stat")
        return utime + stime
    }

    private fun readClkTck(device: UiDevice): Long {
        return device.executeShellCommand("getconf CLK_TCK").trim().toLongOrNull() ?: 100L
    }

    private fun extractJsonInt(json: String, key: String): Int {
        return Regex(""""$key":(-?\d+)""").find(json)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun percentileInt(values: List<Int>, p: Double): Int {
        if (values.isEmpty()) return 0
        val sorted = values.sorted()
        val idx = (ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun percentileDouble(values: List<Double>, p: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val idx = (ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun buildIdleSummaryJson(
        frames: List<Int>,
        cpuMs: List<Double>,
        a11y: List<Int>,
        clkTck: Long
    ): String {
        return "{" +
            "\"iterations\":${frames.size}," +
            "\"durationMs\":$IDLE_DURATION_MS," +
            "\"clkTck\":$clkTck," +
            "\"frames\":$frames," +
            "\"framesP50\":${percentileInt(frames, 0.50)}," +
            "\"framesP90\":${percentileInt(frames, 0.90)}," +
            "\"framesMax\":${frames.maxOrNull() ?: 0}," +
            "\"cpuMs\":${cpuMs.map { "%.2f".format(java.util.Locale.US, it) }}," +
            "\"cpuMsP50\":${"%.2f".format(java.util.Locale.US, percentileDouble(cpuMs, 0.50))}," +
            "\"cpuMsP90\":${"%.2f".format(java.util.Locale.US, percentileDouble(cpuMs, 0.90))}," +
            "\"cpuMsMax\":${"%.2f".format(java.util.Locale.US, cpuMs.maxOrNull() ?: 0.0)}," +
            "\"a11yEvents\":$a11y," +
            "\"a11yEventsP50\":${percentileInt(a11y, 0.50)}," +
            "\"a11yEventsMax\":${a11y.maxOrNull() ?: 0}" +
            "}"
    }

    private fun writeIdleSummaryFile(summaryJson: String) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val outFile = File(dir, "idle_accessibility_bound_summary.json")
        outFile.writeText(summaryJson)
        InstrumentationRegistry.getInstrumentation().sendStatus(
            0,
            Bundle().apply { putString("idle_summary", summaryJson) }
        )
    }

    companion object {
        private const val TARGET_PACKAGE = "com.gkhnakbs.gadynamicisland"
        private const val CONTROLLER_COMPONENT =
            "$TARGET_PACKAGE/.benchmark.IslandBenchmarkControllerReceiver"
        private const val ACTION_PREPARE = "com.gkhnakbs.gadynamicisland.BENCH_PREPARE"
        private const val ACTION_RUN = "com.gkhnakbs.gadynamicisland.BENCH_RUN"
        private const val ACTION_QUERY = "com.gkhnakbs.gadynamicisland.BENCH_QUERY"
        private const val ACTION_RESET = "com.gkhnakbs.gadynamicisland.BENCH_RESET"
        private const val ACTION_BENCH_SIGNAL = "com.gkhnakbs.gadynamicisland.BENCH_SIGNAL"

        private const val SCENARIO_EXPAND_COLLAPSE = "expand_collapse_morph"
        private const val SCENARIO_INTERRUPT_MID_FLIGHT = "interrupt_mid_flight_morph"
        private const val SCENARIO_STEADY_MEDIA = "steady_expanded_media"
        private const val SCENARIO_STEADY_TIMER = "steady_expanded_timer"
        private const val SCENARIO_SPLIT_MERGE_DETACH = "split_merge_detach"
        private const val SCENARIO_GESTURE_TOUCH_DRAG_DISMISS = "gesture_touch_drag_dismiss"
        private const val SCENARIO_RAPID_EVENT_BURST = "rapid_event_burst_arbitration"
        private const val SCENARIO_IDLE = "idle"
        private const val SCENARIO_IDLE_PILL = "idle_pill"

        private const val ITERATIONS = 10
        private const val IDLE_DURATION_MS = 3_000L
        private const val RECOMP_LOG_TAG = "ISLAND_BENCH_RUN"
        private const val IDLE_LOG_TAG = "ISLAND_BENCH_IDLE"
        private const val IDLE_PILL_LOG_TAG = "ISLAND_BENCH_IDLE_PILL"

        private val pendingSignals = ConcurrentHashMap<String, CompletableFuture<Intent>>()
        private var signalReceiver: BroadcastReceiver? = null

        private fun awaitBroadcastSignal(
            runId: String,
            phase: String,
            timeoutSec: Long,
            trigger: () -> Unit
        ): Intent {
            val future = CompletableFuture<Intent>()
            val key = "$phase:$runId"
            pendingSignals[key] = future
            try {
                trigger()
                return future.get(timeoutSec, TimeUnit.SECONDS)
            } finally {
                pendingSignals.remove(key)
            }
        }

        @JvmStatic
        @BeforeClass
        fun setUpSuite() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val ctx = instrumentation.targetContext
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val phase = intent.getStringExtra("phase") ?: return
                    val runId = intent.getStringExtra("runId") ?: return
                    pendingSignals["$phase:$runId"]?.complete(intent)
                }
            }
            ContextCompat.registerReceiver(
                ctx,
                receiver,
                IntentFilter(ACTION_BENCH_SIGNAL),
                ContextCompat.RECEIVER_EXPORTED
            )
            signalReceiver = receiver

            val device = UiDevice.getInstance(instrumentation)
            DeviceEnvironmentController.saveAndApply(device)
        }

        @JvmStatic
        @AfterClass
        fun tearDownSuite() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val device = UiDevice.getInstance(instrumentation)
            try {
                device.executeShellCommand("am broadcast -a $ACTION_RESET -n $CONTROLLER_COMPONENT")
            } finally {
                try {
                    signalReceiver?.let {
                        instrumentation.targetContext.unregisterReceiver(it)
                    }
                    signalReceiver = null
                    pendingSignals.clear()
                } finally {
                    DeviceEnvironmentController.restore(device)
                }
            }
        }
    }
}
