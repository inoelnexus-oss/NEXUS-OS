package me.champdev.weblock

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    onDismissHomePrompt: (Boolean) -> Unit,
    onOpenNexusTile: (String) -> Unit,
    onWebSearch: (String) -> Unit,
    onExitGamerMode: () -> Unit
) {
    val context = LocalContext.current
    var theme by remember { mutableStateOf(GamerModeRepository.getTheme(context)) }
    var activeTab by remember { mutableStateOf(GamerTab.GAMES) }
    var allApps by remember { mutableStateOf<List<GamerAppItem>>(emptyList()) }
    var recentKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var recentSearches by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(true) }
    var selectedFolder by remember { mutableStateOf("Todos") }
    var focusedItem by remember { mutableStateOf<GamerAppItem?>(null) }
    var optionsItem by remember { mutableStateOf<GamerAppItem?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var clockText by remember { mutableStateOf("") }
    var batteryPct by remember { mutableStateOf(-1) }
    var reloadNonce by remember { mutableStateOf(0) }

    val accent = gamerAccentFor(theme)

    LaunchedEffect(refreshTick, reloadNonce) {
        loadingApps = allApps.isEmpty()
        val loaded = withContext(Dispatchers.IO) {
            GamerModeRepository.loadInstalledApps(context)
        }
        allApps = loaded
        recentKeys = GamerModeRepository.getRecentLaunchedKeys(context)
        recentSearches = GamerModeRepository.getRecentSearches(context)
        if (focusedItem == null) {
            focusedItem = loaded.firstOrNull { it.isGame } ?: loaded.firstOrNull()
        } else {
            val prevKey = focusedItem?.key
            focusedItem = loaded.firstOrNull { it.key == prevKey } ?: loaded.firstOrNull()
        }
        loadingApps = false
    }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            batteryPct = GamerModeRepository.readBatteryPercent(context)
            delay(15_000L)
        }
    }

    LaunchedEffect(tabCycleSignal) {
        if (tabCycleSignal != 0) {
            val vals = GamerTab.entries
            val nextIdx = (vals.indexOf(activeTab) + if (tabCycleSignal > 0) 1 else -1).mod(vals.size)
            activeTab = vals[nextIdx]
            selectedFolder = "Todos"
        }
    }
    LaunchedEffect(openSearchSignal) {
        if (openSearchSignal > 0) showSearch = !showSearch
    }
    LaunchedEffect(openSettingsSignal) {
        if (openSettingsSignal > 0) showSettings = !showSettings
    }
    LaunchedEffect(openOptionsSignal) {
        if (openOptionsSignal > 0 && focusedItem != null) {
            optionsItem = focusedItem
        }
    }

    BackHandler(enabled = showSearch || showSettings || optionsItem != null) {
        when {
            optionsItem != null -> optionsItem = null
            showSearch -> showSearch = false
            showSettings -> showSettings = false
        }
    }

    val gamesList = remember(allApps) { allApps.filter { it.isGame } }
    val baseItems = remember(activeTab, allApps, gamesList) {
        if (activeTab == GamerTab.GAMES) gamesList.ifEmpty { allApps } else allApps
    }
    val folders = remember(baseItems) {
        val set = LinkedHashSet<String>()
        set.add("Todos")
        baseItems.forEach { if (it.folderName.isNotBlank()) set.add(it.folderName) }
        set.toList()
    }
    val visibleItems = remember(baseItems, selectedFolder) {
        if (selectedFolder == "Todos") baseItems else baseItems.filter { it.folderName == selectedFolder }
    }
    val recentApps = remember(allApps, recentKeys) {
        recentKeys.mapNotNull { k -> allApps.firstOrNull { it.key == k } }.take(8)
    }
    val streamingTiles = remember { GamerModeRepository.nexusStreamingTiles() }

    Box(modifier = Modifier.fillMaxSize()) {
        GamerAmbientBackground(theme = theme)

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isLandscape = maxWidth > maxHeight || maxWidth >= 600.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                // Top console pill bar (inspired by PS5/Beacon/Daijisho screenshots)
                GamerTopBar(
                    activeTab = activeTab,
                    accent = accent,
                    clockText = clockText,
                    batteryPct = batteryPct,
                    isCompact = !isLandscape,
                    onSelectTab = {
                        activeTab = it
                        selectedFolder = "Todos"
                    },
                    onOpenSearch = { showSearch = true },
                    onOpenSettings = { showSettings = true },
                    onExit = onExitGamerMode
                )

                // Main content area
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        activeTab == GamerTab.STREAMING -> {
                            StreamingHubContent(
                                tiles = streamingTiles,
                                isLandscape = isLandscape,
                                accent = accent,
                                onOpenTile = onOpenNexusTile
                            )
                        }
                        loadingApps -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = accent)
                            }
                        }
                        else -> {
                            Column(modifier = Modifier.fillMaxSize()) {
                                if (folders.size > 1) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 16.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        folders.forEach { folder ->
                                            val sel = selectedFolder == folder
                                            Surface(
                                                shape = RoundedCornerShape(18.dp),
                                                color = if (sel) accent else Color.White.copy(alpha = 0.1f),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .clickable { selectedFolder = folder }
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 14.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = folder,
                                                        color = if (sel) Color(0xFF040A16) else Color.White,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (isLandscape) {
                                    LandscapeConsoleCarousel(
                                        items = visibleItems,
                                        recentApps = recentApps,
                                        focusedItem = focusedItem ?: visibleItems.firstOrNull(),
                                        accent = accent,
                                        isGamesEmptyNotice = activeTab == GamerTab.GAMES && gamesList.isEmpty(),
                                        onFocus = { focusedItem = it },
                                        onLaunch = {
                                            if (!GamerModeRepository.launchApp(context, it)) {
                                                Toast.makeText(context, "No se pudo abrir ${it.displayLabel}", Toast.LENGTH_SHORT).show()
                                            } else {
                                                recentKeys = GamerModeRepository.getRecentLaunchedKeys(context)
                                            }
                                        },
                                        onOpenOptions = { optionsItem = it }
                                    )
                                } else {
                                    PortraitHandheldGrid(
                                        items = visibleItems,
                                        accent = accent,
                                        isGamesEmptyNotice = activeTab == GamerTab.GAMES && gamesList.isEmpty(),
                                        onFocus = { focusedItem = it },
                                        onLaunch = {
                                            if (!GamerModeRepository.launchApp(context, it)) {
                                                Toast.makeText(context, "No se pudo abrir ${it.displayLabel}", Toast.LENGTH_SHORT).show()
                                            } else {
                                                recentKeys = GamerModeRepository.getRecentLaunchedKeys(context)
                                            }
                                        },
                                        onOpenOptions = { optionsItem = it }
                                    )
                                }
                            }
                        }
                    }
                }

                GamerBottomHintBar(
                    isCompact = !isLandscape,
                    accent = accent,
                    onOpenSettings = { showSettings = true },
                    onOpenSearch = { showSearch = true },
                    onOpenOptions = { optionsItem = focusedItem ?: visibleItems.firstOrNull() },
                    onExit = onExitGamerMode
                )
            }
        }

        // Overlays
        GamerSearchOverlay(
            visible = showSearch,
            accent = accent,
            allApps = allApps,
            recentSearches = recentSearches,
            onClose = { showSearch = false },
            onLaunchApp = {
                GamerModeRepository.launchApp(context, it)
                recentKeys = GamerModeRepository.getRecentLaunchedKeys(context)
                showSearch = false
            },
            onWebSearch = { q ->
                GamerModeRepository.addRecentSearch(context, q)
                recentSearches = GamerModeRepository.getRecentSearches(context)
                showSearch = false
                onWebSearch(q)
            }
        )

        GamerOptionsDrawer(
            item = optionsItem,
            accent = accent,
            onClose = { optionsItem = null },
            onLaunch = {
                GamerModeRepository.launchApp(context, it)
                recentKeys = GamerModeRepository.getRecentLaunchedKeys(context)
            },
            onToggleGame = {
                GamerModeRepository.togglePinnedGame(context, it.key, !it.isGame)
                reloadNonce += 1
            },
            onSetFolder = { item, folder ->
                GamerModeRepository.setFolder(context, item.key, folder)
                reloadNonce += 1
            },
            onRename = { item, label ->
                GamerModeRepository.setCustomLabel(context, item.key, label)
                reloadNonce += 1
            },
            onReset = {
                GamerModeRepository.resetCustomization(context, it.key)
                reloadNonce += 1
            },
            onAppInfo = { GamerModeRepository.openAppInfo(context, it.packageName) },
            onUninstall = { GamerModeRepository.requestUninstall(context, it.packageName) }
        )

        GamerSettingsDrawer(
            visible = showSettings,
            theme = theme,
            isDefaultHome = isDefaultHome,
            accent = accent,
            onSelectTheme = {
                theme = it
                GamerModeRepository.setTheme(context, it)
            },
            onRequestSetDefaultHome = onRequestSetDefaultLauncher,
            onExitToNexus = onExitGamerMode,
            onClose = { showSettings = false }
        )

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
private fun GamerTopBar(
    activeTab: GamerTab,
    accent: Color,
    clockText: String,
    batteryPct: Int,
    isCompact: Boolean,
    onSelectTab: (GamerTab) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onExit: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(
            onClick = onOpenSearch,
            modifier = Modifier
                .background(Color.White.copy(alpha = 0.12f), CircleShape)
                .testTag("gamer_search_btn")
        ) {
            Icon(Icons.Filled.Search, contentDescription = "Buscar", tint = Color.White)
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopTabPill(Icons.Filled.Tv, "Streaming", activeTab == GamerTab.STREAMING, accent, isCompact) {
                onSelectTab(GamerTab.STREAMING)
            }
            TopTabPill(Icons.Filled.SportsEsports, "Juegos", activeTab == GamerTab.GAMES, accent, isCompact) {
                onSelectTab(GamerTab.GAMES)
            }
            TopTabPill(Icons.Filled.Apps, "Apps", activeTab == GamerTab.APPS, accent, isCompact) {
                onSelectTab(GamerTab.APPS)
            }
        }

        if (!isCompact && (clockText.isNotEmpty() || batteryPct >= 0)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(end = 4.dp)
            ) {
                if (clockText.isNotEmpty()) {
                    Text(clockText, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
                if (batteryPct >= 0) {
                    Icon(Icons.Filled.BatteryFull, contentDescription = "Batería", tint = accent, modifier = Modifier.size(16.dp))
                    Text("$batteryPct%", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .background(Color.White.copy(alpha = 0.12f), CircleShape)
                .testTag("gamer_settings_btn")
        ) {
            Icon(Icons.Filled.Settings, contentDescription = "Ajustes", tint = Color.White)
        }
        IconButton(
            onClick = onExit,
            modifier = Modifier
                .background(Color(0x33FBBF24), CircleShape)
                .testTag("gamer_exit_btn")
        ) {
            Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Volver a Nexus OS", tint = Color(0xFFFBBF24))
        }
    }
}

@Composable
private fun TopTabPill(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    accent: Color,
    isCompact: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (selected) Color.White else Color.White.copy(alpha = 0.10f),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .nexusHoverFocusCard(shape = RoundedCornerShape(24.dp), focusedScale = 1.04f, focusedElevation = 6.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (isCompact) 12.dp else 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color(0xFF060B18) else Color.White,
                modifier = Modifier.size(18.dp)
            )
            if (!isCompact || selected) {
                Text(
                    text = label,
                    color = if (selected) Color(0xFF060B18) else Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LandscapeConsoleCarousel(
    items: List<GamerAppItem>,
    recentApps: List<GamerAppItem>,
    focusedItem: GamerAppItem?,
    accent: Color,
    isGamesEmptyNotice: Boolean,
    onFocus: (GamerAppItem) -> Unit,
    onLaunch: (GamerAppItem) -> Unit,
    onOpenOptions: (GamerAppItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Hero spotlight for currently focused game/app
        if (focusedItem != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = focusedItem.displayLabel,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(if (focusedItem.isGame) "Juego" else "Aplicación")
                            if (focusedItem.folderName.isNotBlank()) append(" · ${focusedItem.folderName}")
                            if (isGamesEmptyNotice) append(" · Mantén pulsado para fijar juegos")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = accent
                    )
                }
                Button(
                    onClick = { onLaunch(focusedItem) },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Iniciar", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { onOpenOptions(focusedItem) },
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Opciones", tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Opciones", color = Color.White)
                }
            }
        }

        // Main horizontal console tile strip
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(items, key = { it.key }) { item ->
                val isSelected = focusedItem?.key == item.key
                ConsoleAppTile(
                    item = item,
                    accent = accent,
                    selected = isSelected,
                    modifier = Modifier
                        .width(if (isSelected) 152.dp else 132.dp)
                        .height(if (isSelected) 152.dp else 132.dp)
                        .onFocusChanged { if (it.isFocused) onFocus(item) }
                        .focusable()
                        .combinedClickable(
                            onClick = {
                                if (isSelected) onLaunch(item) else onFocus(item)
                            },
                            onLongClick = { onOpenOptions(item) }
                        )
                )
            }
        }

        // Quick Recents strip (if any launched from Modo Gamer)
        if (recentApps.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                Text("Recientes", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recentApps, key = { "rec_${it.key}" }) { rec ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .nexusHoverFocusCard(shape = RoundedCornerShape(12.dp))
                                .clickable { onLaunch(rec) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val bmp = rec.icon
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = rec.displayLabel,
                                        modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
                                    )
                                }
                                Text(rec.displayLabel, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                    }
                }
            }
        } else {
            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PortraitHandheldGrid(
    items: List<GamerAppItem>,
    accent: Color,
    isGamesEmptyNotice: Boolean,
    onFocus: (GamerAppItem) -> Unit,
    onLaunch: (GamerAppItem) -> Unit,
    onOpenOptions: (GamerAppItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (isGamesEmptyNotice) {
            Text(
                text = "Mostrando todas tus apps · Mantén pulsado cualquier icono para fijarlo en Juegos",
                color = accent,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(items, key = { it.key }) { item ->
                ConsoleAppTile(
                    item = item,
                    accent = accent,
                    selected = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.95f)
                        .onFocusChanged { if (it.isFocused) onFocus(item) }
                        .focusable()
                        .combinedClickable(
                            onClick = { onLaunch(item) },
                            onLongClick = { onOpenOptions(item) }
                        )
                )
            }
        }
    }
}

@Composable
private fun ConsoleAppTile(
    item: GamerAppItem,
    accent: Color,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) Color(0xFF1A2A56) else Color(0xCC0F172E),
        border = BorderStroke(
            width = if (selected) 2.5.dp else 1.dp,
            color = if (selected) accent else Color.White.copy(alpha = 0.14f)
        ),
        modifier = modifier.nexusHoverFocusCard(
            shape = RoundedCornerShape(18.dp),
            focusedScale = 1.07f,
            focusedElevation = 10.dp,
            focusColor = accent
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            val bmp = item.icon
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.displayLabel,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .weight(1f)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.SportsEsports,
                    contentDescription = item.displayLabel,
                    tint = accent,
                    modifier = Modifier.size(44.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = item.displayLabel,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StreamingHubContent(
    tiles: List<NexusQuickTile>,
    isLandscape: Boolean,
    accent: Color,
    onOpenTile: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Streaming · Nexus OS",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (isLandscape) 3 else 2),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(tiles, key = { it.id }) { tile ->
                val c = Color(tile.accentHex)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xCC0E162B),
                    border = BorderStroke(1.dp, c.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 108.dp)
                        .nexusHoverFocusCard(shape = RoundedCornerShape(18.dp), focusColor = c)
                        .clickable { onOpenTile(tile.kind) }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.linearGradient(listOf(c.copy(alpha = 0.28f), Color.Transparent)))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = tile.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = tile.subtitle,
                            color = Color(0xFFE2E8F0),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}
