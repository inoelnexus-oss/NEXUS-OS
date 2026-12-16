package me.champdev.weblock

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
private fun StaggeredMotionItem(
    delayMs: Int,
    content: @Composable () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (delayMs > 0) delay(delayMs.toLong())
        visible = true
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)) + slideInVertically(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            initialOffsetY = { it / 5 }
        )
    ) {
        content()
    }
}

@Composable
fun NexusDashboardScreen(
    state: NexusControlUiState,
    onToggleWarp: () -> Unit,
    onSelectSlowMode: (String) -> Unit,
    onOpenModules: () -> Unit,
    onOpenExtractors: () -> Unit,
    onOpenVip: () -> Unit
) {
    val context = LocalContext.current
    val pulseTransition = rememberInfiniteTransition(label = "dash_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dash_icon_pulse"
    )

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                StaggeredMotionItem(delayMs = 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "NEXUS OS · CENTRO M3",
                            style = MaterialTheme.typography.labelMedium,
                            color = NexusPalette.CyberCyan
                        )
                        Text(
                            text = "Control y Telemetría en Vivo",
                            style = MaterialTheme.typography.headlineSmall,
                            color = NexusPalette.TextPrimary
                        )
                        Text(
                            text = "Base modular Jetpack Compose Material 3 · Red adaptativa, velocidad de descarga, extractores JSON y VIP USDT BEP-20.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NexusPalette.TextMuted
                        )
                    }
                }
            }

            // Card VIP Status + Bandwidth Speed Tier
            item {
                StaggeredMotionItem(delayMs = 45) {
                    val vipAccount = (state.vipState as? VipStatusState.Loaded)?.account
                    val isVip = vipAccount?.esVip == true || vipAccount?.isGodMode == true || NexusVipEntitlements.isVipUnlocked(context)
                    val cardBg by animateColorAsState(
                        targetValue = if (isVip) Color(0xFF0A2A22) else NexusPalette.CardElevated,
                        animationSpec = tween(260),
                        label = "vip_card_bg"
                    )
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy)),
                        colors = CardDefaults.elevatedCardColors(containerColor = cardBg)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.WorkspacePremium,
                                    contentDescription = "Estado VIP",
                                    tint = if (isVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn,
                                    modifier = Modifier.scale(if (isVip) pulseScale else 1f)
                                )
                                Column {
                                    Text(
                                        text = if (isVip) "Nexus VIP Activo ✓ (Ilimitado)" else "Nexus VIP (7.00 USDT / mes)",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = when {
                                            isVip -> "12 hilos · Velocidad de descarga ilimitada · 4K+"
                                            vipAccount != null -> "Plan Free: 2 hilos · máx 50 MB/s · Activa VIP cuando quieras"
                                            state.vipState is VipStatusState.SignedOut -> "Plan Free: 2 hilos · máx 50 MB/s · Inicia sesión en Nexus OS"
                                            else -> "Plan Free: 2 hilos · máx 50 MB/s"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn
                                    )
                                }
                            }
                            Button(
                                onClick = onOpenVip,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("dashboard_open_vip"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn,
                                    contentColor = Color(0xFF0B1120)
                                )
                            ) {
                                Text(if (isVip) "Ver VIP" else "Mejorar VIP", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Card 1: Cloudflare WARP Toggle
            item {
                StaggeredMotionItem(delayMs = 90) {
                    val active = state.warpEnabled
                    val warpTint by animateColorAsState(
                        targetValue = if (active) NexusPalette.EmeraldOk else NexusPalette.TextMuted,
                        animationSpec = tween(220),
                        label = "warp_tint"
                    )
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy)),
                        colors = CardDefaults.elevatedCardColors(containerColor = NexusPalette.CardDark)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = if (active) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                                    contentDescription = "Estado de túnel WARP",
                                    tint = warpTint,
                                    modifier = Modifier.scale(if (active) pulseScale else 1f)
                                )
                                Column {
                                    Text(
                                        text = "Túnel WARP 1.1.1.1",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    val portNote = if (state.warpPort > 0) " · Puerto ${state.warpPort}" else ""
                                    Text(
                                        text = "${state.warpStatus}$portNote",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = warpTint
                                    )
                                }
                            }
                            Switch(
                                checked = active,
                                onCheckedChange = { onToggleWarp() },
                                modifier = Modifier.testTag("dashboard_warp_switch")
                            )
                        }
                    }
                }
            }

            // Card 2: Continuous Network Monitor (50 KB/s guard)
            item {
                StaggeredMotionItem(delayMs = 135) {
                    val slowTint by animateColorAsState(
                        targetValue = if (state.isSlowNetActive) NexusPalette.AmberWarn else NexusPalette.CyberCyan,
                        animationSpec = tween(220),
                        label = "slow_net_tint"
                    )
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy)),
                        colors = CardDefaults.outlinedCardColors(containerColor = NexusPalette.CardDark),
                        border = BorderStroke(1.dp, NexusPalette.OutlineSubtle)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Speed,
                                    contentDescription = "Monitor continuo de conexión",
                                    tint = slowTint
                                )
                                Column {
                                    Text(
                                        text = "Monitor Continuo 50 KB/s",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = state.netSummary,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (state.isSlowNetActive) NexusPalette.AmberWarn else NexusPalette.EmeraldOk
                                    )
                                }
                            }
                            AnimatedVisibility(
                                visible = state.netReason.isNotEmpty(),
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically()
                            ) {
                                Text(
                                    text = state.netReason,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NexusPalette.TextMuted
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ModeChip(
                                    label = "Auto",
                                    selected = state.netMode == NetSpeedGuard.MODE_AUTO,
                                    tag = "net_mode_auto",
                                    onClick = { onSelectSlowMode(NetSpeedGuard.MODE_AUTO) },
                                    modifier = Modifier.weight(1f)
                                )
                                ModeChip(
                                    label = "50KB ON",
                                    selected = state.netMode == NetSpeedGuard.MODE_ON,
                                    tag = "net_mode_on",
                                    onClick = { onSelectSlowMode(NetSpeedGuard.MODE_ON) },
                                    modifier = Modifier.weight(1f)
                                )
                                ModeChip(
                                    label = "OFF",
                                    selected = state.netMode == NetSpeedGuard.MODE_OFF,
                                    tag = "net_mode_off",
                                    onClick = { onSelectSlowMode(NetSpeedGuard.MODE_OFF) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // Card 3: Audio 300% + Modularization & Extractors quick cards
            item {
                StaggeredMotionItem(delayMs = 175) {
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.elevatedCardColors(containerColor = NexusPalette.CardElevated)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Audio Boost 300%",
                                    tint = NexusPalette.IndigoGlow
                                )
                                Column {
                                    Text(
                                        text = "Amplificador 300% Sin Distorsión",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "Compresor 5 bandas + Limitador -1.2 dB activo desde nivel 1",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = NexusPalette.TextMuted
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onOpenModules,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("dashboard_open_modules"),
                                    colors = ButtonDefaults.buttonColors(containerColor = NexusPalette.CyberCyan)
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null)
                                    Spacer(Modifier.widthIn(min = 6.dp))
                                    Text("Módulos (${state.installedDiskText})", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = onOpenExtractors,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("dashboard_open_extractors")
                                ) {
                                    Icon(Icons.Filled.Extension, contentDescription = null)
                                    Spacer(Modifier.widthIn(min = 6.dp))
                                    Text("Extractores (${state.extractors.size})")
                                }
                            }
                        }
                    }
                }
            }

            // Quick Launchers
            item {
                StaggeredMotionItem(delayMs = 210) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = NexusPalette.CardDark,
                        border = BorderStroke(1.dp, NexusPalette.OutlineSubtle)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Accesos Rápidos",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { context.startActivity(Intent(context, NexusPlayerActivity::class.java)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("quick_nexus_player")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                    Text("NEXUS Player")
                                }
                                OutlinedButton(
                                    onClick = { context.startActivity(Intent(context, DoramasActivity::class.java)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("quick_doramas")
                                ) {
                                    Icon(Icons.Filled.Movie, contentDescription = null)
                                    Text("Doramas")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { context.startActivity(Intent(context, YouTubeActivity::class.java)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("quick_youtube")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null)
                                    Text("YouTube Sin Ads")
                                }
                                OutlinedButton(
                                    onClick = { context.startActivity(Intent(context, DownloadsActivity::class.java)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("quick_downloads")
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null)
                                    Text("Descargas")
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(tag),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = NexusPalette.CyberCyan.copy(alpha = 0.22f),
            selectedLabelColor = NexusPalette.CyberCyan
        )
    )
}
