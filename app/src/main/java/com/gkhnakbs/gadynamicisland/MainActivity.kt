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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandEventOrchestrator
import com.gkhnakbs.gadynamicisland.core.ui.island.orchestrator.IslandPayload
import com.gkhnakbs.gadynamicisland.core.ui.island.service.IslandAccessibilityService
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
                    containerColor = Color(0xFF0E0E11)
                ) { innerPadding ->
                    IslandControlDashboard(
                        orchestrator = IslandEventOrchestrator.Default,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IslandControlDashboard(
    orchestrator: IslandEventOrchestrator,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isServiceRunning by IslandAccessibilityService.isServiceRunning.collectAsStateWithLifecycle()
    val uiState by orchestrator.uiState.collectAsStateWithLifecycle()
    val offsetXDp by IslandAccessibilityService.calibrationOffsetXDp.collectAsStateWithLifecycle()
    val offsetYDp by IslandAccessibilityService.calibrationOffsetYDp.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Servis aktif değilse uygulama içi önizleme katmanı
        if (!isServiceRunning) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF18181C)),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Canlı Önizleme Alanı (Servis Kapalıyken)",
                        color = Color(0xFF8E8E93),
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                            .background(Color(0xFF121216), RoundedCornerShape(18.dp))
                            .padding(top = 8.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        DynamicIslandHost(orchestrator = orchestrator)
                    }
                }
            }
        }

        // 1. Erişilebilirlik Servisi Durum Kartı
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF18181C)),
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
                        text = "Erişilebilirlik Katmanı",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = if (isServiceRunning) "AKTİF (120Hz)" else "PASİF",
                        color = if (isServiceRunning) Color(0xFF30D158) else Color(0xFFFF453A),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                Text(
                    text = "Durum: ${uiState::class.simpleName} • Profil: ${uiState.windowProfile.name}",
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
                        containerColor = if (isServiceRunning) Color(0xFF2C2C2E) else Color(0xFF0A84FF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isServiceRunning) "Erişilebilirlik Ayarlarını Aç" else "Servisi Etkinleştir",
                        color = Color.White
                    )
                }
            }
        }

        // 2. Orkestratör Durum Simülatörü
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF18181C)),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Orkestratör Test Tetikleyicileri",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilledTonalButton(
                        onClick = {
                            orchestrator.updateMedia(
                                IslandPayload.Media(
                                    id = "media_1",
                                    trackTitle = "Starboy",
                                    artistName = "The Weeknd • Daft Punk",
                                    isPlaying = true,
                                    packageName = "Spotify"
                                )
                            )
                        }
                    ) {
                        Text("Medya (35)")
                    }

                    FilledTonalButton(
                        onClick = {
                            orchestrator.updateDelivery(
                                IslandPayload.Delivery(
                                    id = "delivery_1",
                                    title = "GetirYemek • Yolda",
                                    statusText = "Kurye adresinize yaklaşıyor",
                                    shortEtaText = "6 dk",
                                    progressFraction = 0.75f
                                )
                            )
                        }
                    ) {
                        Text("Teslimat (50)")
                    }

                    FilledTonalButton(
                        onClick = {
                            orchestrator.updateTimer(
                                IslandPayload.Timer(
                                    id = "timer_1",
                                    label = "14:28",
                                    targetEpochMillis = System.currentTimeMillis() + 868_000L
                                )
                            )
                        }
                    ) {
                        Text("Sayaç (65)")
                    }

                    FilledTonalButton(
                        onClick = {
                            orchestrator.updateNavigation(
                                IslandPayload.Navigation(
                                    id = "nav_1",
                                    maneuverDistance = "250 m",
                                    instruction = "Atatürk Blv. yönüne sağa dönün",
                                    etaText = "14 dk"
                                )
                            )
                        }
                    ) {
                        Text("Navigasyon (75)")
                    }

                    FilledTonalButton(
                        onClick = {
                            orchestrator.postTransientAlert(
                                IslandPayload.TransientSystemAlert(
                                    id = "alert_${System.currentTimeMillis()}",
                                    title = "Süper Hızlı Şarj",
                                    subtitle = "45W PD Bağlandı",
                                    badgeText = "%84"
                                )
                            )
                        }
                    ) {
                        Text("3.5sn Uyarı (90)")
                    }

                    FilledTonalButton(
                        onClick = {
                            orchestrator.updateCall(
                                IslandPayload.IncomingCall(
                                    id = "call_1",
                                    callerName = "Ahmet Yılmaz",
                                    appName = "Telefon"
                                )
                            )
                        }
                    ) {
                        Text("Gelen Arama (100)")
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = { orchestrator.collapseToCompact() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Küçült", color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { orchestrator.swapSplitOrder() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Split Değiştir", color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { orchestrator.clearAll() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Sıfırla (%0)", color = Color(0xFFFF453A))
                    }
                }
            }
        }

        // 3. Kamera Deliği (DisplayCutout) 0.5dp Hassas Kalibrasyon
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF18181C)),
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
                        text = "Kamera Deliği Kalibrasyonu (0.5dp)",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    OutlinedButton(
                        onClick = { IslandAccessibilityService.updateCalibrationOffsets(0f, 0f) }
                    ) {
                        Text("Sıfırla", color = Color.White, fontSize = 12.sp)
                    }
                }

                Text(
                    text = "Yatay Ofset (X): ${offsetXDp} dp",
                    color = Color(0xFFAEAEB2),
                    fontSize = 13.sp
                )
                Slider(
                    value = offsetXDp,
                    onValueChange = { raw ->
                        val snapped = (raw * 2f).roundToInt() / 2f
                        IslandAccessibilityService.updateCalibrationOffsets(snapped, offsetYDp)
                    },
                    valueRange = -20f..20f
                )

                Text(
                    text = "Dikey Ofset (Y): ${offsetYDp} dp",
                    color = Color(0xFFAEAEB2),
                    fontSize = 13.sp
                )
                Slider(
                    value = offsetYDp,
                    onValueChange = { raw ->
                        val snapped = (raw * 2f).roundToInt() / 2f
                        IslandAccessibilityService.updateCalibrationOffsets(offsetXDp, snapped)
                    },
                    valueRange = -20f..20f
                )
            }
        }
    }
}
