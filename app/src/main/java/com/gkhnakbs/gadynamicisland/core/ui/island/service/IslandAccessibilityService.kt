package com.gkhnakbs.gadynamicisland.core.ui.island.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowInsets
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
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandSystemStatePolicy
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.WindowBoundsProfile
import com.gkhnakbs.gadynamicisland.core.ui.island.shelf.ShelfStorageManager
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.DynamicIslandHost
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandCompactContent
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandMotionTuning
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.MotionTuningConfig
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tempWindowBounds = Rect()
    private val tempIntBounds = IntArray(4)
    private var animatorScaleObserver: ContentObserver? = null
    private lateinit var shelfStorageManager: ShelfStorageManager
    private lateinit var hardwareTelemetryManager: HardwareTelemetryManager
    private var powerManager: PowerManager? = null
    private var keyguardManager: KeyguardManager? = null
    private var displayManager: DisplayManager? = null
    private var isDisplayListenerRegistered: Boolean = false
    private var lastDisplayRotation: Int = -1
    private var lastDisplayOrientation: Int = Configuration.ORIENTATION_UNDEFINED
    private var lastDisplayWidthPx: Int = 0
    private var lastDisplayHeightPx: Int = 0
    private var lastDisplayDensityDpi: Int = 0
    private var lastSelectionPulseRealtimeMs: Long = 0L

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || !::composeView.isInitialized) return
            val config = resources.configuration
            val metrics = resources.displayMetrics
            val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
            if (rotation == lastDisplayRotation &&
                config.orientation == lastDisplayOrientation &&
                metrics.widthPixels == lastDisplayWidthPx &&
                metrics.heightPixels == lastDisplayHeightPx &&
                config.densityDpi == lastDisplayDensityDpi
            ) {
                return
            }
            resolveAndApplyDisplayOrientationAndCutout(config)
        }
    }

    private data class WindowApplySnapshot(
        val profile: WindowBoundsProfile,
        val needsKeyboard: Boolean,
        val isUntouchable: Boolean,
        val isCriticalRingingCall: Boolean
    )

    // Orkestratör referansı doğrudan IslandServiceBridge singleton üzerinden alınır
    val orchestrator: IslandEventOrchestrator = IslandServiceBridge.orchestrator

    private val screenPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!::lifecycleOwner.isInitialized) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    // Ekran kapandığı an çalan arama dışındaki açık kartı kapat ve Recomposer'ı uyut
                    val s = orchestrator.uiState.value
                    val isRingingCall = s is IslandUiState.Expanded &&
                        s.payload is IslandPayload.IncomingCall &&
                        !s.payload.isOngoing
                    if (s is IslandUiState.Expanded && !isRingingCall) {
                        orchestrator.collapseToCompact()
                    }
                    syncKeyguardState()
                    val settledState = orchestrator.uiState.value
                    if (settledState is IslandUiState.Hidden || settledState is IslandUiState.Idle) {
                        orchestrator.onVisualTransitionSettled()
                    }
                    lifecycleOwner.setScreenInteractive(false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    syncKeyguardState()
                    lifecycleOwner.setScreenInteractive(true)
                    evaluateSystemWindowState()
                    IslandServiceBridge.ensureNotificationListenerReboundIfPermitted(applicationContext)
                    IslandServiceBridge.requestActiveCallReconciliation(applicationContext)
                }
                Intent.ACTION_USER_PRESENT -> {
                    syncKeyguardState()
                    evaluateSystemWindowState()
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()

        val wm = getSystemService(WindowManager::class.java)
        val pm = getSystemService(PowerManager::class.java)
        powerManager = pm
        keyguardManager = getSystemService(KeyguardManager::class.java)
        displayManager = getSystemService(DisplayManager::class.java)

        lifecycleOwner = OverlayLifecycleOwner().apply {
            onCreate()
            setScreenInteractive(pm?.isInteractive != false)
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

        // İlk açılışta tercih, kilit ekranı ve yatay/ters ekran kontrolü
        IslandServiceBridge.initPreferences(applicationContext)
        syncKeyguardState()
        val initMetrics = resources.displayMetrics
        lastDisplayRotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        lastDisplayOrientation = resources.configuration.orientation
        lastDisplayWidthPx = initMetrics.widthPixels
        lastDisplayHeightPx = initMetrics.heightPixels
        lastDisplayDensityDpi = resources.configuration.densityDpi
        val isLandscape = shouldHideForCurrentDisplay(resources.configuration)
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
            pm?.isInteractive != false &&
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
            },
            isExpandedProvider = {
                orchestrator.uiState.value is IslandUiState.Expanded
            }
        ).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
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
        orchestrator.setRendererAttached(true)
        evaluateSystemWindowState()
        com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics.overlayViewRef =
            java.lang.ref.WeakReference(composeView)
        com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics.overlayAttached.value = true
        if (isWarmupActiveState.value) {
            windowController.beginInvisibleWarmupPass(composeView, lifecycleOwner)
        }
        orchestrator.refreshActiveTransientTimerOnRendererAttach()
        observeWindowProfileChanges()
        observeCalibrationOffsets()
        registerScreenPowerReceiver()
        registerDisplayListener()
        registerAnimatorScaleObserver()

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
                val callPayload = (state as? IslandUiState.Expanded)?.payload as? IslandPayload.IncomingCall
                    ?: (state as? IslandUiState.Compact)?.payload as? IslandPayload.IncomingCall
                val isCriticalRingingCall = callPayload != null && !callPayload.isOngoing
                WindowApplySnapshot(
                    profile = profile,
                    needsKeyboard = needsKeyboard,
                    isUntouchable = isUntouchable,
                    isCriticalRingingCall = isCriticalRingingCall
                )
            }
                .distinctUntilChanged()
                .collect { snapshot ->
                    lifecycleOwner.setCriticalWakeOverride(snapshot.isCriticalRingingCall)
                    if (snapshot.profile != WindowBoundsProfile.ZERO_HIDDEN &&
                        powerManager?.isInteractive == true
                    ) {
                        lifecycleOwner.setScreenInteractive(true)
                    }
                    windowController.applyBoundsProfile(
                        composeView = composeView,
                        lifecycleOwner = lifecycleOwner,
                        profile = snapshot.profile,
                        requiresKeyboardFocus = snapshot.needsKeyboard,
                        isUntouchable = snapshot.isUntouchable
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
        resolveAndApplyDisplayOrientationAndCutout(newConfig)
    }

    private fun shouldHideForCurrentDisplay(config: Configuration): Boolean {
        val defaultDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = defaultDisplay?.rotation ?: Surface.ROTATION_0
        val cutout = defaultDisplay?.cutout
        val hasTopCutout = cutout?.boundingRectTop?.isEmpty == false
        val hasBottomCutout = cutout?.boundingRectBottom?.isEmpty == false
        return IslandSystemStatePolicy.shouldForceHideForDisplay(
            orientation = config.orientation,
            rotation = rotation,
            hasTopCutout = hasTopCutout,
            hasBottomCutout = hasBottomCutout
        )
    }

    private fun resolveAndApplyDisplayOrientationAndCutout(config: Configuration = resources.configuration) {
        val metrics = resources.displayMetrics
        lastDisplayRotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        lastDisplayOrientation = config.orientation
        lastDisplayWidthPx = metrics.widthPixels
        lastDisplayHeightPx = metrics.heightPixels
        lastDisplayDensityDpi = config.densityDpi

        val shouldHide = shouldHideForCurrentDisplay(config)
        if (shouldHide) {
            orchestrator.setSystemForceHidden(true)
            return
        }
        // Dikey dönüşte stale cutout olmaması için ÖNCE geometriyi ve pencere bayraklarını güncelle
        if (::composeView.isInitialized && ::windowController.isInitialized) {
            windowController.detectDisplayCutout(composeView)
            evaluateSystemWindowState()
        }
        orchestrator.setSystemForceHidden(false)
        if (::composeView.isInitialized && ::windowController.isInitialized) {
            composeView.post {
                windowController.detectDisplayCutout(composeView)
                evaluateSystemWindowState()
            }
        }
    }

    private fun syncKeyguardState(): Boolean {
        val locked = keyguardManager?.isKeyguardLocked == true
        orchestrator.setKeyguardLocked(locked)
        return locked
    }

    private fun registerDisplayListener() {
        if (isDisplayListenerRegistered) return
        val dm = displayManager ?: return
        runCatching {
            dm.registerDisplayListener(displayListener, mainHandler)
            isDisplayListenerRegistered = true
        }
    }

    private fun unregisterDisplayListener() {
        if (!isDisplayListenerRegistered) return
        isDisplayListenerRegistered = false
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
    }

    private fun registerScreenPowerReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this,
            screenPowerReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val count = com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics.accessibilityEventsReceived.incrementAndGet()
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            evaluateSystemWindowState()
        }
        if (Log.isLoggable("ISLAND_A11Y_IPC", Log.DEBUG)) {
            Log.d("ISLAND_A11Y_IPC", "type=${event?.eventType} pkg=${event?.packageName} count=$count")
        }
    }

    private fun evaluateSystemWindowState() {
        val locked = syncKeyguardState()
        val activeWindows = runCatching { windows }.getOrNull() ?: return
        val metrics = resources.displayMetrics
        val displayW = metrics.widthPixels
        val displayH = metrics.heightPixels
        if (displayW <= 0 || displayH <= 0) return

        val wm = getSystemService(WindowManager::class.java)
        val statusBarH = runCatching {
            wm?.maximumWindowMetrics?.windowInsets
                ?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top
        }.getOrNull()?.takeIf { it > 0 } ?: (metrics.density * 36f).toInt().coerceAtLeast(1)

        val rect = tempWindowBounds
        val eval = IslandSystemStatePolicy.evaluateWindowFlags(
            displayW = displayW,
            displayH = displayH,
            density = metrics.density,
            statusBarH = statusBarH,
            isKeyguardLocked = locked,
            windowCount = activeWindows.size,
            outBounds = tempIntBounds,
            fillBoundsAt = { idx, out ->
                activeWindows[idx].getBoundsInScreen(rect)
                out[0] = rect.left
                out[1] = rect.top
                out[2] = rect.right
                out[3] = rect.bottom
            },
            typeAt = { idx -> activeWindows[idx].type },
            isPipAt = { idx -> activeWindows[idx].isInPictureInPictureMode }
        )
        if (!eval.hasAnyWindow) return
        orchestrator.setNotificationShadeExpanded(eval.isNotificationShadeExpanded)
        orchestrator.setFullscreenHidden(eval.isFullscreen)
        orchestrator.setImeVisible(eval.isImeVisible)
    }

    private fun registerAnimatorScaleObserver() {
        syncAnimatorDurationScale()
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE) ?: return
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                syncAnimatorDurationScale()
            }
        }
        runCatching {
            contentResolver.registerContentObserver(uri, false, observer)
            animatorScaleObserver = observer
        }
    }

    private fun unregisterAnimatorScaleObserver() {
        val observer = animatorScaleObserver ?: return
        animatorScaleObserver = null
        runCatching { contentResolver.unregisterContentObserver(observer) }
    }

    private fun syncAnimatorDurationScale() {
        val scale = runCatching {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        IslandMotionTuning.setReduceMotionEnabled(MotionTuningConfig.isReduceMotionScale(scale))
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        orchestrator.setRendererAttached(false)
        IslandServiceBridge.setServiceConnected(false)
        com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics.overlayAttached.value = false
        com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics.overlayViewRef = null
        IslandServiceBridge.bindShelfControlActions(null)
        IslandServiceBridge.bindTorchControlActions(null)
        IslandServiceBridge.bindTelephonyControlActions(null)
        super.onDestroy()
        unregisterDisplayListener()
        unregisterAnimatorScaleObserver()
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
    private val onTouchActiveChanged: (Boolean) -> Unit,
    private val isExpandedProvider: () -> Boolean
) : AbstractComposeView(context) {

    private val contentState = mutableStateOf<(@Composable () -> Unit)?>(null)
    private val swipeDownThresholdPx: Float = 52f * context.resources.displayMetrics.density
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
                if (!swipeDownDispatched && !isExpandedProvider()) {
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
