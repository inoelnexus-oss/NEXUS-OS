package me.champdev.weblock

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dock
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

fun shapeForIcon(shape: LauncherIconShape): Shape = when (shape) {
    LauncherIconShape.CIRCLE -> CircleShape
    LauncherIconShape.ROUNDED -> RoundedCornerShape(14.dp)
    LauncherIconShape.SQUARE -> RoundedCornerShape(4.dp)
    LauncherIconShape.SQUIRCLE -> RoundedCornerShape(percent = 28)
    LauncherIconShape.HEX -> GenericShape { size, _ ->
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f
        for (i in 0 until 6) {
            val angle = Math.toRadians((60 * i - 30).toDouble())
            val x = cx + (r * cos(angle)).toFloat()
            val y = cy + (r * sin(angle)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    LauncherIconShape.ORIGINAL -> RectangleShape
}

fun fontFamilyFor(style: LauncherFontStyle): FontFamily = when (style) {
    LauncherFontStyle.DEFAULT -> FontFamily.SansSerif
    LauncherFontStyle.MONO -> FontFamily.Monospace
    LauncherFontStyle.SERIF -> FontFamily.Serif
    LauncherFontStyle.CONDENSED -> FontFamily.SansSerif
}

fun readFreeRamMb(ctx: Context): Pair<Long, Long> {
    return runCatching {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val availMb = info.availMem / (1024L * 1024L)
        val totalMb = info.totalMem / (1024L * 1024L)
        availMb to totalMb
    }.getOrDefault(0L to 0L)
}

fun readNetworkStatusLabel(ctx: Context): String {
    return runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "Sin red"
        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN Activa"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Datos"
            else -> "Conectado"
        }
    }.getOrDefault("Conectado")
}

@Composable
fun LauncherAppIconView(
    item: GamerAppItem,
    config: LauncherConfig,
    accent: Color,
    isPaused: Boolean,
    iconSize: Dp,
    showBadge: Boolean = false,
    badgeCount: Int = 0
) {
    val shape = remember(config.iconShape) { shapeForIcon(config.iconShape) }
    val bmp = item.icon
    Box(
        modifier = Modifier
            .size(iconSize)
            .alpha(if (isPaused) 0.42f else 1f),
        contentAlignment = Alignment.Center
    ) {
        if (bmp != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .let {
                        if (config.normalizeIcons && config.iconShape != LauncherIconShape.ORIGINAL) {
                            it
                                .clip(shape)
                                .background(Color.White.copy(alpha = 0.08f))
                        } else {
                            it.clip(shape)
                        }
                    }
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.displayLabel,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            Surface(shape = shape, color = accent.copy(alpha = 0.22f), modifier = Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Apps, contentDescription = item.displayLabel, tint = Color.White, modifier = Modifier.size(iconSize * 0.52f))
                }
            }
        }

        if (isPaused) {
            Icon(
                imageVector = Icons.Filled.PauseCircle,
                contentDescription = "App en pausa",
                tint = Color(0xFFFBBF24),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(18.dp)
            )
        } else if (showBadge && config.badgeStyle != LauncherBadgeStyle.OFF) {
            val bSize = config.badgeSizeDp.dp
            Surface(
                shape = CircleShape,
                color = Color(config.badgeColorHex),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(if (config.badgeStyle == LauncherBadgeStyle.DOT) (bSize * 0.6f) else bSize)
            ) {
                if (config.badgeStyle == LauncherBadgeStyle.COUNT && badgeCount > 0) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (badgeCount > 9) "9+" else badgeCount.toString(),
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LauncherWidgetCard(
    widget: LauncherWidgetItem,
    config: LauncherConfig,
    accent: Color,
    onOpenConsole: () -> Unit,
    onOpenNexusTile: (String) -> Unit,
    onToggleFocus: () -> Unit,
    onUpdateNote: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val font = remember(config.fontStyle) { fontFamilyFor(config.fontStyle) }
    var editingNote by remember { mutableStateOf(false) }
    var noteDraft by remember(config.quickNote) { mutableStateOf(config.quickNote) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(widget.kind) {
        if (widget.kind == LauncherWidgetKind.CLOCK || widget.kind == LauncherWidgetKind.TELEMETRY) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(10000L)
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xCC0A1326),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.34f)),
        modifier = modifier
            .fillMaxWidth()
            .nexusHoverFocusCard(shape = RoundedCornerShape(20.dp), focusedScale = 1.02f)
    ) {
        when (widget.kind) {
            LauncherWidgetKind.CLOCK -> {
                val timeStr = remember(nowMs) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs)) }
                val dateStr = remember(nowMs) { SimpleDateFormat("EEEE, d MMM", Locale.getDefault()).format(Date(nowMs)) }
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = timeStr,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = font,
                            color = Color.White
                        )
                        Text(
                            text = dateStr.replaceFirstChar { it.uppercase() },
                            color = accent,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = font
                        )
                    }
                    Surface(shape = RoundedCornerShape(12.dp), color = accent.copy(alpha = 0.16f)) {
                        Text(
                            text = "NEXUS OS",
                            color = accent,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            fontFamily = font,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            LauncherWidgetKind.TELEMETRY -> {
                val (freeMb, totalMb) = remember(nowMs) { readFreeRamMb(ctx) }
                val batt = remember(nowMs) { GamerModeRepository.readBatteryPercent(ctx) }
                val net = remember(nowMs) { readNetworkStatusLabel(ctx) }
                val ramPct = if (totalMb > 0) ((totalMb - freeMb).toFloat() / totalMb.toFloat()).coerceIn(0f, 1f) else 0f
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                        Text("TELEMETRÍA DE NAVE", color = accent, style = MaterialTheme.typography.labelMedium, fontFamily = font, fontWeight = FontWeight.Bold)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TelemetryStat("RAM LIBRE", "${freeMb} MB", "${(ramPct * 100).toInt()}% uso", font, accent)
                        TelemetryStat("BATERÍA", if (batt >= 0) "$batt%" else "--", "Energía", font, accent)
                        TelemetryStat("RED", net, "Enlace", font, accent)
                    }
                }
            }
            LauncherWidgetKind.RADAR -> {
                val infinite = rememberInfiniteTransition(label = "miniRadar")
                val angle by infinite.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(4000, easing = LinearEasing), RepeatMode.Restart),
                    label = "miniAngle"
                )
                Column(modifier = Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.size(88.dp), contentAlignment = Alignment.Center) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val r = minOf(cx, cy) - 4f
                            drawCircle(accent.copy(alpha = 0.25f), r, Offset(cx, cy), style = Stroke(1.4f))
                            drawCircle(accent.copy(alpha = 0.18f), r * 0.6f, Offset(cx, cy), style = Stroke(1.2f))
                            val rad = Math.toRadians(angle.toDouble())
                            drawLine(accent, Offset(cx, cy), Offset(cx + (cos(rad) * r).toFloat(), cy + (sin(rad) * r).toFloat()), strokeWidth = 2.2f)
                            drawCircle(accent, 4f, Offset(cx + r * 0.4f, cy - r * 0.25f))
                        }
                    }
                    Text("ESCÁNER ACTIVO", color = accent, style = MaterialTheme.typography.labelSmall, fontFamily = font, fontWeight = FontWeight.Bold)
                }
            }
            LauncherWidgetKind.FOCUS -> {
                Row(
                    modifier = Modifier
                        .clickable(onClick = onToggleFocus)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(shape = CircleShape, color = if (config.focusModeEnabled) Color(0xFF10B981).copy(alpha = 0.22f) else accent.copy(alpha = 0.15f), modifier = Modifier.size(42.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.SelfImprovement, contentDescription = null, tint = if (config.focusModeEnabled) Color(0xFF34D399) else accent)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (config.focusModeEnabled) "Enfoque Activo" else "Modo Enfoque",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = font
                        )
                        Text(
                            text = if (config.focusModeEnabled) "${config.focusMinutesLeft} min · Apps pausadas" else "Anti-adicción · Toca para iniciar",
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = font
                        )
                    }
                }
            }
            LauncherWidgetKind.CONSOLE_SHORTCUT -> {
                Row(
                    modifier = Modifier
                        .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.22f), Color.Transparent)))
                        .clickable(onClick = onOpenConsole)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(shape = RoundedCornerShape(12.dp), color = accent, modifier = Modifier.size(42.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.SportsEsports, contentDescription = "Modo Gamer PS5", tint = Color(0xFF040A16))
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Modo Gamer PS5", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, fontFamily = font)
                        Text("Horizontal · Consola & Turbo", color = accent, style = MaterialTheme.typography.labelSmall, fontFamily = font)
                    }
                }
            }
            LauncherWidgetKind.MEDIA -> {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("NEXUS OS · ACCESO RÁPIDO", color = accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, fontFamily = font)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GamerModeRepository.nexusStreamingTiles().take(4).forEach { tile ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(tile.accentHex).copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, Color(tile.accentHex).copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clickable { onOpenNexusTile(tile.kind) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color(tile.accentHex), modifier = Modifier.size(16.dp))
                                    Text(tile.title, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
            LauncherWidgetKind.WEATHER_TIP -> {
                val (freeMb, _) = readFreeRamMb(ctx)
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("SISTEMA OPERATIVO", color = accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, fontFamily = font)
                    Text("Android ${android.os.Build.VERSION.RELEASE} · RAM libre: ${freeMb} MB", color = Color.White, style = MaterialTheme.typography.bodySmall, fontFamily = font)
                    Text("Tema activo: ${config.bgMode.label}", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall, fontFamily = font)
                }
            }
            LauncherWidgetKind.NOTES -> {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("NOTA RÁPIDA", color = accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, fontFamily = font)
                        Text(
                            text = if (editingNote) "Guardar" else "Editar",
                            color = accent,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (editingNote) onUpdateNote(noteDraft)
                                    editingNote = !editingNote
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (editingNote) {
                        OutlinedTextField(
                            value = noteDraft,
                            onValueChange = { noteDraft = it },
                            maxLines = 3,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = accent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(config.quickNote, color = Color(0xFFE2E8F0), style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, fontFamily = font)
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryStat(label: String, value: String, sub: String, font: FontFamily, accent: Color) {
    Column {
        Text(label, color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall, fontFamily = font)
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, fontFamily = font)
        Text(sub, color = accent, style = MaterialTheme.typography.labelSmall, fontFamily = font)
    }
}

@Composable
fun LauncherWidgetStackCard(
    stack: List<LauncherWidgetItem>,
    config: LauncherConfig,
    accent: Color,
    onOpenConsole: () -> Unit,
    onOpenNexusTile: (String) -> Unit,
    onToggleFocus: () -> Unit,
    onUpdateNote: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (stack.isEmpty()) return
    var index by remember(stack.size) { mutableIntStateOf(0) }
    val safeIdx = index.coerceIn(0, (stack.size - 1).coerceAtLeast(0))

    LaunchedEffect(stack.size, config.autoRotateStacks) {
        if (stack.size > 1 && config.autoRotateStacks) {
            while (true) {
                delay(6500L)
                index = (index + 1) % stack.size
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AnimatedContent(
            targetState = stack[safeIdx],
            transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
            label = "widgetStack"
        ) { current ->
            LauncherWidgetCard(
                widget = current,
                config = config,
                accent = accent,
                onOpenConsole = onOpenConsole,
                onOpenNexusTile = onOpenNexusTile,
                onToggleFocus = onToggleFocus,
                onUpdateNote = onUpdateNote
            )
        }
        if (stack.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { index = (index - 1 + stack.size) % stack.size }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Anterior en pila", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                }
                stack.forEachIndexed { i, _ ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (i == safeIdx) 8.dp else 6.dp)
                            .clip(CircleShape)
                            .background(if (i == safeIdx) accent else Color.White.copy(alpha = 0.3f))
                    )
                }
                IconButton(onClick = { index = (index + 1) % stack.size }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Siguiente en pila", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
fun LauncherWidgetsPageView(
    pageIndex: Int,
    allWidgets: List<LauncherWidgetItem>,
    config: LauncherConfig,
    accent: Color,
    editMode: Boolean,
    onToggleEdit: () -> Unit,
    onAddWidget: (LauncherWidgetKind) -> Unit,
    onRemoveWidget: (String) -> Unit,
    onToggleFloat: (String) -> Unit,
    onToggleDock: (String) -> Unit,
    onCycleSize: (LauncherWidgetItem) -> Unit,
    onOpenConsole: () -> Unit,
    onOpenNexusTile: (String) -> Unit,
    onToggleFocus: () -> Unit,
    onUpdateNote: (String) -> Unit
) {
    val pageWidgets = remember(allWidgets, pageIndex) {
        allWidgets.filter { it.pageIndex == pageIndex && !it.inDock }
    }
    var showAddPicker by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = config.marginDp.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Página de Widgets ${pageIndex + 1} / ${config.widgetPageCount}",
                color = accent,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onToggleEdit,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (editMode) accent else Color.White.copy(alpha = 0.25f))
                ) {
                    Icon(Icons.Filled.Tune, contentDescription = null, tint = if (editMode) accent else Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (editMode) "Listo" else "Editar", color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
                Button(
                    onClick = { showAddPicker = !showAddPicker },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16))
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Añadir", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }

        AnimatedVisibility(visible = showAddPicker) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LauncherWidgetKind.entries.forEach { kind ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable {
                                onAddWidget(kind)
                                showAddPicker = false
                            }
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Text(kind.label, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        if (pageWidgets.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.05f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Página vacía", color = Color.White, fontWeight = FontWeight.Bold)
                    Text(
                        "Toca «Añadir» para colocar widgets futuristas, apilables, flotantes o en el dock.",
                        color = Color(0xFFCBD5E1),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        } else {
            val grouped = remember(pageWidgets) {
                val stacks = pageWidgets.filter { it.stackGroup.isNotBlank() }.groupBy { it.stackGroup }
                val singles = pageWidgets.filter { it.stackGroup.isBlank() }
                stacks to singles
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                grouped.first.values.forEach { stack ->
                    LauncherWidgetStackCard(
                        stack = stack,
                        config = config,
                        accent = accent,
                        onOpenConsole = onOpenConsole,
                        onOpenNexusTile = onOpenNexusTile,
                        onToggleFocus = onToggleFocus,
                        onUpdateNote = onUpdateNote
                    )
                }
                grouped.second.forEach { w ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LauncherWidgetCard(
                            widget = w,
                            config = config,
                            accent = accent,
                            onOpenConsole = onOpenConsole,
                            onOpenNexusTile = onOpenNexusTile,
                            onToggleFocus = onToggleFocus,
                            onUpdateNote = onUpdateNote
                        )
                        if (editMode) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                WidgetMiniChip(
                                    icon = Icons.Filled.PushPin,
                                    label = if (w.isFloating) "Quitar flotante" else "Flotar arriba",
                                    accent = accent,
                                    active = w.isFloating
                                ) { onToggleFloat(w.id) }
                                WidgetMiniChip(
                                    icon = Icons.Filled.Dock,
                                    label = if (w.inDock) "Quitar del dock" else "Poner en dock",
                                    accent = accent,
                                    active = w.inDock
                                ) { onToggleDock(w.id) }
                                WidgetMiniChip(
                                    icon = Icons.Filled.Tune,
                                    label = "Tamaño ${w.spanCols}×${w.spanRows}",
                                    accent = accent,
                                    active = false
                                ) { onCycleSize(w) }
                                WidgetMiniChip(
                                    icon = Icons.Filled.Delete,
                                    label = "Eliminar",
                                    accent = Color(0xFFF87171),
                                    active = false
                                ) { onRemoveWidget(w.id) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetMiniChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    active: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) accent.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, if (active) accent else Color.White.copy(alpha = 0.14f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SmartFolderIcon(
    folderName: String,
    apps: List<GamerAppItem>,
    config: LauncherConfig,
    accent: Color,
    iconSize: Dp,
    onOpenFirstApp: (GamerAppItem) -> Unit,
    onOpenFolder: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .combinedClickable(
                onClick = {
                    if (config.smartFoldersEnabled && apps.isNotEmpty()) {
                        onOpenFirstApp(apps.first())
                    } else {
                        onOpenFolder()
                    }
                },
                onLongClick = onOpenFolder
            )
            .padding(4.dp)
    ) {
        Surface(
            shape = shapeForIcon(config.iconShape),
            color = Color(config.folderBgColorHex).copy(alpha = config.folderOpacity),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
            modifier = Modifier.size(iconSize)
        ) {
            val preview = apps.take(4)
            Box(modifier = Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
                if (preview.isEmpty()) {
                    Icon(Icons.Filled.Folder, contentDescription = folderName, tint = accent)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            preview.getOrNull(0)?.icon?.let {
                                Image(it.asImageBitmap(), null, modifier = Modifier.size(iconSize * 0.34f).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                            }
                            preview.getOrNull(1)?.icon?.let {
                                Image(it.asImageBitmap(), null, modifier = Modifier.size(iconSize * 0.34f).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                            }
                        }
                        if (preview.size > 2) {
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                preview.getOrNull(2)?.icon?.let {
                                    Image(it.asImageBitmap(), null, modifier = Modifier.size(iconSize * 0.34f).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                                }
                                preview.getOrNull(3)?.icon?.let {
                                    Image(it.asImageBitmap(), null, modifier = Modifier.size(iconSize * 0.34f).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (config.showLabels) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = folderName,
                color = Color.White,
                fontSize = (11f * config.labelScale).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontFamily = fontFamilyFor(config.fontStyle)
            )
        }
    }
}

@Composable
fun SmartFolderModal(
    folderName: String?,
    apps: List<GamerAppItem>,
    config: LauncherConfig,
    accent: Color,
    onClose: () -> Unit,
    onLaunchApp: (GamerAppItem) -> Unit,
    onLongPressApp: (GamerAppItem) -> Unit
) {
    AnimatedVisibility(visible = folderName != null, enter = fadeIn(), exit = fadeOut()) {
        if (folderName == null) return@AnimatedVisibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .clickable(onClick = onClose)
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Color(config.folderBgColorHex).copy(alpha = config.folderOpacity),
                border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .clickable(enabled = false) {}
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Folder, contentDescription = null, tint = accent)
                            Text(folderName, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = onClose) {
                            Icon(Icons.Filled.Close, contentDescription = "Cerrar carpeta", tint = Color.White)
                        }
                    }
                    if (config.smartFoldersEnabled) {
                        Text(
                            "Carpeta inteligente: 1 toque abre la 1ª app · mantener pulsado abre la carpeta",
                            color = accent,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(config.folderCols.coerceIn(2, 4)),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 360.dp)
                    ) {
                        items(apps, key = { it.key }) { item ->
                            @OptIn(ExperimentalFoundationApi::class)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .combinedClickable(
                                        onClick = { onLaunchApp(item); onClose() },
                                        onLongClick = { onClose(); onLongPressApp(item) }
                                    )
                                    .padding(4.dp)
                            ) {
                                LauncherAppIconView(
                                    item = item,
                                    config = config,
                                    accent = accent,
                                    isPaused = config.focusModeEnabled && config.pausedPackages.contains(item.packageName),
                                    iconSize = (52f * config.iconScale).dp
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    item.displayLabel,
                                    color = Color.White,
                                    fontSize = (11f * config.labelScale).sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
