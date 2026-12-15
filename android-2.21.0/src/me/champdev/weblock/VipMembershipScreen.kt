package me.champdev.weblock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * ============================================================================
 * PANTALLA COMPOSE MATERIAL 3 DE MEMBRESÍA "NEXUS VIP" (7.00 USDT / MES)
 * ============================================================================
 * - Iniciar sesión es 100% OPCIONAL para usar la app; usuarios sin VIP también
 *   pueden iniciar sesión o registrarse libremente (esVIP = false).
 * - Lee "esVIP" únicamente desde Appwrite (nunca lo escribe Android).
 * - Incluye Panel exclusivo Nivel Dios (∞) para otorgar VIP sin costo por ID.
 * - Incluye Estudio Visual VIP: Temas Tecnológicos + Editor Visual + Insignias.
 */
@Composable
fun VipMembershipScreen(
    state: NexusControlUiState,
    onSaveServerConfig: (String, String) -> Unit,
    onRefreshStatus: () -> Unit,
    onSignIn: (String, String) -> Unit,
    onSignUp: (String, String, String) -> Unit,
    onSignOut: () -> Unit,
    onBuyVip: ((String) -> Unit) -> Unit,
    onAdminLookup: (String) -> Unit = {},
    onAdminGrant: (String, Int) -> Unit = { _, _ -> },
    onAdminRevoke: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val visualConfig by NexusVipEntitlements.visualConfigFlow.collectAsStateWithLifecycle()
    val loadedAccount = (state.vipState as? VipStatusState.Loaded)?.account
    val isGodMode = loadedAccount?.isGodMode == true || NexusVipEntitlements.isGodModeActive(context)
    val isVip = isGodMode || loadedAccount?.esVip == true || NexusVipEntitlements.isVipUnlocked(context)
    val localProfileCode = remember(state.vipState) {
        runCatching { Profiles.current()?.userId.orEmpty() }.getOrDefault("")
    }

    var showServerEditor by rememberSaveable(state.vipState) {
        mutableStateOf(state.vipState is VipStatusState.Unconfigured)
    }

    val openPaymentBrowser: (String) -> Unit = { url ->
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                "No se encontró un navegador para abrir el enlace de pago.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Hero VIP Card (Plan Nexus VIP · 7.00 USDT/mes)
            item {
                val gradientColors = when {
                    isGodMode -> listOf(Color(0xFF2E1065), Color(0xFF0F172A))
                    isVip -> listOf(Color(0xFF063B2D), MaterialTheme.colorScheme.surfaceVariant)
                    else -> listOf(Color(0xFF2B2007), MaterialTheme.colorScheme.surfaceVariant)
                }
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Brush.linearGradient(gradientColors))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = when {
                                    isGodMode -> Icons.Filled.AllInclusive
                                    isVip -> Icons.Filled.Verified
                                    else -> Icons.Filled.WorkspacePremium
                                },
                                contentDescription = "Estado del plan Nexus VIP",
                                tint = when {
                                    isGodMode -> Color(0xFFC084FC)
                                    isVip -> NexusPalette.EmeraldOk
                                    else -> NexusPalette.AmberWarn
                                },
                                modifier = Modifier.size(32.dp)
                            )
                            Column {
                                Text(
                                    text = when {
                                        isGodMode -> "∞ NIVEL DIOS · NEXUS VIP ACTIVO"
                                        isVip -> "NEXUS VIP ACTIVO"
                                        else -> "PLAN NEXUS VIP · 7.00 USDT / MES"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    color = when {
                                        isGodMode -> Color(0xFFD8B4FE)
                                        isVip -> NexusPalette.EmeraldOk
                                        else -> NexusPalette.AmberWarn
                                    }
                                )
                                Text(
                                    text = when {
                                        isGodMode -> "Acceso maestro ∞ permanente · Autorizado para asignar VIP sin costo"
                                        isVip -> "Verificado desde Appwrite (esVIP = true) · Todos los beneficios activos"
                                        else -> "Pago USDT BEP-20 (BSC) desde cualquier billetera · Activación automática"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Text(
                            text = if (isVip) {
                                "Disfrutas de hasta 12 hilos de descarga, calidad 4K+, protección parental con Patrón y Huella, insignias exclusivas y personalización visual completa."
                            } else {
                                "• Hasta 12 hilos simultáneos de descarga (Gratis: máx 2)\n" +
                                    "• Contenido y torrents en 4K y más (Gratis: máximo HD 1080p)\n" +
                                    "• Protección parental adultos con PIN, Patrón 3x3 y Huella\n" +
                                    "• Insignias exclusivas en perfiles y comentarios\n" +
                                    "• Temas futuristas y personalización visual libre de la interfaz"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (state.vipBusy) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = NexusPalette.AmberWarn
                                )
                                Text(
                                    text = "Sincronizando con Appwrite…",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NexusPalette.AmberWarn
                                )
                            }
                        }

                        if (state.vipMessage.isNotBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Text(
                                    text = state.vipMessage,
                                    modifier = Modifier.padding(10.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // 1.5 Optional Account Clarification Banner
            item {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Cuenta 100% Opcional · Uso Libre",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "No es obligatorio iniciar sesión ni crear cuenta para usar Nexus OS. También puedes iniciar sesión o crear tu cuenta gratuita sin comprar VIP (esVIP = false).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 2. Estado de Cuenta + Botón Comprar VIP o Beneficios Activos
            when (val vipState = state.vipState) {
                is VipStatusState.Unconfigured -> {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, NexusPalette.AmberWarn.copy(alpha = 0.5f))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Falta conectar tu proyecto Appwrite",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = NexusPalette.AmberWarn
                                )
                                Text(
                                    text = "Puedes seguir usando la app sin cuenta. Si quieres iniciar sesión o activar Nexus VIP (7 USDT/mes), ingresa abajo tu Endpoint y Project ID de Appwrite.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                is VipStatusState.SignedOut -> {
                    item {
                        VipAuthCard(
                            busy = state.vipBusy,
                            onSignIn = onSignIn,
                            onSignUp = onSignUp
                        )
                    }
                }

                is VipStatusState.Loaded -> {
                    item {
                        VipAccountSummaryCard(
                            account = vipState.account,
                            localProfileCode = localProfileCode,
                            busy = state.vipBusy,
                            onRefresh = onRefreshStatus,
                            onSignOut = onSignOut
                        )
                    }

                    if (vipState.account.isGodMode) {
                        item {
                            GodModeAdminPanelCard(
                                busy = state.adminBusy,
                                statusMessage = state.adminMessage,
                                target = state.adminTarget,
                                onLookup = onAdminLookup,
                                onGrant = onAdminGrant,
                                onRevoke = onAdminRevoke
                            )
                        }
                    }

                    if (vipState.account.esVip) {
                        item {
                            VipUnlockedFeaturesCard(account = vipState.account)
                        }
                    } else {
                        item {
                            VipPurchaseActionCard(
                                busy = state.vipBusy,
                                pendingCheckout = state.pendingCheckout,
                                onBuyVip = { onBuyVip(openPaymentBrowser) },
                                onOpenPendingUrl = openPaymentBrowser,
                                onVerifyPayment = onRefreshStatus
                            )
                        }
                    }
                }
            }

            // 3. Estudio Visual VIP: Temas Tecnológicos + Editor Visual Libre + Insignias
            item {
                VipVisualStudioCard(
                    isVip = isVip,
                    visualConfig = visualConfig,
                    onRequireVip = { reason ->
                        Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                    }
                )
            }

            // 4. Sección colapsable para configurar Appwrite Endpoint / Project ID
            item {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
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
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = "Configuración de Appwrite",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Servidor Appwrite",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            TextButton(
                                onClick = { showServerEditor = !showServerEditor },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("vip_toggle_config_btn")
                            ) {
                                Text(if (showServerEditor) "Ocultar" else "Editar ID")
                            }
                        }

                        AnimatedVisibility(visible = showServerEditor) {
                            VipServerConfigForm(
                                initialEndpoint = state.vipEndpoint,
                                initialProjectId = state.vipProjectId,
                                busy = state.vipBusy,
                                onSave = { ep, pid ->
                                    onSaveServerConfig(ep, pid)
                                    showServerEditor = false
                                }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun VipVisualStudioCard(
    isVip: Boolean,
    visualConfig: NexusVipEntitlements.NexusVisualConfig,
    onRequireVip: (String) -> Unit
) {
    val context = LocalContext.current
    var selectedAccent by remember(visualConfig.accentArgb) { mutableIntStateOf(visualConfig.accentArgb) }
    var selectedBg by remember(visualConfig.bgArgb) { mutableIntStateOf(visualConfig.bgArgb) }
    var cornerRadius by remember(visualConfig.cornerRadiusDp) { mutableFloatStateOf(visualConfig.cornerRadiusDp.toFloat()) }
    var glowAlpha by remember(visualConfig.borderGlowAlpha) { mutableFloatStateOf(visualConfig.borderGlowAlpha.toFloat()) }
    var activeBadge by remember(isVip) { mutableStateOf(NexusVipEntitlements.selectedGlobalBadgeId(context)) }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ColorLens,
                    contentDescription = "Estudio Visual VIP",
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = "Temas Tecnológicos VIP & Personalización",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (isVip) "Aplica estilos futuristas o crea tu propia interfaz" else "Vista previa · Se desbloquea con Nexus VIP (7 USDT/mes)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NexusVipEntitlements.THEME_PRESETS.forEach { preset ->
                    val isSel = !visualConfig.customMode && visualConfig.presetId == preset.id
                    FilterChip(
                        selected = isSel,
                        onClick = {
                            if (preset.isVip && !isVip) {
                                onRequireVip("El tema «${preset.name}» requiere Nexus VIP (7 USDT/mes).")
                            } else {
                                NexusVipEntitlements.selectThemePreset(context, preset.id)
                                Toast.makeText(context, "🎨 Tema: ${preset.name}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        label = {
                            Text((if (preset.isVip) "👑 " else "") + preset.name)
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Text(
                text = "Insignias exclusivas para perfil y comentarios:",
                style = MaterialTheme.typography.labelMedium,
                color = NexusPalette.AmberWarn
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NexusVipEntitlements.VIP_BADGES.forEach { badge ->
                    val sel = activeBadge == badge.id && isVip
                    FilterChip(
                        selected = sel,
                        onClick = {
                            if (!isVip) {
                                onRequireVip("La insignia ${badge.emoji} ${badge.name} es exclusiva de Nexus VIP (7 USDT/mes).")
                            } else {
                                val next = if (sel) "" else badge.id
                                NexusVipEntitlements.setGlobalBadgeId(context, next)
                                val p = Profiles.current()
                                Profiles.updateSecurityAndBadge(p.id, null, null, next)
                                activeBadge = next
                                Toast.makeText(
                                    context,
                                    if (next.isEmpty()) "Insignia quitada" else "${badge.emoji} Insignia equipada",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        label = { Text("${badge.emoji} ${badge.name}") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Text(
                text = "Personalización visual libre (color de acento, fondo, bordes y curvatura):",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Acento:", style = MaterialTheme.typography.bodyMedium)
                NexusVipEntitlements.CUSTOM_ACCENT_SWATCHES.forEach { col ->
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(col))
                            .clickable { selectedAccent = col }
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Fondo:", style = MaterialTheme.typography.bodyMedium)
                NexusVipEntitlements.CUSTOM_BG_SWATCHES.forEach { col ->
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(col))
                            .clickable { selectedBg = col }
                    )
                }
            }

            Text(
                text = "Curvatura de tarjetas: ${cornerRadius.toInt()} dp",
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = cornerRadius,
                onValueChange = { cornerRadius = it },
                valueRange = 8f..26f
            )

            Text(
                text = "Brillo de borde futurista: ${glowAlpha.toInt()}",
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = glowAlpha,
                onValueChange = { glowAlpha = it },
                valueRange = 20f..180f
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        NexusVipEntitlements.resetVisualCustomization(context)
                        Toast.makeText(context, "Estilo Cyber estándar restaurado", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Restaurar")
                }
                Button(
                    onClick = {
                        if (!isVip) {
                            onRequireVip("La personalización visual libre requiere Nexus VIP (7 USDT/mes).")
                        } else {
                            val cardColor = Color(selectedBg).let {
                                android.graphics.Color.rgb(
                                    ((it.red * 255f) * 1.85f + 17).toInt().coerceIn(0, 255),
                                    ((it.green * 255f) * 1.85f + 17).toInt().coerceIn(0, 255),
                                    ((it.blue * 255f) * 1.85f + 22).toInt().coerceIn(0, 255)
                                )
                            }
                            NexusVipEntitlements.saveCustomVisualStyle(
                                context = context,
                                accentArgb = selectedAccent,
                                secondaryArgb = selectedAccent,
                                bgArgb = selectedBg,
                                cardArgb = cardColor,
                                cornerRadiusDp = cornerRadius.toInt(),
                                borderGlowAlpha = glowAlpha.toInt()
                            )
                            Toast.makeText(context, "✨ Apariencia VIP personalizada aplicada", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vip_apply_custom_theme_btn")
                ) {
                    Text(if (isVip) "Aplicar estilo" else "Solo VIP 👑")
                }
            }
        }
    }
}

@Composable
private fun VipAuthCard(
    busy: Boolean,
    onSignIn: (String, String) -> Unit,
    onSignUp: (String, String, String) -> Unit
) {
    var isRegisterMode by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AccountCircle,
                    contentDescription = "Cuenta Appwrite opcional",
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (isRegisterMode) "Crear cuenta Nexus (Gratis u Opcional VIP)" else "Iniciar sesión (Gratis o VIP)",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !isRegisterMode,
                    onClick = { isRegisterMode = false },
                    label = { Text("Iniciar sesión") },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vip_auth_mode_login"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    )
                )
                FilterChip(
                    selected = isRegisterMode,
                    onClick = { isRegisterMode = true },
                    label = { Text("Crear cuenta") },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vip_auth_mode_register"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            if (isRegisterMode) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tu nombre o alias") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vip_name_input")
                )
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Correo electrónico") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vip_email_input")
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Contraseña (mínimo 8 caracteres)") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (showPassword) "Ocultar contraseña" else "Mostrar contraseña"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vip_password_input")
            )

            Button(
                onClick = {
                    if (isRegisterMode) onSignUp(name, email, password) else onSignIn(email, password)
                },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("vip_auth_submit_btn"),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text(
                    text = if (isRegisterMode) "Registrarme gratis" else "Entrar a mi cuenta",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun VipAccountSummaryCard(
    account: VipAccountInfo,
    localProfileCode: String,
    busy: Boolean,
    onRefresh: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val copyId: (String, String) -> Unit = { label, value ->
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
            Toast.makeText(context, "$label copiado: $value", Toast.LENGTH_SHORT).show()
        }
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(
            1.dp,
            if (account.isGodMode) Color(0xFFC084FC) else MaterialTheme.colorScheme.outline
        )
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (account.isGodMode) "∞ ${account.name}" else account.name,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = account.email,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = when {
                            account.isGodMode -> "Rango: ∞ Nivel Dios · Nexus VIP Permanente"
                            account.esVip -> "Plan activo: ${account.vipPlan} (esVIP = true)"
                            else -> "Plan actual: Gratis (esVIP = false · Sesión activa sin pagar)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            account.isGodMode -> Color(0xFFD8B4FE)
                            account.esVip -> NexusPalette.EmeraldOk
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                    if (account.vipExpiresAt.isNotBlank() && account.esVip && !account.isGodMode) {
                        Text(
                            text = "Vigencia hasta: ${account.vipExpiresAt.take(10)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    imageVector = when {
                        account.isGodMode -> Icons.Filled.AllInclusive
                        account.esVip -> Icons.Filled.CheckCircle
                        else -> Icons.Filled.Lock
                    },
                    contentDescription = "Indicador esVIP",
                    tint = when {
                        account.isGodMode -> Color(0xFFD8B4FE)
                        account.esVip -> NexusPalette.EmeraldOk
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { copyId("ID Appwrite", account.userId) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "ID de Cuenta: ${account.userId}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copiar ID de cuenta",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    val displayCode = account.profileCode.ifBlank { localProfileCode }
                    if (displayCode.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { copyId("ID de Perfil", displayCode) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "ID de Perfil: $displayCode",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copiar ID de perfil",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vip_refresh_status_btn")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Actualizar VIP")
                }
                OutlinedButton(
                    onClick = onSignOut,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vip_signout_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Salir")
                }
            }
        }
    }
}

@Composable
private fun GodModeAdminPanelCard(
    busy: Boolean,
    statusMessage: String,
    target: AdminVipTarget?,
    onLookup: (String) -> Unit,
    onGrant: (String, Int) -> Unit,
    onRevoke: (String) -> Unit
) {
    var targetInput by rememberSaveable { mutableStateOf("") }
    var selectedDurationDays by rememberSaveable { mutableIntStateOf(30) }
    val durations = remember {
        listOf(
            7 to "7 días",
            30 to "30 días",
            90 to "90 días",
            365 to "1 año",
            0 to "Permanente ∞"
        )
    }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("god_mode_panel"),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF1A1033))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AllInclusive,
                    contentDescription = "Panel Nivel Dios",
                    tint = Color(0xFFD8B4FE),
                    modifier = Modifier.size(26.dp)
                )
                Column {
                    Text(
                        text = "PANEL NIVEL DIOS (∞)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE9D5FF)
                    )
                    Text(
                        text = "Otorga o revoca Nexus VIP sin costo USDT por ID de cuenta, código NX o correo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFC4B5FD)
                    )
                }
            }

            OutlinedTextField(
                value = targetInput,
                onValueChange = { targetInput = it },
                label = { Text("ID de usuario, código NX-... o correo") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("god_target_id_input")
            )

            OutlinedButton(
                onClick = { onLookup(targetInput) },
                enabled = !busy && targetInput.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("god_lookup_btn")
            ) {
                Icon(Icons.Filled.Search, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Consultar estado del ID")
            }

            Text(
                text = "Duración del Nexus VIP gratuito:",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFE9D5FF)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                durations.forEach { (days, label) ->
                    FilterChip(
                        selected = selectedDurationDays == days,
                        onClick = { selectedDurationDays = days },
                        label = { Text(label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onGrant(targetInput, selectedDurationDays) },
                    enabled = !busy && targetInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1.2f)
                        .heightIn(min = 48.dp)
                        .testTag("god_grant_vip_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF9333EA),
                        contentColor = Color.White
                    )
                ) {
                    Text("Activar VIP Gratis", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { onRevoke(targetInput) },
                    enabled = !busy && targetInput.isNotBlank(),
                    modifier = Modifier
                        .weight(0.8f)
                        .heightIn(min = 48.dp)
                        .testTag("god_revoke_vip_btn")
                ) {
                    Text("Revocar", color = Color(0xFFFCA5A5))
                }
            }

            if (target != null && target.userId.isNotBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = Color(0x550F172A),
                    border = BorderStroke(1.dp, Color(0xFF8B5CF6))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Usuario: ${target.email.ifBlank { target.userId }}",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White
                        )
                        Text(
                            text = "ID: ${target.userId}" +
                                if (target.profileCode.isNotBlank()) " · Perfil: ${target.profileCode}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1)
                        )
                        Text(
                            text = if (target.esVip) {
                                val exp = if (target.vipExpiresAt.isBlank()) "Permanente (∞)" else "Expira: ${target.vipExpiresAt.take(10)}"
                                "Estado: ✓ VIP ACTIVO · $exp"
                            } else {
                                "Estado: Gratis (esVIP = false)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (target.esVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn
                        )
                    }
                }
            }

            if (statusMessage.isNotBlank()) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFE9D5FF)
                )
            }
        }
    }
}

@Composable
private fun VipPurchaseActionCard(
    busy: Boolean,
    pendingCheckout: VipCheckoutResult?,
    onBuyVip: () -> Unit,
    onOpenPendingUrl: (String) -> Unit,
    onVerifyPayment: () -> Unit
) {
    val context = LocalContext.current
    val officialWallet = pendingCheckout?.recipientWallet?.takeIf { it.isNotBlank() }
        ?: NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Mejorar a Nexus VIP · 7.00 USDT / mes",
                style = MaterialTheme.typography.titleMedium,
                color = NexusPalette.AmberWarn
            )
            Text(
                text = "• Hasta 12 hilos de descarga paralelos (Free: máx 2)\n" +
                    "• Películas, series, torrents y streams en 4K y más (Free: HD 1080p)\n" +
                    "• Protección parental adultos: PIN + Patrón 3x3 + Huella\n" +
                    "• Insignias exclusivas para perfiles + Temas futuristas y Editor Visual\n" +
                    "• Pago USDT red BEP-20 (BSC) desde cualquier billetera vía PayerURL",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Dirección oficial USDT BEP-20 (BNB Smart Chain)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = officialWallet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("vip_official_wallet_text")
                        )
                    }
                    IconButton(
                        onClick = {
                            runCatching {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("USDT BEP20", officialWallet))
                                Toast.makeText(context, "Dirección USDT BEP-20 copiada", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.testTag("vip_copy_wallet_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copiar dirección USDT BEP-20",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Button(
                onClick = onBuyVip,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .testTag("vip_buy_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NexusPalette.AmberWarn,
                    contentColor = Color(0xFF1F1602)
                )
            ) {
                Icon(Icons.Filled.WorkspacePremium, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Comprar Nexus VIP (7 USDT BEP-20)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (pendingCheckout != null && pendingCheckout.redirectUrl.isNotBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Orden lista: ${pendingCheckout.orderId} · ${pendingCheckout.amount} ${pendingCheckout.currency} (${pendingCheckout.network})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onOpenPendingUrl(pendingCheckout.redirectUrl) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("vip_reopen_checkout_btn")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Abrir pago")
                            }
                            Button(
                                onClick = onVerifyPayment,
                                enabled = !busy,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("vip_verify_after_pay_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = NexusPalette.EmeraldOk)
                            ) {
                                Text("Ya pagué", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VipUnlockedFeaturesCard(account: VipAccountInfo) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (account.isGodMode) Color(0xFF1F1238) else Color(0xFF0A2A22)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (account.isGodMode) {
                    "∞ Nivel Dios · Todos los beneficios Nexus VIP"
                } else {
                    "Nexus VIP (7 USDT/mes) Desbloqueado"
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (account.isGodMode) Color(0xFFD8B4FE) else NexusPalette.EmeraldOk
            )
            Text(
                text = "✓ Hasta 12 hilos de descarga paralelos activos\n" +
                    "✓ Calidad 4K+ desbloqueada en torrents, addons y YouTube\n" +
                    "✓ Bloqueo parental con PIN, Patrón 3x3 y Huella\n" +
                    "✓ Insignias exclusivas + Temas futuristas y Editor Visual\n" +
                    "✓ Cuenta verificada: ${account.email}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (account.grantedByAdmin.isNotBlank() && !account.isGodMode) {
                Text(
                    text = "Asignado sin costo por Nivel Dios (∞)",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFC4B5FD)
                )
            } else if (account.lastOrderId.isNotBlank()) {
                Text(
                    text = "Última orden verificada: ${account.lastOrderId}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun VipServerConfigForm(
    initialEndpoint: String,
    initialProjectId: String,
    busy: Boolean,
    onSave: (String, String) -> Unit
) {
    var endpoint by remember(initialEndpoint) { mutableStateOf(initialEndpoint) }
    var projectId by remember(initialProjectId) { mutableStateOf(initialProjectId) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = endpoint,
            onValueChange = { endpoint = it },
            label = { Text("Appwrite Endpoint") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vip_endpoint_input")
        )
        OutlinedTextField(
            value = projectId,
            onValueChange = { projectId = it },
            label = { Text("Appwrite Project ID") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vip_project_id_input")
        )
        Button(
            onClick = { onSave(endpoint, projectId) },
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("vip_save_config_btn")
        ) {
            Text("Guardar conexión Appwrite", fontWeight = FontWeight.Bold)
        }
    }
}
