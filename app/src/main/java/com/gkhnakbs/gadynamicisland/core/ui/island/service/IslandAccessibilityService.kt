package com.gkhnakbs.gadynamicisland.core.ui.island.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.PowerManager
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandWindowController
import com.gkhnakbs.gadynamicisland.core.ui.island.core.OverlayLifecycleOwner
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.DynamicIslandHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    val orchestrator: IslandEventOrchestrator = IslandEventOrchestrator.Default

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

        // İlk açılışta yatay ekran kontrolü
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        orchestrator.setSystemForceHidden(isLandscape)

        composeView = IslandOverlayComposeView(
            context = this@IslandAccessibilityService,
            onOutsideTouch = {
                if (orchestrator.uiState.value is IslandUiState.Expanded) {
                    orchestrator.collapseToCompact()
                }
            },
            onTouchActiveChanged = { isTouching ->
                orchestrator.onUserTouchInteraction(isTouching = isTouching)
            }
        ).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            lifecycleOwner.attachToView(this)
            setContent {
                val cutoutGeometry by windowController.cutoutGeometryFlow.collectAsStateWithLifecycle()
                DynamicIslandHost(
                    orchestrator = orchestrator,
                    cutoutDeadZoneWidth = cutoutGeometry.widthDp.dp
                )
            }
        }

        windowController.attachView(composeView)
        // Aktif kalibrasyon ofsetlerini uygula
        windowController.updateUserCalibrationDp(
            composeView = composeView,
            offsetXDp = _calibrationOffsetXDp.value,
            offsetYDp = _calibrationOffsetYDp.value
        )

        observeWindowProfileChanges()
        registerScreenPowerReceiver()

        activeInstance = this
        _isServiceRunning.value = true
    }

    private fun observeWindowProfileChanges() {
        serviceScope.launch {
            orchestrator.uiState
                .map { state ->
                    val needsKeyboard = (state as? IslandUiState.Expanded)
                        ?.requiresKeyboardFocus == true
                    state.windowProfile to needsKeyboard
                }
                .distinctUntilChanged()
                .collect { (profile, needsKeyboard) ->
                    windowController.applyBoundsProfile(
                        composeView = composeView,
                        lifecycleOwner = lifecycleOwner,
                        profile = profile,
                        requiresKeyboardFocus = needsKeyboard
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

    private fun applyCalibrationInternal(offsetXDp: Float, offsetYDp: Float) {
        if (::windowController.isInitialized && ::composeView.isInitialized) {
            windowController.updateUserCalibrationDp(composeView, offsetXDp, offsetYDp)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // İsteğe bağlı: TYPE_VIEW_TEXT_SELECTION_CHANGED ile Notch Shelf pano tetiklemesi burada dinlenir
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        activeInstance = null
        _isServiceRunning.value = false
        super.onDestroy()
        runCatching { unregisterReceiver(screenPowerReceiver) }
        if (::composeView.isInitialized && ::windowController.isInitialized) {
            windowController.detachView(composeView)
        }
        if (::lifecycleOwner.isInitialized) {
            lifecycleOwner.onDestroy()
        }
        serviceScope.cancel()
    }

    companion object {
        @Volatile
        private var activeInstance: IslandAccessibilityService? = null

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _calibrationOffsetXDp = MutableStateFlow(0f)
        val calibrationOffsetXDp: StateFlow<Float> = _calibrationOffsetXDp.asStateFlow()

        private val _calibrationOffsetYDp = MutableStateFlow(0f)
        val calibrationOffsetYDp: StateFlow<Float> = _calibrationOffsetYDp.asStateFlow()

        /**
         * OEM kamera deliği sapmaları için 0.5dp adımlı kullanıcı kalibrasyonunu günceller.
         */
        fun updateCalibrationOffsets(offsetXDp: Float, offsetYDp: Float) {
            _calibrationOffsetXDp.value = offsetXDp
            _calibrationOffsetYDp.value = offsetYDp
            activeInstance?.applyCalibrationInternal(offsetXDp, offsetYDp)
        }
    }
}

/**
 * ComposeView final sınıf olduğu için ekstra ViewGroup sarmalayıcısı kullanmadan
 * doğrudan AbstractComposeView üzerinden dokunma olaylarını (ACTION_OUTSIDE ve Watchdog
 * askıya alma) yakalayan sıfır-ek-maliyetli kök görünüm.
 */
private class IslandOverlayComposeView(
    context: Context,
    private val onOutsideTouch: () -> Unit,
    private val onTouchActiveChanged: (Boolean) -> Unit
) : AbstractComposeView(context) {

    private val contentState = mutableStateOf<(@Composable () -> Unit)?>(null)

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
                onTouchActiveChanged(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onTouchActiveChanged(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}
