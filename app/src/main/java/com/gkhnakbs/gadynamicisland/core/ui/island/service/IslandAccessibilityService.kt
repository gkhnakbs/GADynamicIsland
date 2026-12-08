package com.gkhnakbs.gadynamicisland.core.ui.island.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.PowerManager
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.R
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.core.OverlayLifecycleOwner
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.HardwareTelemetryManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.shelf.ShelfStorageManager
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.DynamicIslandHost
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandCompactContent
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.ObsidianSymbol
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.ObsidianSymbolGlyph
import com.gkhnakbs.gadynamicisland.ui.theme.GADynamicIslandTheme
import com.gkhnakbs.gadynamicisland.ui.theme.GeistFontFamily
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Tüm parçaları bir araya getiren, ekran kapandığında (ACTION_SCREEN_OFF) çizim saatini durduran,
 * yatay ekranda (ORIENTATION_LANDSCAPE) adayı gizleyen ve adanın dışına dokunulduğunda
 * (MotionEvent.ACTION_OUTSIDE) açık kartı otomatik küçülten ana erişilebilirlik servisi.
 */
class IslandAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var lifecycleOwner: OverlayLifecycleOwner
    private lateinit var windowController: IslandWindowController
    private lateinit var composeView: IslandOverlayComposeView
    private lateinit var shelfStorageManager: ShelfStorageManager
    private lateinit var hardwareTelemetryManager: HardwareTelemetryManager
    private var lastSelectionPulseRealtimeMs: Long = 0L

    // Orkestratör referansı doğrudan IslandServiceBridge singleton üzerinden alınır
    val orchestrator: IslandEventOrchestrator = IslandServiceBridge.orchestrator

    private val screenPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!::lifecycleOwner.isInitialized) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    // Ekran kapandığı an Recomposer ve FrameClock'u tamamen uyut (%0 Pil)
                    lifecycleOwner.setScreenInteractive(false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    lifecycleOwner.setScreenInteractive(true)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()

        val wm = getSystemService(WindowManager::class.java)
        val powerManager = getSystemService(PowerManager::class.java)

        lifecycleOwner = OverlayLifecycleOwner().apply {
            onCreate()
            setScreenInteractive(powerManager?.isInteractive != false)
        }
        windowController = IslandWindowController(this, wm)
        shelfStorageManager = ShelfStorageManager(
            context = applicationContext,
            orchestrator = orchestrator
        )
        hardwareTelemetryManager = HardwareTelemetryManager(
            context = applicationContext,
            orchestrator = orchestrator
        ).apply {
            start()
        }
        IslandServiceBridge.bindShelfControlActions(shelfStorageManager)
        IslandServiceBridge.bindTorchControlActions(hardwareTelemetryManager.torchController)
        IslandServiceBridge.bindTelephonyControlActions(hardwareTelemetryManager)

        // İlk açılışta yatay ekran kontrolü
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        orchestrator.setSystemForceHidden(isLandscape)

        // Bildirim erişimi açıksa güncelleme/yeniden başlatma sonrası backoff beklemeden hemen bağla
        IslandServiceBridge.ensureNotificationListenerReboundIfPermitted(
            context = applicationContext,
            force = true
        )

        // Geist font dosyalarını arka planda önceden belleğe al
        serviceScope.launch(Dispatchers.IO) {
            val fontIds = intArrayOf(
                R.font.geist_light,
                R.font.geist_regular,
                R.font.geist_medium,
                R.font.geist_semibold,
                R.font.geist_bold,
                R.font.geist_extrabold
            )
            for (fontId in fontIds) {
                runCatching { ResourcesCompat.getFont(this@IslandAccessibilityService, fontId) }
            }
        }

        val isWarmupActiveState = mutableStateOf(
            powerManager?.isInteractive != false &&
                !isLandscape &&
                orchestrator.uiState.value is IslandUiState.Hidden
        )

        composeView = IslandOverlayComposeView(
            context = this@IslandAccessibilityService,
            onOutsideTouch = {
                if (orchestrator.uiState.value is IslandUiState.Expanded) {
                    orchestrator.collapseToCompact(fromOutsideTouch = true)
                }
            },
            onSwipeDownStatusBar = {
                if (orchestrator.uiState.value !is IslandUiState.Expanded) {
                    performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                }
            },
            onTouchActiveChanged = { isTouching ->
                orchestrator.onUserTouchInteraction(isTouching = isTouching)
            }
        ).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            lifecycleOwner.attachToView(this)
            // Yazı ve fotoğraf kopyalama / sürükle-bırak mekanizması şimdilik devre dışı bırakıldı
            setContent {
                GADynamicIslandTheme {
                    val cutoutGeometry by windowController.cutoutGeometryFlow.collectAsStateWithLifecycle()
                    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()
                    val isWarmupActive = isWarmupActiveState.value

                    LaunchedEffect(uiState) {
                        if (uiState !is IslandUiState.Hidden && isWarmupActiveState.value) {
                            isWarmupActiveState.value = false
                        }
                    }

                    DynamicIslandHost(
                        orchestrator = orchestrator,
                        cutoutDeadZoneWidth = cutoutGeometry.widthDp.dp
                    )

                    if (isWarmupActive && uiState is IslandUiState.Hidden) {
                        IslandColdStartWarmupPrimer(
                            cutoutDeadZoneWidth = cutoutGeometry.widthDp.dp,
                            onWarmupFinished = {
                                isWarmupActiveState.value = false
                                windowController.completeInvisibleWarmupPass(
                                    composeView = composeView,
                                    lifecycleOwner = lifecycleOwner
                                )
                            }
                        )
                    }
                }
            }
        }

        windowController.attachView(composeView)
        if (isWarmupActiveState.value) {
            windowController.beginInvisibleWarmupPass(composeView, lifecycleOwner)
        }
        orchestrator.refreshActiveTransientTimerOnRendererAttach()
        observeWindowProfileChanges()
        observeCalibrationOffsets()
        registerScreenPowerReceiver()

        IslandServiceBridge.setServiceConnected(true)
    }

    private fun observeWindowProfileChanges() {
        serviceScope.launch {
            combine(
                orchestrator.windowBoundsProfile,
                orchestrator.uiState
            ) { profile, state ->
                val needsKeyboard = (state as? IslandUiState.Expanded)
                    ?.requiresKeyboardFocus == true
                val isUntouchable = state is IslandUiState.Hidden
                Triple(profile, needsKeyboard, isUntouchable)
            }
                .distinctUntilChanged()
                .collect { (profile, needsKeyboard, isUntouchable) ->
                    windowController.applyBoundsProfile(
                        composeView = composeView,
                        lifecycleOwner = lifecycleOwner,
                        profile = profile,
                        requiresKeyboardFocus = needsKeyboard,
                        isUntouchable = isUntouchable
                    )
                }
        }
    }

    /**
     * IslandServiceBridge üzerindeki offsetXFlow ve offsetYFlow akışlarını dinleyerek
     * windowController.userOffsetXInPx ve userOffsetYInPx değerlerini anlık günceller.
     */
    private fun observeCalibrationOffsets() {
        serviceScope.launch {
            combine(
                IslandServiceBridge.offsetXFlow,
                IslandServiceBridge.offsetYFlow
            ) { xPx, yPx -> xPx to yPx }
                .distinctUntilChanged()
                .collect { (xPx, yPx) ->
                    windowController.updateUserOffsetsInPx(
                        composeView = composeView,
                        offsetXPx = xPx,
                        offsetYPx = yPx
                    )
                }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Cihaz yatay (Landscape) konuma geçtiğinde kamera deliği yana kayacağı için adayı gizle
        val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        orchestrator.setSystemForceHidden(isLandscape)
        if (!isLandscape && ::composeView.isInitialized) {
            composeView.post { windowController.detectDisplayCutout(composeView) }
        }
    }

    private fun registerScreenPowerReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(
            this,
            screenPowerReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Yazı ve fotoğraf kopyalama (pano yakalama) mekanizması şimdilik devre dışı bırakıldı.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        IslandServiceBridge.setServiceConnected(false)
        IslandServiceBridge.bindShelfControlActions(null)
        IslandServiceBridge.bindTorchControlActions(null)
        IslandServiceBridge.bindTelephonyControlActions(null)
        super.onDestroy()
        runCatching { unregisterReceiver(screenPowerReceiver) }
        if (::hardwareTelemetryManager.isInitialized) {
            hardwareTelemetryManager.destroy()
        }
        if (::composeView.isInitialized && ::windowController.isInitialized) {
            windowController.detachView(composeView)
        }
        if (::lifecycleOwner.isInitialized) {
            lifecycleOwner.onDestroy()
        }
        serviceScope.cancel()
    }
}

/**
 * ComposeView final sınıf olduğu için ekstra ViewGroup sarmalayıcısı kullanmadan
 * doğrudan AbstractComposeView üzerinden dokunma olaylarını (ACTION_OUTSIDE ve Watchdog
 * askıya alma) yakalayan sıfır-ek-maliyetli kök görünüm.
 */
@SuppressLint("ViewConstructor")
private class IslandOverlayComposeView(
    context: Context,
    private val onOutsideTouch: () -> Unit,
    private val onSwipeDownStatusBar: () -> Unit,
    private val onTouchActiveChanged: (Boolean) -> Unit
) : AbstractComposeView(context) {

    private val contentState = mutableStateOf<(@Composable () -> Unit)?>(null)
    private val swipeDownThresholdPx: Float = 16f * context.resources.displayMetrics.density
    private var downRawX: Float = 0f
    private var downRawY: Float = 0f
    private var swipeDownDispatched: Boolean = false

    @Suppress("RedundantVisibilityModifier")
    protected override var shouldCreateCompositionOnAttachedToWindow: Boolean = false
        private set

    @Composable
    override fun Content() {
        contentState.value?.invoke()
    }

    fun setContent(content: @Composable () -> Unit) {
        shouldCreateCompositionOnAttachedToWindow = true
        this.contentState.value = content
        if (isAttachedToWindow) {
            createComposition()
        }
    }

    override fun getAccessibilityClassName(): CharSequence = javaClass.name

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        when (ev?.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                onOutsideTouch()
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                downRawX = ev.rawX
                downRawY = ev.rawY
                swipeDownDispatched = false
                onTouchActiveChanged(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!swipeDownDispatched) {
                    val dy = ev.rawY - downRawY
                    val dx = kotlin.math.abs(ev.rawX - downRawX)
                    if (dy >= swipeDownThresholdPx && dy > dx * 1.25f) {
                        swipeDownDispatched = true
                        onTouchActiveChanged(false)
                        onSwipeDownStatusBar()
                        val cancelEvent = MotionEvent.obtain(ev).apply {
                            action = MotionEvent.ACTION_CANCEL
                        }
                        super.dispatchTouchEvent(cancelEvent)
                        cancelEvent.recycle()
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onTouchActiveChanged(false)
                if (swipeDownDispatched) {
                    swipeDownDispatched = false
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

private val WARMUP_PLACEHOLDER_PAYLOAD = IslandPayload.Media(
    id = "warmup_placeholder",
    trackTitle = "",
    artistName = "",
    isPlaying = false
)

/**
 * İlk servis bağlantısında 2 VSYNC karesi boyunca görünmez (alpha = 0f, 1x1 px) kalarak
 * Geist font ailesini, kompakt kapsül Compose ağacını ve GPU RenderEffect katmanını önceden ısıtır.
 */
@Composable
private fun IslandColdStartWarmupPrimer(
    cutoutDeadZoneWidth: Dp,
    onWarmupFinished: () -> Unit
) {
    val density = LocalDensity.current
    val fontFamilyResolver = LocalFontFamilyResolver.current

    remember(fontFamilyResolver) {
        runCatching {
            fontFamilyResolver.resolve(GeistFontFamily, FontWeight.Normal)
            fontFamilyResolver.resolve(GeistFontFamily, FontWeight.Medium)
            fontFamilyResolver.resolve(GeistFontFamily, FontWeight.SemiBold)
            fontFamilyResolver.resolve(GeistFontFamily, FontWeight.Bold)
        }
    }

    remember(density) {
        runCatching {
            val blurPx = with(density) { 8.5.dp.toPx() }
            val blur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.DECAL)
            val matrix = ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, 18f, -7f * 255f
                )
            )
            RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), blur)
        }.getOrNull()
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        onWarmupFinished()
    }

    Box(
        modifier = Modifier
            .requiredSize(width = 172.dp, height = 36.dp)
            .graphicsLayer { alpha = 0f }
    ) {
        IslandCompactContent(
            payload = WARMUP_PLACEHOLDER_PAYLOAD,
            cutoutDeadZoneWidth = cutoutDeadZoneWidth
        )
        ObsidianSymbolGlyph(
            symbol = ObsidianSymbol.VERIFIED_USER,
            tint = ObsidianColors.PrimaryContainer,
            size = 14.dp
        )
    }
}
