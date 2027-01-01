package me.champdev.weblock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pantalla Compose de Acceso (Iniciar sesión / Crear cuenta) y Membresía NEXUS VIP (10 USDT BEP-20 / mes).
 * Diseño limpio, directo y con secciones colapsables ">" para evitar sobrecarga visual.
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
    onSwitchAccount: (String) -> Unit = {},
    onRemoveAccount: (String) -> Unit = {},
    onVerifyPayment: (String) -> Unit,
    onUpdateProfile: (ProfileEditInput) -> Unit = {},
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF09152B),
                            MaterialTheme.colorScheme.background,
                            Color(0xFF040812)
                        )
                    )
                ),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 540.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    AuthHeroHeader(
                        busy = state.vipBusy,
                        statusMessage = state.vipMessage
                    )
                }

                item {
                    VipAuthCard(
                        busy = state.vipBusy,
                        onSignIn = onSignIn,
                        onSignUp = onSignUp
                    )
                }

                item {
                    NexusExpandableTextBox(
                        title = "¿Qué incluye tu cuenta gratis?",
                        icon = Icons.Filled.Info,
                        accent = MaterialTheme.colorScheme.primary
                    ) {
                        Text(
                            text = "• Películas, series, anime y doramas en HD gratis.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• TV en vivo, descargas rápidas y salas con amigos.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• El plan VIP es opcional (10 USDT/mes para 4K y 12 descargas a la vez).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item {
                    ServerConfigAccordion(
                        expanded = showServerEditor,
                        onToggle = { showServerEditor = !showServerEditor },
                        state = state,
                        onSave = { auth, gql, fn ->
                            onSaveServerConfig(auth, gql, fn)
                            showServerEditor = false
                        }
                    )
                }

                item { Spacer(Modifier.height(12.dp)) }
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Hero VIP Card limpio
            item {
                VipHeroStatusCard(
                    isGodMode = isGodMode,
                    isVip = isVip,
                    busy = state.vipBusy,
                    message = state.vipMessage
                )
            }

            // 2. Cuenta / Login / Compra VIP
            when (val vipState = state.vipState) {
                is VipStatusState.Unconfigured -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, NexusPalette.AmberWarn.copy(alpha = 0.5f))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Falta configurar el servidor",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = NexusPalette.AmberWarn
                                )
                                Text(
                                    text = "Abre «Ajustes de conexión» abajo para revisar las direcciones.",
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
                    if (state.savedAccounts.isNotEmpty()) {
                        item {
                            SavedAccountsManagerCard(
                                accounts = state.savedAccounts,
                                activeUserId = "",
                                maxAccountsAllowed = state.maxAccountsAllowed,
                                busy = state.vipBusy,
                                onSwitchAccount = onSwitchAccount,
                                onRemoveAccount = onRemoveAccount,
                                onSignIn = onSignIn,
                                onSignUp = onSignUp
                            )
                        }
                    }
                    item {
                        VipPurchaseActionCard(
                            busy = state.vipBusy,
                            signedIn = false,
                            onVerifyPayment = {
                                Toast.makeText(
                                    context,
                                    "Primero inicia sesión arriba para activar tu VIP.",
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
                        SavedAccountsManagerCard(
                            accounts = state.savedAccounts,
                            activeUserId = vipState.account.userId,
                            maxAccountsAllowed = state.maxAccountsAllowed,
                            busy = state.vipBusy,
                            onSwitchAccount = onSwitchAccount,
                            onRemoveAccount = onRemoveAccount,
                            onSignIn = onSignIn,
                            onSignUp = onSignUp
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

                    item {
                        ProfilePreferencesCard(
                            account = vipState.account,
                            busy = state.vipBusy,
                            statusMessage = state.vipMessage,
                            onSaveProfile = onUpdateProfile
                        )
                    }

                    item {
                        TasteProfileCard(
                            genres = state.tasteGenres,
                            tags = state.tasteTags
                        )
                    }
                }
            }

            // 3. Temas VIP (colapsado por defecto para mantener limpia la pantalla)
            item {
                VipVisualStudioCard(
                    isVip = isVip,
                    visualConfig = visualConfig,
                    onRequireVip = { reason ->
                        Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                    }
                )
            }

            // 4. Ajustes avanzados de servidor (colapsado por defecto)
            item {
                ServerConfigAccordion(
                    expanded = showServerEditor,
                    onToggle = { showServerEditor = !showServerEditor },
                    state = state,
                    onSave = { auth, gql, fn ->
                        onSaveServerConfig(auth, gql, fn)
                        showServerEditor = false
                    }
                )
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun AuthHeroHeader(
    busy: Boolean,
    statusMessage: String
) {
    val isErr = statusMessage.contains("error", ignoreCase = true)
        || statusMessage.contains("fall", ignoreCase = true)
        || statusMessage.contains("incorrect", ignoreCase = true)
        || statusMessage.contains("inválid", ignoreCase = true)
        || statusMessage.contains("no se", ignoreCase = true)
    val mascotRes = when {
        busy -> R.drawable.mascot_inoel_loading
        isErr -> R.drawable.mascot_inoel_error
        else -> R.drawable.mascot_inoel_welcome
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(102.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f)
                        )
                    )
                )
                .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = mascotRes),
                contentDescription = "Inoel Nexus",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(86.dp)
                    .padding(top = 4.dp)
            )
        }

        Text(
            text = "NEXUS OS · Inoel Nexus",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = "Bienvenido a NEXUS OS",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        Text(
            text = "Tu cine, series, anime y salas en vivo en un solo lugar.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        AnimatedVisibility(
            visible = busy,
            enter = fadeIn(tween(180)) + expandVertically(),
            exit = fadeOut(tween(150)) + shrinkVertically()
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Inoel Nexus está conectando…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = statusMessage.isNotBlank() && !busy,
            enter = fadeIn(tween(200)) + expandVertically(),
            exit = fadeOut(tween(150)) + shrinkVertically()
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    1.dp,
                    if (isErr) MaterialTheme.colorScheme.error.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
                )
            ) {
                Text(
                    text = statusMessage,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun VipHeroStatusCard(
    isGodMode: Boolean,
    isVip: Boolean,
    busy: Boolean,
    message: String
) {
    val gradientColors = when {
        isGodMode -> listOf(Color(0xFF2E1065), Color(0xFF0F172A))
        isVip -> listOf(Color(0xFF063B2D), MaterialTheme.colorScheme.surfaceVariant)
        else -> listOf(Color(0xFF1E293B), Color(0xFF0F172A))
    }
    val pulseTransition = rememberInfiniteTransition(label = "vipHeroPulse")
    val heroIconScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isVip) 1.09f else 1.04f,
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
    val isErr = message.contains("error", ignoreCase = true)
        || message.contains("fall", ignoreCase = true)
        || message.contains("inválid", ignoreCase = true)
    val heroMascotRes = when {
        busy -> R.drawable.mascot_inoel_loading
        isErr -> R.drawable.mascot_inoel_error
        isVip || isGodMode -> R.drawable.mascot_inoel_success
        else -> R.drawable.mascot_inoel_cool
    }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .nexusHoverFocusCard(shape = RoundedCornerShape(16.dp), focusedScale = 1.015f, focusedElevation = 8.dp)
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(gradientColors))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                    Surface(
                        shape = CircleShape,
                        color = statusAccentColor.copy(alpha = 0.16f),
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when {
                                    isGodMode -> Icons.Filled.AllInclusive
                                    isVip -> Icons.Filled.Verified
                                    else -> Icons.Filled.WorkspacePremium
                                },
                                contentDescription = "Estado Nexus VIP",
                                tint = statusAccentColor,
                                modifier = Modifier
                                    .size(26.dp)
                                    .scale(heroIconScale)
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = when {
                                isGodMode -> "∞ Nivel Dios Activo"
                                isVip -> "Nexus VIP Activo"
                                else -> "Nexus VIP · 10 USDT / mes"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = statusAccentColor
                        )
                        Text(
                            text = when {
                                isGodMode -> "Todo desbloqueado para siempre"
                                isVip -> "Tienes velocidad ilimitada y calidad 4K"
                                else -> "Opcional · Tu cuenta gratis sigue funcionando normal"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Image(
                    painter = painterResource(id = heroMascotRes),
                    contentDescription = "Inoel Nexus",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(56.dp)
                        .padding(start = 6.dp)
                )
            }

            if (!isVip) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PlanCompareChip(
                        title = "Gratis",
                        details = "2 descargas · 50 MB/s · HD",
                        accent = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    PlanCompareChip(
                        title = "Nexus VIP",
                        details = "12 descargas · Sin límite · 4K",
                        accent = NexusPalette.AmberWarn,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            NexusExpandableTextBox(
                title = if (isVip) "Ver ventajas incluidas" else "Ver todo lo que desbloquea VIP",
                accent = statusAccentColor,
                defaultExpanded = false
            ) {
                val benefits = listOf(
                    "🚀 Descargas sin límite de velocidad (Gratis: máximo 50 MB/s).",
                    "⚡ Hasta 12 descargas a la vez (Gratis: máximo 2).",
                    "🎬 Videos y torrents en 4K (Gratis: hasta HD 1080p).",
                    "🛡️ Bloqueo con Patrón o Huella para perfiles de adultos.",
                    "👥 Hasta 5 cuentas guardadas (Free: 1) · sesión persistente.",
                    "👑 Insignias exclusivas y temas de colores personalizados."
                )
                benefits.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            AnimatedVisibility(
                visible = busy,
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
                        text = "Conectando…",
                        style = MaterialTheme.typography.labelMedium,
                        color = NexusPalette.AmberWarn
                    )
                }
            }

            AnimatedVisibility(
                visible = message.isNotBlank(),
                enter = fadeIn(tween(200)) + expandVertically(),
                exit = fadeOut(tween(150)) + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(
                        text = message,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanCompareChip(
    title: String,
    details: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(
                text = details,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ServerConfigAccordion(
    expanded: Boolean,
    onToggle: () -> Unit,
    state: NexusControlUiState,
    onSave: (String, String, String) -> Unit
) {
    val rot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "srv_arrow_rot"
    )
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy)),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .clickable { onToggle() }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("vip_toggle_config_btn"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Ajustes de conexión",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Ajustes avanzados de conexión",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Ocultar ajustes" else "Mostrar ajustes",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(rot)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                    NhostServerConfigForm(
                        initialAuthUrl = state.nhostAuthUrl,
                        initialGraphqlUrl = state.nhostGraphqlUrl,
                        initialFunctionsUrl = state.nhostFunctionsUrl,
                        busy = state.vipBusy,
                        onSave = onSave
                    )
                }
            }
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

    NexusCollapsibleCard(
        title = "Colores, Temas e Insignias",
        subtitle = if (isVip) "Cambia los colores y tu insignia VIP" else "Vista previa · Se desbloquea con VIP",
        icon = Icons.Filled.ColorLens,
        accent = MaterialTheme.colorScheme.primary,
        badge = if (isVip) "VIP" else "Vista previa",
        defaultExpanded = false
    ) {
        Text(
            text = "Elige un estilo rápido:",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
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
            text = "Insignia de tu perfil:",
            style = MaterialTheme.typography.labelLarge,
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
            Text("Color:", style = MaterialTheme.typography.bodyMedium)
            NexusVipEntitlements.CUSTOM_ACCENT_SWATCHES.forEach { col ->
                val isPicked = selectedAccent == col
                val swatchScale by animateFloatAsState(
                    targetValue = if (isPicked) 1.18f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "accentSwatchScale"
                )
                Box(
                    modifier = Modifier
                        .minimumInteractiveTouchFix()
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
                        .minimumInteractiveTouchFix()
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
            text = "Bordes redondeados: ${cornerRadius.toInt()} dp",
            style = MaterialTheme.typography.bodyMedium
        )
        Slider(
            value = cornerRadius,
            onValueChange = { cornerRadius = it },
            valueRange = 8f..26f
        )

        Text(
            text = "Brillo de tarjetas: ${glowAlpha.toInt()}",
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
                    Toast.makeText(context, "Colores originales restaurados", Toast.LENGTH_SHORT).show()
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
                        onRequireVip("La personalización libre requiere Nexus VIP (10 USDT/mes).")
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
                        Toast.makeText(context, "✨ Colores aplicados", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("vip_apply_custom_theme_btn")
            ) {
                Text(if (isVip) "Aplicar" else "Solo VIP 👑")
            }
        }
    }
}

@Composable
private fun Modifier.minimumInteractiveTouchFix(): Modifier =
    this.minimumInteractiveComponentSize()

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
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Selector tipo píldora moderno: Entrar vs Crear cuenta
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = !isRegisterMode,
                        onClick = { isRegisterMode = false },
                        label = {
                            Text(
                                text = "Iniciar sesión",
                                fontWeight = if (!isRegisterMode) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("vip_auth_mode_login"),
                        shape = RoundedCornerShape(10.dp),
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                    FilterChip(
                        selected = isRegisterMode,
                        onClick = { isRegisterMode = true },
                        label = {
                            Text(
                                text = "Crear cuenta",
                                fontWeight = if (isRegisterMode) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("vip_auth_mode_register"),
                        shape = RoundedCornerShape(10.dp),
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (isRegisterMode) "Crea tu cuenta nueva" else "Entra a tu cuenta",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isRegisterMode) "Solo toma 10 segundos y es gratis." else "Escribe tu correo y contraseña para entrar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    label = { Text("Tu nombre o apodo") },
                    placeholder = { Text("Ej: Alex") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vip_name_input")
                )
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Correo electrónico") },
                placeholder = { Text("tucorreo@gmail.com") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Email,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vip_email_input")
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Contraseña") },
                placeholder = { Text("Mínimo 8 letras o números") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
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
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .testTag("vip_auth_submit_btn"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(
                    text = if (isRegisterMode) "Crear mi cuenta gratis" else "Entrar ahora",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun SavedAccountsManagerCard(
    accounts: List<NhostVipManager.SavedAccount>,
    activeUserId: String,
    maxAccountsAllowed: Int,
    busy: Boolean,
    onSwitchAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onSignIn: (String, String) -> Unit,
    onSignUp: (String, String, String) -> Unit
) {
    val context = LocalContext.current
    var showAddForm by rememberSaveable { mutableStateOf(false) }
    val canAdd = accounts.size < maxAccountsAllowed

    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .nexusHoverFocusCard(shape = RoundedCornerShape(16.dp), focusedScale = 1.01f, focusedElevation = 4.dp)
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy)),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Groups,
                        contentDescription = "Cuentas guardadas",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Cuentas en este dispositivo (${accounts.size} / $maxAccountsAllowed)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Sesión persistente · No se cierra automáticamente",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            accounts.forEach { acc ->
                val isActive = acc.userId == activeUserId
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    border = BorderStroke(
                        1.dp,
                        if (isActive) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (acc.isGodMode) Color(0x33C084FC)
                                else if (acc.esVip) Color(0x33FBBF24)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = acc.name.firstOrNull()?.uppercaseChar()?.toString() ?: "N",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (acc.isGodMode) Color(0xFFC084FC)
                                        else if (acc.esVip) NexusPalette.AmberWarn
                                        else MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            val badge = when {
                                acc.isGodMode -> " · ∞"
                                acc.esVip -> " · VIP"
                                else -> " · Free"
                            }
                            Text(
                                text = acc.name.ifBlank { acc.email.substringBefore('@') } + badge,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            Text(
                                text = when {
                                    isActive -> "${acc.email} · Activa"
                                    acc.needsReauth -> "${acc.email} · Toca para revalidar"
                                    else -> acc.email
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (acc.needsReauth) NexusPalette.AmberWarn else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }

                        if (!isActive) {
                            OutlinedButton(
                                onClick = {
                                    if (acc.needsReauth) {
                                        showAddForm = true
                                        Toast.makeText(
                                            context,
                                            "Inicia sesión de nuevo con ${acc.email} para revalidar.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        onSwitchAccount(acc.userId)
                                    }
                                },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("switch_account_btn_${acc.userId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SwapHoriz,
                                    contentDescription = "Cambiar cuenta",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (acc.needsReauth) "Entrar" else "Usar")
                            }
                        }

                        IconButton(
                            onClick = { onRemoveAccount(acc.userId) },
                            enabled = !busy,
                            modifier = Modifier.testTag("remove_account_btn_${acc.userId}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Quitar cuenta ${acc.email}",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            if (showAddForm) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Añadir o revalidar cuenta",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    IconButton(onClick = { showAddForm = false }) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar formulario"
                        )
                    }
                }
                VipAuthCard(
                    busy = busy,
                    onSignIn = { e, p ->
                        onSignIn(e, p)
                        showAddForm = false
                    },
                    onSignUp = { n, e, p ->
                        onSignUp(n, e, p)
                        showAddForm = false
                    }
                )
            } else {
                OutlinedButton(
                    onClick = {
                        if (canAdd) {
                            showAddForm = true
                        } else {
                            val msg = if (maxAccountsAllowed >= NexusVipEntitlements.VIP_MAX_ACCOUNTS) {
                                "Límite máximo de 5 cuentas alcanzado. Quita una para añadir otra."
                            } else {
                                "Plan Gratis permite 1 cuenta. Activa Nexus VIP para guardar hasta 5 cuentas."
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("vip_add_account_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (canAdd) {
                            "Añadir cuenta (${accounts.size}/$maxAccountsAllowed)"
                        } else if (maxAccountsAllowed >= NexusVipEntitlements.VIP_MAX_ACCOUNTS) {
                            "Límite de 5 cuentas alcanzado"
                        } else {
                            "Límite Gratis (1/1) · VIP permite 5"
                        }
                    )
                }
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
            Toast.makeText(context, "$label copiado", Toast.LENGTH_SHORT).show()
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
        modifier = Modifier
            .fillMaxWidth()
            .nexusHoverFocusCard(shape = RoundedCornerShape(16.dp), focusedScale = 1.015f, focusedElevation = 6.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(
            1.dp,
            if (account.isGodMode) Color(0xFFC084FC) else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    )
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = account.name.firstOrNull()?.uppercaseChar()?.toString() ?: "N",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    val primaryTitle = account.displayName.ifBlank { account.name }
                    Text(
                        text = if (account.isGodMode) "∞ $primaryTitle" else primaryTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (account.username.isNotBlank()) {
                        Text(
                            text = "@${account.username}" + if (account.nickname.isNotBlank()) " · ${account.nickname}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (account.nickname.isNotBlank()) {
                        Text(
                            text = "Apodo: ${account.nickname}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = account.email + if (account.age != null) " · ${account.age} años" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (account.description.isNotBlank()) {
                        Text(
                            text = account.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2
                        )
                    }
                    Text(
                        text = when {
                            account.isGodMode -> "∞ Nivel Dios · Idioma: ${account.preferredLanguage.uppercase()}"
                            account.esVip -> "👑 Plan VIP activo · Idioma: ${account.preferredLanguage.uppercase()}"
                            else -> "Plan Gratis · Idioma: ${account.preferredLanguage.uppercase()}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            account.isGodMode -> Color(0xFFD8B4FE)
                            account.esVip -> NexusPalette.EmeraldOk
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }

            if (account.profileMissing) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0x33F59E0B),
                    border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Aún no se encuentra tu fila de perfil en el servidor. No se creará ningún duplicado desde el teléfono; pulsa Reintentar para volver a consultar.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        OutlinedButton(
                            onClick = onRefresh,
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Reintentar")
                        }
                    }
                }
            }

            NexusExpandableTextBox(
                title = "Ver mi ID para soporte o VIP",
                icon = Icons.Filled.Badge,
                accent = MaterialTheme.colorScheme.primary,
                defaultExpanded = false
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { copyId("User ID", account.userId) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Tu ID: ${account.userId}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "Copiar User ID",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (account.profileId.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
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
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else if (localProfileCode.isNotBlank()) {
                    Text(
                        text = "Código local: $localProfileCode",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                    Text("Actualizar")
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
private fun ProfilePreferencesCard(
    account: VipAccountInfo,
    busy: Boolean,
    statusMessage: String,
    onSaveProfile: (ProfileEditInput) -> Unit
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
    var displayNameInput by remember(account.userId, account.displayName) {
        mutableStateOf(account.displayName.ifBlank { account.name })
    }
    var nicknameInput by remember(account.userId, account.nickname) {
        mutableStateOf(account.nickname)
    }
    var usernameInput by remember(account.userId, account.username) {
        mutableStateOf(account.username)
    }
    var ageInput by remember(account.userId, account.age) {
        mutableStateOf(account.age?.toString().orEmpty())
    }
    var descriptionInput by remember(account.userId, account.description) {
        mutableStateOf(account.description)
    }
    var selectedLang by remember(account.userId, account.preferredLanguage) {
        mutableStateOf(account.preferredLanguage.ifBlank { "es" })
    }
    var avatarUrlInput by remember(account.userId, account.avatarUrl) {
        mutableStateOf(account.avatarUrl)
    }
    var localError by remember { mutableStateOf("") }

    val normalizedUser = remember(usernameInput) {
        usernameInput.trim().removePrefix("@").lowercase()
    }
    val showDuplicateOrServerError = remember(statusMessage) {
        statusMessage.contains("en uso", ignoreCase = true) ||
            statusMessage.contains("No se pudo", ignoreCase = true) ||
            statusMessage.contains("El @usuario", ignoreCase = true) ||
            statusMessage.contains("La edad", ignoreCase = true) ||
            statusMessage.contains("enlace de foto", ignoreCase = true)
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
                text = "Mi Perfil Único de Nexus OS",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            NexusExpandableTextBox(
                title = "¿Cómo funciona mi perfil único?",
                accent = MaterialTheme.colorScheme.primary,
                defaultExpanded = false
            ) {
                Text(
                    text = "Cada cuenta tiene un solo perfil vinculado a tu correo. Aquí editas tu nombre, apodo, @usuario único, edad, biografía, foto por enlace e idioma preferido. Tu estado VIP no se modifica desde este formulario.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = displayNameInput,
                onValueChange = { displayNameInput = it; localError = "" },
                label = { Text("Nombre") },
                placeholder = { Text("Tu nombre visible") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_display_name_input")
            )

            OutlinedTextField(
                value = nicknameInput,
                onValueChange = { nicknameInput = it; localError = "" },
                label = { Text("Apodo") },
                placeholder = { Text("Cómo prefieres que te llamen") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_nickname_input")
            )

            OutlinedTextField(
                value = usernameInput,
                onValueChange = { usernameInput = it; localError = "" },
                label = { Text("@usuario único (sin @ al guardar)") },
                placeholder = { Text("ej: inoel_nexus") },
                supportingText = {
                    Text(
                        if (normalizedUser.isEmpty()) "3 a 20 caracteres: letras minúsculas, números o _"
                        else "Se mostrará como: @$normalizedUser"
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_username_input")
            )

            OutlinedTextField(
                value = ageInput,
                onValueChange = { ch ->
                    ageInput = ch.filter { it.isDigit() }.take(3)
                    localError = ""
                },
                label = { Text("Edad (opcional)") },
                placeholder = { Text("Ej: 22") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_age_input")
            )

            OutlinedTextField(
                value = descriptionInput,
                onValueChange = { descriptionInput = it.take(500); localError = "" },
                label = { Text("Descripción / Biografía") },
                placeholder = { Text("Cuéntanos sobre ti…") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_description_input")
            )

            Text(
                text = "Idioma preferido",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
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
                        label = { Text(label) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("profile_lang_chip_$code")
                    )
                }
            }

            OutlinedTextField(
                value = avatarUrlInput,
                onValueChange = { avatarUrlInput = it; localError = "" },
                label = { Text("Enlace de foto de perfil (http/https, opcional)") },
                placeholder = { Text("https://ejemplo.com/mifoto.jpg") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_avatar_url_input")
            )

            val errToShow = localError.ifBlank { if (showDuplicateOrServerError) statusMessage else "" }
            if (errToShow.isNotBlank()) {
                Text(
                    text = errToShow,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("profile_error_text")
                )
            }

            Button(
                onClick = {
                    val userRes = NhostVipManager.normalizeAndValidateUsername(usernameInput)
                    if (userRes.isFailure) {
                        localError = userRes.exceptionOrNull()?.message.orEmpty()
                        return@Button
                    }
                    val ageRes = NhostVipManager.parseAndValidateAge(ageInput)
                    if (ageRes.isFailure) {
                        localError = ageRes.exceptionOrNull()?.message.orEmpty()
                        return@Button
                    }
                    val avRes = NhostVipManager.validateAvatarUrl(avatarUrlInput)
                    if (avRes.isFailure) {
                        localError = avRes.exceptionOrNull()?.message.orEmpty()
                        return@Button
                    }
                    localError = ""
                    onSaveProfile(
                        ProfileEditInput(
                            username = userRes.getOrDefault(""),
                            displayName = displayNameInput,
                            nickname = nicknameInput,
                            ageText = ageInput,
                            description = descriptionInput,
                            avatarUrl = avRes.getOrDefault(""),
                            preferredLanguage = selectedLang
                        )
                    )
                },
                enabled = !busy && !account.profileMissing,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("profile_save_prefs_btn")
            ) {
                Text("Guardar perfil", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun TasteProfileCard(
    genres: List<LocalTasteEngine.TasteLabel>,
    tags: List<LocalTasteEngine.TasteLabel>
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_taste_card"),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Perfil de Gustos",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            if (genres.isEmpty() && tags.isEmpty()) {
                Text(
                    text = "Aún estamos aprendiendo tus gustos. Dale «Me gusta», «No me gusta» o termina de ver títulos para personalizar las filas «Para ti» y «Recomendados».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                genres.take(5).forEach { label ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = label.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${label.percent}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (label.percent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                        )
                    }
                }
                if (tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        tags.take(5).forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "${tag.name} ${tag.percent}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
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
                            text = "Modo Dios (∞)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFE9D5FF)
                        )
                        Text(
                            text = "Da o quita VIP gratis usando correo o ID",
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
                label = { Text("Correo o ID del usuario") },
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
                    Text("Prueba VIP", color = Color(0xFFD8B4FE))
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
                    Text("Quitar VIP", color = Color(0xFFFCA5A5))
                }
            }

            if (target != null && (target.userId.isNotBlank() || target.profileId.isNotBlank())) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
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
                            text = if (target.esVip) "Estado: ✓ VIP Activo" else "Estado: Gratis (sin VIP)",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (target.esVip) NexusPalette.EmeraldOk else NexusPalette.AmberWarn
                        )
                    }
                }
            }

            if (usersList.isNotEmpty()) {
                NexusExpandableTextBox(
                    title = "Ver lista de usuarios (${usersList.size})",
                    accent = Color(0xFFE9D5FF),
                    defaultExpanded = false
                ) {
                    usersList.take(25).forEach { row ->
                        val rowKey = row.userId.ifBlank { row.profileId }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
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
                                        text = "ID: ${row.userId.take(8)}…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                                OutlinedButton(
                                    onClick = { if (row.esVip) onRevoke(rowKey) else onGrant(rowKey) },
                                    enabled = !busy,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        text = if (row.esVip) "Quitar VIP" else "Dar VIP",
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
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.QrCode2,
                    contentDescription = "Pago USDT BEP-20",
                    tint = NexusPalette.AmberWarn
                )
                Column {
                    Text(
                        text = "Activar VIP · 10 USDT (BEP-20)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = NexusPalette.AmberWarn
                    )
                    Text(
                        text = "Red: BNB Smart Chain (BSC)",
                        style = MaterialTheme.typography.bodySmall,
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
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White,
                        border = BorderStroke(2.dp, NexusPalette.AmberWarn)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Código QR Trust Wallet USDT BEP-20",
                            modifier = Modifier
                                .size(176.dp)
                                .padding(10.dp)
                                .testTag("vip_wallet_qr_image")
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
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
                            text = "Dirección Trust Wallet (BEP-20)",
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
                                Toast.makeText(context, "Dirección copiada", Toast.LENGTH_SHORT).show()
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

            NexusExpandableTextBox(
                title = "¿Cómo pagar paso a paso? (Importante)",
                accent = NexusPalette.AmberWarn,
                defaultExpanded = false
            ) {
                Text(
                    text = "1. Abre tu billetera (por ejemplo Trust Wallet o Binance).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "2. Envía exactamente 10 USDT usando la red BNB Smart Chain (BEP-20). No envíes por TRC-20 ni ERC-20.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NexusPalette.AmberWarn
                )
                Text(
                    text = "3. Copia el código TxHash (empieza por 0x...) de tu pago, pégalo abajo y toca Verificar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            OutlinedTextField(
                value = txHashInput,
                onValueChange = { txHashInput = it },
                label = { Text("Pega aquí tu código TxHash (0x...)") },
                placeholder = { Text("0x...") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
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
                                "Escanea el QR o copia la dirección en tu billetera.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 50.dp)
                ) {
                    Text("Abrir Wallet")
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
                        text = if (signedIn) "Activar VIP" else "Entra primero",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun VipUnlockedFeaturesCard(account: VipAccountInfo) {
    val accent = if (account.isGodMode) Color(0xFFD8B4FE) else NexusPalette.EmeraldOk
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
                text = if (account.isGodMode) "∞ Nivel Dios Activo" else "✓ Tienes Nexus VIP Activo",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(
                text = "Descargas ilimitadas (12 a la vez), videos 4K y temas personalizados listos en ${account.email}.",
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
            Text("Guardar URLs", fontWeight = FontWeight.Bold)
        }
    }
}
