package me.champdev.weblock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

fun gamerAccentFor(theme: GamerTheme): Color = when (theme) {
    GamerTheme.PS_WAVE -> Color(0xFF38BDF8)
    GamerTheme.OBSIDIAN -> Color(0xFF818CF8)
    GamerTheme.SUNSET -> Color(0xFFFF8A3D)
}

@Composable
fun GamerAmbientBackground(theme: GamerTheme, modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "gamerWave")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )
    val bgTop = when (theme) {
        GamerTheme.PS_WAVE -> Color(0xFF0A2A88)
        GamerTheme.OBSIDIAN -> Color(0xFF0B1020)
        GamerTheme.SUNSET -> Color(0xFF33140A)
    }
    val bgMid = when (theme) {
        GamerTheme.PS_WAVE -> Color(0xFF071952)
        GamerTheme.OBSIDIAN -> Color(0xFF060912)
        GamerTheme.SUNSET -> Color(0xFF1A0D10)
    }
    val bgBot = when (theme) {
        GamerTheme.PS_WAVE -> Color(0xFF030B26)
        GamerTheme.OBSIDIAN -> Color(0xFF03040A)
        GamerTheme.SUNSET -> Color(0xFF0B0709)
    }
    val waveColor = gamerAccentFor(theme)

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(brush = Brush.verticalGradient(listOf(bgTop, bgMid, bgBot)))
        val w = size.width
        val h = size.height
        val waves = 4
        for (i in 0 until waves) {
            val path = Path()
            val baseY = h * (0.34f + i * 0.13f)
            val amp = h * (0.045f + i * 0.012f)
            val offset = phase + i * 0.9f
            path.moveTo(0f, baseY)
            var x = 0f
            val step = (w / 48f).coerceAtLeast(16f)
            while (x <= w + step) {
                val y = baseY + sin((x / w) * 2.2 * PI + offset).toFloat() * amp
                path.lineTo(x, y)
                x += step
            }
            drawPath(
                path = path,
                color = waveColor.copy(alpha = 0.09f - i * 0.015f),
                style = Stroke(width = (3.5f - i * 0.5f).coerceAtLeast(1.2f))
            )
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.close()
            drawPath(
                path = path,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        waveColor.copy(alpha = 0.07f - i * 0.012f),
                        Color.Transparent
                    ),
                    startY = baseY - amp,
                    endY = h
                )
            )
        }
    }
}

@Composable
fun DefaultLauncherPromptModal(
    visible: Boolean,
    accent: Color,
    onSetDefault: () -> Unit,
    onOnlyNow: () -> Unit,
    onNeverAsk: () -> Unit
) {
    AnimatedVisibility(visible = visible, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(enabled = true) { onOnlyNow() }
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .clickable(enabled = false) {},
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF0E162B),
                border = BorderStroke(1.5.dp, accent.copy(alpha = 0.6f))
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = accent.copy(alpha = 0.18f),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Home,
                                    contentDescription = "Launcher",
                                    tint = accent,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "¿Usar Nexus Launcher como inicio?",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "Opcional · Puedes cambiarlo cuando quieras",
                                style = MaterialTheme.typography.bodySmall,
                                color = accent
                            )
                        }
                    }

                    Text(
                        text = "Puedes usar Nexus Launcher solo dentro de Nexus OS o elegirlo como pantalla de inicio en tu Android o TV Box para acceder rápido a tus apps, widgets, fondos 4K y Modo Gamer PS5.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFCBD5E1)
                    )

                    Button(
                        onClick = onSetDefault,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .nexusHoverFocusCard(shape = RoundedCornerShape(14.dp))
                            .testTag("gamer_set_default_home_btn"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16))
                    ) {
                        Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Poner como launcher", fontWeight = FontWeight.Bold)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOnlyNow,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("gamer_only_now_btn"),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                        ) {
                            Text("Solo ahora", color = Color.White)
                        }
                        TextButton(
                            onClick = onNeverAsk,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("gamer_never_ask_home_btn")
                        ) {
                            Text("No preguntar más", color = Color(0xFF94A3B8))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GamerSearchOverlay(
    visible: Boolean,
    accent: Color,
    allApps: List<GamerAppItem>,
    recentSearches: List<String>,
    onClose: () -> Unit,
    onLaunchApp: (GamerAppItem) -> Unit,
    onWebSearch: (String) -> Unit
) {
    var query by remember(visible) { mutableStateOf("") }
    val results = remember(query, allApps) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList()
        else allApps.filter {
            it.displayLabel.lowercase().contains(q) ||
                it.originalLabel.lowercase().contains(q) ||
                it.folderName.lowercase().contains(q)
        }.take(24)
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(150))) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xE6060B18))
                .padding(horizontal = 20.dp, vertical = 20.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Encuéntralo en segundos",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Busca en tus juegos, tus apps o la web",
                            style = MaterialTheme.typography.bodySmall,
                            color = accent
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.testTag("gamer_search_close")) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar búsqueda", tint = Color.White)
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Buscar juegos, apps o en la web…", color = Color(0xFF94A3B8)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = accent) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Limpiar", tint = Color.White)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (results.isNotEmpty()) onLaunchApp(results.first())
                        else if (query.isNotBlank()) onWebSearch(query.trim())
                    }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xFF101935),
                        unfocusedContainerColor = Color(0xFF101935)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gamer_search_input")
                )

                if (query.isBlank() && recentSearches.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        recentSearches.forEach { rec ->
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = Color.White.copy(alpha = 0.1f),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clickable { query = rec }
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(rec, color = Color.White, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                if (query.isNotBlank()) {
                    Button(
                        onClick = { onWebSearch(query.trim()) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("gamer_search_web_btn")
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Buscar «${query.trim()}» en la web", fontWeight = FontWeight.Bold)
                    }

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(results, key = { it.key }) { item ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF111B38),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .nexusHoverFocusCard(shape = RoundedCornerShape(14.dp))
                                    .clickable { onLaunchApp(item) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    val bmp = item.icon
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = item.displayLabel,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.displayLabel, color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (item.isGame) "Juego" else "Aplicación",
                                            color = accent,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Abrir", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GamerOptionsDrawer(
    item: GamerAppItem?,
    accent: Color,
    isPaused: Boolean = false,
    onClose: () -> Unit,
    onLaunch: (GamerAppItem) -> Unit,
    onToggleGame: (GamerAppItem) -> Unit,
    onSetFolder: (GamerAppItem, String) -> Unit,
    onRename: (GamerAppItem, String) -> Unit,
    onChangeIcon: ((GamerAppItem) -> Unit)? = null,
    onTogglePause: ((GamerAppItem) -> Unit)? = null,
    onHideInVault: ((GamerAppItem) -> Unit)? = null,
    onReset: (GamerAppItem) -> Unit,
    onAppInfo: (GamerAppItem) -> Unit,
    onUninstall: (GamerAppItem) -> Unit
) {
    var mode by remember(item) { mutableStateOf("menu") }
    var textValue by remember(item, mode) {
        mutableStateOf(
            when (mode) {
                "rename" -> item?.displayLabel.orEmpty()
                "folder" -> item?.folderName.orEmpty()
                else -> ""
            }
        )
    }

    AnimatedVisibility(
        visible = item != null,
        enter = fadeIn(tween(150)) + slideInHorizontally(initialOffsetX = { it }),
        exit = fadeOut(tween(130)) + slideOutHorizontally(targetOffsetX = { it })
    ) {
        if (item == null) return@AnimatedVisibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable { onClose() },
            contentAlignment = Alignment.CenterEnd
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(min = 270.dp, max = 340.dp)
                    .clickable(enabled = false) {},
                color = Color(0xF0050814),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = item.displayLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onClose) {
                            Icon(Icons.Filled.Close, contentDescription = "Cerrar opciones", tint = Color.White)
                        }
                    }

                    when (mode) {
                        "rename", "folder" -> {
                            Text(
                                text = if (mode == "rename") "Nuevo nombre visible" else "Nombre de la carpeta (vacío = quitar)",
                                color = accent,
                                style = MaterialTheme.typography.bodySmall
                            )
                            OutlinedTextField(
                                value = textValue,
                                onValueChange = { textValue = it },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = accent,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { mode = "menu" }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                    Text("Cancelar", color = Color.White)
                                }
                                Button(
                                    onClick = {
                                        if (mode == "rename") onRename(item, textValue)
                                        else onSetFolder(item, textValue)
                                        onClose()
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16))
                                ) {
                                    Text("Guardar", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        else -> {
                            DrawerActionRow(Icons.Filled.PlayArrow, "Iniciar ahora", accent) {
                                onLaunch(item)
                                onClose()
                            }
                            DrawerActionRow(
                                if (item.isGame) Icons.Filled.SportsEsports else Icons.Filled.Star,
                                if (item.isGame) "Quitar de Juegos" else "Fijar en Juegos",
                                Color.White
                            ) {
                                onToggleGame(item)
                                onClose()
                            }
                            DrawerActionRow(Icons.Filled.Folder, "Añadir a carpeta", Color.White) {
                                mode = "folder"
                            }
                            DrawerActionRow(Icons.Filled.Edit, "Cambiar nombre", Color.White) {
                                mode = "rename"
                            }
                            if (onChangeIcon != null) {
                                DrawerActionRow(Icons.Filled.Image, "Cambiar icono (galería)", accent) {
                                    onChangeIcon(item)
                                    onClose()
                                }
                            }
                            if (onTogglePause != null) {
                                DrawerActionRow(
                                    Icons.Filled.PauseCircle,
                                    if (isPaused) "Quitar pausa (Enfoque)" else "Pausar app (Enfoque)",
                                    Color(0xFFFBBF24)
                                ) {
                                    onTogglePause(item)
                                    onClose()
                                }
                            }
                            if (onHideInVault != null) {
                                DrawerActionRow(Icons.Filled.Lock, "Ocultar en bóveda", Color(0xFFC084FC)) {
                                    onHideInVault(item)
                                    onClose()
                                }
                            }
                            DrawerActionRow(Icons.Filled.Info, "Información de la app", Color.White) {
                                onAppInfo(item)
                                onClose()
                            }
                            DrawerActionRow(Icons.Filled.Refresh, "Restaurar cambios", Color(0xFFCBD5E1)) {
                                onReset(item)
                                onClose()
                            }
                            if (!item.isSystemApp) {
                                DrawerActionRow(Icons.Filled.Delete, "Desinstalar", Color(0xFFF87171)) {
                                    onUninstall(item)
                                    onClose()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.White.copy(alpha = 0.06f),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .nexusHoverFocusCard(shape = RoundedCornerShape(12.dp), focusedScale = 1.02f)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Text(label, color = tint, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun GamerSettingsDrawer(
    visible: Boolean,
    theme: GamerTheme,
    isDefaultHome: Boolean,
    accent: Color,
    onSelectTheme: (GamerTheme) -> Unit,
    onRequestSetDefaultHome: () -> Unit,
    onExitToNexus: () -> Unit,
    onClose: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + slideInHorizontally(initialOffsetX = { it }),
        exit = fadeOut(tween(130)) + slideOutHorizontally(targetOffsetX = { it })
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable { onClose() },
            contentAlignment = Alignment.CenterEnd
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(min = 280.dp, max = 350.dp)
                    .clickable(enabled = false) {},
                color = Color(0xF0070B1A),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Ajustes · Nexus Launcher",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        IconButton(onClick = onClose) {
                            Icon(Icons.Filled.Close, contentDescription = "Cerrar ajustes", tint = Color.White)
                        }
                    }

                    Text("Estilo de consola", color = accent, style = MaterialTheme.typography.labelLarge)
                    GamerTheme.entries.forEach { t ->
                        val selected = t == theme
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
                            border = BorderStroke(1.dp, if (selected) accent else Color.Transparent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onSelectTheme(t) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Filled.Palette, contentDescription = null, tint = gamerAccentFor(t), modifier = Modifier.size(18.dp))
                                Text(
                                    text = t.label + if (selected) "  ✓" else "",
                                    color = Color.White,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text("Launcher por defecto (opcional)", color = accent, style = MaterialTheme.typography.labelLarge)
                    DrawerActionRow(
                        Icons.Filled.Home,
                        if (isDefaultHome) "Cambiar launcher del sistema" else "Poner Nexus Launcher por defecto",
                        if (isDefaultHome) Color(0xFF34D399) else Color.White
                    ) {
                        onRequestSetDefaultHome()
                        onClose()
                    }

                    Spacer(Modifier.weight(1f))
                    DrawerActionRow(Icons.AutoMirrored.Filled.ExitToApp, "Volver a Nexus OS", Color(0xFFFBBF24)) {
                        onExitToNexus()
                    }
                }
            }
        }
    }
}

@Composable
fun GamerBottomHintBar(
    isCompact: Boolean,
    accent: Color,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenOptions: () -> Unit,
    onExit: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.42f))
            .navigationBarsPadding()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 10.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HintChip("START", "Ajustes", accent, onOpenSettings)
        HintChip("L1 R1", "Pestaña", Color.White.copy(alpha = 0.8f), null)
        HintChip("Y", "Buscar", Color.White.copy(alpha = 0.8f), onOpenSearch)
        HintChip("X", "Opciones", Color.White.copy(alpha = 0.8f), onOpenOptions)
        HintChip("A", "Iniciar", Color.White.copy(alpha = 0.8f), null)
        HintChip("B", "Salir", Color(0xFFFBBF24), onExit)
    }
}

@Composable
private fun HintChip(keyCap: String, label: String, color: Color, onClick: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Surface(shape = RoundedCornerShape(5.dp), color = Color.White.copy(alpha = 0.16f)) {
            Text(
                text = keyCap,
                color = color,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        Text(label, color = Color(0xFFE2E8F0), style = MaterialTheme.typography.labelSmall)
    }
}
