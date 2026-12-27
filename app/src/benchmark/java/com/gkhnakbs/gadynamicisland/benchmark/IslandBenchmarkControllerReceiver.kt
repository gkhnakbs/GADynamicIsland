package com.gkhnakbs.gadynamicisland.benchmark

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Benchmark-only BroadcastReceiver coordinating the Macrobenchmark runner and IslandBenchmarkDriver.
 * Never compiled into debug or release APKs.
 */
class IslandBenchmarkControllerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            IslandBenchmarkDriver.ACTION_PREPARE -> {
                val scenario = intent.getStringExtra("scenario") ?: return
                val runId = intent.getStringExtra("runId") ?: return
                IslandBenchmarkDriver.prepare(context, scenario, runId)
            }

            IslandBenchmarkDriver.ACTION_RUN -> {
                val scenario = intent.getStringExtra("scenario") ?: return
                val runId = intent.getStringExtra("runId") ?: return
                IslandBenchmarkDriver.run(context, scenario, runId)
            }

            IslandBenchmarkDriver.ACTION_QUERY -> {
                resultCode = Activity.RESULT_OK
                resultData = IslandBenchmarkDriver.queryJson()
            }

            IslandBenchmarkDriver.ACTION_RESET -> {
                IslandBenchmarkDriver.reset(context)
                resultCode = Activity.RESULT_OK
                resultData = "OK"
            }

            IslandBenchmarkDriver.ACTION_SET_SLOW_MO -> {
                val enabled = intent.getBooleanExtra("enabled", false)
                IslandBenchmarkDriver.setSlowMotion(enabled)
                resultCode = Activity.RESULT_OK
                resultData = "slowMo=$enabled"
            }

            IslandBenchmarkDriver.ACTION_DEMO -> {
                val cmd = intent.getStringExtra("cmd") ?: return
                IslandBenchmarkDriver.runDemoCommand(cmd)
                resultCode = Activity.RESULT_OK
                resultData = "demo=$cmd"
            }
        }
    }
}
