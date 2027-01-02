package me.champdev.weblock

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun NexusLauncherWallsScreen(
    visible: Boolean,
    config: LauncherConfig,
    accent: Color,
    initialHorizontal: Boolean = false,
    onClose: () -> Unit,
    onConfigUpdated: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember(visible) { mutableIntStateOf(if (initialHorizontal) 1 else 0) }
    var only4K by remember { mutableStateOf(true) }
    var horizontalMode by remember(visible, initialHorizontal) { mutableStateOf(initialHorizontal) }
    var selectedCatIdx by remember { mutableIntStateOf(0) }
    var downloadingId by remember { mutableStateOf<String?>(null) }
    var loadingList by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var currentPage by remember { mutableIntStateOf(1) }
    val items = remember { mutableStateListOf<OnlineWallpaperItem>() }
    val gridState = rememberLazyGridState()

    val pickLauncherImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = copyPickedMediaToInternal(ctx, uri, "launcher_img", ".jpg")
                res.onSuccess { f ->
                    val autoHex = if (config.autoAccentFromWall) NexusLauncherWallsRepo.extractDominantAccent(f.absolutePath) else null
                    NexusLauncherConfigStore.update(ctx) {
                        it.copy(
                            bgMode = LauncherBgMode.IMAGE,
                            bgMediaUri = f.absolutePath,
                            accentHex = autoHex ?: it.accentHex
                        )
                    }
                    onConfigUpdated()
                    Toast.makeText(ctx, "Fondo de imagen aplicado al Launcher", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(ctx, "Error: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val pickLauncherVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = copyPickedMediaToInternal(ctx, uri, "launcher_vid", ".mp4")
                res.onSuccess { f ->
                    NexusLauncherConfigStore.update(ctx) {
                        it.copy(bgMode = LauncherBgMode.VIDEO, bgMediaUri = f.absolutePath)
                    }
                    onConfigUpdated()
                    Toast.makeText(ctx, "Fondo de video aplicado al Launcher", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(ctx, "Error: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val pickConsoleImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = copyPickedMediaToInternal(ctx, uri, "console_img", ".jpg")
                res.onSuccess { f ->
                    NexusLauncherConfigStore.update(ctx) {
                        it.copy(consoleBgMode = LauncherBgMode.IMAGE, consoleBgMediaUri = f.absolutePath)
                    }
                    onConfigUpdated()
                    Toast.makeText(ctx, "Fondo horizontal aplicado a Modo Gamer PS5", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val pickConsoleVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = copyPickedMediaToInternal(ctx, uri, "console_vid", ".mp4")
                res.onSuccess { f ->
                    NexusLauncherConfigStore.update(ctx) {
                        it.copy(consoleBgMode = LauncherBgMode.VIDEO, consoleBgMediaUri = f.absolutePath)
                    }
                    onConfigUpdated()
                    Toast.makeText(ctx, "Video horizontal aplicado a Modo Gamer PS5", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    suspend fun loadPage(page: Int, reset: Boolean) {
        if (loadingList) return
        loadingList = true
        loadError = null
        val q = NexusLauncherWallsRepo.CATEGORIES.getOrNull(selectedCatIdx)?.second.orEmpty()
        val res = NexusLauncherWallsRepo.fetchPage(page, q, only4K, horizontalMode)
        res.onSuccess { list ->
            if (reset) items.clear()
            val existingIds = items.map { it.id }.toHashSet()
            items.addAll(list.filter { existingIds.add(it.id) })
            currentPage = page
        }.onFailure {
            loadError = it.message ?: "Error al cargar fondos online"
        }
        loadingList = false
    }

    LaunchedEffect(visible, activeTab, selectedCatIdx, only4K, horizontalMode) {
        if (visible && activeTab == 1) {
            loadPage(1, reset = true)
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            items.isNotEmpty() && lastVisible >= items.size - 4 && !loadingList
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && activeTab == 1) {
            loadPage(currentPage + 1, reset = false)
        }
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF5050914))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Fondos 4K, Videos y Temas",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Galería interminable HD/4K · Temas completos · Fondos en video",
                            style = MaterialTheme.typography.bodySmall,
                            color = accent
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.testTag("walls_close_btn")) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar galería", tint = Color.White)
                    }
                }

                // Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WallTabChip("Temas completos", activeTab == 0, accent) { activeTab = 0 }
                    WallTabChip("Online 4K / Full HD", activeTab == 1, accent) { activeTab = 1 }
                    WallTabChip("Mi galería / Video", activeTab == 2, accent) { activeTab = 2 }
                }

                Spacer(Modifier.height(10.dp))

                when (activeTab) {
                    0 -> ThemesTabContent(
                        config = config,
                        accent = accent,
                        onApplyTheme = { theme ->
                            NexusLauncherConfigStore.applyTheme(ctx, theme)
                            onConfigUpdated()
                            Toast.makeText(ctx, "Tema «${theme.name}» aplicado", Toast.LENGTH_SHORT).show()
                        },
                        onExploreOnlineForTheme = {
                            activeTab = 1
                        }
                    )
                    1 -> {
                        // Online filter strip
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterPill(
                                text = if (only4K) "4K UHD ✓" else "Full HD",
                                selected = only4K,
                                accent = accent
                            ) { only4K = !only4K }
                            FilterPill(
                                text = if (horizontalMode) "Horizontal (PS5)" else "Vertical (Móvil)",
                                selected = horizontalMode,
                                accent = accent
                            ) { horizontalMode = !horizontalMode }
                            NexusLauncherWallsRepo.CATEGORIES.forEachIndexed { idx, (label, _) ->
                                FilterPill(
                                    text = label,
                                    selected = selectedCatIdx == idx,
                                    accent = accent
                                ) { selectedCatIdx = idx }
                            }
                        }

                        if (loadError != null && items.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(loadError.orEmpty(), color = Color(0xFFFCA5A5))
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = { scope.launch { loadPage(1, true) } },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Reintentar")
                                }
                            }
                        } else {
                            LazyVerticalGrid(
                                state = gridState,
                                columns = GridCells.Adaptive(minSize = if (horizontalMode) 220.dp else 150.dp),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                itemsIndexed(items, key = { _, it -> it.id }) { _, wall ->
                                    OnlineWallpaperCard(
                                        item = wall,
                                        accent = accent,
                                        isBusy = downloadingId == wall.id,
                                        onApplyLauncher = {
                                            scope.launch {
                                                downloadingId = wall.id
                                                val res = NexusLauncherWallsRepo.downloadToLocalFile(ctx, wall)
                                                res.onSuccess { f ->
                                                    val autoHex = if (config.autoAccentFromWall) {
                                                        NexusLauncherWallsRepo.extractDominantAccent(f.absolutePath)
                                                    } else null
                                                    NexusLauncherConfigStore.update(ctx) {
                                                        it.copy(
                                                            bgMode = LauncherBgMode.IMAGE,
                                                            bgMediaUri = f.absolutePath,
                                                            accentHex = autoHex ?: it.accentHex
                                                        )
                                                    }
                                                    onConfigUpdated()
                                                    Toast.makeText(ctx, "Aplicado al Launcher", Toast.LENGTH_SHORT).show()
                                                }.onFailure {
                                                    Toast.makeText(ctx, "Error: ${it.message}", Toast.LENGTH_SHORT).show()
                                                }
                                                downloadingId = null
                                            }
                                        },
                                        onApplyConsole = {
                                            scope.launch {
                                                downloadingId = wall.id
                                                val res = NexusLauncherWallsRepo.downloadToLocalFile(ctx, wall)
                                                res.onSuccess { f ->
                                                    NexusLauncherConfigStore.update(ctx) {
                                                        it.copy(
                                                            consoleBgMode = LauncherBgMode.IMAGE,
                                                            consoleBgMediaUri = f.absolutePath
                                                        )
                                                    }
                                                    onConfigUpdated()
                                                    Toast.makeText(ctx, "Aplicado a Modo Gamer PS5", Toast.LENGTH_SHORT).show()
                                                }.onFailure {
                                                    Toast.makeText(ctx, "Error: ${it.message}", Toast.LENGTH_SHORT).show()
                                                }
                                                downloadingId = null
                                            }
                                        },
                                        onApplySystem = {
                                            scope.launch {
                                                downloadingId = wall.id
                                                val res = NexusLauncherWallsRepo.downloadToLocalFile(ctx, wall)
                                                res.onSuccess { f ->
                                                    val sysRes = NexusLauncherWallsRepo.applyAsSystemWallpaper(ctx, f)
                                                    if (sysRes.isSuccess) {
                                                        Toast.makeText(ctx, "Fondo del sistema actualizado", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(ctx, "No se pudo aplicar al sistema", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                                downloadingId = null
                                            }
                                        }
                                    )
                                }
                                if (loadingList) {
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(20.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(color = accent)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    2 -> LocalMediaTabContent(
                        config = config,
                        accent = accent,
                        onPickLauncherImg = {
                            pickLauncherImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        onPickLauncherVid = {
                            pickLauncherVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        },
                        onPickConsoleImg = {
                            pickConsoleImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        onPickConsoleVid = {
                            pickConsoleVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        },
                        onToggleLauncherAudio = { enabled ->
                            NexusLauncherConfigStore.update(ctx) { it.copy(bgVideoAudio = enabled) }
                            onConfigUpdated()
                        },
                        onToggleConsoleAudio = { enabled ->
                            NexusLauncherConfigStore.update(ctx) { it.copy(consoleBgVideoAudio = enabled) }
                            onConfigUpdated()
                        },
                        onSelectAnimatedBg = { mode ->
                            NexusLauncherConfigStore.update(ctx) { it.copy(bgMode = mode) }
                            onConfigUpdated()
                        },
                        onSelectConsoleAnimatedBg = { mode ->
                            NexusLauncherConfigStore.update(ctx) { it.copy(consoleBgMode = mode) }
                            onConfigUpdated()
                        },
                        onToggleParallax = { enabled ->
                            NexusLauncherConfigStore.update(ctx) { it.copy(parallaxEnabled = enabled) }
                            onConfigUpdated()
                        },
                        onDimChange = { alpha ->
                            NexusLauncherConfigStore.update(ctx) { it.copy(dimOverlayAlpha = alpha) }
                            onConfigUpdated()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun WallTabChip(title: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (selected) accent else Color.White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, if (selected) accent else Color.White.copy(alpha = 0.14f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .nexusHoverFocusCard(shape = RoundedCornerShape(22.dp), focusedScale = 1.03f)
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
            Text(
                text = title,
                color = if (selected) Color(0xFF040A16) else Color.White,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun FilterPill(text: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f),
        border = BorderStroke(1.dp, if (selected) accent else Color.White.copy(alpha = 0.12f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .nexusHoverFocusCard(shape = RoundedCornerShape(16.dp), focusedScale = 1.03f)
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(
                text = text,
                color = if (selected) accent else Color(0xFFE2E8F0),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
        }
    }
}

@Composable
private fun ThemesTabContent(
    config: LauncherConfig,
    accent: Color,
    onApplyTheme: (LauncherFullTheme) -> Unit,
    onExploreOnlineForTheme: () -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(NexusLauncherConfigStore.BUILT_IN_THEMES, key = { it.id }) { theme ->
            val selected = config.activeThemeId == theme.id
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF0D1528),
                border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Color(theme.accentHex) else Color.White.copy(alpha = 0.12f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .nexusHoverFocusCard(shape = RoundedCornerShape(20.dp), focusedScale = 1.02f)
                    .clickable { onApplyTheme(theme) }
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 78.dp, height = 68.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Brush.linearGradient(theme.previewColors.map { Color(it) })),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (selected) Icons.Filled.Check else Icons.Filled.Palette,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = theme.name,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = theme.subtitle,
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "Forma: ${theme.iconShape.label} · Fuente: ${theme.fontStyle.label}",
                            color = Color(theme.accentHex),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (selected) Color(theme.accentHex) else Color.White.copy(alpha = 0.1f),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = if (selected) "Activo" else "Aplicar",
                                tint = if (selected) Color(0xFF040A16) else Color.White.copy(alpha = 0.6f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = onExploreOnlineForTheme,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
            ) {
                Icon(Icons.Filled.Wallpaper, contentDescription = null, tint = accent)
                Spacer(Modifier.width(8.dp))
                Text("Explorar galería interminable 4K Online", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun OnlineWallpaperCard(
    item: OnlineWallpaperItem,
    accent: Color,
    isBusy: Boolean,
    onApplyLauncher: () -> Unit,
    onApplyConsole: () -> Unit,
    onApplySystem: () -> Unit
) {
    var thumb by remember(item.thumbUrl) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.thumbUrl) {
        thumb = NexusLauncherWallsRepo.loadThumbnail(item.thumbUrl)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF0F1830),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        modifier = Modifier
            .fillMaxWidth()
            .nexusHoverFocusCard(shape = RoundedCornerShape(16.dp), focusedScale = 1.03f)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (item.isLandscape) 16f / 9f else 9f / 14f)
                    .background(Color(0xFF070C1A))
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), color = accent, strokeWidth = 2.dp)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (item.is4K) accent else Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = if (item.is4K) "4K" else "FHD",
                        color = if (item.is4K) Color(0xFF040A16) else Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (isBusy) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = accent)
                    }
                }
            }
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = item.resolution,
                    color = accent,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = onApplyLauncher,
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Launcher", maxLines = 1, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    IconButton(
                        onClick = onApplyConsole,
                        enabled = !isBusy,
                        modifier = Modifier
                            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                    ) {
                        Icon(Icons.Filled.SportsEsports, contentDescription = "Usar en Modo Gamer PS5", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = onApplySystem,
                        enabled = !isBusy,
                        modifier = Modifier
                            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                    ) {
                        Icon(Icons.Filled.Wallpaper, contentDescription = "Aplicar al sistema", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalMediaTabContent(
    config: LauncherConfig,
    accent: Color,
    onPickLauncherImg: () -> Unit,
    onPickLauncherVid: () -> Unit,
    onPickConsoleImg: () -> Unit,
    onPickConsoleVid: () -> Unit,
    onToggleLauncherAudio: (Boolean) -> Unit,
    onToggleConsoleAudio: (Boolean) -> Unit,
    onSelectAnimatedBg: (LauncherBgMode) -> Unit,
    onSelectConsoleAnimatedBg: (LauncherBgMode) -> Unit,
    onToggleParallax: (Boolean) -> Unit,
    onDimChange: (Float) -> Unit
) {
    val animatedModes = listOf(
        LauncherBgMode.PS_WAVE,
        LauncherBgMode.MATRIX,
        LauncherBgMode.RADAR,
        LauncherBgMode.STARSHIP,
        LauncherBgMode.OBSIDIAN,
        LauncherBgMode.SUNSET,
        LauncherBgMode.OLED_BLACK
    )
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF0E172E), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Fondo del Launcher (Foto o Video)", color = accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onPickLauncherImg,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16))
                        ) {
                            Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Elegir Foto", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onPickLauncherVid,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                        ) {
                            Icon(Icons.Filled.VideoLibrary, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Elegir Video", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                if (config.bgVideoAudio) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = null,
                                tint = if (config.bgVideoAudio) accent else Color(0xFF94A3B8)
                            )
                            Text("Audio en fondo de video (Launcher)", color = Color.White)
                        }
                        Switch(
                            checked = config.bgVideoAudio,
                            onCheckedChange = onToggleLauncherAudio,
                            colors = SwitchDefaults.colors(checkedTrackColor = accent)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Efecto Parallax al deslizar páginas", color = Color.White)
                        Switch(
                            checked = config.parallaxEnabled,
                            onCheckedChange = onToggleParallax,
                            colors = SwitchDefaults.colors(checkedTrackColor = accent)
                        )
                    }
                    Text("Oscurecer fondo para legibilidad: ${(config.dimOverlayAlpha * 100).toInt()}%", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = config.dimOverlayAlpha,
                        onValueChange = onDimChange,
                        valueRange = 0f..0.75f,
                        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent)
                    )
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF0E172E), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Fondo de Modo Gamer (PS5 Horizontal)", color = accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onPickConsoleImg,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16))
                        ) {
                            Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Foto Horizontal", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onPickConsoleVid,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                        ) {
                            Icon(Icons.Filled.VideoLibrary, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Video Horizontal", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                if (config.consoleBgVideoAudio) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = null,
                                tint = if (config.consoleBgVideoAudio) accent else Color(0xFF94A3B8)
                            )
                            Text("Audio en fondo de video (PS5)", color = Color.White)
                        }
                        Switch(
                            checked = config.consoleBgVideoAudio,
                            onCheckedChange = onToggleConsoleAudio,
                            colors = SwitchDefaults.colors(checkedTrackColor = accent)
                        )
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF0E172E), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Fondos animados Sci-Fi / Consola (Launcher)", color = accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        animatedModes.forEach { mode ->
                            FilterPill(mode.label, config.bgMode == mode, accent) { onSelectAnimatedBg(mode) }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("Fondos animados Sci-Fi / Consola (Modo Gamer PS5)", color = accent, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        animatedModes.forEach { mode ->
                            FilterPill(mode.label, config.consoleBgMode == mode, accent) { onSelectConsoleAnimatedBg(mode) }
                        }
                    }
                }
            }
        }
    }
}
