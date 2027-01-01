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
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleOutline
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
            initialOffsetY = { it / 6 }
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
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500),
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                StaggeredMotionItem(delayMs = 0) {
                    val isVipHeader = NexusVipEntitlements.isVipUnlocked(context)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(
                                id = if (isVipHeader) R.drawable.mascot_inoel_success else R.drawable.mascot_inoel_happy
                            ),
                            contentDescription = "Inoel Nexus",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(56.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Centro Nexus",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = NexusPalette.TextPrimary
                            )
                            Text(
                                text = "Inoel Nexus · Accesos rápidos, velocidad y red segura.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusPalette.TextMuted
                            )
                        }
                    }
                }
            }

            // 1. Accesos rápidos al frente para encontrar todo fácil
            item {
                StaggeredMotionItem(delayMs = 35) {
                    Surface(
                        modifier = Modifier.nexusHoverFocusCard(shape = MaterialTheme.shapes.large),
                        shape = MaterialTheme.shapes.large,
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
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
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
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("quick_nexus_player")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Videos")
                                }
                                OutlinedButton(
                                    onClick = { context.startActivity(Intent(context, DoramasActivity::class.java)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("quick_doramas")
                                ) {
                                    Icon(Icons.Filled.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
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
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("quick_youtube")
                                ) {
                                    Icon(Icons.Filled.PlayCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Nexus-Tube")
                                }
                                OutlinedButton(
                                    onClick = { context.startActivity(Intent(context, DownloadsActivity::class.java)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("quick_downloads")
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Descargas")
                                }
                            }
                        }
                    }
                }
            }

            // 2. Estado VIP limpio y sin texto técnico
            item {
                StaggeredMotionItem(delayMs = 70) {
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
                            .nexusHoverFocusCard(
                                shape = CardDefaults.elevatedShape,
                                focusColor = if (isVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn
                            )
                            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy)),
                        colors = CardDefaults.elevatedCardColors(containerColor = cardBg)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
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
                                            text = if (isVip) "Nexus VIP Activo ✓" else "Nexus VIP (10.00 USDT / mes)",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = if (isVip) {
                                                "12 descargas a la vez · Sin límite de velocidad"
                                            } else {
                                                "Plan Gratis: 2 descargas a la vez · máx 50 MB/s"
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
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("dashboard_open_vip"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn,
                                        contentColor = Color(0xFF0B1120)
                                    )
                                ) {
                                    Text(if (isVip) "Ver VIP" else "Activar VIP", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // 3. Conexión Segura (WARP)
            item {
                StaggeredMotionItem(delayMs = 105) {
                    val active = state.warpEnabled
                    val warpTint by animateColorAsState(
                        targetValue = if (active) NexusPalette.EmeraldOk else NexusPalette.TextMuted,
                        animationSpec = tween(220),
                        label = "warp_tint"
                    )
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .nexusHoverFocusCard(
                                shape = CardDefaults.elevatedShape,
                                focusColor = if (active) NexusPalette.EmeraldOk else NexusPalette.CyberCyan
                            )
                            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy)),
                        colors = CardDefaults.elevatedCardColors(containerColor = NexusPalette.CardDark)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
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
                                        contentDescription = "Conexión segura",
                                        tint = warpTint,
                                        modifier = Modifier.scale(if (active) pulseScale else 1f)
                                    )
                                    Column {
                                        Text(
                                            text = "Conexión Segura",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = if (active) "Encendida y protegiendo tu red" else "Apagada",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = warpTint
                                        )
                                    }
                                }
                                Switch(
                                    checked = active,
                                    onCheckedChange = { onToggleWarp() },
                                    modifier = Modifier
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("dashboard_warp_switch")
                                )
                            }
                            NexusExpandableTextBox(
                                title = "¿Para qué sirve esto?",
                                icon = Icons.Filled.Info,
                                accent = NexusPalette.CyberCyan
                            ) {
                                Text(
                                    text = "Si una página de películas no carga en tu país o se queda pensando, enciende este botón para abrirla de forma segura (${state.warpStatus}).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusPalette.TextMuted
                                )
                            }
                        }
                    }
                }
            }

            // 4. Modo de Internet Lento
            item {
                StaggeredMotionItem(delayMs = 140) {
                    val slowTint by animateColorAsState(
                        targetValue = if (state.isSlowNetActive) NexusPalette.AmberWarn else NexusPalette.CyberCyan,
                        animationSpec = tween(220),
                        label = "slow_net_tint"
                    )
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .nexusHoverFocusCard(
                                shape = CardDefaults.outlinedShape,
                                focusColor = slowTint
                            )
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
                                    contentDescription = "Velocidad de internet",
                                    tint = slowTint
                                )
                                Column {
                                    Text(
                                        text = "Modo para Internet Lento",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = state.netSummary,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (state.isSlowNetActive) NexusPalette.AmberWarn else NexusPalette.EmeraldOk
                                    )
                                }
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
                                    label = "Ahorrar",
                                    selected = state.netMode == NetSpeedGuard.MODE_ON,
                                    tag = "net_mode_on",
                                    onClick = { onSelectSlowMode(NetSpeedGuard.MODE_ON) },
                                    modifier = Modifier.weight(1f)
                                )
                                ModeChip(
                                    label = "Normal",
                                    selected = state.netMode == NetSpeedGuard.MODE_OFF,
                                    tag = "net_mode_off",
                                    onClick = { onSelectSlowMode(NetSpeedGuard.MODE_OFF) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            NexusExpandableTextBox(
                                title = "¿Cuándo usarlo?",
                                icon = Icons.Filled.Info,
                                accent = slowTint
                            ) {
                                val detail = if (state.netReason.isNotBlank()) state.netReason else "En Auto la app ahorra datos y baja el peso de las fotos si tu señal está lenta."
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusPalette.TextMuted
                                )
                            }
                        }
                    }
                }
            }

            // 5. Sonido y Extras
            item {
                StaggeredMotionItem(delayMs = 175) {
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .nexusHoverFocusCard(
                                shape = CardDefaults.elevatedShape,
                                focusColor = NexusPalette.IndigoGlow
                            ),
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
                                    contentDescription = "Sonido fuerte y claro",
                                    tint = NexusPalette.IndigoGlow
                                )
                                Column {
                                    Text(
                                        text = "Sonido Fuerte y Claro",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Sube el volumen hasta 300% sin que suene feo",
                                        style = MaterialTheme.typography.bodySmall,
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
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("dashboard_open_modules"),
                                    colors = ButtonDefaults.buttonColors(containerColor = NexusPalette.CyberCyan)
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Códecs (${state.installedDiskText})", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = onOpenExtractors,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .nexusTvFocusBorder(shape = RoundedCornerShape(24.dp))
                                        .testTag("dashboard_open_extractors")
                                ) {
                                    Icon(Icons.Filled.Extension, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Fuentes (${state.extractors.size})")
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
            .nexusTvFocusBorder(shape = RoundedCornerShape(10.dp))
            .testTag(tag),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = NexusPalette.CyberCyan.copy(alpha = 0.22f),
            selectedLabelColor = NexusPalette.CyberCyan
        )
    )
}
