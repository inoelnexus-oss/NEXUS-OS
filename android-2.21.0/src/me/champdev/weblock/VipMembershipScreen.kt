package me.champdev.weblock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pantalla Compose Material 3 de Membresia "NEXUS VIP" (10 USDT BEP-20 / mes).
 * - Conectada a Auth, GraphQL (lectura estricta de "esVIP") y Functions de Nexus OS.
 * - Pantalla Comprar VIP con direccion Trust Wallet BEP-20, QR ZXing, monto "10 USDT BEP-20" y campo TxHash.
 * - Panel Modo Dios (∞) visible unicamente cuando el backend confirma el email admin en ADMIN_EMAILS.
 */
@Composable
fun VipMembershipScreen(
    state: NexusControlUiState,
    mandatoryAuthMode: Boolean = false,
    onSaveServerConfig: (String, String, String) -> Unit,
    onRefreshStatus: () -> Unit,
    onSignIn: (String, String) -> Unit,
    onSignUp: (String, String, String) -> Unit,
    onSignOut: () -> Unit,
    onVerifyPayment: (String) -> Unit,
    onUpdateProfile: (String, String) -> Unit = { _, _ -> },
    onAdminLoadProfiles: () -> Unit = {},
    onAdminLookup: (String) -> Unit = {},
    onAdminGrant: (String) -> Unit = {},
    onAdminRevoke: (String) -> Unit = {},
    onAdminForce: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val visualConfig by NexusVipEntitlements.visualConfigFlow.collectAsStateWithLifecycle()
    val loadedAccount = (state.vipState as? VipStatusState.Loaded)?.account
    val isGodMode = loadedAccount?.isGodMode == true
    val isVip = isGodMode || loadedAccount?.esVip == true || NexusVipEntitlements.isVipUnlocked(context)
    val localProfileCode = remember(state.vipState) {
        runCatching { Profiles.current()?.userId.orEmpty() }.getOrDefault("")
    }

    var showServerEditor by rememberSaveable(state.vipState) {
        mutableStateOf(state.vipState is VipStatusState.Unconfigured)
    }

    if (mandatoryAuthMode && loadedAccount == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Brush.linearGradient(listOf(Color(0xFF0A2540), MaterialTheme.colorScheme.surfaceVariant)))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AccountCircle,
                                    contentDescription = "Cuenta Nexus OS",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp)
                                )
                                Column {
                                    Text(
                                        text = "NEXUS OS · Acceso con Cuenta",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Inicia sesión o crea tu cuenta en Nexus OS para entrar",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Text(
                                text = "Crea tu cuenta gratuita en Nexus OS o inicia sesión con tu correo para acceder al catálogo completo, descargas, YouTube sin anuncios, IPTV y perfiles. La suscripción VIP es opcional.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            AnimatedVisibility(
                                visible = state.vipBusy,
                                enter = fadeIn(tween(180)) + expandVertically(),
                                exit = fadeOut(tween(150)) + shrinkVertically()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Conectando con Nexus OS…",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            AnimatedVisibility(
                                visible = state.vipMessage.isNotBlank(),
                                enter = fadeIn(tween(200)) + expandVertically(),
                                exit = fadeOut(tween(150)) + shrinkVertically()
                            ) {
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
                item {
                    VipAuthCard(
                        busy = state.vipBusy,
                        onSignIn = onSignIn,
                        onSignUp = onSignUp
                    )
                }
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
                                        contentDescription = "Endpoints Nexus OS",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Conexión Servidor Nexus OS",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                                TextButton(
                                    onClick = { showServerEditor = !showServerEditor },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("vip_toggle_config_btn")
                                ) {
                                    Text(if (showServerEditor) "Ocultar" else "Ver URLs")
                                }
                            }
                            AnimatedVisibility(visible = showServerEditor) {
                                NhostServerConfigForm(
                                    initialAuthUrl = state.nhostAuthUrl,
                                    initialGraphqlUrl = state.nhostGraphqlUrl,
                                    initialFunctionsUrl = state.nhostFunctionsUrl,
                                    busy = state.vipBusy,
                                    onSave = { auth, gql, fn ->
                                        onSaveServerConfig(auth, gql, fn)
                                        showServerEditor = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Hero VIP Card
            item {
                val gradientColors = when {
                    isGodMode -> listOf(Color(0xFF2E1065), Color(0xFF0F172A))
                    isVip -> listOf(Color(0xFF063B2D), MaterialTheme.colorScheme.surfaceVariant)
                    else -> listOf(Color(0xFF2B2007), MaterialTheme.colorScheme.surfaceVariant)
                }
                val pulseTransition = rememberInfiniteTransition(label = "vipHeroPulse")
                val heroIconScale by pulseTransition.animateFloat(
                    initialValue = 1f,
                    targetValue = if (isVip) 1.09f else 1.05f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 1700),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "vipHeroIconScale"
                )
                val statusAccentColor by animateColorAsState(
                    targetValue = when {
                        isGodMode -> Color(0xFFC084FC)
                        isVip -> NexusPalette.EmeraldOk
                        else -> NexusPalette.AmberWarn
                    },
                    animationSpec = tween(260),
                    label = "vipStatusAccent"
                )
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)),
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
                                contentDescription = "Estado Nexus VIP",
                                tint = statusAccentColor,
                                modifier = Modifier
                                    .size(32.dp)
                                    .scale(heroIconScale)
                            )
                            Column {
                                Text(
                                    text = when {
                                        isGodMode -> "∞ NIVEL DIOS · NEXUS VIP ACTIVO"
                                        isVip -> "NEXUS VIP ACTIVO"
                                        else -> "COMPRAR NEXUS VIP · 10 USDT BEP-20"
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
                                        isGodMode -> "Acceso maestro ∞ autorizado por Nexus OS"
                                        isVip -> "Verificado vía Nexus OS Cloud (esVIP = true) · Beneficios activos"
                                        else -> "Pago directo USDT BEP-20 (BNB Smart Chain) · Verificación automática on-chain"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Text(
                            text = if (isVip) {
                                "Disfrutas hasta 12 hilos de descarga con velocidad ilimitada, calidad 4K+, bloqueo parental con Patrón y Huella, insignias exclusivas y temas futuristas."
                            } else {
                                "• Velocidad de descarga ilimitada (Gratis: máximo 50 MB/s)\n" +
                                    "• Hasta 12 hilos simultáneos de descarga (Gratis: máx 2)\n" +
                                    "• Contenido y torrents en 4K y más (Gratis: máximo HD 1080p)\n" +
                                    "• Protección parental adultos con PIN, Patrón 3x3 y Huella\n" +
                                    "• Insignias exclusivas en perfiles y comentarios + Temas VIP"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        AnimatedVisibility(
                            visible = state.vipBusy,
                            enter = fadeIn(tween(180)) + expandVertically(),
                            exit = fadeOut(tween(150)) + shrinkVertically()
                        ) {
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
                                    text = "Conectando con Nexus OS / BSC…",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NexusPalette.AmberWarn
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = state.vipMessage.isNotBlank(),
                            enter = fadeIn(tween(200)) + expandVertically(),
                            exit = fadeOut(tween(150)) + shrinkVertically()
                        ) {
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
                            text = "Cuenta Nexus OS · VIP Opcional",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Tu cuenta en Nexus OS guarda tu acceso y perfil. La membresía Nexus VIP (10 USDT BEP-20) es completamente opcional y se activa al instante al verificar tu TxHash.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 2. Estado de Cuenta Nhost + Comprar VIP Directo BEP-20 + Modo Dios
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
                                    text = "Configuración de Nexus OS pendiente",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = NexusPalette.AmberWarn
                                )
                                Text(
                                    text = "Verifica los endpoints Auth, GraphQL y Functions del servidor Nexus OS abajo.",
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
                    // Mostrar tambien la tarjeta de direccion + QR informativa
                    item {
                        VipPurchaseActionCard(
                            busy = state.vipBusy,
                            signedIn = false,
                            onVerifyPayment = {
                                Toast.makeText(
                                    context,
                                    "Inicia sesión arriba para vincular el TxHash a tu cuenta.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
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

                    item {
                        ProfilePreferencesCard(
                            account = vipState.account,
                            busy = state.vipBusy,
                            onSavePreferences = onUpdateProfile
                        )
                    }

                    if (vipState.account.isGodMode) {
                        item {
                            GodModeAdminPanelCard(
                                busy = state.adminBusy,
                                statusMessage = state.adminMessage,
                                target = state.adminTarget,
                                usersList = state.adminUsers,
                                onLoadList = onAdminLoadProfiles,
                                onLookup = onAdminLookup,
                                onGrant = onAdminGrant,
                                onRevoke = onAdminRevoke,
                                onForce = onAdminForce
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
                                signedIn = true,
                                onVerifyPayment = onVerifyPayment
                            )
                        }
                    }
                }
            }

            // 3. Estudio Visual VIP
            item {
                VipVisualStudioCard(
                    isVip = isVip,
                    visualConfig = visualConfig,
                    onRequireVip = { reason ->
                        Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                    }
                )
            }

            // 4. Endpoints Nhost colapsables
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
                                    contentDescription = "Endpoints Nexus OS",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Conexión Servidor Nexus OS",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            TextButton(
                                onClick = { showServerEditor = !showServerEditor },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("vip_toggle_config_btn")
                            ) {
                                Text(if (showServerEditor) "Ocultar" else "Ver URLs")
                            }
                        }

                        AnimatedVisibility(visible = showServerEditor) {
                            NhostServerConfigForm(
                                initialAuthUrl = state.nhostAuthUrl,
                                initialGraphqlUrl = state.nhostGraphqlUrl,
                                initialFunctionsUrl = state.nhostFunctionsUrl,
                                busy = state.vipBusy,
                                onSave = { auth, gql, fn ->
                                    onSaveServerConfig(auth, gql, fn)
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
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)),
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
                        text = if (isVip) "Aplica estilos futuristas o crea tu propia interfaz" else "Vista previa · Se desbloquea con Nexus VIP (10 USDT/mes)",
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
                                onRequireVip("El tema «${preset.name}» requiere Nexus VIP (10 USDT/mes).")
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
                                onRequireVip("La insignia ${badge.emoji} ${badge.name} es exclusiva de Nexus VIP (10 USDT/mes).")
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

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Acento:", style = MaterialTheme.typography.bodyMedium)
                NexusVipEntitlements.CUSTOM_ACCENT_SWATCHES.forEach { col ->
                    val isPicked = selectedAccent == col
                    val swatchScale by animateFloatAsState(
                        targetValue = if (isPicked) 1.18f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                        label = "accentSwatchScale"
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .scale(swatchScale)
                            .clip(CircleShape)
                            .background(Color(col))
                            .border(
                                width = if (isPicked) 2.dp else 0.dp,
                                color = if (isPicked) Color.White else Color.Transparent,
                                shape = CircleShape
                            )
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
                    val isPicked = selectedBg == col
                    val swatchScale by animateFloatAsState(
                        targetValue = if (isPicked) 1.18f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                        label = "bgSwatchScale"
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .scale(swatchScale)
                            .clip(CircleShape)
                            .background(Color(col))
                            .border(
                                width = if (isPicked) 2.dp else 0.dp,
                                color = if (isPicked) MaterialTheme.colorScheme.primary else Color.Transparent,
                                shape = CircleShape
                            )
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
                            onRequireVip("La personalización visual libre requiere Nexus VIP (10 USDT/mes).")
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
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)),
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
                    contentDescription = "Cuenta Nexus OS",
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (isRegisterMode) "Crear cuenta en Nexus OS" else "Iniciar sesión en Nexus OS",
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

            AnimatedVisibility(
                visible = isRegisterMode,
                enter = fadeIn(tween(200)) + expandVertically(),
                exit = fadeOut(tween(150)) + shrinkVertically()
            ) {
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

    var avatarBitmap by remember(account.avatarUrl) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(account.avatarUrl) {
        val url = account.avatarUrl.trim()
        avatarBitmap = if (url.startsWith("http://") || url.startsWith("https://")) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 6000
                        instanceFollowRedirects = true
                    }
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
        } else null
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val bmp = avatarBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Foto de perfil",
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    )
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = account.name.firstOrNull()?.uppercaseChar()?.toString() ?: "N",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (account.isGodMode) "∞ ${account.name}" else account.name,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${account.email} · Idioma: ${account.preferredLanguage.uppercase()}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = when {
                            account.isGodMode -> "Rango: ∞ Nivel Dios · Administrador Nexus OS"
                            account.esVip -> "Plan activo: Nexus VIP (esVIP = true en GraphQL)"
                            else -> "Plan actual: Gratis (esVIP = false)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            account.isGodMode -> Color(0xFFD8B4FE)
                            account.esVip -> NexusPalette.EmeraldOk
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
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
                            .clickable { copyId("User ID", account.userId) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "User ID (Nexus OS): ${account.userId}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copiar User ID",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    if (account.profileId.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { copyId("Profile ID", account.profileId) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Profile ID: ${account.profileId}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copiar Profile ID",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else if (localProfileCode.isNotBlank()) {
                        Text(
                            text = "Perfil local: $localProfileCode",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
                    Text("Refrescar")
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
                    Text("Cerrar sesión")
                }
            }
        }
    }
}

@Composable
private fun ProfilePreferencesCard(
    account: VipAccountInfo,
    busy: Boolean,
    onSavePreferences: (String, String) -> Unit
) {
    val languageOptions = remember {
        listOf(
            "es" to "Español",
            "en" to "English",
            "pt" to "Português",
            "fr" to "Français",
            "ja" to "日本語",
            "ko" to "한국어",
            "de" to "Deutsch",
            "it" to "Italiano"
        )
    }
    var selectedLang by remember(account.preferredLanguage) {
        mutableStateOf(account.preferredLanguage.ifBlank { "es" })
    }
    var avatarUrlInput by remember(account.avatarUrl) {
        mutableStateOf(account.avatarUrl)
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Perfil e Idioma Preferido (Nexus OS)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "El reproductor seleccionará automáticamente pistas de audio o subtítulos en este idioma y usará tu foto de perfil desde enlace web (sin ocupar espacio en el dispositivo).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                languageOptions.forEach { (code, label) ->
                    FilterChip(
                        selected = selectedLang.equals(code, ignoreCase = true),
                        onClick = { selectedLang = code },
                        label = { Text("$label (${code.uppercase()})") },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("profile_lang_chip_$code")
                    )
                }
            }

            OutlinedTextField(
                value = avatarUrlInput,
                onValueChange = { avatarUrlInput = it },
                label = { Text("Enlace HTTP/HTTPS de foto de perfil (opcional)") },
                placeholder = { Text("https://ejemplo.com/avatar.jpg") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_avatar_url_input")
            )

            Button(
                onClick = { onSavePreferences(selectedLang, avatarUrlInput) },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("profile_save_prefs_btn")
            ) {
                Text("Guardar perfil e idioma", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun GodModeAdminPanelCard(
    busy: Boolean,
    statusMessage: String,
    target: AdminVipTarget?,
    usersList: List<AdminVipTarget>,
    onLoadList: () -> Unit,
    onLookup: (String) -> Unit,
    onGrant: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onForce: (String) -> Unit
) {
    var targetInput by rememberSaveable { mutableStateOf("") }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
            .testTag("god_mode_panel"),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF1A1033))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AllInclusive,
                        contentDescription = "Panel Modo Dios",
                        tint = Color(0xFFD8B4FE),
                        modifier = Modifier.size(26.dp)
                    )
                    Column {
                        Text(
                            text = "MODO DIOS (∞) · PANEL ADMIN",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFE9D5FF)
                        )
                        Text(
                            text = "Activa, desactiva o fuerza esVIP sin pago por profile_id, user_id o email.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFC4B5FD)
                        )
                    }
                }
                IconButton(
                    onClick = onLoadList,
                    enabled = !busy,
                    modifier = Modifier.testTag("god_list_refresh_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Recargar lista de usuarios",
                        tint = Color(0xFFE9D5FF)
                    )
                }
            }

            OutlinedTextField(
                value = targetInput,
                onValueChange = { targetInput = it },
                label = { Text("profile_id, user_id (UUID) o correo") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("god_target_id_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onLookup(targetInput) },
                    enabled = !busy && targetInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("god_lookup_btn")
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Buscar")
                }
                OutlinedButton(
                    onClick = { onForce(targetInput) },
                    enabled = !busy && targetInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("god_force_vip_btn")
                ) {
                    Text("Forzar Prueba", color = Color(0xFFD8B4FE))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onGrant(targetInput) },
                    enabled = !busy && targetInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1.1f)
                        .heightIn(min = 48.dp)
                        .testTag("god_grant_vip_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF9333EA),
                        contentColor = Color.White
                    )
                ) {
                    Text("Activar VIP", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { onRevoke(targetInput) },
                    enabled = !busy && targetInput.isNotBlank(),
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 48.dp)
                        .testTag("god_revoke_vip_btn")
                ) {
                    Text("Revocar VIP", color = Color(0xFFFCA5A5))
                }
            }

            if (target != null && (target.userId.isNotBlank() || target.profileId.isNotBlank())) {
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
                            text = "user_id: ${target.userId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1)
                        )
                        if (target.profileId.isNotBlank()) {
                            Text(
                                text = "profile_id: ${target.profileId}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                        Text(
                            text = if (target.esVip) "Estado: ✓ esVIP = true" else "Estado: esVIP = false",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (target.esVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn
                        )
                        if (target.txHash.isNotBlank()) {
                            Text(
                                text = "tx_hash: ${target.txHash.take(22)}…",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFA5B4FC)
                            )
                        }
                    }
                }
            }

            if (usersList.isNotEmpty()) {
                Text(
                    text = "Usuarios y perfiles registrados (${usersList.size}):",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFE9D5FF)
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    usersList.take(25).forEach { row ->
                        val rowKey = row.userId.ifBlank { row.profileId }
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = Color(0x440F172A),
                            border = BorderStroke(1.dp, Color(0x558B5CF6))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { targetInput = rowKey }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = row.email.ifBlank { row.userId.take(18) + "…" },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White
                                    )
                                    Text(
                                        text = "ID: ${row.profileId.take(8)} · UID: ${row.userId.take(8)}" +
                                            if (row.txHash.isNotBlank()) " · TX: ${row.txHash.take(10)}…" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                                TextButton(
                                    onClick = { if (row.esVip) onRevoke(rowKey) else onGrant(rowKey) },
                                    enabled = !busy
                                ) {
                                    Text(
                                        text = if (row.esVip) "VIP ON" else "Dar VIP",
                                        color = if (row.esVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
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
    signedIn: Boolean,
    onVerifyPayment: (String) -> Unit
) {
    val context = LocalContext.current
    val officialWallet = NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET
    val qrBitmap = remember(officialWallet) {
        NhostVipManager.generateWalletQrBitmap(officialWallet, 512)
    }
    var txHashInput by rememberSaveable { mutableStateOf("") }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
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
                    imageVector = Icons.Filled.QrCode2,
                    contentDescription = "Pago USDT BEP-20",
                    tint = NexusPalette.AmberWarn
                )
                Column {
                    Text(
                        text = "Comprar VIP · Transferencia Directa BEP-20",
                        style = MaterialTheme.typography.titleMedium,
                        color = NexusPalette.AmberWarn
                    )
                    Text(
                        text = "Monto exacto: 10 USDT BEP-20 (BNB Smart Chain)",
                        style = MaterialTheme.typography.labelLarge,
                        color = NexusPalette.EmeraldOk
                    )
                }
            }

            if (qrBitmap != null) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = Color.White,
                        border = BorderStroke(2.dp, NexusPalette.AmberWarn)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Código QR Trust Wallet USDT BEP-20",
                            modifier = Modifier
                                .size(190.dp)
                                .padding(10.dp)
                                .testTag("vip_wallet_qr_image")
                        )
                    }
                }
            }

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
                            text = "Trust Wallet USDT BEP-20 (BSC Chain ID 56)",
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
                                Toast.makeText(context, "Dirección Trust Wallet copiada", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.testTag("vip_copy_wallet_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copiar dirección Trust Wallet",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = Color(0x33F59E0B),
                border = BorderStroke(1.dp, NexusPalette.AmberWarn.copy(alpha = 0.65f))
            ) {
                Text(
                    text = "⚠ IMPORTANTE: Envía únicamente 10 USDT por la red BNB Smart Chain (BEP-20). Otras redes (TRC-20, ERC-20, Polygon) no activarán tu cuenta.",
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = NexusPalette.AmberWarn
                )
            }

            Text(
                text = "1. Envía exactamente 10 USDT por red BEP-20 (BSC) a la dirección de arriba.\n" +
                    "2. Copia el TxHash (0x...) de tu comprobante y pégalo abajo.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = txHashInput,
                onValueChange = { txHashInput = it },
                label = { Text("TxHash de transacción BSC (0x...)") },
                placeholder = { Text("0x...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vip_tx_hash_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val deepLink = "trust://send?coin=20000714&address=$officialWallet&amount=10"
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(deepLink))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure {
                            Toast.makeText(
                                context,
                                "Escanea el QR o copia la dirección en tu billetera BEP-20.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 50.dp)
                ) {
                    Text("Trust Wallet")
                }

                Button(
                    onClick = { onVerifyPayment(txHashInput) },
                    enabled = !busy && signedIn && txHashInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1.1f)
                        .heightIn(min = 50.dp)
                        .testTag("vip_verify_payment_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NexusPalette.AmberWarn,
                        contentColor = Color(0xFF1F1602)
                    )
                ) {
                    Icon(Icons.Filled.Verified, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (signedIn) "Verificar pago" else "Inicia sesión arriba",
                        fontWeight = FontWeight.Bold
                    )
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
                    "Nexus VIP (10 USDT BEP-20) Desbloqueado"
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (account.isGodMode) Color(0xFFD8B4FE) else NexusPalette.EmeraldOk
            )
            Text(
                text = "✓ Velocidad de descarga ilimitada (sin tope de 50 MB/s)\n" +
                    "✓ Hasta 12 hilos de descarga paralelos activos\n" +
                    "✓ Calidad 4K+ desbloqueada en torrents, addons y YouTube\n" +
                    "✓ Bloqueo parental con PIN, Patrón 3x3 y Huella\n" +
                    "✓ Insignias exclusivas + Temas futuristas y Editor Visual\n" +
                    "✓ Cuenta Nexus OS verificada: ${account.email}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun NhostServerConfigForm(
    initialAuthUrl: String,
    initialGraphqlUrl: String,
    initialFunctionsUrl: String,
    busy: Boolean,
    onSave: (String, String, String) -> Unit
) {
    var authUrl by remember(initialAuthUrl) { mutableStateOf(initialAuthUrl) }
    var graphqlUrl by remember(initialGraphqlUrl) { mutableStateOf(initialGraphqlUrl) }
    var functionsUrl by remember(initialFunctionsUrl) { mutableStateOf(initialFunctionsUrl) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = authUrl,
            onValueChange = { authUrl = it },
            label = { Text("Nexus OS Auth URL") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vip_nhost_auth_input")
        )
        OutlinedTextField(
            value = graphqlUrl,
            onValueChange = { graphqlUrl = it },
            label = { Text("Nexus OS GraphQL URL") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vip_nhost_graphql_input")
        )
        OutlinedTextField(
            value = functionsUrl,
            onValueChange = { functionsUrl = it },
            label = { Text("Nexus OS Functions URL") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vip_nhost_functions_input")
        )
        Button(
            onClick = { onSave(authUrl, graphqlUrl, functionsUrl) },
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("vip_save_config_btn")
        ) {
            Text("Guardar endpoints Nexus OS", fontWeight = FontWeight.Bold)
        }
    }
}
