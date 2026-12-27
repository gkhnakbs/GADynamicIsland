package com.gkhnakbs.gadynamicisland.benchmark

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Macrobenchmark-only isolated host Activity.
 *
 * Strictly zero animations (no GlowingStatusDot, no rememberInfiniteTransition),
 * zero runtime permission prompts, and zero DynamicIslandHost preview inside the Activity.
 * The real IslandAccessibilityService TYPE_ACCESSIBILITY_OVERLAY window renders above this static surface.
 */
class IslandBenchmarkActivity : ComponentActivity() {
    private val bgColorState = mutableStateOf(Color(0xFF0B0B0F))

    private val hostControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_SET_FULLSCREEN -> {
                    val fullscreen = intent.getBooleanExtra("fullscreen", false)
                    applyFullscreen(fullscreen)
                }
                ACTION_SET_BG_LIGHT -> {
                    val light = intent.getBooleanExtra("light", false)
                    bgColorState.value = if (light) Color(0xFFEAECEF) else Color(0xFF0B0B0F)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        bgColorState.value = if (intent?.getBooleanExtra("light_bg", false) == true) {
            Color(0xFFEAECEF)
        } else {
            Color(0xFF0B0B0F)
        }
        setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColorState.value)
            )
        }
        if (intent?.getBooleanExtra("fullscreen", false) == true) {
            applyFullscreen(true)
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_SET_FULLSCREEN)
            addAction(ACTION_SET_BG_LIGHT)
        }
        ContextCompat.registerReceiver(
            this,
            hostControlReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("fullscreen")) {
            applyFullscreen(intent.getBooleanExtra("fullscreen", false))
        }
        if (intent.hasExtra("light_bg")) {
            bgColorState.value = if (intent.getBooleanExtra("light_bg", false)) {
                Color(0xFFEAECEF)
            } else {
                Color(0xFF0B0B0F)
            }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(hostControlReceiver) }
        super.onDestroy()
    }

    private fun applyFullscreen(fullscreen: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
        }
    }

    companion object {
        const val ACTION_SET_FULLSCREEN = "com.gkhnakbs.gadynamicisland.BENCH_SET_FULLSCREEN"
        const val ACTION_SET_BG_LIGHT = "com.gkhnakbs.gadynamicisland.BENCH_SET_BG_LIGHT"
    }
}
