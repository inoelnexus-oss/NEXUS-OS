package me.champdev.weblock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class DisplayModeOption(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float
) {
    val label: String get() = "${width}×${height} · ${refreshRate.toInt()} Hz"
}

/**
 * Modo Gamer (Consola) horizontal estilo PS5 dentro de Nexus Launcher.
 * - Soporta fondos horizontales 4K y videos en bucle (con audio opcional).
 * - Selector real de frecuencia/resolución de pantalla del dispositivo (`Display.getSupportedModes()`).
 * - Auto-Cleanup real de recursos de Nexus OS y medición real de RAM antes/después.
 * - Aviso transparente sin root: no fuerza FPS/2K internos en juegos de terceros ni mata procesos del sistema.
 */
class NexusConsoleGamerActivity : ComponentActivity() {

    private val tabSignal = mutableIntStateOf(0)
    private val perfSignal = mutableIntStateOf(0)
    private val wallsSignal = mutableIntStateOf(0)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(App.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView)?.apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContent {
            NexusTheme {
                BackHandler { AnimUtil.finishWithTransition(this) }
                ConsoleGamerPs5Screen(
                    activity = this,
                    tabCycleSignal = tabSignal.intValue,
                    openPerfSignal = perfSignal.intValue,
                    openWallsSignal = wallsSignal.intValue,
                    onOpenNexusTile = { kind ->
                        val intent = when (kind) {
                            "youtube" -> Intent(this, YouTubeActivity::class.java)
                            "iptv" -> Intent(this, IptvActivity::class.java)
                            "doramas" -> Intent(this, DoramasActivity::class.java)
                            "downloads" -> Intent(this, DownloadsActivity::class.java)
                            "player" -> Intent(this, NexusPlayerActivity::class.java)
                            else -> Intent(this, Home::class.java)
                        }
                        AnimUtil.startWithTransition(this, intent)
                    },
                    onExit = { AnimUtil.finishWithTransition(this) }
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                tabSignal.intValue -= 1; return true
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                tabSignal.intValue += 1; return true
            }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_MENU -> {
                perfSignal.intValue += 1; return true
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                wallsSignal.intValue += 1; return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

private fun querySupportedDisplayModes(ctx: Context): List<DisplayModeOption> {
    return runCatching {
        val dm = ctx.getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY) ?: return emptyList()
        display.supportedModes.map {
            DisplayModeOption(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate)
        }.sortedWith(compareByDescending<DisplayModeOption> { it.refreshRate }.thenByDescending { it.width * it.height })
    }.getOrDefault(emptyList())
}

private fun applyPreferredDisplayMode(activity: Activity, modeId: Int): Boolean {
    return runCatching {
        val lp = activity.window.attributes
        lp.preferredDisplayModeId = modeId
        activity.window.attributes = lp
        true
    }.getOrDefault(false)
}

private fun runNexusAutoCleanup(ctx: Context): Pair<Long, Long> {
    val (beforeMb, _) = readFreeRamMb(ctx)
    runCatching { AppAudioEngine.pauseBgm() }
    runCatching {
        val cacheDirs = listOfNotNull(
            File(ctx.cacheDir, "image_manager_disk_cache"),
            File(ctx.cacheDir, "okhttp_cache"),
            File(ctx.cacheDir, "exoplayer")
        )
        cacheDirs.forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.take(60)?.forEach { if (it.isFile) it.delete() }
            }
        }
    }
    runCatching { System.gc() }
    val (afterMb, _) = readFreeRamMb(ctx)
    return beforeMb to afterMb
}

@Composable
private fun ConsoleGamerPs5Screen(
    activity: Activity,
    tabCycleSignal: Int,
    openPerfSignal: Int,
    openWallsSignal: Int,
    onOpenNexusTile: (String) -> Unit,
    onExit: () -> Unit
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { NexusLauncherConfigStore.ensureLoaded(ctx) }
    val config by NexusLauncherConfigStore.configFlow.collectAsState()
    val accent = remember(config.accentHex) { Color(config.accentHex) }

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Juegos, 1 = Multimedia
    var apps by remember { mutableStateOf<List<GamerAppItem>>(emptyList()) }
    var focusedIndex by remember { mutableIntStateOf(0) }
    var showPerfPanel by remember { mutableStateOf(false) }
    var showWalls by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableIntStateOf(0) }

    var clockText by remember { mutableStateOf("") }
    var battPct by remember { mutableIntStateOf(-1) }
    var freeRamMb by remember { mutableLongStateOf(0L) }
    var totalRamMb by remember { mutableLongStateOf(0L) }
    var lastCleanupText by remember { mutableStateOf("") }
    var selectedModeId by remember { mutableIntStateOf(0) }

    val displayModes = remember { querySupportedDisplayModes(ctx) }

    LaunchedEffect(reloadTick) {
        withContext(Dispatchers.IO) {
            apps = GamerModeRepository.loadInstalledApps(ctx)
        }
    }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            battPct = GamerModeRepository.readBatteryPercent(ctx)
            val (f, t) = readFreeRamMb(ctx)
            freeRamMb = f
            totalRamMb = t
            delay(8_000L)
        }
    }

    LaunchedEffect(tabCycleSignal) {
        if (tabCycleSignal != 0) activeTab = if (activeTab == 0) 1 else 0
    }
    LaunchedEffect(openPerfSignal) { if (openPerfSignal > 0) showPerfPanel = true }
    LaunchedEffect(openWallsSignal) { if (openWallsSignal > 0) showWalls = true }

    val gamesList = remember(apps) {
        val g = apps.filter { it.isGame }
        if (g.isNotEmpty()) g else apps
    }
    val mediaTiles = remember { GamerModeRepository.nexusStreamingTiles() }

    val safeGameIdx = focusedIndex.coerceIn(0, (gamesList.size - 1).coerceAtLeast(0))
    val safeMediaIdx = focusedIndex.coerceIn(0, (mediaTiles.size - 1).coerceAtLeast(0))

    fun launchGameWithCleanup(item: GamerAppItem) {
        if (config.consoleAutoCleanup) {
            val (before, after) = runNexusAutoCleanup(ctx)
            val delta = (after - before).coerceAtLeast(0L)
            lastCleanupText = "Auto-Cleanup ejecutado · RAM libre: ${before} MB → ${after} MB (+${delta} MB)"
        }
        val ok = GamerModeRepository.launchApp(ctx, item)
        if (!ok) Toast.makeText(ctx, "No se pudo abrir ${item.displayLabel}", Toast.LENGTH_SHORT).show()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Horizontal Console Wallpaper / Looping Video with Audio Toggle
        LauncherWallpaperLayer(
            bgMode = config.consoleBgMode,
            mediaUri = config.consoleBgMediaUri,
            videoAudio = config.consoleBgVideoAudio,
            parallaxOffset = (safeGameIdx.toFloat() / gamesList.size.coerceAtLeast(1)).coerceIn(0f, 1f),
            dimAlpha = 0.22f,
            accentColor = accent
        )

        // PS5-style bottom vignette scrim for sharp typography
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.45f),
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.82f)
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top PS5 bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onExit, modifier = Modifier.testTag("ps5_exit_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Salir al Launcher", tint = Color.White)
                    }
                    Ps5TopTab("Juegos", activeTab == 0) { activeTab = 0; focusedIndex = 0 }
                    Ps5TopTab("Multimedia", activeTab == 1) { activeTab = 1; focusedIndex = 0 }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = RoundedCornerShape(16.dp), color = Color.White.copy(alpha = 0.12f)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.Memory, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                            Text("${freeRamMb} MB", color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (config.consoleBgMode == LauncherBgMode.VIDEO) {
                        IconButton(onClick = {
                            NexusLauncherConfigStore.update(ctx) { it.copy(consoleBgVideoAudio = !it.consoleBgVideoAudio) }
                        }) {
                            Icon(
                                if (config.consoleBgVideoAudio) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = "Audio fondo video",
                                tint = if (config.consoleBgVideoAudio) accent else Color.White
                            )
                        }
                    }
                    IconButton(onClick = { showWalls = true }, modifier = Modifier.testTag("ps5_walls_btn")) {
                        Icon(Icons.Filled.Wallpaper, contentDescription = "Fondos 4K Horizontales", tint = Color.White)
                    }
                    IconButton(onClick = { showPerfPanel = true }, modifier = Modifier.testTag("ps5_perf_btn")) {
                        Icon(Icons.Filled.Speed, contentDescription = "Rendimiento y Pantalla", tint = accent)
                    }
                    if (battPct >= 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Icon(Icons.Filled.BatteryStd, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text("$battPct%", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(clockText, color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                }
            }

            // PS5 Horizontal Icon Strip
            if (activeTab == 0) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(gamesList, key = { _, it -> it.key }) { idx, item ->
                        val isFocused = idx == safeGameIdx
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xCC0E172E),
                            border = BorderStroke(
                                width = if (isFocused) 3.dp else 1.dp,
                                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.16f)
                            ),
                            modifier = Modifier
                                .size(if (isFocused) 104.dp else 80.dp)
                                .onFocusChanged { if (it.isFocused) focusedIndex = idx }
                                .nexusHoverFocusCard(shape = RoundedCornerShape(20.dp), focusedScale = 1.06f)
                                .clickable {
                                    if (isFocused) launchGameWithCleanup(item)
                                    else focusedIndex = idx
                                }
                        ) {
                            val bmp = item.icon
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = item.displayLabel,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))
                                )
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.SportsEsports, contentDescription = item.displayLabel, tint = accent, modifier = Modifier.size(34.dp))
                                }
                            }
                        }
                    }
                }
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(mediaTiles, key = { _, it -> it.id }) { idx, tile ->
                        val isFocused = idx == safeMediaIdx
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(tile.accentHex).copy(alpha = if (isFocused) 0.34f else 0.18f),
                            border = BorderStroke(
                                width = if (isFocused) 3.dp else 1.dp,
                                color = if (isFocused) Color.White else Color(tile.accentHex).copy(alpha = 0.55f)
                            ),
                            modifier = Modifier
                                .size(width = if (isFocused) 190.dp else 150.dp, height = if (isFocused) 104.dp else 80.dp)
                                .onFocusChanged { if (it.isFocused) focusedIndex = idx }
                                .nexusHoverFocusCard(shape = RoundedCornerShape(20.dp), focusedScale = 1.05f)
                                .clickable {
                                    if (isFocused) onOpenNexusTile(tile.kind)
                                    else focusedIndex = idx
                                }
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(14.dp),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(tile.title, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(tile.subtitle, color = Color(0xFFE2E8F0), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // Bottom-left PS5 Hero Area
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val heroTitle = if (activeTab == 0) gamesList.getOrNull(safeGameIdx)?.displayLabel ?: "Modo Gamer PS5"
                    else mediaTiles.getOrNull(safeMediaIdx)?.title ?: "Multimedia"
                    val heroSub = if (activeTab == 0) {
                        val g = gamesList.getOrNull(safeGameIdx)
                        if (g?.isGame == true) "Juego detectado · Listo para iniciar con Auto-Cleanup"
                        else "Aplicación instalada · Modo Consola Horizontal"
                    } else mediaTiles.getOrNull(safeMediaIdx)?.subtitle.orEmpty()

                    Text(
                        text = heroTitle,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = heroSub,
                        color = Color(0xFFCBD5E1),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (lastCleanupText.isNotEmpty()) {
                        Text(lastCleanupText, color = Color(0xFF34D399), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = {
                                if (activeTab == 0) gamesList.getOrNull(safeGameIdx)?.let { launchGameWithCleanup(it) }
                                else mediaTiles.getOrNull(safeMediaIdx)?.let { onOpenNexusTile(it.kind) }
                            },
                            shape = RoundedCornerShape(28.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF040A16)),
                            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                            modifier = Modifier.heightIn(min = 50.dp).testTag("ps5_play_btn")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (activeTab == 0) "Jugar" else "Abrir", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        OutlinedButton(
                            onClick = { showPerfPanel = true },
                            shape = RoundedCornerShape(28.dp),
                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.5f)),
                            modifier = Modifier.heightIn(min = 50.dp)
                        ) {
                            Icon(Icons.Filled.Speed, contentDescription = null, tint = Color.White)
                            Spacer(Modifier.width(6.dp))
                            Text("Rendimiento", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Right quick indicator badge
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.End) {
                        Text("MODO CONSOLA PS5", color = accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "L1/R1 Pestaña · X Rendimiento · Y Fondos",
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        // Performance & Hardware Display Mode Panel
        AnimatedVisibility(visible = showPerfPanel, enter = fadeIn(), exit = fadeOut()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable { showPerfPanel = false },
                contentAlignment = Alignment.CenterEnd
            ) {
                Surface(
                    color = Color(0xF5070D1D),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxHeight()
                        .widthIn(min = 340.dp, max = 460.dp)
                        .clickable(enabled = false) {}
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp)
                            .navigationBarsPadding(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Rendimiento y Pantalla", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            IconButton(onClick = { showPerfPanel = false }) {
                                Icon(Icons.Filled.Close, contentDescription = "Cerrar panel", tint = Color.White)
                            }
                        }

                        // Real Auto-Cleanup
                        Surface(shape = RoundedCornerShape(16.dp), color = Color.White.copy(alpha = 0.06f), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Auto-Cleanup / Zero Lag (Nexus OS)", color = accent, fontWeight = FontWeight.Bold)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Limpiar al abrir cada juego", color = Color.White, style = MaterialTheme.typography.bodySmall)
                                    Switch(
                                        checked = config.consoleAutoCleanup,
                                        onCheckedChange = { c -> NexusLauncherConfigStore.update(ctx) { it.copy(consoleAutoCleanup = c) } },
                                        colors = SwitchDefaults.colors(checkedTrackColor = accent)
                                    )
                                }
                                Text("RAM libre actual: $freeRamMb MB / $totalRamMb MB", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall)
                                Button(
                                    onClick = {
                                        val (b, a) = runNexusAutoCleanup(ctx)
                                        val d = (a - b).coerceAtLeast(0L)
                                        freeRamMb = a
                                        lastCleanupText = "RAM libre: $b MB → $a MB (+$d MB liberados)"
                                        Toast.makeText(ctx, "✓ Limpieza lista (+$d MB)", Toast.LENGTH_SHORT).show()
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Filled.CleaningServices, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Ejecutar Auto-Cleanup ahora", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // Real Display Refresh Rate / Resolution Modes
                        Surface(shape = RoundedCornerShape(16.dp), color = Color.White.copy(alpha = 0.06f), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Frecuencia y Resolución de Pantalla", color = accent, fontWeight = FontWeight.Bold)
                                Text("Modos reales compatibles con tu pantalla:", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall)
                                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    displayModes.forEach { m ->
                                        val sel = selectedModeId == m.modeId
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (sel) accent else Color.White.copy(alpha = 0.1f),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .clickable {
                                                    selectedModeId = m.modeId
                                                    val ok = applyPreferredDisplayMode(activity, m.modeId)
                                                    Toast.makeText(
                                                        ctx,
                                                        if (ok) "Modo aplicado: ${m.label}" else "El sistema mantuvo el modo actual",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                        ) {
                                            Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                                Text(m.label, color = if (sel) Color(0xFF040A16) else Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        runCatching { ctx.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    },
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Filled.DisplaySettings, contentDescription = null, tint = accent)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Abrir ajustes de pantalla de Android", color = Color.White)
                                }
                            }
                        }

                        // Honest non-root transparency notice
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0x33F59E0B),
                            border = BorderStroke(1.dp, Color(0xFFFBBF24).copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Aviso transparente (Android sin root)", color = Color(0xFFFBBF24), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    "Por seguridad de Android y Google Play, ninguna app sin root puede desbloquear 90/120 FPS o 2K internos dentro de juegos de terceros ni cerrar procesos privilegiados de otras apps. Aquí se aplican los modos reales de tu pantalla (Hz/resolución) y se liberan recursos y cachés propios de Nexus OS.",
                                    color = Color(0xFFFDE68A),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }
        }

        // Horizontal 4K Wallpapers / Video Picker Overlay
        NexusLauncherWallsScreen(
            visible = showWalls,
            config = config,
            accent = accent,
            initialHorizontal = true,
            onClose = { showWalls = false },
            onConfigUpdated = { reloadTick += 1 }
        )
    }
}

@Composable
private fun Ps5TopTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
        fontSize = if (selected) 20.sp else 17.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}
