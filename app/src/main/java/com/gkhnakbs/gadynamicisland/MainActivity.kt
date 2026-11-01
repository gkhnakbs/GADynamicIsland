package com.gkhnakbs.gadynamicisland

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.core.IslandServiceBridge
import com.gkhnakbs.gadynamicisland.core.ui.island.hardware.HardwareTelemetryManager
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.ui.DynamicIslandHost
import com.gkhnakbs.gadynamicisland.ui.theme.GADynamicIslandTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GADynamicIslandTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color(0xFF0A0A0D)
                ) { innerPadding ->
                    IslandControlPanelScreen(
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
fun IslandControlPanelScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val orchestrator = IslandServiceBridge.orchestrator

    val isServiceConnected by IslandServiceBridge.isServiceConnected.collectAsStateWithLifecycle()
    val isNotificationConnected by IslandServiceBridge.isNotificationListenerConnected.collectAsStateWithLifecycle()
    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()
    val offsetXPx by IslandServiceBridge.offsetXFlow.collectAsStateWithLifecycle()
    val offsetYPx by IslandServiceBridge.offsetYFlow.collectAsStateWithLifecycle()

    var isServiceEnabledInSettings by remember {
        mutableStateOf(IslandServiceBridge.isAccessibilityServiceEnabled(context))
    }
    var isNotificationEnabledInSettings by remember {
        mutableStateOf(IslandServiceBridge.isNotificationListenerEnabled(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isServiceEnabledInSettings = IslandServiceBridge.isAccessibilityServiceEnabled(context)
                isNotificationEnabledInSettings = IslandServiceBridge.isNotificationListenerEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isServiceActive = isServiceConnected || isServiceEnabledInSettings
    val isNotificationActive = isNotificationConnected || isNotificationEnabledInSettings

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Servis henüz aktif değilse uygulama içi canlı simülasyon önizlemesi
        if (!isServiceConnected) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151519)),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Canlı Simülasyon Önizlemesi (Uygulama İçi)",
                        color = Color(0xFF8E8E93),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(196.dp)
                            .background(Color(0xFF0E0E12), RoundedCornerShape(18.dp))
                            .padding(horizontal = 12.dp)
                            .padding(top = 8.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        DynamicIslandHost(
                            orchestrator = orchestrator,
                            modifier = Modifier.offset { IntOffset(offsetXPx, offsetYPx) }
                        )
                    }
                }
            }
        }

        // =========================================================================
        // a) ERİŞİLEBİLİRLİK SERVİSİ (IslandAccessibilityService) DURUM KARTI
        // =========================================================================
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF16161B)),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Erişilebilirlik Servisi",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = if (isServiceActive) "AKTİF (120Hz)" else "PASİF — İZİN GEREKLİ",
                        color = if (isServiceActive) Color(0xFF30D158) else Color(0xFFFF453A),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                Text(
                    text = "Aktif Durum: ${uiState::class.simpleName} • Pencere Profili: ${uiState.windowProfile.name}",
                    color = Color(0xFFAEAEB2),
                    fontSize = 13.sp
                )

                Button(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isServiceActive) Color(0xFF2C2C30) else Color(0xFF0A84FF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isServiceActive) {
                            "Erişilebilirlik Ayarlarını Yönet"
                        } else {
                            "Erişilebilirlik Servisini Etkinleştir"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Bildirim & Medya Dinleyicisi",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = if (isNotificationActive) "AKTİF" else "İZİN GEREKLİ",
                        color = if (isNotificationActive) Color(0xFF30D158) else Color(0xFFFF9F0A),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                Button(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isNotificationActive) Color(0xFF2C2C30) else Color(0xFF5E5CE6)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isNotificationActive) {
                            "Bildirim Erişimi Ayarlarını Yönet"
                        } else {
                            "Bildirim & Medya Erişimini Etkinleştir"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // =========================================================================
        // b) KAMERA DELİĞİ KALİBRASYON KAYDIRICILARI (X: -50..+50px, Y: -30..+50px)
        // =========================================================================
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF16161B)),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Kamera Deliği Kalibrasyonu",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    OutlinedButton(
                        onClick = { IslandServiceBridge.resetOffsets() }
                    ) {
                        Text("Sıfırla (0px)", color = Color.White, fontSize = 12.sp)
                    }
                }

                Text(
                    text = "X Ekseni Ofseti: ${if (offsetXPx > 0) "+$offsetXPx" else "$offsetXPx"} px (-50px .. +50px)",
                    color = Color(0xFFAEAEB2),
                    fontSize = 13.sp
                )
                Slider(
                    value = offsetXPx.toFloat(),
                    onValueChange = { value ->
                        IslandServiceBridge.offsetXFlow.value = value.roundToInt().coerceIn(-50, 50)
                    },
                    valueRange = -50f..50f
                )

                Text(
                    text = "Y Ekseni Ofseti: ${if (offsetYPx > 0) "+$offsetYPx" else "$offsetYPx"} px (-30px .. +50px)",
                    color = Color(0xFFAEAEB2),
                    fontSize = 13.sp
                )
                Slider(
                    value = offsetYPx.toFloat(),
                    onValueChange = { value ->
                        IslandServiceBridge.offsetYFlow.value = value.roundToInt().coerceIn(-30, 50)
                    },
                    valueRange = -30f..50f
                )
            }
        }

        // =========================================================================
        // c) CANLI DURUM SİMÜLATÖRÜ (IslandServiceBridge.orchestrator Test Butonları)
        // =========================================================================
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF16161B)),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Canlı Durum Simülatörü",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )

                // 1. Medya Simüle Et
                FilledTonalButton(
                    onClick = {
                        orchestrator.updateCall(null)
                        orchestrator.updateNavigation(null)
                        orchestrator.updateDelivery(null)
                        orchestrator.updateMedia(
                            IslandPayload.Media(
                                id = "sim_media",
                                trackTitle = "Blinding Lights",
                                artistName = "The Weeknd • After Hours",
                                isPlaying = true,
                                progressFraction = 0.42f,
                                durationMs = 200_000L,
                                packageName = "Spotify"
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Medya Simüle Et")
                }

                // 2. Navigasyon Simüle Et
                FilledTonalButton(
                    onClick = {
                        orchestrator.updateCall(null)
                        orchestrator.updateMedia(null)
                        orchestrator.updateDelivery(null)
                        orchestrator.updateNavigation(
                            IslandPayload.Navigation(
                                id = "sim_nav",
                                maneuverDistance = "250 m",
                                instruction = "Atatürk Blv. yönüne sağa dönün",
                                etaText = "14 dk"
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Navigasyon Simüle Et")
                }

                // 3. Split (Medya + Navigasyon) Simüle Et (AGSL / Metaball Sıvı Ayrışma)
                FilledTonalButton(
                    onClick = {
                        orchestrator.updateCall(null)
                        orchestrator.collapseToCompact()
                        orchestrator.updateMedia(
                            IslandPayload.Media(
                                id = "sim_media",
                                trackTitle = "Starboy",
                                artistName = "The Weeknd • Daft Punk",
                                isPlaying = true,
                                progressFraction = 0.64f,
                                durationMs = 230_000L,
                                packageName = "Spotify"
                            )
                        )
                        orchestrator.updateNavigation(
                            IslandPayload.Navigation(
                                id = "sim_nav",
                                maneuverDistance = "250 m",
                                instruction = "Atatürk Blv. yönüne sağa dönün",
                                etaText = "14 dk"
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Split (Medya + Navigasyon) Simüle Et")
                }

                // 4. Gelen Arama Simüle Et
                FilledTonalButton(
                    onClick = {
                        orchestrator.updateCall(
                            IslandPayload.IncomingCall(
                                id = "sim_call_${System.currentTimeMillis()}",
                                callerName = "Ahmet Yılmaz",
                                appName = "Telefon"
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Gelen Arama Simüle Et")
                }

                // 5. Şarj Uyarısı (Transient) Gönder
                FilledTonalButton(
                    onClick = {
                        val snapshot = HardwareTelemetryManager.sampleCurrentChargingState(context)
                        orchestrator.postTransientAlert(
                            IslandPayload.TransientSystemAlert(
                                id = "sim_alert_${System.currentTimeMillis()}",
                                title = snapshot.title,
                                subtitle = snapshot.subtitle,
                                badgeText = snapshot.badgeText,
                                accentColor = snapshot.accentColor
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Şarj Uyarısı (Anlık Watt) Gönder")
                }

                // Ek: Kademeli El Feneri (API 33+ Torch) Kartını Aç
                FilledTonalButton(
                    onClick = {
                        IslandServiceBridge.dispatchTriggerTorchIslandCard()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kademeli El Feneri (Torch) Simüle Et")
                }

                // Ek: Canlı Teslimat Simüle Et (Expanded Delivery Kartını test etmek için)
                FilledTonalButton(
                    onClick = {
                        orchestrator.updateCall(null)
                        orchestrator.updateNavigation(null)
                        orchestrator.updateMedia(null)
                        orchestrator.updateDelivery(
                            IslandPayload.Delivery(
                                id = "sim_delivery",
                                title = "GetirYemek • Sipariş Yolda",
                                statusText = "Kurye adresinize yaklaşıyor",
                                shortEtaText = "6 dk",
                                progressFraction = 0.72f
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Canlı Teslimat Simüle Et")
                }

                // Ek: Notch Shelf (Çentik Sepeti) Simüle Et
                FilledTonalButton(
                    onClick = {
                        orchestrator.updateCall(null)
                        orchestrator.updateNavigation(null)
                        orchestrator.updateMedia(null)
                        orchestrator.updateDelivery(null)
                        orchestrator.updateShelf(
                            IslandPayload.NotchShelf(
                                id = "notch_shelf",
                                itemsCount = 2,
                                latestLabel = "Ekran Görüntüsü ve Bağlantı"
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Notch Shelf (Çentik Sepeti) Simüle Et")
                }

                // 6. Adayı Sıfırla (Hidden)
                Button(
                    onClick = { orchestrator.clearAll() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A1D1E)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Adayı Sıfırla (Hidden)",
                        color = Color(0xFFFF453A),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
