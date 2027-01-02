package me.champdev.weblock

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.absoluteValue

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GamerModeLauncherScreen(
    isDefaultHome: Boolean,
    showDefaultHomePrompt: Boolean,
    refreshTick: Int,
    tabCycleSignal: Int,
    openSearchSignal: Int,
    openOptionsSignal: Int,
    openSettingsSignal: Int,
    onRequestSetDefaultLauncher: () -> Unit,
    onDismissHomePrompt: (neverAsk: Boolean) -> Unit,
    onOpenNexusTile: (String) -> Unit,
    onOpenConsoleMode: () -> Unit,
    onWebSearch: (String) -> Unit,
    onExitGamerMode: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        NexusLauncherConfigStore.ensureLoaded(ctx)
    }

    val config by NexusLauncherConfigStore.configFlow.collectAsState()
    val allWidgets by NexusLauncherConfigStore.widgetsFlow.collectAsState()
    val accent = remember(config.accentHex) { Color(config.accentHex) }
    val fontFamily = remember(config.fontStyle) { fontFamilyFor(config.fontStyle) }

    var allApps by remember { mutableStateOf<List<GamerAppItem>>(emptyList()) }
    var iconPacks by remember { mutableStateOf<List<IconPackInfo>>(emptyList()) }
    var localReloadTick by remember { mutableIntStateOf(0) }
    var batteryPct by remember { mutableIntStateOf(-1) }
    var clockText by remember { mutableStateOf("") }
    var recentSearches by remember { mutableStateOf<List<String>>(emptyList()) }

    var showSearch by remember { mutableStateOf(false) }
    var showDrawer by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showWalls by remember { mutableStateOf(false) }
    var showVault by remember { mutableStateOf(false) }
    var widgetEditMode by remember { mutableStateOf(false) }
    var optionsTarget by remember { mutableStateOf<GamerAppItem?>(null) }
    var openFolderName by remember { mutableStateOf<String?>(null) }
    var customIconTargetKey by remember { mutableStateOf<String?>(null) }

    val customIconPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val key = customIconTargetKey
        customIconTargetKey = null
        if (uri != null && !key.isNullOrBlank()) {
            scope.launch {
                val res = copyPickedMediaToInternal(ctx, uri, "app_icon", ".png")
                res.onSuccess { f ->
                    NexusLauncherConfigStore.setCustomIconUri(ctx, key, f.absolutePath)
                    localReloadTick += 1
                    Toast.makeText(ctx, "Icono personalizado aplicado", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(refreshTick, localReloadTick, config.iconPackPkg) {
        withContext(Dispatchers.IO) {
            val loaded = GamerModeRepository.loadInstalledApps(ctx)
            val packs = GamerModeRepository.listInstalledIconPacks(ctx)
            val recs = GamerModeRepository.getRecentSearches(ctx)
            val batt = GamerModeRepository.readBatteryPercent(ctx)
            allApps = loaded
            iconPacks = packs
            recentSearches = recs
            batteryPct = batt
        }
    }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            batteryPct = GamerModeRepository.readBatteryPercent(ctx)
            delay(15_000L)
        }
    }

    val totalPages = (1 + config.widgetPageCount).coerceIn(2, 10)
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { totalPages })
    val dockPagerState = rememberPagerState(initialPage = 0, pageCount = { config.dockPages.coerceIn(1, 5) })

    // React to external gamepad / TV remote signals
    LaunchedEffect(tabCycleSignal) {
        if (tabCycleSignal != 0) {
            val dir = if (tabCycleSignal > 0) 1 else -1
            val target = (pagerState.currentPage + dir).coerceIn(0, totalPages - 1)
            pagerState.animateScrollToPage(target)
        }
    }
    LaunchedEffect(openSearchSignal) { if (openSearchSignal > 0) showSearch = true }
    LaunchedEffect(openSettingsSignal) { if (openSettingsSignal > 0) showSettings = true }
    LaunchedEffect(openOptionsSignal) {
        if (openOptionsSignal > 0) {
            val first = allApps.firstOrNull { !config.hiddenKeys.contains(it.key) }
            if (first != null) optionsTarget = first
        }
    }

    fun executeGesture(action: LauncherGestureAction) {
        when (action) {
            LauncherGestureAction.NONE -> Unit
            LauncherGestureAction.OPEN_DRAWER -> showDrawer = true
            LauncherGestureAction.OPEN_SEARCH -> showSearch = true
            LauncherGestureAction.OPEN_CONSOLE -> onOpenConsoleMode()
            LauncherGestureAction.OPEN_VAULT -> showVault = true
            LauncherGestureAction.TOGGLE_FOCUS -> {
                NexusLauncherConfigStore.update(ctx) { it.copy(focusModeEnabled = !it.focusModeEnabled) }
                Toast.makeText(
                    ctx,
                    if (!config.focusModeEnabled) "Modo Enfoque activado" else "Modo Enfoque desactivado",
                    Toast.LENGTH_SHORT
                ).show()
            }
            LauncherGestureAction.OPEN_SETTINGS -> showSettings = true
            LauncherGestureAction.OPEN_WALLS -> showWalls = true
            LauncherGestureAction.EXPAND_NOTIFS -> {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }

    fun launchWithFocusGuard(item: GamerAppItem) {
        val paused = config.focusModeEnabled && config.pausedPackages.contains(item.packageName)
        if (paused) {
            Toast.makeText(ctx, "«${item.displayLabel}» está pausada por el Modo Enfoque", Toast.LENGTH_SHORT).show()
            return
        }
        val ok = GamerModeRepository.launchApp(ctx, item)
        if (!ok) Toast.makeText(ctx, "No se pudo abrir ${item.displayLabel}", Toast.LENGTH_SHORT).show()
        else localReloadTick += 1
    }

    val visibleApps = remember(allApps, config.hiddenKeys, config.drawerSort) {
        val filtered = allApps.filterNot { config.hiddenKeys.contains(it.key) }
        when (config.drawerSort) {
            LauncherSortMode.ALPHA -> filtered.sortedBy { it.displayLabel.lowercase(Locale.ROOT) }
            LauncherSortMode.RECENT_INSTALL -> filtered.sortedByDescending { it.installTimeMs }
            LauncherSortMode.MOST_USED -> filtered.sortedByDescending { it.usageCount }
        }
    }

    val groupedFolders = remember(visibleApps) {
        visibleApps.filter { it.folderName.isNotBlank() }.groupBy { it.folderName }
    }
    val desktopStandaloneApps = remember(visibleApps, config.gridCols, config.gridRows) {
        visibleApps.filter { it.folderName.isBlank() }.take(config.gridCols * (config.gridRows - 1).coerceAtLeast(2))
    }
    val floatingWidgets = remember(allWidgets) { allWidgets.filter { it.isFloating } }
    val dockWidgets = remember(allWidgets, config.dockOverlayWidgets) {
        if (config.dockOverlayWidgets) allWidgets.filter { it.inDock } else emptyList()
    }
    val homeMainStack = remember(allWidgets) { allWidgets.filter { it.pageIndex == 0 && it.stackGroup.isNotBlank() } }

    val parallaxOffset = if (config.parallaxEnabled) {
        (pagerState.currentPage + pagerState.currentPageOffsetFraction) / (totalPages - 1).coerceAtLeast(1)
    } else 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(config.doubleTapAction) {
                detectTapGestures(onDoubleTap = { executeGesture(config.doubleTapAction) })
            }
            .pointerInput(config.swipeUpAction, config.swipeDownAction) {
                var accum = 0f
                detectVerticalDragGestures(
                    onDragStart = { accum = 0f },
                    onVerticalDrag = { _, dragAmount -> accum += dragAmount },
                    onDragEnd = {
                        when {
                            accum < -120f -> executeGesture(config.swipeUpAction)
                            accum > 120f -> executeGesture(config.swipeDownAction)
                        }
                    }
                )
            }
            .pointerInput(config.pinchInAction, config.pinchOutAction) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom < 0.84f) executeGesture(config.pinchInAction)
                    else if (zoom > 1.22f) executeGesture(config.pinchOutAction)
                }
            }
    ) {
        // Wallpaper / Video / Sci-Fi Canvas background
        LauncherWallpaperLayer(
            bgMode = config.bgMode,
            mediaUri = config.bgMediaUri,
            videoAudio = config.bgVideoAudio,
            parallaxOffset = parallaxOffset,
            dimAlpha = config.dimOverlayAlpha,
            accentColor = accent
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Top bar with colored house icon + Nexus Launcher + quick actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF0EA5E9).copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.65f)),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Home, contentDescription = "Nexus Launcher", tint = Color(0xFF38BDF8), modifier = Modifier.size(22.dp))
                        }
                    }
                    Column {
                        Text(
                            text = "Nexus Launcher",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = fontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                if (clockText.isNotEmpty()) append(clockText)
                                if (batteryPct >= 0) append(" · $batteryPct%")
                                if (config.focusModeEnabled) append(" · ENFOQUE")
                            },
                            color = accent,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = fontFamily
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onOpenConsoleMode, modifier = Modifier.testTag("launcher_console_btn")) {
                        Icon(Icons.Filled.SportsEsports, contentDescription = "Modo Gamer PS5", tint = accent)
                    }
                    IconButton(onClick = { showWalls = true }, modifier = Modifier.testTag("launcher_walls_btn")) {
                        Icon(Icons.Filled.Wallpaper, contentDescription = "Fondos 4K y Temas", tint = Color.White)
                    }
                    IconButton(onClick = { showVault = true }, modifier = Modifier.testTag("launcher_vault_btn")) {
                        Icon(Icons.Filled.Lock, contentDescription = "Bóveda Oculta", tint = Color.White)
                    }
                    IconButton(onClick = { showSettings = true }, modifier = Modifier.testTag("launcher_settings_btn")) {
                        Icon(Icons.Filled.Settings, contentDescription = "Ajustes", tint = Color.White)
                    }
                    IconButton(onClick = onExitGamerMode, modifier = Modifier.testTag("launcher_exit_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Volver a Nexus OS", tint = Color(0xFFFBBF24))
                    }
                }
            }

            // Floating pinned widgets strip (Octopi style)
            if (floatingWidgets.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = config.marginDp.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    floatingWidgets.take(2).forEach { fw ->
                        LauncherWidgetCard(
                            widget = fw,
                            config = config,
                            accent = accent,
                            onOpenConsole = onOpenConsoleMode,
                            onOpenNexusTile = onOpenNexusTile,
                            onToggleFocus = { NexusLauncherConfigStore.update(ctx) { it.copy(focusModeEnabled = !it.focusModeEnabled) } },
                            onUpdateNote = { n -> NexusLauncherConfigStore.update(ctx) { it.copy(quickNote = n) } }
                        )
                    }
                }
            }

            // Quick Mode chips strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LauncherQuickChip(Icons.Filled.SportsEsports, "Modo Gamer (PS5)", accent, true, onOpenConsoleMode)
                LauncherQuickChip(
                    Icons.Filled.SelfImprovement,
                    if (config.focusModeEnabled) "Enfoque ON (${config.focusMinutesLeft}m)" else "Enfoque",
                    if (config.focusModeEnabled) Color(0xFF34D399) else Color.White,
                    config.focusModeEnabled
                ) {
                    NexusLauncherConfigStore.update(ctx) { it.copy(focusModeEnabled = !it.focusModeEnabled) }
                }
                LauncherQuickChip(Icons.Filled.Search, "Buscar", Color.White, false) { showSearch = true }
                LauncherQuickChip(Icons.Filled.Wallpaper, "Temas & 4K", Color.White, false) { showWalls = true }
                LauncherQuickChip(Icons.Filled.BatteryStd, "Widgets (${config.widgetPageCount} págs)", Color.White, pagerState.currentPage > 0) {
                    scope.launch { pagerState.animateScrollToPage(if (pagerState.currentPage == 0) 1 else 0) }
                }
            }

            // Desktop HorizontalPager (Page 0 = Home Grid, Pages 1..9 = Dedicated Widget Pages)
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { page ->
                val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
                val transitionMod = Modifier.graphicsLayer {
                    when (config.pageTransition) {
                        LauncherPageTransition.CUBE -> {
                            cameraDistance = 12f * density
                            rotationY = (pagerState.currentPage - page + pagerState.currentPageOffsetFraction) * -28f
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                        }
                        LauncherPageTransition.HINGE -> {
                            rotationZ = (pagerState.currentPage - page + pagerState.currentPageOffsetFraction) * -6f
                            alpha = (1f - pageOffset * 0.45f).coerceIn(0.3f, 1f)
                        }
                        LauncherPageTransition.FADE -> {
                            alpha = (1f - pageOffset * 0.85f).coerceIn(0.15f, 1f)
                        }
                        LauncherPageTransition.DEPTH -> {
                            val s = (1f - pageOffset * 0.14f).coerceIn(0.84f, 1f)
                            scaleX = s
                            scaleY = s
                            alpha = (1f - pageOffset * 0.45f).coerceIn(0.4f, 1f)
                        }
                        LauncherPageTransition.SLIDE -> Unit
                    }
                }

                Box(modifier = Modifier.fillMaxSize().then(transitionMod)) {
                    if (page == 0) {
                        // Home Desktop: Widget Stack + Smart Folders + Apps Grid
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = config.marginDp.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (homeMainStack.isNotEmpty() && !config.focusHideIcons) {
                                LauncherWidgetStackCard(
                                    stack = homeMainStack,
                                    config = config,
                                    accent = accent,
                                    onOpenConsole = onOpenConsoleMode,
                                    onOpenNexusTile = onOpenNexusTile,
                                    onToggleFocus = { NexusLauncherConfigStore.update(ctx) { it.copy(focusModeEnabled = !it.focusModeEnabled) } },
                                    onUpdateNote = { n -> NexusLauncherConfigStore.update(ctx) { it.copy(quickNote = n) } }
                                )
                            }

                            if (config.focusModeEnabled && config.focusHideIcons) {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = Color(0xCC0A1326),
                                    border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 28.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Filled.SelfImprovement, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(44.dp))
                                        Text("Modo Enfoque Yin Yang", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            "Los iconos están ocultos para evitar distracciones. Toca el botón «Enfoque ON» arriba o abre el cajón de apps cuando lo necesites.",
                                            color = Color(0xFFCBD5E1),
                                            textAlign = TextAlign.Center,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(config.gridCols.coerceIn(3, 7)),
                                    verticalArrangement = Arrangement.spacedBy(config.itemSpacingDp.dp),
                                    horizontalArrangement = Arrangement.spacedBy(config.itemSpacingDp.dp),
                                    contentPadding = PaddingValues(bottom = 10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    items(groupedFolders.entries.toList(), key = { "folder_${it.key}" }) { (folderName, appsInFolder) ->
                                        SmartFolderIcon(
                                            folderName = folderName,
                                            apps = appsInFolder,
                                            config = config,
                                            accent = accent,
                                            iconSize = (54f * config.iconScale).dp,
                                            onOpenFirstApp = { launchWithFocusGuard(it) },
                                            onOpenFolder = { openFolderName = folderName }
                                        )
                                    }
                                    items(desktopStandaloneApps, key = { it.key }) { item ->
                                        val isPaused = config.focusModeEnabled && config.pausedPackages.contains(item.packageName)
                                        LauncherGridAppTile(
                                            item = item,
                                            config = config,
                                            accent = accent,
                                            isPaused = isPaused,
                                            onClick = { launchWithFocusGuard(item) },
                                            onLongClick = { if (!config.layoutLocked) optionsTarget = item }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        LauncherWidgetsPageView(
                            pageIndex = page - 1,
                            allWidgets = allWidgets,
                            config = config,
                            accent = accent,
                            editMode = widgetEditMode,
                            onToggleEdit = { widgetEditMode = !widgetEditMode },
                            onAddWidget = { kind -> NexusLauncherConfigStore.addWidget(ctx, kind, page - 1) },
                            onRemoveWidget = { id -> NexusLauncherConfigStore.removeWidget(ctx, id) },
                            onToggleFloat = { id -> NexusLauncherConfigStore.toggleWidgetFloating(ctx, id) },
                            onToggleDock = { id -> NexusLauncherConfigStore.toggleWidgetDock(ctx, id) },
                            onCycleSize = { w ->
                                val nextCols = if (w.spanCols >= 4) 1 else w.spanCols + 1
                                NexusLauncherConfigStore.resizeWidget(ctx, w.id, nextCols, w.spanRows)
                            },
                            onOpenConsole = onOpenConsoleMode,
                            onOpenNexusTile = onOpenNexusTile,
                            onToggleFocus = { NexusLauncherConfigStore.update(ctx) { it.copy(focusModeEnabled = !it.focusModeEnabled) } },
                            onUpdateNote = { n -> NexusLauncherConfigStore.update(ctx) { it.copy(quickNote = n) } }
                        )
                    }
                }
            }

            // Page indicator dots
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (i in 0 until totalPages) {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(width = if (pagerState.currentPage == i) 18.dp else 6.dp, height = 6.dp)
                            .clip(CircleShape)
                            .background(if (pagerState.currentPage == i) accent else Color.White.copy(alpha = 0.3f))
                            .clickable { scope.launch { pagerState.animateScrollToPage(i) } }
                    )
                }
            }

            // Dock with optional overlay widgets + up to 5 swipeable pages (Apex style)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = config.marginDp.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (dockWidgets.isNotEmpty()) {
                    LauncherWidgetCard(
                        widget = dockWidgets.first(),
                        config = config,
                        accent = accent,
                        onOpenConsole = onOpenConsoleMode,
                        onOpenNexusTile = onOpenNexusTile,
                        onToggleFocus = { NexusLauncherConfigStore.update(ctx) { it.copy(focusModeEnabled = !it.focusModeEnabled) } },
                        onUpdateNote = { n -> NexusLauncherConfigStore.update(ctx) { it.copy(quickNote = n) } }
                    )
                }

                Surface(
                    shape = RoundedCornerShape(config.dockCornerRadiusDp.dp),
                    color = Color(config.dockBgColorHex).copy(alpha = config.dockOpacity),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    HorizontalPager(
                        state = dockPagerState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    ) { dPage ->
                        val perPage = config.dockIconCount.coerceIn(3, 6)
                        val slice = remember(visibleApps, dPage, perPage) {
                            visibleApps.drop(dPage * perPage).take(perPage - if (dPage == 0) 1 else 0)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (dPage == 0) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { showDrawer = true }
                                        .padding(4.dp)
                                        .testTag("launcher_open_drawer_btn")
                                ) {
                                    Surface(
                                        shape = shapeForIcon(config.iconShape),
                                        color = accent.copy(alpha = 0.25f),
                                        modifier = Modifier.size((46f * config.iconScale).dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Filled.Apps, contentDescription = "Todas las apps", tint = accent, modifier = Modifier.size(26.dp))
                                        }
                                    }
                                    if (config.dockShowLabels) {
                                        Text("Apps", color = Color.White, fontSize = 10.sp, maxLines = 1)
                                    }
                                }
                            }
                            slice.forEach { item ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = { launchWithFocusGuard(item) },
                                            onLongClick = { if (!config.layoutLocked) optionsTarget = item }
                                        )
                                        .padding(horizontal = (config.dockSpacingDp / 2).dp, vertical = 2.dp)
                                ) {
                                    LauncherAppIconView(
                                        item = item,
                                        config = config,
                                        accent = accent,
                                        isPaused = config.focusModeEnabled && config.pausedPackages.contains(item.packageName),
                                        iconSize = (46f * config.iconScale).dp,
                                        showBadge = item.packageName == ctx.packageName,
                                        badgeCount = 1
                                    )
                                    if (config.dockShowLabels) {
                                        Text(item.displayLabel, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // App Drawer Overlay (Grid / List / Paged / A-Z Sections)
        AnimatedVisibility(
            visible = showDrawer,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            LauncherAppDrawerOverlay(
                apps = visibleApps,
                config = config,
                accent = accent,
                onClose = { showDrawer = false },
                onLaunch = { launchWithFocusGuard(it); showDrawer = false },
                onLongClick = { if (!config.layoutLocked) optionsTarget = it }
            )
        }

        // Smart Folder Modal
        SmartFolderModal(
            folderName = openFolderName,
            apps = openFolderName?.let { groupedFolders[it] }.orEmpty(),
            config = config,
            accent = accent,
            onClose = { openFolderName = null },
            onLaunchApp = { launchWithFocusGuard(it) },
            onLongPressApp = { if (!config.layoutLocked) optionsTarget = it }
        )

        // Search Overlay
        GamerSearchOverlay(
            visible = showSearch,
            accent = accent,
            allApps = visibleApps,
            recentSearches = recentSearches,
            onClose = { showSearch = false },
            onLaunchApp = {
                showSearch = false
                launchWithFocusGuard(it)
            },
            onWebSearch = { q ->
                GamerModeRepository.addRecentSearch(ctx, q)
                recentSearches = GamerModeRepository.getRecentSearches(ctx)
                showSearch = false
                onWebSearch(q)
            }
        )

        // App Options Drawer (rename, folder, custom icon, focus pause, hide in vault, info, uninstall)
        GamerOptionsDrawer(
            item = optionsTarget,
            accent = accent,
            isPaused = optionsTarget?.let { config.pausedPackages.contains(it.packageName) } == true,
            onClose = { optionsTarget = null },
            onLaunch = { launchWithFocusGuard(it) },
            onToggleGame = { item ->
                GamerModeRepository.togglePinnedGame(ctx, item.key, !item.isGame)
                localReloadTick += 1
            },
            onSetFolder = { item, folder ->
                GamerModeRepository.setFolder(ctx, item.key, folder)
                localReloadTick += 1
            },
            onRename = { item, name ->
                GamerModeRepository.setCustomLabel(ctx, item.key, name)
                localReloadTick += 1
            },
            onChangeIcon = { item ->
                customIconTargetKey = item.key
                customIconPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onTogglePause = { item ->
                NexusLauncherConfigStore.update(ctx) { cur ->
                    val next = cur.pausedPackages.toMutableSet()
                    if (!next.add(item.packageName)) next.remove(item.packageName)
                    cur.copy(pausedPackages = next)
                }
            },
            onHideInVault = { item ->
                NexusLauncherConfigStore.update(ctx) { cur ->
                    cur.copy(hiddenKeys = cur.hiddenKeys + item.key)
                }
                Toast.makeText(ctx, "«${item.displayLabel}» movida a la Bóveda Oculta", Toast.LENGTH_SHORT).show()
            },
            onReset = { item ->
                GamerModeRepository.resetCustomization(ctx, item.key)
                localReloadTick += 1
            },
            onAppInfo = { GamerModeRepository.openAppInfo(ctx, it.packageName) },
            onUninstall = { GamerModeRepository.requestUninstall(ctx, it.packageName) }
        )

        // Full Settings Studio
        NexusLauncherSettingsSheet(
            visible = showSettings,
            config = config,
            iconPacks = iconPacks,
            isDefaultHome = isDefaultHome,
            accent = accent,
            onUpdate = { transform ->
                NexusLauncherConfigStore.update(ctx, transform)
                localReloadTick += 1
            },
            onOpenWalls = { showSettings = false; showWalls = true },
            onOpenConsole = { showSettings = false; onOpenConsoleMode() },
            onOpenVault = { showSettings = false; showVault = true },
            onRequestSetDefaultHome = onRequestSetDefaultLauncher,
            onExitToNexus = onExitGamerMode,
            onClose = { showSettings = false }
        )

        // Online 4K / Full HD Wallpapers, Video Backgrounds & Complete Themes Store
        NexusLauncherWallsScreen(
            visible = showWalls,
            config = config,
            accent = accent,
            initialHorizontal = false,
            onClose = { showWalls = false },
            onConfigUpdated = { localReloadTick += 1 }
        )

        // Hidden Privacy Vault (PIN / Biometric)
        NexusLauncherVaultDialog(
            visible = showVault,
            config = config,
            allApps = allApps,
            accent = accent,
            onClose = { showVault = false },
            onLaunchApp = { launchWithFocusGuard(it) },
            onUnhideApp = { item ->
                NexusLauncherConfigStore.update(ctx) { cur ->
                    cur.copy(hiddenKeys = cur.hiddenKeys - item.key)
                }
            }
        )

        // Optional default launcher prompt
        DefaultLauncherPromptModal(
            visible = showDefaultHomePrompt,
            accent = accent,
            onSetDefault = onRequestSetDefaultLauncher,
            onOnlyNow = { onDismissHomePrompt(false) },
            onNeverAsk = { onDismissHomePrompt(true) }
        )
    }
}

@Composable
private fun LauncherQuickChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    active: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (active) tint.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, if (active) tint else Color.White.copy(alpha = 0.16f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .nexusHoverFocusCard(shape = RoundedCornerShape(16.dp), focusedScale = 1.04f)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LauncherGridAppTile(
    item: GamerAppItem,
    config: LauncherConfig,
    accent: Color,
    isPaused: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .nexusHoverFocusCard(shape = RoundedCornerShape(14.dp), focusedScale = 1.07f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 6.dp, horizontal = 2.dp)
    ) {
        LauncherAppIconView(
            item = item,
            config = config,
            accent = accent,
            isPaused = isPaused,
            iconSize = (54f * config.iconScale).dp
        )
        if (config.showLabels) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = item.displayLabel,
                color = Color.White,
                fontSize = (11f * config.labelScale).sp,
                fontFamily = fontFamilyFor(config.fontStyle),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LauncherAppDrawerOverlay(
    apps: List<GamerAppItem>,
    config: LauncherConfig,
    accent: Color,
    onClose: () -> Unit,
    onLaunch: (GamerAppItem) -> Unit,
    onLongClick: (GamerAppItem) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) apps else apps.filter { it.displayLabel.lowercase(Locale.ROOT).contains(q) }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xEE050A18))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Todas las aplicaciones (${filtered.size})", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar cajón", tint = Color.White)
                }
            }
            if (config.drawerShowSearch) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Buscar app…", color = Color(0xFF94A3B8)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = accent) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            when (config.drawerStyle) {
                LauncherDrawerStyle.VERTICAL_LIST, LauncherDrawerStyle.SECTIONS -> {
                    val grouped = remember(filtered, config.drawerStyle) {
                        if (config.drawerStyle == LauncherDrawerStyle.SECTIONS) {
                            filtered.groupBy { it.displayLabel.firstOrNull()?.uppercaseChar()?.toString() ?: "#" }.toSortedMap()
                        } else mapOf("" to filtered)
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                        grouped.forEach { (header, groupApps) ->
                            if (header.isNotEmpty()) {
                                item(key = "hdr_$header") {
                                    Text(header, color = accent, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                                }
                            }
                            items(groupApps, key = { it.key }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.White.copy(alpha = 0.05f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(onClick = { onLaunch(item) }, onLongClick = { onLongClick(item) })
                                ) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        LauncherAppIconView(item, config, accent, config.focusModeEnabled && config.pausedPackages.contains(item.packageName), 42.dp)
                                        Text(item.displayLabel, color = Color.White, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
                LauncherDrawerStyle.GRID, LauncherDrawerStyle.PAGED -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(config.gridCols.coerceIn(3, 7)),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(filtered, key = { it.key }) { item ->
                            LauncherGridAppTile(
                                item = item,
                                config = config,
                                accent = accent,
                                isPaused = config.focusModeEnabled && config.pausedPackages.contains(item.packageName),
                                onClick = { onLaunch(item) },
                                onLongClick = { onLongClick(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}
