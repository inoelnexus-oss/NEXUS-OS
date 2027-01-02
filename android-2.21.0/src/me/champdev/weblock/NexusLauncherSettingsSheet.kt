package me.champdev.weblock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun NexusLauncherSettingsSheet(
    visible: Boolean,
    config: LauncherConfig,
    iconPacks: List<IconPackInfo>,
    isDefaultHome: Boolean,
    accent: Color,
    onUpdate: ((LauncherConfig) -> LauncherConfig) -> Unit,
    onOpenWalls: () -> Unit,
    onOpenConsole: () -> Unit,
    onOpenVault: () -> Unit,
    onRequestSetDefaultHome: () -> Unit,
    onExitToNexus: () -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    var section by remember(visible) { mutableIntStateOf(0) }
    val sections = listOf("Cuadrícula", "Iconos", "Cajón/Dock", "Carpetas", "Gestos", "Sistema")

    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF5060A16))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ajustes · Nexus Launcher",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Móvil táctil · Android TV / Control remoto",
                            style = MaterialTheme.typography.bodySmall,
                            color = accent
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.testTag("launcher_settings_close")) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar ajustes", tint = Color.White)
                    }
                }

                // Quick shortcuts row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QuickActionPill(Icons.Filled.Wallpaper, "Fondos 4K / Video", accent, onOpenWalls)
                    QuickActionPill(Icons.Filled.SportsEsports, "Modo Gamer PS5", accent, onOpenConsole)
                    QuickActionPill(Icons.Filled.Lock, "Bóveda Oculta", accent, onOpenVault)
                }

                Spacer(Modifier.height(10.dp))

                // Category tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sections.forEachIndexed { idx, title ->
                        val sel = section == idx
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (sel) accent else Color.White.copy(alpha = 0.08f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .nexusHoverFocusCard(shape = RoundedCornerShape(18.dp), focusedScale = 1.03f)
                                .clickable { section = idx }
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    title,
                                    color = if (sel) Color(0xFF040A16) else Color.White,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }

                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    when (section) {
                        0 -> {
                            item {
                                SettingCard("Cuadrícula y Espaciado", accent) {
                                    SliderRow("Columnas", config.gridCols.toFloat(), 3f..7f, "${config.gridCols}", accent) { v ->
                                        onUpdate { it.copy(gridCols = v.toInt()) }
                                    }
                                    SliderRow("Filas", config.gridRows.toFloat(), 4f..8f, "${config.gridRows}", accent) { v ->
                                        onUpdate { it.copy(gridRows = v.toInt()) }
                                    }
                                    SliderRow("Tamaño de iconos", config.iconScale, 0.7f..1.4f, "${(config.iconScale * 100).toInt()}%", accent) { v ->
                                        onUpdate { it.copy(iconScale = v) }
                                    }
                                    SliderRow("Tamaño de texto", config.labelScale, 0.7f..1.4f, "${(config.labelScale * 100).toInt()}%", accent) { v ->
                                        onUpdate { it.copy(labelScale = v) }
                                    }
                                    SliderRow("Márgenes laterales", config.marginDp.toFloat(), 6f..30f, "${config.marginDp} dp", accent) { v ->
                                        onUpdate { it.copy(marginDp = v.toInt()) }
                                    }
                                    SliderRow("Separación entre iconos", config.itemSpacingDp.toFloat(), 2f..22f, "${config.itemSpacingDp} dp", accent) { v ->
                                        onUpdate { it.copy(itemSpacingDp = v.toInt()) }
                                    }
                                    ToggleRow("Mostrar nombres bajo iconos", config.showLabels, accent) { c -> onUpdate { it.copy(showLabels = c) } }
                                    ToggleRow("Bloquear escritorio (evitar cambios)", config.layoutLocked, accent) { c -> onUpdate { it.copy(layoutLocked = c) } }
                                }
                            }
                            item {
                                SettingCard("Paleta y Tipografía", accent) {
                                    val palette = listOf(0xFF38BDF8L, 0xFF10B981L, 0xFFA855F7L, 0xFFFF8A3DL, 0xFFEF4444L, 0xFFFACC15L, 0xFFE2E8F0L)
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                        palette.forEach { hex ->
                                            Surface(
                                                shape = CircleShape,
                                                color = Color(hex),
                                                border = BorderStroke(if (config.accentHex == hex) 3.dp else 1.dp, Color.White),
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .clickable { onUpdate { it.copy(accentHex = hex) } }
                                            ) {}
                                        }
                                    }
                                    ToggleRow("Extraer color automáticamente del fondo", config.autoAccentFromWall, accent) { c ->
                                        onUpdate { it.copy(autoAccentFromWall = c) }
                                    }
                                    ChipChoiceRow("Tipografía", LauncherFontStyle.entries.map { it.label }, LauncherFontStyle.entries.indexOf(config.fontStyle), accent) { i ->
                                        onUpdate { it.copy(fontStyle = LauncherFontStyle.entries[i]) }
                                    }
                                    ToggleRow("Modo oscuro", config.darkMode, accent) { c -> onUpdate { it.copy(darkMode = c) } }
                                }
                            }
                        }
                        1 -> {
                            item {
                                SettingCard("Forma y Estilo de Iconos", accent) {
                                    ChipChoiceRow("Forma", LauncherIconShape.entries.map { it.label }, LauncherIconShape.entries.indexOf(config.iconShape), accent) { i ->
                                        onUpdate { it.copy(iconShape = LauncherIconShape.entries[i]) }
                                    }
                                    ToggleRow("Normalizar tamaño de iconos", config.normalizeIcons, accent) { c -> onUpdate { it.copy(normalizeIcons = c) } }
                                    Text("Paquetes de iconos instalados (ADW / Nova)", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelMedium)
                                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SmallChoiceChip("Sistema", config.iconPackPkg.isBlank(), accent) { onUpdate { it.copy(iconPackPkg = "") } }
                                        iconPacks.forEach { pack ->
                                            SmallChoiceChip(pack.label, config.iconPackPkg == pack.packageName, accent) {
                                                onUpdate { it.copy(iconPackPkg = pack.packageName) }
                                            }
                                        }
                                    }
                                    if (iconPacks.isEmpty()) {
                                        Text(
                                            "No se detectaron paquetes externos. Puedes instalar cualquier Icon Pack de Nova/ADW o cambiar el icono de cada app pulsándola prolongadamente.",
                                            color = Color(0xFF94A3B8),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                            item {
                                SettingCard("Insignias de notificación", accent) {
                                    ChipChoiceRow("Estilo", LauncherBadgeStyle.entries.map { it.label }, LauncherBadgeStyle.entries.indexOf(config.badgeStyle), accent) { i ->
                                        onUpdate { it.copy(badgeStyle = LauncherBadgeStyle.entries[i]) }
                                    }
                                    SliderRow("Tamaño insignia", config.badgeSizeDp.toFloat(), 12f..24f, "${config.badgeSizeDp} dp", accent) { v ->
                                        onUpdate { it.copy(badgeSizeDp = v.toInt()) }
                                    }
                                    Text(
                                        "Nota: sin el permiso especial de escucha de notificaciones (política de Play Store), las insignias muestran avisos internos de Nexus OS.",
                                        color = Color(0xFF94A3B8),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                        2 -> {
                            item {
                                SettingCard("Cajón de Aplicaciones", accent) {
                                    ChipChoiceRow("Vista", LauncherDrawerStyle.entries.map { it.label }, LauncherDrawerStyle.entries.indexOf(config.drawerStyle), accent) { i ->
                                        onUpdate { it.copy(drawerStyle = LauncherDrawerStyle.entries[i]) }
                                    }
                                    ChipChoiceRow("Orden", LauncherSortMode.entries.map { it.label }, LauncherSortMode.entries.indexOf(config.drawerSort), accent) { i ->
                                        onUpdate { it.copy(drawerSort = LauncherSortMode.entries[i]) }
                                    }
                                    ToggleRow("Mostrar barra de búsqueda", config.drawerShowSearch, accent) { c -> onUpdate { it.copy(drawerShowSearch = c) } }
                                }
                            }
                            item {
                                SettingCard("Dock (Barra Inferior)", accent) {
                                    SliderRow("Iconos por página", config.dockIconCount.toFloat(), 3f..6f, "${config.dockIconCount}", accent) { v ->
                                        onUpdate { it.copy(dockIconCount = v.toInt()) }
                                    }
                                    SliderRow("Páginas del dock", config.dockPages.toFloat(), 1f..5f, "${config.dockPages}", accent) { v ->
                                        onUpdate { it.copy(dockPages = v.toInt()) }
                                    }
                                    SliderRow("Opacidad del dock", config.dockOpacity, 0.2f..1f, "${(config.dockOpacity * 100).toInt()}%", accent) { v ->
                                        onUpdate { it.copy(dockOpacity = v) }
                                    }
                                    SliderRow("Esquinas redondeadas", config.dockCornerRadiusDp.toFloat(), 0f..36f, "${config.dockCornerRadiusDp} dp", accent) { v ->
                                        onUpdate { it.copy(dockCornerRadiusDp = v.toInt()) }
                                    }
                                    SliderRow("Espaciado en dock", config.dockSpacingDp.toFloat(), 2f..20f, "${config.dockSpacingDp} dp", accent) { v ->
                                        onUpdate { it.copy(dockSpacingDp = v.toInt()) }
                                    }
                                    ToggleRow("Mostrar etiquetas en dock", config.dockShowLabels, accent) { c -> onUpdate { it.copy(dockShowLabels = c) } }
                                    ToggleRow("Permitir widgets superpuestos en dock", config.dockOverlayWidgets, accent) { c -> onUpdate { it.copy(dockOverlayWidgets = c) } }
                                }
                            }
                        }
                        3 -> {
                            item {
                                SettingCard("Carpetas Inteligentes", accent) {
                                    SliderRow("Columnas dentro de carpeta", config.folderCols.toFloat(), 2f..4f, "${config.folderCols}", accent) { v ->
                                        onUpdate { it.copy(folderCols = v.toInt()) }
                                    }
                                    SliderRow("Opacidad del fondo", config.folderOpacity, 0.4f..1f, "${(config.folderOpacity * 100).toInt()}%", accent) { v ->
                                        onUpdate { it.copy(folderOpacity = v) }
                                    }
                                    ToggleRow("Carpetas inteligentes (1 toque = 1ª app)", config.smartFoldersEnabled, accent) { c ->
                                        onUpdate { it.copy(smartFoldersEnabled = c) }
                                    }
                                }
                            }
                            item {
                                SettingCard("Widgets y Páginas (hasta 9)", accent) {
                                    SliderRow("Páginas de widgets", config.widgetPageCount.toFloat(), 1f..9f, "${config.widgetPageCount}", accent) { v ->
                                        onUpdate { it.copy(widgetPageCount = v.toInt()) }
                                    }
                                    ToggleRow("Rotar pilas de widgets automáticamente", config.autoRotateStacks, accent) { c ->
                                        onUpdate { it.copy(autoRotateStacks = c) }
                                    }
                                }
                            }
                        }
                        4 -> {
                            item {
                                SettingCard("Animaciones", accent) {
                                    ChipChoiceRow("Transición de páginas", LauncherPageTransition.entries.map { it.label }, LauncherPageTransition.entries.indexOf(config.pageTransition), accent) { i ->
                                        onUpdate { it.copy(pageTransition = LauncherPageTransition.entries[i]) }
                                    }
                                    ChipChoiceRow("Abrir aplicaciones", LauncherAppOpenAnim.entries.map { it.label }, LauncherAppOpenAnim.entries.indexOf(config.appOpenAnim), accent) { i ->
                                        onUpdate { it.copy(appOpenAnim = LauncherAppOpenAnim.entries[i]) }
                                    }
                                }
                            }
                            item {
                                SettingCard("Gestos en pantalla", accent) {
                                    GesturePickerRow("Deslizar arriba", config.swipeUpAction, accent) { a -> onUpdate { it.copy(swipeUpAction = a) } }
                                    GesturePickerRow("Deslizar abajo", config.swipeDownAction, accent) { a -> onUpdate { it.copy(swipeDownAction = a) } }
                                    GesturePickerRow("Doble toque", config.doubleTapAction, accent) { a -> onUpdate { it.copy(doubleTapAction = a) } }
                                    GesturePickerRow("Pellizcar hacia dentro", config.pinchInAction, accent) { a -> onUpdate { it.copy(pinchInAction = a) } }
                                    GesturePickerRow("Pellizcar hacia fuera", config.pinchOutAction, accent) { a -> onUpdate { it.copy(pinchOutAction = a) } }
                                    GesturePickerRow("Deslizar con 2 dedos", config.twoFingerSwipeAction, accent) { a -> onUpdate { it.copy(twoFingerSwipeAction = a) } }
                                }
                            }
                        }
                        5 -> {
                            item {
                                SettingCard("Modo Enfoque Anti-Adicción (Yin Yang)", accent) {
                                    ToggleRow("Activar Modo Enfoque", config.focusModeEnabled, accent) { c -> onUpdate { it.copy(focusModeEnabled = c) } }
                                    ToggleRow("Ocultar iconos para evitar distracciones", config.focusHideIcons, accent) { c -> onUpdate { it.copy(focusHideIcons = c) } }
                                    SliderRow("Duración de enfoque", config.focusMinutesLeft.toFloat(), 5f..120f, "${config.focusMinutesLeft} min", accent) { v ->
                                        onUpdate { it.copy(focusMinutesLeft = v.toInt()) }
                                    }
                                }
                            }
                            item {
                                SettingCard("Bóveda Privada (PIN / Huella)", accent) {
                                    ToggleRow("Permitir huella digital", config.vaultUseBiometric, accent) { c -> onUpdate { it.copy(vaultUseBiometric = c) } }
                                    Button(
                                        onClick = onOpenVault,
                                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Filled.Lock, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Abrir Bóveda Oculta", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            item {
                                SettingCard("Copia de seguridad (JSON)", accent) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                val json = NexusLauncherConfigStore.exportBackupJson(ctx)
                                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("NexusLauncherBackup", json))
                                                Toast.makeText(ctx, "Copia JSON copiada al portapapeles", Toast.LENGTH_SHORT).show()
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                        ) {
                                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Exportar", fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                if (clip.isBlank()) {
                                                    Toast.makeText(ctx, "El portapapeles está vacío", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    val res = NexusLauncherConfigStore.importBackupJson(ctx, clip)
                                                    if (res.isSuccess) {
                                                        onUpdate { NexusLauncherConfigStore.get(ctx) }
                                                        Toast.makeText(ctx, "✓ Copia restaurada", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(ctx, "JSON inválido: ${res.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            },
                                            border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                        ) {
                                            Icon(Icons.Filled.Restore, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Restaurar", color = Color.White, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                            item {
                                SettingCard("Sistema", accent) {
                                    OutlinedButton(
                                        onClick = { onRequestSetDefaultHome(); onClose() },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        border = BorderStroke(1.dp, if (isDefaultHome) Color(0xFF34D399) else accent)
                                    ) {
                                        Icon(Icons.Filled.Home, contentDescription = null, tint = if (isDefaultHome) Color(0xFF34D399) else accent)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            if (isDefaultHome) "Cambiar launcher por defecto" else "Poner Nexus Launcher por defecto",
                                            color = Color.White
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = onExitToNexus,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        border = BorderStroke(1.dp, Color(0xFFFBBF24))
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, tint = Color(0xFFFBBF24))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Volver a Nexus OS", color = Color(0xFFFBBF24))
                                    }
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
private fun QuickActionPill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, accent: Color, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SettingCard(title: String, accent: Color, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF0E172E), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String, accent: Color, onChange: (Float) -> Unit) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color.White, style = MaterialTheme.typography.bodySmall)
            Text(valueText, color = accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, accent: Color, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = accent))
    }
}

@Composable
private fun ChipChoiceRow(label: String, options: List<String>, selectedIndex: Int, accent: Color, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelMedium)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { idx, opt ->
                SmallChoiceChip(opt, idx == selectedIndex, accent) { onSelect(idx) }
            }
        }
    }
}

@Composable
private fun SmallChoiceChip(label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent else Color.White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, if (selected) accent else Color.White.copy(alpha = 0.14f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, color = if (selected) Color(0xFF040A16) else Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@Composable
private fun GesturePickerRow(label: String, current: LauncherGestureAction, accent: Color, onSelect: (LauncherGestureAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LauncherGestureAction.entries.forEach { act ->
                SmallChoiceChip(act.label, act == current, accent) { onSelect(act) }
            }
        }
    }
}
