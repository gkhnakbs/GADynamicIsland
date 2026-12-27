package com.gkhnakbs.gadynamicisland

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.HardwareTelemetryManager
import com.gkhnakbs.gadynamicisland.core.ui.island.media.IslandMediaControllerManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.ChargingBatteryGlyph
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.DynamicColorAudioWaveform
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.DynamicIslandHost
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandDiagnostics
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.IslandMotionTuning
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.MotionTuningConfig
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.ObsidianSymbol
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.ObsidianSymbolGlyph
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.SteppedTorchBarsControl
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.formatCallDurationTabular
import com.gkhnakbs.gadynamicisland.ui.theme.GADynamicIslandTheme
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianColors
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianMetrics
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianRadius
import com.gkhnakbs.gadynamicisland.ui.theme.ObsidianTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val runtimePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.READ_PHONE_STATE] == true) {
            IslandServiceBridge.notifyPhoneStatePermissionGranted()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val requiredPermissions = arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.RECEIVE_SMS
        )
        val missingPermissions = requiredPermissions.filter { perm ->
            ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED
        }
        if (missingPermissions.isNotEmpty()) {
            runCatching { runtimePermissionsLauncher.launch(missingPermissions.toTypedArray()) }
        }
        setContent {
            GADynamicIslandTheme {
                IslandControlPanelScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}

@Immutable
private data class TelemetrySpecBadge(
    val label: String,
    val dotColor: Color
)

private val HeroTelemetryBadges = listOf(
    TelemetrySpecBadge("AMOLED #000000 Core", ObsidianColors.PrimaryDim),
    TelemetrySpecBadge("32px Cutout Safe", ObsidianColors.SecondaryContainer),
    TelemetrySpecBadge("Squircle 60%", ObsidianColors.TertiaryFixedDim),
    TelemetrySpecBadge("120Hz Spring Dynamics", ObsidianColors.PrimaryFixedDim)
)

/**
 * Stitch "Dynamic Island Bento Spec" (node-id=32989a0233b84e6fae3c9e29056261f4)
 * tasarımının Obsidian Island System tema/token mimarisi ve Sıfır-Gereksiz-Recomposition
 * prensibiyle birebir Jetpack Compose uygulaması.
 */
@Composable
fun IslandControlPanelScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val orchestrator = IslandServiceBridge.orchestrator
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    val isServiceConnected by IslandServiceBridge.isServiceConnected.collectAsStateWithLifecycle()
    val isNotificationConnected by IslandServiceBridge.isNotificationListenerConnected.collectAsStateWithLifecycle()
    val showIdlePill by IslandServiceBridge.showIdlePillFlow.collectAsStateWithLifecycle()
    val hasSeenLongPressHint by IslandServiceBridge.hasSeenLongPressHintFlow.collectAsStateWithLifecycle()

    var hasAccessibilityPerm by remember {
        mutableStateOf(IslandServiceBridge.hasAccessibilityPermissionInSettings(context))
    }
    var hasNotificationPerm by remember {
        mutableStateOf(IslandServiceBridge.hasNotificationListenerPermissionInSettings(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    IslandServiceBridge.initPreferences(context)
                    hasAccessibilityPerm = IslandServiceBridge.hasAccessibilityPermissionInSettings(context)
                    hasNotificationPerm = IslandServiceBridge.hasNotificationListenerPermissionInSettings(context)
                    if (hasNotificationPerm && !IslandServiceBridge.isNotificationListenerConnected.value) {
                        IslandServiceBridge.ensureNotificationListenerReboundIfPermitted(context, force = true)
                    }
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        IslandServiceBridge.notifyPhoneStatePermissionGranted()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    // Uygulamadan çıkıldığında test/vitrin kartlarını temizle ki gerçek ekranın üst kısmını bloklamasın
                    orchestrator.clearDemoPayloads()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val accessibilityConnState = IslandServiceBridge.resolveServiceConnectionState(
        hasPermissionInSettings = hasAccessibilityPerm,
        isLiveConnected = isServiceConnected
    )
    val notificationConnState = IslandServiceBridge.resolveServiceConnectionState(
        hasPermissionInSettings = hasNotificationPerm,
        isLiveConnected = isNotificationConnected
    )
    val overallConnState = when {
        accessibilityConnState == IslandServiceBridge.ServiceConnectionState.CONNECTED &&
            notificationConnState == IslandServiceBridge.ServiceConnectionState.CONNECTED ->
            IslandServiceBridge.ServiceConnectionState.CONNECTED
        accessibilityConnState == IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED ||
            notificationConnState == IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED ->
            IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED
        else -> IslandServiceBridge.ServiceConnectionState.CONNECTING
    }

    // Bildirim erişimi açık ama henüz bağlanmamışsa (güncelleme sonrası backoff) anında rebind iste
    LaunchedEffect(hasNotificationPerm, isNotificationConnected) {
        if (hasNotificationPerm && !isNotificationConnected) {
            for (attempt in 0 until 4) {
                if (IslandServiceBridge.isNotificationListenerConnected.value) break
                IslandServiceBridge.ensureNotificationListenerReboundIfPermitted(
                    context = context,
                    force = attempt == 0
                )
                delay(2000L)
            }
        }
    }

    var showCalibrationDrawer by remember { mutableStateOf(false) }
    var showMotionDebugPanel by remember { mutableStateOf(false) }
    var titleTapCount by remember { mutableIntStateOf(0) }
    var lastTitleTapMs by remember { mutableLongStateOf(0L) }
    var selectedBottomTab by remember { mutableIntStateOf(0) }

    val hostView = LocalView.current
    val currentIslandUiState by orchestrator.uiState.collectAsStateWithLifecycle()
    val shouldHideSystemStatusBar =
        (currentIslandUiState as? IslandUiState.Expanded)?.payload is IslandPayload.IncomingCall

    DisposableEffect(hostView, shouldHideSystemStatusBar) {
        val activityWindow = (context as? Activity)?.window
        val controller = activityWindow?.let { WindowCompat.getInsetsController(it, hostView) }
        if (controller != null) {
            if (shouldHideSystemStatusBar) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.statusBars())
            } else {
                controller.show(WindowInsetsCompat.Type.statusBars())
            }
        }
        onDispose {
            if (shouldHideSystemStatusBar) {
                controller?.show(WindowInsetsCompat.Type.statusBars())
            }
        }
    }

    // Yalnızca erişilebilirlik izni hiç verilmemişken (saf önizleme modunda) demo medya durumunu yükle
    LaunchedEffect(hasAccessibilityPerm, isServiceConnected) {
        val isPreviewOnly = !hasAccessibilityPerm && !isServiceConnected
        if (isPreviewOnly && orchestrator.uiState.value is com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandUiState.Hidden) {
            orchestrator.updateMedia(
                IslandPayload.Media(
                    id = "spec_media_init",
                    trackTitle = "Starboy",
                    artistName = "The Weeknd & Daft Punk",
                    isPlaying = true,
                    progressFraction = 0.65f,
                    timelineAnchorRealtimeMs = android.os.SystemClock.elapsedRealtime(),
                    anchorPositionMs = (230_000L * 0.65f).toLong(),
                    durationMs = 230_000L,
                    packageName = "Buds Pro",
                    accentColor = ObsidianColors.PrimaryContainer
                )
            )
        } else if (!isPreviewOnly) {
            orchestrator.clearDemoPayloads()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = ObsidianColors.Surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ObsidianSpecTopAppBar(
                isCalibrationOpen = showCalibrationDrawer,
                serviceState = overallConnState,
                onToggleCalibration = { showCalibrationDrawer = !showCalibrationDrawer },
                onResetIsland = { orchestrator.clearAll() },
                onSecretTitleTap = {
                    val now = System.currentTimeMillis()
                    if (now - lastTitleTapMs > 1200L) {
                        titleTapCount = 1
                    } else {
                        titleTapCount += 1
                    }
                    lastTitleTapMs = now
                    if (titleTapCount >= 5) {
                        titleTapCount = 0
                        showMotionDebugPanel = !showMotionDebugPanel
                        IslandDiagnostics.isEnabled = showMotionDebugPanel
                    }
                }
            )
        },
        bottomBar = {
            ObsidianSpecBottomNavBar(
                selectedTab = selectedBottomTab,
                onSelectTab = { tabIndex ->
                    selectedBottomTab = tabIndex
                    coroutineScope.launch {
                        val targetScroll = when (tabIndex) {
                            0 -> 0
                            1 -> (scrollState.maxValue * 0.78f).roundToInt()
                            2 -> (scrollState.maxValue * 0.28f).roundToInt()
                            else -> scrollState.maxValue
                        }
                        scrollState.animateScrollTo(targetScroll)
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            AnimatedVisibility(
                visible = showMotionDebugPanel,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                MotionDebugPanelCard(
                    onClose = {
                        showMotionDebugPanel = false
                        IslandDiagnostics.isEnabled = false
                    }
                )
            }

            // =====================================================================
            // HERO SPEC HEADER & LIVE INTERACTIVE ISLAND STAGE
            // =====================================================================
            HeroArchitectureHeaderSection(
                orchestrator = orchestrator,
                accessibilityConnState = accessibilityConnState,
                notificationConnState = notificationConnState,
                showCalibrationDrawer = showCalibrationDrawer,
                onToggleCalibrationDrawer = { showCalibrationDrawer = !showCalibrationDrawer },
                onOpenAccessibilitySettings = {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                },
                onOpenNotificationSettings = {
                    if (notificationConnState == IslandServiceBridge.ServiceConnectionState.CONNECTING) {
                        IslandServiceBridge.ensureNotificationListenerReboundIfPermitted(context, force = true)
                    } else {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }
                }
            )

            AnimatedVisibility(
                visible = !hasSeenLongPressHint,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ObsidianRadius.ShapeBento20)
                        .background(ObsidianColors.SurfaceContainerLow)
                        .border(1.dp, ObsidianColors.PrimaryContainer.copy(alpha = 0.35f), ObsidianRadius.ShapeBento20)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Yeni Hareketler",
                            color = ObsidianColors.PrimaryContainer,
                            style = ObsidianTypography.TitleMd
                        )
                        Text(
                            text = "Dokun → Uygulamayı aç • Basılı tut → Adayı genişlet • Yukarı kaydır / dışa dokun → Daralt • Yana kaydır → Gizle / Geri getir",
                            color = ObsidianColors.OnSurfaceVariant,
                            style = ObsidianTypography.BodySm
                        )
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 48.dp)
                            .clip(ObsidianRadius.ShapeCapsule)
                            .clickable { IslandServiceBridge.markLongPressHintSeen(context) },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(ObsidianRadius.ShapeCapsule)
                                .background(ObsidianColors.PrimaryContainer)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "Anladım",
                                color = ObsidianColors.OnPrimary,
                                style = ObsidianTypography.LabelSm
                            )
                        }
                    }
                }
            }

            // Idle Pill visibility setting (Phase 2: visible by default, zero frames & zero wakeups)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ObsidianRadius.ShapeBento20)
                    .background(ObsidianColors.SurfaceContainerLow)
                    .border(1.dp, ObsidianColors.SubtleWhite06, ObsidianRadius.ShapeBento20)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Boşta Kapsül (Idle Pill)",
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.BodyMd
                    )
                    Text(
                        text = "Kamera etrafında görünür • 0 kare / 0 uyandırma",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.LabelSm
                    )
                }
                Switch(
                    checked = showIdlePill,
                    onCheckedChange = { enabled ->
                        IslandServiceBridge.setShowIdlePill(context, enabled)
                    }
                )
            }

            // =====================================================================
            // SECTION A: MORPHING PRIMITIVES (RESTING & MINIMAL)
            // =====================================================================
            MorphingPrimitivesSection(
                orchestrator = orchestrator
            )

            // =====================================================================
            // SECTION B: EXPANDED HEADS-UP CARDS (WIDTH: 364PX)
            // =====================================================================
            ExpandedHeadsUpCardsSection(
                orchestrator = orchestrator
            )

            // =====================================================================
            // SECTION C: PRODUCTIVITY & IDLE BASKETS (HARDWARE LEVEL)
            // =====================================================================
            ProductivityBasketsSection(
                orchestrator = orchestrator
            )

            // =====================================================================
            // SECTION D: TRANSIENT ALERTS (COMPACT 44PX)
            // =====================================================================
            TransientAlertsSection(
                orchestrator = orchestrator,
                onSampleHardwareCharging = {
                    val snapshot = HardwareTelemetryManager.sampleCurrentChargingState(context)
                    orchestrator.postTransientAlert(
                        HardwareTelemetryManager.buildChargingAlert(snapshot)
                    )
                }
            )

            // =====================================================================
            // SECTION E: SUBPIXEL ARCHITECTURE TELEMETRY FOOTER
            // =====================================================================
            SubpixelArchitectureFooter()

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

// ============================================================================
// TOP APP BAR (Stitch Header: Glowing #00F5A0 Dot + Component States + Tune/Avatar)
// ============================================================================
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObsidianSpecTopAppBar(
    isCalibrationOpen: Boolean,
    serviceState: IslandServiceBridge.ServiceConnectionState,
    onToggleCalibration: () -> Unit,
    onResetIsland: () -> Unit,
    onSecretTitleTap: () -> Unit = {}
) {
    val (statusColor, statusBadgeLabel) = when (serviceState) {
        IslandServiceBridge.ServiceConnectionState.CONNECTED ->
            ObsidianColors.PrimaryContainer to "CANLI"
        IslandServiceBridge.ServiceConnectionState.CONNECTING ->
            ObsidianColors.AccentAmber to "BAĞLANIYOR..."
        IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED ->
            ObsidianColors.TertiaryFixedDim to "İZİN GEREKLİ"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianColors.Surface.copy(alpha = 0.90f))
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlowingStatusDot(
                    color = statusColor,
                    size = 10.dp
                )
                Text(
                    text = "Component States",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.HeadlineSm,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(
                        interactionSource = null,
                        indication = null,
                        onClick = onSecretTitleTap
                    )
                )
                Box(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(statusColor.copy(alpha = 0.14f))
                        .border(1.dp, statusColor.copy(alpha = 0.35f), ObsidianRadius.ShapeCapsule)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = statusBadgeLabel,
                        color = statusColor,
                        style = ObsidianTypography.LabelSmTabular,
                        maxLines = 1
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Tune / Hardware Calibration Toggle Button
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            if (isCalibrationOpen) {
                                ObsidianColors.PrimaryContainer.copy(alpha = 0.18f)
                            } else {
                                ObsidianColors.SurfaceContainerHigh
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = if (isCalibrationOpen) {
                                ObsidianColors.PrimaryContainer.copy(alpha = 0.45f)
                            } else {
                                ObsidianColors.SubtleWhite08
                            },
                            shape = CircleShape
                        )
                        .clickable(onClick = onToggleCalibration),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.TUNE,
                        tint = if (isCalibrationOpen) {
                            ObsidianColors.PrimaryContainer
                        } else {
                            ObsidianColors.OnSurfaceVariant
                        },
                        size = 18.dp
                    )
                }

                // Profile / Quick Reset Pill
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.Primary)
                        .border(
                            width = 1.dp,
                            color = ObsidianColors.PrimaryContainer.copy(alpha = 0.30f),
                            shape = CircleShape
                        )
                        .clickable(onClick = onResetIsland),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.PERSON,
                        tint = ObsidianColors.OnPrimary,
                        size = 16.dp
                    )
                }
            }
        }

        // Bottom 1dp Gradient Divider
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            ObsidianColors.OutlineVariant.copy(alpha = 0.35f),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

// ============================================================================
// HIDDEN MOTION DEBUG PANEL (5-Tap "Component States" Title)
// ============================================================================
@Composable
private fun MotionDebugPanelCard(
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val config by IslandMotionTuning.config.collectAsStateWithLifecycle()
    var diagnosticsTick by remember { mutableIntStateOf(0) }
    var diagSummary by remember { mutableStateOf(IslandDiagnostics.snapshotSummary("live")) }

    LaunchedEffect(Unit) {
        while (true) {
            diagSummary = IslandDiagnostics.snapshotSummary("live")
            diagnosticsTick++
            delay(500L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento20)
            .background(ObsidianColors.SurfaceContainerLow)
            .border(1.dp, ObsidianColors.PrimaryContainer.copy(alpha = 0.35f), ObsidianRadius.ShapeBento20)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Motion Debug Panel",
                color = ObsidianColors.PrimaryContainer,
                style = ObsidianTypography.HeadlineSm
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(ObsidianColors.SurfaceContainerHigh)
                        .clickable { IslandMotionTuning.reset() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Sıfırla",
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.LabelSm
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(ObsidianColors.ErrorContainer)
                        .clickable(onClick = onClose)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Kapat",
                        color = ObsidianColors.OnErrorContainer,
                        style = ObsidianTypography.LabelSm
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Ağır Çekim (0.1x Slow-Mo)",
                color = ObsidianColors.OnSurface,
                style = ObsidianTypography.BodyMd
            )
            Switch(
                checked = config.slowMotionEnabled,
                onCheckedChange = { enabled ->
                    IslandMotionTuning.update { it.copy(slowMotionEnabled = enabled) }
                }
            )
        }

        MotionDebugSliderRow(
            label = "Expand Damping",
            valueText = "%.2f".format(config.expandDamping),
            value = config.expandDamping,
            range = 0.40f..1.20f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(expandDamping = v) } }
        )
        MotionDebugSliderRow(
            label = "Expand Stiffness",
            valueText = "%.0f".format(config.expandStiffness),
            value = config.expandStiffness,
            range = 100f..700f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(expandStiffness = v) } }
        )
        MotionDebugSliderRow(
            label = "Collapse Damping",
            valueText = "%.2f".format(config.collapseDamping),
            value = config.collapseDamping,
            range = 0.40f..1.20f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(collapseDamping = v) } }
        )
        MotionDebugSliderRow(
            label = "Collapse Stiffness",
            valueText = "%.0f".format(config.collapseStiffness),
            value = config.collapseStiffness,
            range = 100f..700f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(collapseStiffness = v) } }
        )
        MotionDebugSliderRow(
            label = "Compact Damping",
            valueText = "%.2f".format(config.compactDamping),
            value = config.compactDamping,
            range = 0.40f..1.20f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(compactDamping = v) } }
        )
        MotionDebugSliderRow(
            label = "Compact Stiffness",
            valueText = "%.0f".format(config.compactStiffness),
            value = config.compactStiffness,
            range = 100f..700f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(compactStiffness = v) } }
        )
        MotionDebugSliderRow(
            label = "Width Lead (ms)",
            valueText = "${config.widthLeadDelayMs} ms",
            value = config.widthLeadDelayMs.toFloat(),
            range = 0f..60f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(widthLeadDelayMs = v.roundToInt()) } }
        )
        MotionDebugSliderRow(
            label = "Outgoing Fade (ms)",
            valueText = "${config.outgoingFadeDurationMs} ms",
            value = config.outgoingFadeDurationMs.toFloat(),
            range = 40f..250f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(outgoingFadeDurationMs = v.roundToInt()) } }
        )
        MotionDebugSliderRow(
            label = "Incoming Reveal (%)",
            valueText = "${(config.incomingRevealStartFraction * 100f).roundToInt()}%",
            value = config.incomingRevealStartFraction,
            range = 0f..0.60f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(incomingRevealStartFraction = v) } }
        )
        MotionDebugSliderRow(
            label = "Incoming Blur (dp)",
            valueText = "%.1f dp".format(config.incomingBlurMaxDp),
            value = config.incomingBlurMaxDp,
            range = 0f..12f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(incomingBlurMaxDp = v) } }
        )
        MotionDebugSliderRow(
            label = "Compact Width Scale",
            valueText = "%.2fx".format(config.compactWidthScale),
            value = config.compactWidthScale,
            range = 0.80f..1.45f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(compactWidthScale = v) } }
        )
        MotionDebugSliderRow(
            label = "Expanded Height Scale",
            valueText = "%.2fx".format(config.expandedHeightScale),
            value = config.expandedHeightScale,
            range = 0.60f..1.25f,
            onValueChange = { v -> IslandMotionTuning.update { it.copy(expandedHeightScale = v) } }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = diagSummary,
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.LabelSmTabular,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.SurfaceContainerHigh)
                    .clickable {
                        IslandServiceBridge.resetLongPressHintForDebug(context)
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "İpucunu Sıfırla",
                    color = ObsidianColors.PrimaryContainer,
                    style = ObsidianTypography.LabelSm
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.SurfaceContainerHigh)
                    .clickable {
                        IslandDiagnostics.reset()
                        diagSummary = IslandDiagnostics.snapshotSummary("live")
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Sayaç 0",
                    color = ObsidianColors.SecondaryContainer,
                    style = ObsidianTypography.LabelSm
                )
            }
        }
        // Keep lint happy if diagnosticsTick is used solely to inspect updates
        if (diagnosticsTick < 0) Spacer(modifier = Modifier.size(0.dp))
    }
}

@Composable
private fun MotionDebugSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.LabelSm
            )
            Text(
                text = valueText,
                color = ObsidianColors.OnSurface,
                style = ObsidianTypography.LabelSmTabular
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = ObsidianColors.PrimaryContainer,
                activeTrackColor = ObsidianColors.PrimaryContainer,
                inactiveTrackColor = ObsidianColors.SurfaceContainerHighest
            ),
            modifier = Modifier.height(24.dp)
        )
    }
}

// ============================================================================
// HERO SECTION + LIVE INTERACTIVE ISLAND PREVIEW + CALIBRATION DRAWER
// ============================================================================
@Composable
private fun HeroArchitectureHeaderSection(
    orchestrator: IslandEventOrchestrator,
    accessibilityConnState: IslandServiceBridge.ServiceConnectionState,
    notificationConnState: IslandServiceBridge.ServiceConnectionState,
    showCalibrationDrawer: Boolean,
    onToggleCalibrationDrawer: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit
) {
    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()
    val offsetXPx by IslandServiceBridge.offsetXFlow.collectAsStateWithLifecycle()
    val offsetYPx by IslandServiceBridge.offsetYFlow.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ANDROID 16 KERNEL OVERLAY Badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.PrimaryContainer),
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.TERMINAL,
                    tint = ObsidianColors.OnPrimary,
                    size = 12.dp
                )
            }
            Text(
                text = "ANDROID 16 KERNEL OVERLAY",
                color = ObsidianColors.PrimaryContainer,
                style = ObsidianTypography.LabelSm
            )
        }

        // Main Headline & Subtitle
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Android Dynamic Island OS",
                color = ObsidianColors.OnSurface,
                style = ObsidianTypography.HeadlineLg
            )
            Text(
                text = "Bento System Specification & Subpixel OLED Hardware Architecture",
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.BodyMd
            )
        }

        // Horizontal Telemetry Spec Badges
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HeroTelemetryBadges.forEach { badge ->
                Row(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeCard16)
                        .background(ObsidianColors.SurfaceContainerLowest)
                        .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCard16)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(badge.dotColor)
                    )
                    Text(
                        text = badge.label,
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.LabelSmTabular.copy(
                            letterSpacing = 0.sp,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        }

        // Live Interactive Dynamic Island Stage (Synchronized with Orchestrator)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ObsidianRadius.ShapeBento24)
                .background(ObsidianColors.SurfaceContainerLow)
                .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeBento24)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlowingStatusDot(
                        color = ObsidianColors.PrimaryContainer,
                        size = 7.dp
                    )
                    Text(
                        text = "LIVE KERNEL STAGE • ${uiState::class.simpleName?.uppercase() ?: "IDLE"}",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.LabelSmTabular
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(ObsidianRadius.ShapeCapsule)
                            .background(ObsidianColors.SurfaceContainerHigh)
                            .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCapsule)
                            .clickable(onClick = onToggleCalibrationDrawer)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (showCalibrationDrawer) "Kalibrasyonu Gizle" else "İzin & Kalibrasyon",
                            color = ObsidianColors.SecondaryContainer,
                            style = ObsidianTypography.LabelSm.copy(letterSpacing = 0.2.sp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(ObsidianRadius.ShapeCapsule)
                            .background(ObsidianColors.SurfaceContainerHigh)
                            .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCapsule)
                            .clickable {
                                orchestrator.collapseToCompact()
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Daralt",
                            color = ObsidianColors.OnSurfaceVariant,
                            style = ObsidianTypography.LabelSm.copy(letterSpacing = 0.2.sp)
                        )
                    }
                }
            }

            // Interactive DynamicIslandHost Canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(226.dp)
                    .clip(ObsidianRadius.ShapeBento20)
                    .background(ObsidianColors.SurfaceContainerLowest)
                    .drawBehind {
                        // Subtle hardware grid backdrop
                        val stepPx = 24.dp.toPx()
                        var x = stepPx
                        while (x < size.width) {
                            drawLine(
                                color = Color(0x07FFFFFF),
                                start = Offset(x, 0f),
                                end = Offset(x, size.height),
                                strokeWidth = 1f
                            )
                            x += stepPx
                        }
                        var y = stepPx
                        while (y < size.height) {
                            drawLine(
                                color = Color(0x07FFFFFF),
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 1f
                            )
                            y += stepPx
                        }
                    }
                    .padding(top = 8.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                DynamicIslandHost(
                    orchestrator = orchestrator,
                    modifier = Modifier.offset { IntOffset(offsetXPx, offsetYPx) }
                )
            }
        }

        // Collapsible Hardware Calibration & System Permissions Drawer
        AnimatedVisibility(
            visible = showCalibrationDrawer ||
                accessibilityConnState == IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED ||
                notificationConnState == IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED,
            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            SystemCalibrationAndPermissionsCard(
                accessibilityConnState = accessibilityConnState,
                notificationConnState = notificationConnState,
                offsetXPx = offsetXPx,
                offsetYPx = offsetYPx,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onUpdateOffsetX = { x -> IslandServiceBridge.offsetXFlow.value = x },
                onUpdateOffsetY = { y -> IslandServiceBridge.offsetYFlow.value = y },
                onResetOffsets = { IslandServiceBridge.resetOffsets() }
            )
        }
    }
}

@Composable
private fun SystemCalibrationAndPermissionsCard(
    accessibilityConnState: IslandServiceBridge.ServiceConnectionState,
    notificationConnState: IslandServiceBridge.ServiceConnectionState,
    offsetXPx: Int,
    offsetYPx: Int,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onUpdateOffsetX: (Int) -> Unit,
    onUpdateOffsetY: (Int) -> Unit,
    onResetOffsets: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento24)
            .background(ObsidianColors.SurfaceContainerLow)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeBento24)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.TUNE,
                    tint = ObsidianColors.PrimaryContainer,
                    size = 18.dp
                )
                Text(
                    text = "Sistem İzinleri & Kamera Deliği Kalibrasyonu",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.TitleMd
                )
            }

            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.SurfaceContainerHighest)
                    .clickable(onClick = onResetOffsets)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Ofseti Sıfırla (0px)",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelSmTabular
                )
            }
        }

        // Permission Chips Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PermissionStatusChip(
                title = "Erişilebilirlik Katmanı",
                statusLabel = when (accessibilityConnState) {
                    IslandServiceBridge.ServiceConnectionState.CONNECTED -> "AKTİF • 120Hz"
                    IslandServiceBridge.ServiceConnectionState.CONNECTING -> "BAĞLANIYOR..."
                    IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED -> "İZİN GEREKLİ"
                },
                connectionState = accessibilityConnState,
                onClick = onOpenAccessibilitySettings,
                modifier = Modifier.weight(1f)
            )
            PermissionStatusChip(
                title = "Bildirim & Medya",
                statusLabel = when (notificationConnState) {
                    IslandServiceBridge.ServiceConnectionState.CONNECTED -> "AKTİF • SYNC"
                    IslandServiceBridge.ServiceConnectionState.CONNECTING -> "BAĞLANIYOR..."
                    IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED -> "İZİN GEREKLİ"
                },
                connectionState = notificationConnState,
                onClick = onOpenNotificationSettings,
                modifier = Modifier.weight(1f)
            )
        }

        // X/Y Cutout Calibration Sliders
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "X Ekseni Delik Ofseti (-50px .. +50px)",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.BodySm
                )
                Text(
                    text = "${if (offsetXPx > 0) "+$offsetXPx" else "$offsetXPx"} px",
                    color = ObsidianColors.PrimaryContainer,
                    style = ObsidianTypography.LabelMdTabular
                )
            }
            Slider(
                value = offsetXPx.toFloat(),
                onValueChange = { onUpdateOffsetX(it.roundToInt().coerceIn(-50, 50)) },
                valueRange = -50f..50f,
                colors = SliderDefaults.colors(
                    thumbColor = ObsidianColors.PrimaryContainer,
                    activeTrackColor = ObsidianColors.PrimaryContainer,
                    inactiveTrackColor = ObsidianColors.SurfaceContainerHighest
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Y Ekseni Delik Ofseti (-30px .. +50px)",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.BodySm
                )
                Text(
                    text = "${if (offsetYPx > 0) "+$offsetYPx" else "$offsetYPx"} px",
                    color = ObsidianColors.SecondaryContainer,
                    style = ObsidianTypography.LabelMdTabular
                )
            }
            Slider(
                value = offsetYPx.toFloat(),
                onValueChange = { onUpdateOffsetY(it.roundToInt().coerceIn(-30, 50)) },
                valueRange = -30f..50f,
                colors = SliderDefaults.colors(
                    thumbColor = ObsidianColors.SecondaryContainer,
                    activeTrackColor = ObsidianColors.SecondaryContainer,
                    inactiveTrackColor = ObsidianColors.SurfaceContainerHighest
                )
            )
        }
    }
}

@Composable
private fun PermissionStatusChip(
    title: String,
    statusLabel: String,
    connectionState: IslandServiceBridge.ServiceConnectionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when (connectionState) {
        IslandServiceBridge.ServiceConnectionState.CONNECTED -> ObsidianColors.PrimaryContainer
        IslandServiceBridge.ServiceConnectionState.CONNECTING -> ObsidianColors.AccentAmber
        IslandServiceBridge.ServiceConnectionState.PERMISSION_REQUIRED -> ObsidianColors.TertiaryFixedDim
    }
    Column(
        modifier = modifier
            .clip(ObsidianRadius.ShapeCard16)
            .background(ObsidianColors.SurfaceContainerLowest)
            .border(1.dp, accent.copy(alpha = 0.35f), ObsidianRadius.ShapeCard16)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = title,
            color = ObsidianColors.OnSurface,
            style = ObsidianTypography.LabelMd,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = statusLabel,
                color = accent,
                style = ObsidianTypography.LabelSmTabular
            )
        }
    }
}

// ============================================================================
// SECTION A: MORPHING PRIMITIVES (RESTING & MINIMAL)
// ============================================================================
@Composable
private fun MorphingPrimitivesSection(
    orchestrator: IslandEventOrchestrator
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionHeaderRow(
            symbol = ObsidianSymbol.TRANSITION_PUSH,
            symbolTint = ObsidianColors.PrimaryContainer,
            title = "Morphing Primitives",
            rightBadge = "RESTING & MINIMAL"
        )

        // State 01 • Compact Audio Pill (172 × 36px)
        BentoPrimitiveShowcaseCard(
            stateTitle = "State 01 • Compact Audio Pill (172 × 36px)",
            badgeText = "Dual Anchored",
            badgeColor = ObsidianColors.PrimaryContainer,
            onClick = {
                val (route, outputName) = IslandMediaControllerManager.sampleActiveAudioOutput(context)
                orchestrator.updateCall(null)
                orchestrator.updateNavigation(null)
                orchestrator.updateTimer(null)
                orchestrator.collapseToCompact()
                orchestrator.updateMedia(
                    IslandPayload.Media(
                        id = "state01_media",
                        trackTitle = "Starboy",
                        artistName = "The Weeknd & Daft Punk",
                        isPlaying = true,
                        progressFraction = 0.65f,
                        timelineAnchorRealtimeMs = android.os.SystemClock.elapsedRealtime(),
                        anchorPositionMs = (230_000L * 0.65f).toLong(),
                        durationMs = 230_000L,
                        packageName = "Spotify",
                        audioOutputName = outputName,
                        audioRoute = route,
                        accentColor = ObsidianColors.PrimaryContainer
                    )
                )
            }
        ) {
            // 172 × 36dp #000000 OLED Capsule
            Row(
                modifier = Modifier
                    .size(width = ObsidianMetrics.CompactWidth, height = ObsidianMetrics.CompactHeight)
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.VoidBase)
                    .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeCapsule)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left Slot: 24dp Album Art with #00F5A0 glow border
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF1E3A5F), Color(0xFF00F5A0))
                            )
                        )
                        .border(
                            width = 1.dp,
                            color = ObsidianColors.PrimaryContainer.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(6.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.HEADPHONES,
                        tint = ObsidianColors.VoidBase,
                        size = 14.dp
                    )
                }

                // Center Camera Deadzone Cutout Lens (16dp)
                CameraCutoutLensIndicator(size = 16.dp)

                // Right Slot: 4-bar GPU Audio Equalizer
                DynamicColorAudioWaveform(
                    accentColor = ObsidianColors.PrimaryContainer,
                    isPlaying = true,
                    modifier = Modifier.size(width = 22.dp, height = 16.dp)
                )
            }
        }

        // State 02 • Metaball Dual Capsule (236 × 36px)
        BentoPrimitiveShowcaseCard(
            stateTitle = "State 02 • Metaball Dual Capsule (236 × 36px)",
            badgeText = "Detached Droplet",
            badgeColor = ObsidianColors.SecondaryContainer,
            onClick = {
                orchestrator.updateCall(null)
                orchestrator.collapseToCompact()
                orchestrator.updateNavigation(
                    IslandPayload.Navigation(
                        id = "state02_nav",
                        maneuverDistance = "250 m",
                        instruction = "Atatürk Blv. yönüne sağa dönün",
                        etaText = "14 dk",
                        remainingDistance = "8,4 km",
                        arrivalTime = "19:45 ETA",
                        accentColor = ObsidianColors.PrimaryContainer
                    )
                )
                orchestrator.updateTimer(
                    IslandPayload.Timer(
                        id = "state02_timer",
                        label = "Pomodoro Odak",
                        targetEpochMillis = System.currentTimeMillis() + 298_600L,
                        isCountDown = true,
                        isPaused = false,
                        accentColor = ObsidianColors.TertiaryFixedDim
                    )
                )
            }
        ) {
            Row(
                modifier = Modifier
                    .width(ObsidianMetrics.SplitSpecContainerWidth)
                    .height(ObsidianMetrics.CompactHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Primary Capsule (172 × 36dp)
                Row(
                    modifier = Modifier
                        .size(width = ObsidianMetrics.CompactWidth, height = ObsidianMetrics.CompactHeight)
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(ObsidianColors.VoidBase)
                        .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeCapsule)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.TURN_RIGHT,
                            tint = ObsidianColors.PrimaryContainer,
                            size = 18.dp
                        )
                        Text(
                            text = "250 m",
                            color = ObsidianColors.OnSurface,
                            style = ObsidianTypography.LabelMdTabular
                        )
                    }

                    CameraCutoutLensIndicator(size = 14.dp)

                    Text(
                        text = "Atatürk",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.BodySm.copy(fontSize = 11.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Secondary Detached Droplet (36 × 36dp)
                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.SplitBubbleSize)
                        .clip(CircleShape)
                        .background(ObsidianColors.VoidBase)
                        .border(1.dp, ObsidianColors.SubtleWhite10, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.TIMER,
                        tint = ObsidianColors.TertiaryFixedDim,
                        size = 18.dp
                    )
                }
            }
        }

        // State 03 • Sensor Wrap & Hardware Privacy (64 × 36px)
        BentoPrimitiveShowcaseCard(
            stateTitle = "State 03 • Sensor Wrap & Hardware Privacy (64 × 36px)",
            badgeText = "Subpixel Ring",
            badgeColor = ObsidianColors.TertiaryFixedDim,
            onClick = {
                orchestrator.postTransientAlert(
                    IslandPayload.TransientSystemAlert(
                        id = "state03_sensor_${System.currentTimeMillis()}",
                        title = "Subpixel Sensor Wrap",
                        subtitle = "Kamera & Mikrofon Donanım Koruması Aktif",
                        badgeText = "74%",
                        accentColor = ObsidianColors.SecondaryContainer
                    )
                )
            }
        ) {
            Row(
                modifier = Modifier
                    .size(width = ObsidianMetrics.SensorWrapWidth, height = ObsidianMetrics.SensorWrapHeight)
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.VoidBase)
                    .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeCapsule)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Radial Download Progress Ring (#00D2FF) + Arrow Downward
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .drawWithCache {
                            val strokePx = 2.dp.toPx()
                            val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                            onDrawBehind {
                                drawCircle(
                                    color = ObsidianColors.SurfaceContainerHighest,
                                    style = stroke
                                )
                                drawArc(
                                    color = ObsidianColors.SecondaryContainer,
                                    startAngle = -90f,
                                    sweepAngle = 265f,
                                    useCenter = false,
                                    style = stroke
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.ARROW_DOWNWARD,
                        tint = ObsidianColors.SecondaryContainer,
                        size = 11.dp
                    )
                }

                // Hardware Privacy Indicator Dot (#00F5A0 with glow)
                GlowingStatusDot(
                    color = ObsidianColors.PrimaryContainer,
                    size = 8.dp
                )
            }
        }
    }
}

@Composable
private fun BentoPrimitiveShowcaseCard(
    stateTitle: String,
    badgeText: String,
    badgeColor: Color,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento20)
            .background(ObsidianColors.SurfaceContainerLow)
            .border(1.dp, ObsidianColors.SubtleWhite06, ObsidianRadius.ShapeBento20)
            .clickable(onClick = onClick)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stateTitle,
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.BodySm
            )
            Text(
                text = badgeText,
                color = badgeColor,
                style = ObsidianTypography.LabelSmTabular
            )
        }

        content()
    }
}

@Composable
private fun CameraCutoutLensIndicator(size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xFF08080A))
            .border(1.dp, ObsidianColors.SubtleWhite08, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size * 0.38f)
                .clip(CircleShape)
                .background(Color(0xFF111827).copy(alpha = 0.65f))
        )
    }
}

// ============================================================================
// SECTION B: EXPANDED HEADS-UP CARDS (WIDTH: 364PX)
// ============================================================================
@Composable
private fun ExpandedHeadsUpCardsSection(
    orchestrator: IslandEventOrchestrator
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionHeaderRow(
            symbol = ObsidianSymbol.FULLSCREEN,
            symbolTint = ObsidianColors.SecondaryContainer,
            title = "Expanded Heads-Up Cards",
            rightBadge = "WIDTH: 364PX"
        )

        // 1. Pro Media Controller Card
        ProMediaSpecCard(orchestrator = orchestrator)

        // 2. Turn-by-Turn Navigation Card
        TurnByTurnNavigationSpecCard(orchestrator = orchestrator)

        // 3. Multi-Segment Delivery Tracker
        MultiSegmentDeliverySpecCard(orchestrator = orchestrator)

        // 4. Incoming Call & Active VoIP Card
        ActiveVoipCallSpecCard(orchestrator = orchestrator)

        // 5. Quick Reply Inline Chat Card
        QuickReplyInlineChatSpecCard(orchestrator = orchestrator)
    }
}

@Composable
private fun ProMediaSpecCard(
    orchestrator: IslandEventOrchestrator
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(true) }
    var isFavorite by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(0.65f) }

    val syncMediaToIsland = {
        val (route, outputName) = IslandMediaControllerManager.sampleActiveAudioOutput(context)
        val mediaPayload = IslandPayload.Media(
            id = "spec_media_card",
            trackTitle = "Starboy",
            artistName = "The Weeknd & Daft Punk",
            isPlaying = isPlaying,
            isFavorite = isFavorite,
            progressFraction = progress,
            timelineAnchorRealtimeMs = android.os.SystemClock.elapsedRealtime(),
            anchorPositionMs = (230_000L * progress).toLong(),
            durationMs = 230_000L,
            packageName = "Spotify",
            audioOutputName = outputName,
            audioRoute = route,
            accentColor = ObsidianColors.PrimaryContainer
        )
        orchestrator.updateMedia(mediaPayload)
        orchestrator.expandPayload(mediaPayload.id)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeExpanded36)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeExpanded36)
            .drawBehind {
                // Radial Mint Ambient Glow at Top-Left
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ObsidianColors.PrimaryContainer.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.18f, size.height * 0.22f),
                        radius = size.width * 0.45f
                    ),
                    radius = size.width * 0.45f,
                    center = Offset(size.width * 0.18f, size.height * 0.22f)
                )
            }
            .clickable { syncMediaToIsland() }
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Top Row: 56dp Artwork + Track Info + Bluetooth Output Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.ExpandedMediaArtSize)
                        .clip(ObsidianRadius.ShapeArtwork14)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF0F2027), Color(0xFF203A43), Color(0xFF00F5A0))
                            )
                        )
                        .border(1.dp, ObsidianColors.SubtleWhite15, ObsidianRadius.ShapeArtwork14),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.HEADPHONES,
                        tint = ObsidianColors.VoidBase,
                        size = 26.dp
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Starboy",
                            color = ObsidianColors.OnSurface,
                            style = ObsidianTypography.TitleMd,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(ObsidianColors.SubtleWhite10)
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "LOSSLESS",
                                color = ObsidianColors.PrimaryContainer,
                                style = ObsidianTypography.MicroBadge9
                            )
                        }
                    }

                    Text(
                        text = "The Weeknd & Daft Punk",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.BodySm,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    DynamicColorAudioWaveform(
                        accentColor = ObsidianColors.PrimaryContainer,
                        isPlaying = isPlaying,
                        modifier = Modifier.size(width = 28.dp, height = 12.dp)
                    )
                }

                // Bluetooth Output Pill ("Buds Pro")
                Row(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(ObsidianColors.SurfaceContainerHigh)
                        .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCapsule)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.BLUETOOTH_AUDIO,
                        tint = ObsidianColors.SecondaryContainer,
                        size = 14.dp
                    )
                    Text(
                        text = "Buds Pro",
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.LabelSm.copy(
                            fontSize = 11.sp,
                            letterSpacing = 0.sp
                        )
                    )
                }
            }

            // Synced Lyrics Preview Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ObsidianRadius.ShapeInner12)
                    .background(ObsidianColors.SurfaceContainerLowest.copy(alpha = 0.85f))
                    .border(1.dp, ObsidianColors.SubtleWhite05, ObsidianRadius.ShapeInner12)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.LYRICS,
                    tint = ObsidianColors.PrimaryContainer,
                    size = 15.dp
                )
                Text(
                    text = "♪ We're up all night to get lucky...",
                    color = ObsidianColors.OnSurface.copy(alpha = 0.90f),
                    style = ObsidianTypography.BodySm.copy(fontStyle = FontStyle.Italic),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Scrubber Bar & Tabular Timestamps
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clickable {
                            progress = if (progress >= 0.85f) 0.25f else progress + 0.20f
                            syncMediaToIsland()
                        }
                        .drawWithCache {
                            val trackHeight = 5.dp.toPx()
                            val corner = CornerRadius(trackHeight * 0.5f, trackHeight * 0.5f)
                            val activeBrush = Brush.horizontalGradient(
                                colors = listOf(
                                    ObsidianColors.PrimaryDim,
                                    ObsidianColors.PrimaryContainer
                                )
                            )
                            onDrawBehind {
                                val centerY = size.height * 0.5f
                                val topY = centerY - trackHeight * 0.5f
                                drawRoundRect(
                                    color = ObsidianColors.SurfaceContainerHighest,
                                    topLeft = Offset(0f, topY),
                                    size = Size(size.width, trackHeight),
                                    cornerRadius = corner
                                )
                                val fillW = (size.width * progress).coerceIn(0f, size.width)
                                drawRoundRect(
                                    brush = activeBrush,
                                    topLeft = Offset(0f, topY),
                                    size = Size(fillW, trackHeight),
                                    cornerRadius = corner
                                )
                                drawCircle(
                                    color = Color.White,
                                    radius = 5.5.dp.toPx(),
                                    center = Offset(fillW.coerceIn(6f, size.width - 6f), centerY)
                                )
                            }
                        }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val curSec = (230 * progress).roundToInt()
                    val remSec = (230 - curSec).coerceAtLeast(0)
                    Text(
                        text = "%02d:%02d".format(curSec / 60, curSec % 60),
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.LabelSmTabular.copy(letterSpacing = 0.sp)
                    )
                    Text(
                        text = "-%02d:%02d".format(remSec / 60, remSec % 60),
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.LabelSmTabular.copy(letterSpacing = 0.sp)
                    )
                }
            }

            // Transport Controls + Pager Dots
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (isFavorite) {
                                ObsidianColors.PrimaryContainer.copy(alpha = 0.16f)
                            } else {
                                Color.Transparent
                            }
                        )
                        .clickable {
                            isFavorite = !isFavorite
                            IslandServiceBridge.dispatchMediaToggleFavorite()
                            syncMediaToIsland()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.FAVORITE,
                        tint = if (isFavorite) ObsidianColors.PrimaryContainer else ObsidianColors.OnSurfaceVariant,
                        size = 20.dp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable {
                                IslandServiceBridge.dispatchMediaSkipPrevious()
                                syncMediaToIsland()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.SKIP_PREVIOUS,
                            tint = ObsidianColors.OnSurface,
                            size = 24.dp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.OnSurface)
                            .clickable {
                                isPlaying = !isPlaying
                                IslandServiceBridge.dispatchMediaTogglePlayPause()
                                syncMediaToIsland()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = if (isPlaying) ObsidianSymbol.PAUSE else ObsidianSymbol.PLAY,
                            tint = ObsidianColors.VoidBase,
                            size = 22.dp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable {
                                IslandServiceBridge.dispatchMediaSkipNext()
                                syncMediaToIsland()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianSymbolGlyph(
                            symbol = ObsidianSymbol.SKIP_NEXT,
                            tint = ObsidianColors.OnSurface,
                            size = 24.dp
                        )
                    }
                }

                // Sağ: Canlı Ses Dalgası (Audio Equalizer Waveform) Rozeti
                Box(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(ObsidianColors.SurfaceContainerHigh)
                        .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCapsule)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    DynamicColorAudioWaveform(
                        accentColor = ObsidianColors.PrimaryContainer,
                        isPlaying = isPlaying,
                        modifier = Modifier.size(width = 20.dp, height = 14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TurnByTurnNavigationSpecCard(
    orchestrator: IslandEventOrchestrator
) {
    val syncNavToIsland = {
        val navPayload = IslandPayload.Navigation(
            id = "spec_nav_card",
            maneuverDistance = "250 m",
            instruction = "Atatürk Blv. yönüne sağa dönün",
            etaText = "14 dk",
            remainingDistance = "8,4 km",
            arrivalTime = "19:45 ETA",
            accentColor = ObsidianColors.PrimaryContainer
        )
        orchestrator.updateNavigation(navPayload)
        orchestrator.expandPayload(navPayload.id)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeExpanded36)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeExpanded36)
            .clickable { syncNavToIsland() }
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(ObsidianRadius.ShapeCard16)
                    .background(ObsidianColors.PrimaryContainer.copy(alpha = 0.14f))
                    .border(
                        width = 1.dp,
                        color = ObsidianColors.PrimaryContainer.copy(alpha = 0.30f),
                        shape = ObsidianRadius.ShapeCard16
                    ),
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.TURN_RIGHT,
                    tint = ObsidianColors.PrimaryContainer,
                    size = 30.dp
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "250 m",
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.HeadlineLg
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(ObsidianColors.PrimaryContainer.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "SAĞ ŞERİT",
                            color = ObsidianColors.PrimaryContainer,
                            style = ObsidianTypography.LabelSm.copy(fontSize = 10.sp)
                        )
                    }
                }
                Text(
                    text = "Atatürk Blv. yönüne sağa dönün",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.BodyMd,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Divider
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ObsidianColors.SubtleWhite06)
        )

        // Bottom Telemetry Row + Dismiss Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.NAVIGATION,
                        tint = ObsidianColors.PrimaryContainer,
                        size = 15.dp
                    )
                    Text(
                        text = "14 dk",
                        color = ObsidianColors.PrimaryContainer,
                        style = ObsidianTypography.LabelMdTabular
                    )
                }
                Text(
                    text = "8,4 km",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelMdTabular
                )
                Text(
                    text = "19:45 ETA",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelMdTabular
                )
            }

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.ErrorContainer.copy(alpha = 0.25f))
                    .clickable { orchestrator.updateNavigation(null) },
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.CLOSE,
                    tint = ObsidianColors.Error,
                    size = 16.dp
                )
            }
        }
    }
}

@Composable
private fun MultiSegmentDeliverySpecCard(
    orchestrator: IslandEventOrchestrator
) {
    var activeStep by remember { mutableIntStateOf(3) }

    val syncDeliveryToIsland = {
        val deliveryPayload = IslandPayload.Delivery(
            id = "spec_delivery_card",
            title = "Siparişin Yolda • Kurye Yaklaştı",
            statusText = "Teslimat adresinize 400m mesafede",
            shortEtaText = "12 dk",
            progressFraction = activeStep / 4f,
            accentColor = ObsidianColors.PrimaryContainer
        )
        orchestrator.updateDelivery(deliveryPayload)
        orchestrator.expandPayload(deliveryPayload.id)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeExpanded36)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeExpanded36)
            .clickable { syncDeliveryToIsland() }
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(ObsidianRadius.ShapeInner12)
                        .background(ObsidianColors.TertiaryFixedDim.copy(alpha = 0.16f))
                        .border(1.dp, ObsidianColors.TertiaryFixedDim.copy(alpha = 0.30f), ObsidianRadius.ShapeInner12),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.TWO_WHEELER,
                        tint = ObsidianColors.TertiaryFixedDim,
                        size = 20.dp
                    )
                }

                Column {
                    Text(
                        text = "Siparişin Yolda • Kurye Yaklaştı",
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.TitleMd
                    )
                    Text(
                        text = "GetirYemek • #GY-4821",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.BodySm
                    )
                }
            }

            // Pulsing 12 dk Pill
            Row(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.PrimaryContainer.copy(alpha = 0.16f))
                    .border(1.dp, ObsidianColors.PrimaryContainer.copy(alpha = 0.32f), ObsidianRadius.ShapeCapsule)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GlowingStatusDot(
                    color = ObsidianColors.PrimaryContainer,
                    size = 6.dp
                )
                Text(
                    text = "12 dk",
                    color = ObsidianColors.PrimaryContainer,
                    style = ObsidianTypography.LabelMdTabular
                )
            }
        }

        // 4-Segment Interactive Step Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (step in 1..4) {
                val color = when {
                    step < activeStep -> ObsidianColors.PrimaryContainer
                    step == activeStep -> ObsidianColors.TertiaryFixedDim
                    else -> ObsidianColors.SurfaceContainerHighest
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(color)
                        .clickable {
                            activeStep = step
                            syncDeliveryToIsland()
                        }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Teslimat adresinize 400m mesafede",
                color = ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.BodySm
            )
            Text(
                text = "Kurye: Ali V.",
                color = ObsidianColors.OnSurface,
                style = ObsidianTypography.LabelMd
            )
        }
    }
}

@Composable
private fun ActiveVoipCallSpecCard(
    orchestrator: IslandEventOrchestrator
) {
    val context = LocalContext.current
    var isSpeakerOn by remember { mutableStateOf(false) }

    val buildActiveCallPayload = { speakerOn: Boolean ->
        IslandPayload.IncomingCall(
            id = "spec_call_active",
            callerName = "Alex Morgan",
            appName = "Telefon",
            statusText = if (speakerOn) "Hoparlör Açık" else "Görüşme Aktif",
            isOngoing = true,
            isSpeakerphoneOn = speakerOn,
            callStartEpochMillis = System.currentTimeMillis() - 252_000L,
            accentColor = ObsidianColors.CallAcceptGreen,
            autoExpandOnArrival = false
        )
    }

    val syncActiveCallToIsland = { expand: Boolean ->
        val payload = buildActiveCallPayload(isSpeakerOn)
        orchestrator.updateCall(payload)
        if (expand) {
            orchestrator.expandPayload(payload.id)
        } else {
            orchestrator.collapseToCompact()
        }
    }

    val buildIncomingCallPayload = {
        IslandPayload.IncomingCall(
            id = "spec_call_incoming",
            callerName = "Sarah Chen",
            appName = "Telefon",
            statusText = "Gelen Arama • Çalıyor...",
            isOngoing = false,
            isSpeakerphoneOn = false,
            accentColor = ObsidianColors.CallAcceptGreen,
            autoExpandOnArrival = true
        )
    }

    val syncIncomingCallToIsland = { expand: Boolean ->
        val payload = buildIncomingCallPayload()
        orchestrator.updateCall(payload)
        if (expand) {
            orchestrator.expandPayload(payload.id)
        } else {
            orchestrator.collapseToCompact()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento24)
            .background(ObsidianColors.SurfaceContainerLow)
            .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeBento24)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 01 • Active Call Showcase
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "01 • Active Call",
                color = ObsidianColors.OnSurface,
                style = ObsidianTypography.LabelMd
            )
            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.SurfaceContainerHigh)
                    .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCapsule)
                    .clickable { syncActiveCallToIsland(false) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Compact",
                    color = ObsidianColors.CallCompactGreen,
                    style = ObsidianTypography.LabelSmTabular
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ObsidianRadius.ShapeCapsule)
                .background(ObsidianColors.VoidBase)
                .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeCapsule)
                .clickable { syncActiveCallToIsland(true) }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.ExpandedCallAvatarSize)
                        .clip(CircleShape)
                        .background(ObsidianColors.CallAvatarPastelBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "AM",
                        color = ObsidianColors.VoidBase,
                        style = ObsidianTypography.CallAvatarInitialsExpanded
                    )
                }

                Column(verticalArrangement = Arrangement.Center) {
                    LiveCallDurationLabel()
                    Text(
                        text = "Alex Morgan",
                        color = Color.White,
                        style = ObsidianTypography.CallCallerNameExpanded
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ObsidianMetrics.ExpandedCallActionSpacing)
            ) {
                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.ExpandedCallActionSize)
                        .clip(CircleShape)
                        .background(
                            if (isSpeakerOn) Color.White else ObsidianColors.CallSpeakerInactiveBg
                        )
                        .clickable {
                            val next = !isSpeakerOn
                            isSpeakerOn = next
                            if (orchestrator.currentCall?.id == "spec_call_active") {
                                orchestrator.updateCall(buildActiveCallPayload(next))
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.VOLUME_UP,
                        tint = if (isSpeakerOn) ObsidianColors.VoidBase else Color.White,
                        size = 20.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.ExpandedCallActionSize)
                        .clip(CircleShape)
                        .background(ObsidianColors.CallDeclineRed)
                        .clickable { orchestrator.updateCall(null) },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.CALL_END,
                        tint = Color.White,
                        size = 20.dp
                    )
                }
            }
        }

        // 07 • Incoming Call Showcase
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "07 • Incoming Call",
                color = ObsidianColors.OnSurface,
                style = ObsidianTypography.LabelMd
            )
            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.SurfaceContainerHigh)
                    .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCapsule)
                    .clickable { syncIncomingCallToIsland(false) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Compact",
                    color = ObsidianColors.CallAcceptGreen,
                    style = ObsidianTypography.LabelSmTabular
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ObsidianRadius.ShapeCapsule)
                .background(ObsidianColors.VoidBase)
                .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeCapsule)
                .clickable { syncIncomingCallToIsland(true) }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.ExpandedCallAvatarSize)
                        .clip(CircleShape)
                        .background(ObsidianColors.CallAvatarPastelBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "SC",
                        color = ObsidianColors.VoidBase,
                        style = ObsidianTypography.CallAvatarInitialsExpanded
                    )
                }

                Text(
                    text = "Sarah Chen",
                    color = Color.White,
                    style = ObsidianTypography.CallCallerNameExpanded
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ObsidianMetrics.ExpandedCallActionSpacing)
            ) {
                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.ExpandedCallActionSize)
                        .clip(CircleShape)
                        .background(ObsidianColors.CallDeclineRed)
                        .clickable { orchestrator.updateCall(null) },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.CALL_END,
                        tint = Color.White,
                        size = 20.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(ObsidianMetrics.ExpandedCallActionSize)
                        .clip(CircleShape)
                        .background(ObsidianColors.CallAcceptGreen)
                        .clickable {
                            val incoming = buildIncomingCallPayload()
                            orchestrator.updateCall(incoming)
                            IslandServiceBridge.dispatchAnswerCall(
                                context = context,
                                call = incoming,
                                enableSpeakerphone = false
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.CALL,
                        tint = Color.White,
                        size = 20.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveCallDurationLabel() {
    val elapsedSecState = remember { mutableLongStateOf(252L) }

    LaunchedEffect(Unit) {
        while (isActive) {
            delay(1000L)
            elapsedSecState.longValue += 1L
        }
    }

    val secs by elapsedSecState
    val formatted = remember(secs) {
        formatCallDurationTabular(secs)
    }

    Text(
        text = formatted,
        color = ObsidianColors.CallAcceptGreen,
        style = ObsidianTypography.CallDurationExpandedTabular
    )
}

@Composable
private fun QuickReplyInlineChatSpecCard(
    orchestrator: IslandEventOrchestrator
) {
    val replyOptions = remember {
        listOf(
            "Yanıt yaz...",
            "Hemen gönderiyorum 🚀",
            "5 dk içinde toplantıdayım"
        )
    }
    var selectedReplyIndex by remember { mutableIntStateOf(0) }

    val sendQuickReply = {
        val replyText = replyOptions[selectedReplyIndex]
        orchestrator.postTransientAlert(
            IslandPayload.TransientSystemAlert(
                id = "chat_reply_${System.currentTimeMillis()}",
                title = "Selin Kara",
                subtitle = if (selectedReplyIndex == 0) "Toplantı linki kopyalandı ve gönderildi" else replyText,
                badgeText = "Gönderildi",
                accentColor = ObsidianColors.SecondaryContainer
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento28)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeBento28)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.SecondaryContainer.copy(alpha = 0.20f))
                    .border(1.dp, ObsidianColors.SecondaryContainer.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "SK",
                    color = ObsidianColors.SecondaryContainer,
                    style = ObsidianTypography.LabelMd
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Selin Kara",
                        color = ObsidianColors.OnSurface,
                        style = ObsidianTypography.TitleMd.copy(fontSize = 14.sp)
                    )
                    Text(
                        text = "Şimdi",
                        color = ObsidianColors.SecondaryContainer,
                        style = ObsidianTypography.LabelSm.copy(fontSize = 10.sp)
                    )
                }
                Text(
                    text = "Toplantı linkini gönderebilir misin?",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.BodySm,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Inline Reply Pill Input + Send Button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ObsidianRadius.ShapeCapsule)
                .background(ObsidianColors.SurfaceContainerLow)
                .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCapsule)
                .clickable {
                    selectedReplyIndex = (selectedReplyIndex + 1) % replyOptions.size
                }
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = replyOptions[selectedReplyIndex],
                color = if (selectedReplyIndex == 0) {
                    ObsidianColors.OnSurfaceVariant.copy(alpha = 0.65f)
                } else {
                    ObsidianColors.OnSurface
                },
                style = ObsidianTypography.BodySm
            )

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.SecondaryContainer)
                    .clickable { sendQuickReply() },
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.SEND,
                    tint = ObsidianColors.VoidBase,
                    size = 14.dp
                )
            }
        }
    }
}

// ============================================================================
// SECTION C: PRODUCTIVITY & IDLE BASKETS (HARDWARE LEVEL)
// ============================================================================
@Composable
private fun ProductivityBasketsSection(
    orchestrator: IslandEventOrchestrator
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionHeaderRow(
            symbol = ObsidianSymbol.WIDGETS,
            symbolTint = ObsidianColors.TertiaryFixedDim,
            title = "Productivity & Idle Baskets",
            rightBadge = "HARDWARE LEVEL"
        )

        // 1. Notch Shelf • Global Drop Zone
        NotchShelfGlobalDropZoneCard(orchestrator = orchestrator)

        // 2. Stepped Flashlight (Torch) Controller
        SteppedFlashlightControllerCard()

        // 3. Smart Screenshot & OCR Assistant
        SmartScreenshotOcrCard(orchestrator = orchestrator)

        // 4. Live Timer & Meeting Radar
        LiveTimerAndMeetingRadarCard(orchestrator = orchestrator)
    }
}

@Composable
private fun NotchShelfGlobalDropZoneCard(
    orchestrator: IslandEventOrchestrator
) {
    val shelfItems by IslandServiceBridge.shelfItemsFlow.collectAsStateWithLifecycle()
    val activeCount = if (shelfItems.isNotEmpty()) shelfItems.size else 3

    val syncShelfToIsland = {
        val shelfPayload = IslandPayload.NotchShelf(
            id = "notch_shelf",
            itemsCount = activeCount,
            latestLabel = shelfItems.firstOrNull()?.label ?: "IBAN: TR42 0006 2000...",
            latestThumbnail = shelfItems.firstOrNull()?.thumbnail,
            accentColor = ObsidianColors.PrimaryContainer
        )
        orchestrator.updateShelf(shelfPayload)
        orchestrator.expandPayload(shelfPayload.id)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento28)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeBento28)
            .clickable { syncShelfToIsland() }
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.DRAG_INDICATOR,
                    tint = ObsidianColors.PrimaryContainer,
                    size = 16.dp
                )
                Text(
                    text = "Notch Shelf • Global Drop Zone",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelMd
                )
            }

            Text(
                text = "$activeCount Aktif Öğe",
                color = ObsidianColors.PrimaryContainer,
                style = ObsidianTypography.LabelSmTabular
            )
        }

        // 3-Column Bento Grid Slots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Slot 1: IMG Thumbnail + Badge
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
                    .clip(ObsidianRadius.ShapeCard16)
                    .background(ObsidianColors.SurfaceContainerLow)
                    .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCard16)
                    .padding(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(ObsidianRadius.ShapeInner12)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF1F2937), Color(0xFF374151))
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ObsidianColors.VoidBase.copy(alpha = 0.82f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "IMG",
                        color = ObsidianColors.PrimaryContainer,
                        style = ObsidianTypography.MicroBadge9
                    )
                }
            }

            // Slot 2: Copied Text / IBAN Snippet
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
                    .clip(ObsidianRadius.ShapeCard16)
                    .background(ObsidianColors.SurfaceContainerLow)
                    .border(1.dp, ObsidianColors.SubtleWhite08, ObsidianRadius.ShapeCard16)
                    .padding(8.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.CONTENT_COPY,
                        tint = ObsidianColors.SecondaryContainer,
                        size = 13.dp
                    )
                    Text(
                        text = "Metin",
                        color = ObsidianColors.SecondaryContainer,
                        style = ObsidianTypography.LabelSm.copy(fontSize = 10.sp)
                    )
                }
                Text(
                    text = "IBAN: TR42...",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelSmTabular.copy(
                        fontSize = 10.sp,
                        letterSpacing = 0.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Slot 3: Dashed Drop / Paste Target
            val dashedBorderColor = ObsidianColors.OutlineVariant
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
                    .clip(ObsidianRadius.ShapeCard16)
                    .background(ObsidianColors.SurfaceContainerLowest)
                    .drawWithCache {
                        val stroke = Stroke(
                            width = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                        )
                        val corner = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                        onDrawWithContent {
                            drawContent()
                            drawRoundRect(
                                color = dashedBorderColor,
                                style = stroke,
                                cornerRadius = corner
                            )
                        }
                    }
                    .clickable { syncShelfToIsland() },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.ADD_CIRCLE,
                    tint = ObsidianColors.OnSurfaceVariant,
                    size = 18.dp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Yapıştır",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelSm.copy(
                        fontSize = 10.sp,
                        letterSpacing = 0.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun SteppedFlashlightControllerCard() {
    val torchState by IslandServiceBridge.torchStateFlow.collectAsStateWithLifecycle()
    val localFractionState = remember(torchState.strengthFraction, torchState.isEnabled) {
        mutableFloatStateOf(
            if (torchState.isEnabled) torchState.strengthFraction.coerceIn(0.14f, 1f) else 0.70f
        )
    }
    var localEnabled by remember(torchState.isEnabled) {
        mutableStateOf(true)
    }

    val effectiveFraction = if (localEnabled) localFractionState.floatValue else 0f
    val percent = (effectiveFraction * 100f).roundToInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento28)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeBento28)
            .clickable {
                IslandServiceBridge.dispatchTriggerTorchIslandCard()
            }
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.FLASHLIGHT_ON,
                    tint = if (localEnabled) ObsidianColors.TertiaryFixedDim else ObsidianColors.OnSurfaceVariant,
                    size = 20.dp
                )
                Text(
                    text = "Fener Gücü",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.TitleMd.copy(fontSize = 14.sp)
                )
            }

            Text(
                text = "$percent% Parlaklık",
                color = if (localEnabled) ObsidianColors.TertiaryFixedDim else ObsidianColors.OnSurfaceVariant,
                style = ObsidianTypography.LabelMdTabular
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SteppedTorchBarsControl(
                fraction = effectiveFraction,
                onFractionChange = { newFraction ->
                    localEnabled = newFraction > 0.05f
                    localFractionState.floatValue = newFraction
                    IslandServiceBridge.dispatchTorchStrengthFraction(newFraction)
                    IslandServiceBridge.dispatchTriggerTorchIslandCard()
                }
            )

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(
                        if (localEnabled) {
                            ObsidianColors.TertiaryFixedDim.copy(alpha = 0.22f)
                        } else {
                            ObsidianColors.SurfaceContainerHighest
                        }
                    )
                    .clickable {
                        val next = !localEnabled
                        localEnabled = next
                        IslandServiceBridge.dispatchTorchEnabled(
                            enabled = next,
                            showIslandAlert = true
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.POWER_SETTINGS_NEW,
                    tint = if (localEnabled) ObsidianColors.TertiaryFixedDim else ObsidianColors.OnSurfaceVariant,
                    size = 16.dp
                )
            }
        }
    }
}

@Composable
private fun SmartScreenshotOcrCard(
    orchestrator: IslandEventOrchestrator
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento28)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeBento28)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Code / Screenshot Preview Thumbnail (52 × 64dp)
        Box(
            modifier = Modifier
                .size(width = 52.dp, height = 64.dp)
                .clip(ObsidianRadius.ShapeInner12)
                .background(ObsidianColors.SurfaceContainerHigh)
                .border(1.dp, ObsidianColors.SubtleWhite15, ObsidianRadius.ShapeInner12)
                .padding(6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "val ui =\nIsland()\nrender()",
                color = ObsidianColors.PrimaryContainer.copy(alpha = 0.80f),
                style = ObsidianTypography.MicroBadge9.copy(
                    fontSize = 7.sp,
                    lineHeight = 9.sp
                )
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Ekran Görüntüsü • Yeni",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.TitleMd.copy(fontSize = 13.sp)
                )
                Text(
                    text = "1080 × 2400 PNG • 1.8 MB",
                    color = ObsidianColors.OnSurfaceVariant,
                    style = ObsidianTypography.LabelSmTabular.copy(
                        fontSize = 11.sp,
                        letterSpacing = 0.sp
                    )
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // OCR Metin Action Pill
                Row(
                    modifier = Modifier
                        .clip(ObsidianRadius.ShapeCapsule)
                        .background(ObsidianColors.SecondaryContainer.copy(alpha = 0.16f))
                        .border(
                            width = 1.dp,
                            color = ObsidianColors.SecondaryContainer.copy(alpha = 0.32f),
                            shape = ObsidianRadius.ShapeCapsule
                        )
                        .clickable {
                            orchestrator.postTransientAlert(
                                IslandPayload.TransientSystemAlert(
                                    id = "ocr_extract_${System.currentTimeMillis()}",
                                    title = "OCR Metin Ayıklandı",
                                    subtitle = "Panoya 14 satır Kotlin kodu kopyalandı",
                                    badgeText = "Kopyalandı",
                                    accentColor = ObsidianColors.SecondaryContainer
                                )
                            )
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.DOCUMENT_SCANNER,
                        tint = ObsidianColors.SecondaryContainer,
                        size = 13.dp
                    )
                    Text(
                        text = "OCR Metin",
                        color = ObsidianColors.SecondaryContainer,
                        style = ObsidianTypography.LabelSm.copy(
                            fontSize = 11.sp,
                            letterSpacing = 0.sp
                        )
                    )
                }

                // Share Circle Button
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerHigh)
                        .clickable {
                            orchestrator.postTransientAlert(
                                IslandPayload.TransientSystemAlert(
                                    id = "screenshot_share_${System.currentTimeMillis()}",
                                    title = "Ekran Görüntüsü",
                                    subtitle = "Paylaşım sayfası hazır",
                                    badgeText = "1.8 MB",
                                    accentColor = ObsidianColors.PrimaryContainer
                                )
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.SHARE,
                        tint = ObsidianColors.OnSurface,
                        size = 14.dp
                    )
                }

                // Delete Circle Button
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerHigh)
                        .clickable {
                            IslandServiceBridge.dispatchClearShelf()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.DELETE,
                        tint = ObsidianColors.Error,
                        size = 14.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTimerAndMeetingRadarCard(
    orchestrator: IslandEventOrchestrator
) {
    var isPaused by remember { mutableStateOf(false) }
    var targetEpochMillis by remember {
        mutableLongStateOf(System.currentTimeMillis() + 298_600L)
    }

    val syncTimerToIsland = {
        val timerPayload = IslandPayload.Timer(
            id = "spec_timer_card",
            label = "Pomodoro Odak",
            targetEpochMillis = targetEpochMillis,
            isCountDown = true,
            isPaused = isPaused,
            accentColor = ObsidianColors.TertiaryFixedDim
        )
        orchestrator.updateTimer(timerPayload)
        orchestrator.expandPayload(timerPayload.id)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeBento28)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeBento28)
            .clickable { syncTimerToIsland() }
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Row: Tabular Timer + Play/Replay Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.TertiaryFixedDim.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.TIMER,
                        tint = ObsidianColors.TertiaryFixedDim,
                        size = 18.dp
                    )
                }

                Column {
                    IsolatedTabularCountdownDisplay(
                        targetEpochMillis = targetEpochMillis,
                        isPaused = isPaused
                    )
                    Text(
                        text = "Pomodoro Odak",
                        color = ObsidianColors.OnSurfaceVariant,
                        style = ObsidianTypography.BodySm.copy(fontSize = 11.sp)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.TertiaryFixedDim.copy(alpha = 0.22f))
                        .clickable {
                            isPaused = !isPaused
                            syncTimerToIsland()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = if (isPaused) ObsidianSymbol.PLAY else ObsidianSymbol.PAUSE,
                        tint = ObsidianColors.TertiaryFixedDim,
                        size = 16.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.SurfaceContainerHighest)
                        .clickable {
                            targetEpochMillis = System.currentTimeMillis() + 300_000L
                            isPaused = false
                            syncTimerToIsland()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ObsidianSymbolGlyph(
                        symbol = ObsidianSymbol.REPLAY,
                        tint = ObsidianColors.OnSurface,
                        size = 16.dp
                    )
                }
            }
        }

        // Divider
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ObsidianColors.SubtleWhite06)
        )

        // Bottom Row: Meeting Radar ("5 dk sonra" + "Meet'e Katıl" Pill)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.VIDEOCAM,
                    tint = ObsidianColors.PrimaryContainer,
                    size = 16.dp
                )
                Text(
                    text = "Sprint Review • 5 dk sonra",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.BodySm
                )
            }

            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.PrimaryContainer)
                    .clickable {
                        orchestrator.postTransientAlert(
                            IslandPayload.TransientSystemAlert(
                                id = "meet_join_${System.currentTimeMillis()}",
                                title = "Google Meet • Sprint Review",
                                subtitle = "Kamera ve mikrofon hazır",
                                badgeText = "Bağlanıyor",
                                accentColor = ObsidianColors.PrimaryContainer
                            )
                        )
                    }
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "Meet'e Katıl",
                    color = ObsidianColors.OnPrimary,
                    style = ObsidianTypography.LabelSm.copy(
                        fontSize = 11.sp,
                        letterSpacing = 0.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }
    }
}

/**
 * 100ms milisaniye hassasiyetli sayaç metni:
 * Yalnızca bu yaprak (leaf) Composable recomposition geçirir; üst kartlar 0 Recomposition kalır.
 */
@Composable
private fun IsolatedTabularCountdownDisplay(
    targetEpochMillis: Long,
    isPaused: Boolean
) {
    val remainingTenthsState = remember(targetEpochMillis) {
        mutableLongStateOf(((targetEpochMillis - System.currentTimeMillis()).coerceAtLeast(0L)) / 100L)
    }

    LaunchedEffect(targetEpochMillis, isPaused) {
        if (isPaused) return@LaunchedEffect
        while (isActive) {
            val diffMs = (targetEpochMillis - System.currentTimeMillis()).coerceAtLeast(0L)
            remainingTenthsState.longValue = diffMs / 100L
            delay(100L)
        }
    }

    val totalTenths by remainingTenthsState
    val totalSecs = totalTenths / 10L
    val tenths = totalTenths % 10L
    val mins = totalSecs / 60L
    val secs = totalSecs % 60L
    val text = remember(mins, secs, tenths) {
        "%02d:%02d.%d".format(mins, secs, tenths)
    }

    Text(
        text = text,
        color = ObsidianColors.OnSurface,
        style = ObsidianTypography.TitleLg
    )
}

// ============================================================================
// SECTION D: TRANSIENT ALERTS (COMPACT 44PX)
// ============================================================================
@Composable
private fun TransientAlertsSection(
    orchestrator: IslandEventOrchestrator,
    onSampleHardwareCharging: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SectionHeaderRow(
            symbol = ObsidianSymbol.BOLT,
            symbolTint = ObsidianColors.PrimaryContainer,
            title = "Transient Alerts",
            rightBadge = "COMPACT (44PX)"
        )

        // 1. Auto-OTP Extraction Pill ("Garanti BBVA" • "Kopyala: 482910")
        TransientPillContainer(
            onClick = {
                orchestrator.postTransientAlert(
                    IslandPayload.TransientSystemAlert(
                        id = "spec_otp_alert_${System.currentTimeMillis()}",
                        title = "Garanti BBVA",
                        subtitle = "Doğrulama kodunu kopyalamak için dokunun",
                        badgeText = "482910",
                        durationMillis = 10_000L,
                        copyableText = "482910",
                        accentColor = ObsidianColors.SecondaryContainer
                    )
                )
            }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.VERIFIED_USER,
                    tint = ObsidianColors.SecondaryContainer,
                    size = 18.dp
                )
                Text(
                    text = "Garanti BBVA",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelMd
                )
            }

            Row(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.SecondaryContainer.copy(alpha = 0.16f))
                    .border(
                        width = 1.dp,
                        color = ObsidianColors.SecondaryContainer.copy(alpha = 0.30f),
                        shape = ObsidianRadius.ShapeCapsule
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "482910",
                    color = ObsidianColors.SecondaryContainer,
                    style = ObsidianTypography.LabelSmTabular.copy(
                        fontSize = 11.sp,
                        letterSpacing = 0.sp
                    )
                )
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.CONTENT_COPY,
                    tint = ObsidianColors.SecondaryContainer,
                    size = 13.dp
                )
            }
        }

        // 2. Stitch 04. Charge Compact Pill ("Şarj Oluyor" • "84%" + battery fill glyph)
        TransientPillContainer(
            onClick = onSampleHardwareCharging
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.BOLT,
                    tint = ObsidianColors.ChargingGreen,
                    size = 16.dp
                )
                Text(
                    text = "Şarj Oluyor",
                    color = Color.White,
                    style = ObsidianTypography.ChargingCompactLabel
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "84%",
                    color = ObsidianColors.ChargingGreen,
                    style = ObsidianTypography.ChargingCompactPercentTabular
                )
                ChargingBatteryGlyph(
                    batteryPercent = 84,
                    tint = ObsidianColors.ChargingGreen,
                    modifier = Modifier.size(width = 20.dp, height = 11.dp)
                )
            }
        }

        // 3. Bluetooth Spatial Audio & Battery Pill ("Galaxy Buds" • "95%")
        TransientPillContainer(
            onClick = {
                orchestrator.postTransientAlert(
                    IslandPayload.TransientSystemAlert(
                        id = "buds_alert_${System.currentTimeMillis()}",
                        title = "Galaxy Buds Pro",
                        subtitle = "360° Uzamsal Ses Aktif",
                        badgeText = "95%",
                        accentColor = ObsidianColors.SecondaryContainer
                    )
                )
            }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.HEADPHONES,
                    tint = ObsidianColors.SecondaryContainer,
                    size = 18.dp
                )
                Text(
                    text = "Galaxy Buds",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelMd
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "95%",
                    color = ObsidianColors.PrimaryContainer,
                    style = ObsidianTypography.LabelMdTabular
                )
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.BATTERY_FULL,
                    tint = ObsidianColors.PrimaryContainer,
                    size = 16.dp
                )
            }
        }

        // 4. Ringer / Silent Mode Pill ("Sessiz Mod" • "Açık")
        TransientPillContainer(
            onClick = {
                orchestrator.postTransientAlert(
                    IslandPayload.TransientSystemAlert(
                        id = "ringer_alert_${System.currentTimeMillis()}",
                        title = "Sessiz Mod",
                        subtitle = "Bildirim sesleri susturuldu",
                        badgeText = "Açık",
                        accentColor = ObsidianColors.TertiaryFixedDim
                    )
                )
            }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.VOLUME_OFF,
                    tint = ObsidianColors.TertiaryFixedDim,
                    size = 18.dp
                )
                Text(
                    text = "Sessiz Mod",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelMd
                )
            }

            Box(
                modifier = Modifier
                    .clip(ObsidianRadius.ShapeCapsule)
                    .background(ObsidianColors.TertiaryFixedDim.copy(alpha = 0.16f))
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "Açık",
                    color = ObsidianColors.TertiaryFixedDim,
                    style = ObsidianTypography.LabelSm.copy(
                        fontSize = 11.sp,
                        letterSpacing = 0.sp
                    )
                )
            }
        }

        // 5. NFC / Contactless Payment Pill ("HCE Temassız Ödeme" • Check)
        TransientPillContainer(
            onClick = {
                orchestrator.postTransientAlert(
                    IslandPayload.TransientSystemAlert(
                        id = "nfc_alert_${System.currentTimeMillis()}",
                        title = "HCE Temassız Ödeme",
                        subtitle = "İşlem onaylandı",
                        badgeText = "Onay",
                        accentColor = ObsidianColors.PrimaryContainer
                    )
                )
            }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.CONTACTLESS,
                    tint = ObsidianColors.SecondaryContainer,
                    size = 18.dp
                )
                Text(
                    text = "HCE Temassız Ödeme",
                    color = ObsidianColors.OnSurface,
                    style = ObsidianTypography.LabelMd
                )
            }

            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.PrimaryContainer),
                contentAlignment = Alignment.Center
            ) {
                ObsidianSymbolGlyph(
                    symbol = ObsidianSymbol.CHECK,
                    tint = ObsidianColors.OnPrimary,
                    size = 13.dp
                )
            }
        }
    }
}

@Composable
private fun TransientPillContainer(
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .widthIn(max = ObsidianMetrics.TransientPillMaxWidth)
            .fillMaxWidth()
            .height(ObsidianMetrics.TransientPillHeight)
            .clip(ObsidianRadius.ShapeCapsule)
            .background(ObsidianColors.VoidBase)
            .border(1.dp, ObsidianColors.SubtleWhite10, ObsidianRadius.ShapeCapsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        content()
    }
}

// ============================================================================
// SECTION E: SUBPIXEL ARCHITECTURE TELEMETRY FOOTER
// ============================================================================
@Composable
private fun SubpixelArchitectureFooter() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ObsidianRadius.ShapeCard16)
            .background(ObsidianColors.SurfaceContainerLowest)
            .border(1.dp, ObsidianColors.SubtleWhite05, ObsidianRadius.ShapeCard16)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TelemetryFooterRow(
            label = "HARDWARE PROFILE",
            value = "QUALCOMM QCM8550",
            valueColor = ObsidianColors.OnSurface
        )
        TelemetryFooterRow(
            label = "REFRESH SYNCHRONIZATION",
            value = "120 Hz Variable (1ms Frame Budget)",
            valueColor = ObsidianColors.PrimaryContainer
        )
        TelemetryFooterRow(
            label = "PUNCH-HOLE OFFSET",
            value = "CenterX: 540px | Radius: 16px",
            valueColor = ObsidianColors.SecondaryContainer
        )
    }
}

@Composable
private fun TelemetryFooterRow(
    label: String,
    value: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = ObsidianColors.OnSurfaceVariant,
            style = ObsidianTypography.LabelSmTabular.copy(fontSize = 10.sp)
        )
        Text(
            text = value,
            color = valueColor,
            style = ObsidianTypography.LabelSmTabular.copy(
                fontSize = 11.sp,
                letterSpacing = 0.sp
            )
        )
    }
}

// ============================================================================
// BOTTOM NAVIGATION BAR (States, Alerts, Anatomy, Metrics)
// ============================================================================
@Immutable
private data class BottomNavTabItem(
    val title: String,
    val symbol: ObsidianSymbol
)

private val SpecBottomTabs = listOf(
    BottomNavTabItem("States", ObsidianSymbol.VIEW_CAROUSEL),
    BottomNavTabItem("Alerts", ObsidianSymbol.NOTIFICATION_IMPORTANT),
    BottomNavTabItem("Anatomy", ObsidianSymbol.LAYERS),
    BottomNavTabItem("Metrics", ObsidianSymbol.SPEED)
)

@Composable
private fun ObsidianSpecBottomNavBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianColors.Surface.copy(alpha = 0.94f))
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ObsidianColors.SubtleWhite08)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SpecBottomTabs.forEachIndexed { index, tab ->
                val isSelected = selectedTab == index
                val scale by animateFloatAsState(
                    targetValue = if (isSelected) 1.0f else 0.94f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "tab_scale"
                )

                Column(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(ObsidianRadius.ShapeCard16)
                        .background(
                            if (isSelected) {
                                ObsidianColors.PrimaryContainer.copy(alpha = 0.12f)
                            } else {
                                Color.Transparent
                            }
                        )
                        .clickable { onSelectTab(index) }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    ObsidianSymbolGlyph(
                        symbol = tab.symbol,
                        tint = if (isSelected) {
                            ObsidianColors.PrimaryContainer
                        } else {
                            ObsidianColors.OnSurfaceVariant
                        },
                        size = 20.dp
                    )
                    Text(
                        text = tab.title,
                        color = if (isSelected) {
                            ObsidianColors.PrimaryContainer
                        } else {
                            ObsidianColors.OnSurfaceVariant
                        },
                        style = ObsidianTypography.LabelSm.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.2.sp
                        )
                    )
                }
            }
        }
    }
}

// ============================================================================
// SHARED SECTION HEADER & GLOWING STATUS DOT
// ============================================================================
@Composable
private fun SectionHeaderRow(
    symbol: ObsidianSymbol,
    symbolTint: Color,
    title: String,
    rightBadge: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ObsidianSymbolGlyph(
                symbol = symbol,
                tint = symbolTint,
                size = 18.dp
            )
            Text(
                text = title,
                color = ObsidianColors.OnSurface,
                style = ObsidianTypography.HeadlineSm.copy(fontSize = 16.sp)
            )
        }

        Text(
            text = rightBadge,
            color = ObsidianColors.OnSurfaceVariant,
            style = ObsidianTypography.LabelSmTabular.copy(fontSize = 10.sp)
        )
    }
}

/**
 * Faz-Atlamalı (Phase-Skipping) Işıyan Durum Noktası:
 * Nabız animasyonu yalnızca Draw/Layer fazında okunur, Recomposition tetiklemez.
 */
@Composable
private fun GlowingStatusDot(
    color: Color,
    size: Dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "glow_dot")
    val pulseAlphaState = infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Spacer(
        modifier = Modifier
            .size(size * 1.8f)
            .drawWithCache {
                val coreRadius = size.toPx() * 0.5f
                val glowRadius = this.size.minDimension * 0.5f
                onDrawBehind {
                    val alpha = pulseAlphaState.value
                    drawCircle(
                        color = color.copy(alpha = alpha * 0.38f),
                        radius = glowRadius
                    )
                    drawCircle(
                        color = color,
                        radius = coreRadius
                    )
                }
            }
    )
}
