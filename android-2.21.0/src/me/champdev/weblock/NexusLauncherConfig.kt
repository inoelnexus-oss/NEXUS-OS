package me.champdev.weblock

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

enum class LauncherIconShape(val id: String, val label: String) {
    SQUIRCLE("squircle", "Suave"),
    CIRCLE("circle", "Círculo"),
    ROUNDED("rounded", "Redondeado"),
    SQUARE("square", "Cuadrado"),
    HEX("hex", "Hexágono"),
    ORIGINAL("original", "Original")
}

enum class LauncherDrawerStyle(val id: String, val label: String) {
    GRID("grid", "Cuadrícula"),
    VERTICAL_LIST("list", "Lista vertical"),
    PAGED("paged", "Paginado"),
    SECTIONS("sections", "Secciones A-Z")
}

enum class LauncherSortMode(val id: String, val label: String) {
    ALPHA("alpha", "Alfabético"),
    RECENT_INSTALL("install", "Más recientes"),
    MOST_USED("used", "Más usadas")
}

enum class LauncherPageTransition(val id: String, val label: String) {
    SLIDE("slide", "Deslizar"),
    CUBE("cube", "Cubo"),
    HINGE("hinge", "Bisagra"),
    FADE("fade", "Desvanecer"),
    DEPTH("depth", "Profundidad")
}

enum class LauncherAppOpenAnim(val id: String, val label: String) {
    ZOOM("zoom", "Zoom suave"),
    SLIDE_UP("slide_up", "Subir"),
    FADE("fade", "Desvanecer"),
    NONE("none", "Instantáneo")
}

enum class LauncherBgMode(val id: String, val label: String) {
    PS_WAVE("ps_wave", "Olas PS5 Azul"),
    MATRIX("matrix", "Lluvia Matrix"),
    RADAR("radar", "Barrido Radar"),
    STARSHIP("starship", "Consola Espacial"),
    OBSIDIAN("obsidian", "Obsidian Cyber"),
    SUNSET("sunset", "Sunset"),
    OLED_BLACK("oled", "Negro OLED"),
    IMAGE("image", "Imagen / Online"),
    VIDEO("video", "Video en bucle")
}

enum class LauncherFontStyle(val id: String, val label: String) {
    DEFAULT("default", "Moderna"),
    MONO("mono", "Futurista Mono"),
    SERIF("serif", "Editorial"),
    CONDENSED("condensed", "Compacta")
}

enum class LauncherGestureAction(val id: String, val label: String) {
    NONE("none", "Ninguna"),
    OPEN_DRAWER("drawer", "Abrir cajón de apps"),
    OPEN_SEARCH("search", "Buscar apps/web"),
    OPEN_CONSOLE("console", "Modo Gamer PS5"),
    OPEN_VAULT("vault", "Bóveda oculta"),
    TOGGLE_FOCUS("focus", "Activar/Pausar Enfoque"),
    OPEN_SETTINGS("settings", "Ajustes del Launcher"),
    OPEN_WALLS("walls", "Fondos 4K y Temas"),
    EXPAND_NOTIFS("notifs", "Abrir notificaciones")
}

enum class LauncherBadgeStyle(val id: String, val label: String) {
    DOT("dot", "Punto"),
    COUNT("count", "Número"),
    OFF("off", "Oculto")
}

enum class LauncherWidgetKind(val id: String, val label: String) {
    CLOCK("clock", "Reloj Futurista"),
    TELEMETRY("telemetry", "RAM / Batería / Red"),
    RADAR("radar", "Radar Espacial"),
    FOCUS("focus", "Temporizador Enfoque"),
    MEDIA("media", "Accesos Nexus OS"),
    WEATHER_TIP("status", "Estado del Sistema"),
    NOTES("note", "Nota Rápida"),
    CONSOLE_SHORTCUT("console", "Acceso PS5 Gamer")
}

data class LauncherWidgetItem(
    val id: String,
    val kind: LauncherWidgetKind,
    val pageIndex: Int,      // 0..8 (up to 9 widget pages)
    val spanCols: Int = 2,   // 1..4 resizable width
    val spanRows: Int = 1,   // 1..2 resizable height
    val isFloating: Boolean = false,
    val inDock: Boolean = false,
    val stackGroup: String = "" // non-empty = stacked carousel group
)

data class LauncherConfig(
    // Grid & spacing
    val gridCols: Int = 4,
    val gridRows: Int = 5,
    val iconScale: Float = 1.0f,
    val labelScale: Float = 1.0f,
    val showLabels: Boolean = true,
    val marginDp: Int = 14,
    val itemSpacingDp: Int = 10,
    val dockSpacingDp: Int = 8,
    val layoutLocked: Boolean = false,

    // Icons & badges
    val iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    val normalizeIcons: Boolean = true,
    val iconPackPkg: String = "",
    val badgeStyle: LauncherBadgeStyle = LauncherBadgeStyle.COUNT,
    val badgeSizeDp: Int = 18,
    val badgeColorHex: Long = 0xFFEF4444,

    // Drawer
    val drawerStyle: LauncherDrawerStyle = LauncherDrawerStyle.GRID,
    val drawerShowSearch: Boolean = true,
    val drawerSort: LauncherSortMode = LauncherSortMode.ALPHA,

    // Dock
    val dockIconCount: Int = 4,
    val dockPages: Int = 2, // 1..5
    val dockShowLabels: Boolean = false,
    val dockBgColorHex: Long = 0xFF0E172A,
    val dockOpacity: Float = 0.78f,
    val dockCornerRadiusDp: Int = 24,
    val dockOverlayWidgets: Boolean = false,

    // Folders
    val folderCols: Int = 3,
    val folderBgColorHex: Long = 0xFF0D1528,
    val folderOpacity: Float = 0.92f,
    val smartFoldersEnabled: Boolean = true,

    // Appearance, Theme & Background
    val darkMode: Boolean = true,
    val accentHex: Long = 0xFF38BDF8,
    val autoAccentFromWall: Boolean = false,
    val fontStyle: LauncherFontStyle = LauncherFontStyle.DEFAULT,
    val bgMode: LauncherBgMode = LauncherBgMode.PS_WAVE,
    val bgMediaUri: String = "",
    val bgVideoAudio: Boolean = false,
    val parallaxEnabled: Boolean = true,
    val dimOverlayAlpha: Float = 0.25f,

    // Console PS5 Gamer Mode dedicated BG
    val consoleBgMode: LauncherBgMode = LauncherBgMode.PS_WAVE,
    val consoleBgMediaUri: String = "",
    val consoleBgVideoAudio: Boolean = false,
    val consoleAutoCleanup: Boolean = true,

    // Animations
    val pageTransition: LauncherPageTransition = LauncherPageTransition.SLIDE,
    val appOpenAnim: LauncherAppOpenAnim = LauncherAppOpenAnim.ZOOM,

    // Gestures
    val swipeUpAction: LauncherGestureAction = LauncherGestureAction.OPEN_DRAWER,
    val swipeDownAction: LauncherGestureAction = LauncherGestureAction.OPEN_SEARCH,
    val doubleTapAction: LauncherGestureAction = LauncherGestureAction.TOGGLE_FOCUS,
    val pinchInAction: LauncherGestureAction = LauncherGestureAction.OPEN_WALLS,
    val pinchOutAction: LauncherGestureAction = LauncherGestureAction.OPEN_CONSOLE,
    val twoFingerSwipeAction: LauncherGestureAction = LauncherGestureAction.EXPAND_NOTIFS,

    // Widgets (up to 9 pages)
    val widgetPageCount: Int = 2, // 1..9
    val autoRotateStacks: Boolean = true,

    // Anti-addiction / Focus Mode (Yin Yang / Ikigai style)
    val focusModeEnabled: Boolean = false,
    val focusHideIcons: Boolean = false,
    val pausedPackages: Set<String> = emptySet(),
    val focusMinutesLeft: Int = 25,

    // Privacy Vault (Opus style)
    val hiddenKeys: Set<String> = emptySet(),
    val vaultUseBiometric: Boolean = true,

    // Quick note for Note widget
    val quickNote: String = "Mantén pulsado cualquier icono para renombrar, ocultar, poner en carpeta o cambiar su icono.",

    // Theme preset id
    val activeThemeId: String = "ps5_blue"
)

data class LauncherFullTheme(
    val id: String,
    val name: String,
    val subtitle: String,
    val accentHex: Long,
    val bgMode: LauncherBgMode,
    val iconShape: LauncherIconShape,
    val fontStyle: LauncherFontStyle,
    val dockColorHex: Long,
    val dockOpacity: Float,
    val dockRadiusDp: Int,
    val previewColors: List<Long>,
    val wallQuery: String = ""
)

object NexusLauncherConfigStore {

    private const val PREFS = "nexus_launcher_config_v1"
    private const val KEY_JSON = "config_json"
    private const val KEY_WIDGETS = "widgets_json"
    private const val KEY_PIN_HASH = "vault_pin_hash"
    private const val KEY_PIN_SALT = "vault_pin_salt"
    private const val KEY_CUSTOM_ICONS = "per_app_icons_json"
    private const val KEY_APP_USAGE = "app_usage_counts_json"

    private val _configFlow = MutableStateFlow(LauncherConfig())
    val configFlow: StateFlow<LauncherConfig> = _configFlow.asStateFlow()

    private val _widgetsFlow = MutableStateFlow<List<LauncherWidgetItem>>(emptyList())
    val widgetsFlow: StateFlow<List<LauncherWidgetItem>> = _widgetsFlow.asStateFlow()

    @Volatile
    private var loaded = false

    val BUILT_IN_THEMES: List<LauncherFullTheme> = listOf(
        LauncherFullTheme(
            id = "ps5_blue",
            name = "Consola Azul PS5",
            subtitle = "Olas azules · Cian brillante · Suave",
            accentHex = 0xFF38BDF8,
            bgMode = LauncherBgMode.PS_WAVE,
            iconShape = LauncherIconShape.SQUIRCLE,
            fontStyle = LauncherFontStyle.DEFAULT,
            dockColorHex = 0xFF0A142E,
            dockOpacity = 0.72f,
            dockRadiusDp = 26,
            previewColors = listOf(0xFF0A2A88, 0xFF071952, 0xFF38BDF8),
            wallQuery = "playstation blue abstract 4k"
        ),
        LauncherFullTheme(
            id = "matrix_cyber",
            name = "Lluvia Matrix",
            subtitle = "Código verde animada · Mono futurista",
            accentHex = 0xFF10B981,
            bgMode = LauncherBgMode.MATRIX,
            iconShape = LauncherIconShape.HEX,
            fontStyle = LauncherFontStyle.MONO,
            dockColorHex = 0xFF04140D,
            dockOpacity = 0.84f,
            dockRadiusDp = 12,
            previewColors = listOf(0xFF020B07, 0xFF064E3B, 0xFF10B981),
            wallQuery = "matrix cyberpunk neon green"
        ),
        LauncherFullTheme(
            id = "starship_radar",
            name = "Nave Espacial",
            subtitle = "Barrido radar · Telemetría futurista",
            accentHex = 0xFF22D3EE,
            bgMode = LauncherBgMode.RADAR,
            iconShape = LauncherIconShape.HEX,
            fontStyle = LauncherFontStyle.MONO,
            dockColorHex = 0xFF05131E,
            dockOpacity = 0.80f,
            dockRadiusDp = 16,
            previewColors = listOf(0xFF020912, 0xFF083344, 0xFF22D3EE),
            wallQuery = "scifi cockpit radar space hud"
        ),
        LauncherFullTheme(
            id = "deep_space",
            name = "Consola Espacial",
            subtitle = "Estrellas en movimiento · Violeta cósmico",
            accentHex = 0xFFA855F7,
            bgMode = LauncherBgMode.STARSHIP,
            iconShape = LauncherIconShape.CIRCLE,
            fontStyle = LauncherFontStyle.DEFAULT,
            dockColorHex = 0xFF0D081F,
            dockOpacity = 0.76f,
            dockRadiusDp = 28,
            previewColors = listOf(0xFF05020F, 0xFF2E1065, 0xFFA855F7),
            wallQuery = "nebula galaxy deep space 4k"
        ),
        LauncherFullTheme(
            id = "zen_oled",
            name = "Yin Yang Zen (OLED)",
            subtitle = "Negro puro · Cero distracciones · Ahorro",
            accentHex = 0xFFE2E8F0,
            bgMode = LauncherBgMode.OLED_BLACK,
            iconShape = LauncherIconShape.CIRCLE,
            fontStyle = LauncherFontStyle.SERIF,
            dockColorHex = 0xFF0A0A0A,
            dockOpacity = 0.90f,
            dockRadiusDp = 24,
            previewColors = listOf(0xFF000000, 0xFF171717, 0xFFE2E8F0),
            wallQuery = "minimalist black white zen"
        ),
        LauncherFullTheme(
            id = "sunset_retro",
            name = "Sunset Handheld",
            subtitle = "Degradado cálido · Redondeado",
            accentHex = 0xFFFF8A3D,
            bgMode = LauncherBgMode.SUNSET,
            iconShape = LauncherIconShape.ROUNDED,
            fontStyle = LauncherFontStyle.CONDENSED,
            dockColorHex = 0xFF220E08,
            dockOpacity = 0.78f,
            dockRadiusDp = 20,
            previewColors = listOf(0xFF33140A, 0xFF7C2D12, 0xFFFF8A3D),
            wallQuery = "synthwave sunset retrowave"
        )
    )

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun ensureLoaded(ctx: Context): LauncherConfig {
        if (loaded) return _configFlow.value
        loaded = true
        val cfg = loadConfigInternal(ctx)
        _configFlow.value = cfg
        val ws = loadWidgetsInternal(ctx)
        _widgetsFlow.value = ws.ifEmpty { defaultWidgets() }
        return cfg
    }

    fun get(ctx: Context): LauncherConfig = ensureLoaded(ctx)

    fun widgets(ctx: Context): List<LauncherWidgetItem> {
        ensureLoaded(ctx)
        return _widgetsFlow.value
    }

    @Synchronized
    fun update(ctx: Context, transform: (LauncherConfig) -> LauncherConfig): LauncherConfig {
        val next = transform(ensureLoaded(ctx)).let {
            it.copy(
                gridCols = it.gridCols.coerceIn(3, 7),
                gridRows = it.gridRows.coerceIn(4, 8),
                iconScale = it.iconScale.coerceIn(0.65f, 1.45f),
                labelScale = it.labelScale.coerceIn(0.65f, 1.45f),
                marginDp = it.marginDp.coerceIn(4, 32),
                itemSpacingDp = it.itemSpacingDp.coerceIn(2, 24),
                dockSpacingDp = it.dockSpacingDp.coerceIn(2, 20),
                dockIconCount = it.dockIconCount.coerceIn(3, 6),
                dockPages = it.dockPages.coerceIn(1, 5),
                dockOpacity = it.dockOpacity.coerceIn(0.15f, 1f),
                dockCornerRadiusDp = it.dockCornerRadiusDp.coerceIn(0, 36),
                folderCols = it.folderCols.coerceIn(2, 4),
                folderOpacity = it.folderOpacity.coerceIn(0.3f, 1f),
                badgeSizeDp = it.badgeSizeDp.coerceIn(10, 26),
                widgetPageCount = it.widgetPageCount.coerceIn(1, 9),
                dimOverlayAlpha = it.dimOverlayAlpha.coerceIn(0f, 0.78f),
                focusMinutesLeft = it.focusMinutesLeft.coerceIn(5, 180)
            )
        }
        _configFlow.value = next
        prefs(ctx).edit().putString(KEY_JSON, serializeConfig(next).toString()).apply()
        return next
    }

    fun applyTheme(ctx: Context, theme: LauncherFullTheme, wallLocalUri: String = ""): LauncherConfig {
        return update(ctx) { cur ->
            cur.copy(
                activeThemeId = theme.id,
                accentHex = theme.accentHex,
                bgMode = if (wallLocalUri.isNotBlank()) LauncherBgMode.IMAGE else theme.bgMode,
                bgMediaUri = wallLocalUri.ifBlank { cur.bgMediaUri },
                iconShape = theme.iconShape,
                fontStyle = theme.fontStyle,
                dockBgColorHex = theme.dockColorHex,
                dockOpacity = theme.dockOpacity,
                dockCornerRadiusDp = theme.dockRadiusDp
            )
        }
    }

    fun saveWidgets(ctx: Context, list: List<LauncherWidgetItem>) {
        _widgetsFlow.value = list
        val arr = JSONArray()
        for (w in list) {
            arr.put(
                JSONObject()
                    .put("id", w.id)
                    .put("kind", w.kind.id)
                    .put("page", w.pageIndex.coerceIn(0, 8))
                    .put("cols", w.spanCols.coerceIn(1, 4))
                    .put("rows", w.spanRows.coerceIn(1, 2))
                    .put("float", w.isFloating)
                    .put("dock", w.inDock)
                    .put("stack", w.stackGroup)
            )
        }
        prefs(ctx).edit().putString(KEY_WIDGETS, arr.toString()).apply()
    }

    fun addWidget(ctx: Context, kind: LauncherWidgetKind, pageIndex: Int, inDock: Boolean = false, stackGroup: String = "") {
        val id = "w_${System.currentTimeMillis()}_${(Math.random() * 1000).toInt()}"
        val item = LauncherWidgetItem(
            id = id,
            kind = kind,
            pageIndex = pageIndex.coerceIn(0, 8),
            spanCols = if (inDock) 2 else 2,
            spanRows = 1,
            inDock = inDock,
            stackGroup = stackGroup
        )
        saveWidgets(ctx, widgets(ctx) + item)
    }

    fun removeWidget(ctx: Context, widgetId: String) {
        saveWidgets(ctx, widgets(ctx).filterNot { it.id == widgetId })
    }

    fun toggleWidgetFloating(ctx: Context, widgetId: String) {
        saveWidgets(ctx, widgets(ctx).map { if (it.id == widgetId) it.copy(isFloating = !it.isFloating) else it })
    }

    fun resizeWidget(ctx: Context, widgetId: String, cols: Int, rows: Int) {
        saveWidgets(ctx, widgets(ctx).map {
            if (it.id == widgetId) it.copy(spanCols = cols.coerceIn(1, 4), spanRows = rows.coerceIn(1, 2)) else it
        })
    }

    fun toggleWidgetDock(ctx: Context, widgetId: String) {
        saveWidgets(ctx, widgets(ctx).map { if (it.id == widgetId) it.copy(inDock = !it.inDock) else it })
    }

    fun setWidgetStack(ctx: Context, widgetId: String, stackGroup: String) {
        saveWidgets(ctx, widgets(ctx).map { if (it.id == widgetId) it.copy(stackGroup = stackGroup) else it })
    }

    // Per-app custom icon URI
    fun getCustomIcons(ctx: Context): Map<String, String> {
        val raw = prefs(ctx).getString(KEY_CUSTOM_ICONS, "{}").orEmpty()
        val out = LinkedHashMap<String, String>()
        runCatching {
            val o = JSONObject(raw)
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = o.optString(k, "")
                if (v.isNotBlank()) out[k] = v
            }
        }
        return out
    }

    fun setCustomIconUri(ctx: Context, appKey: String, uri: String) {
        val map = getCustomIcons(ctx).toMutableMap()
        if (uri.isBlank()) map.remove(appKey) else map[appKey] = uri
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        prefs(ctx).edit().putString(KEY_CUSTOM_ICONS, o.toString()).apply()
    }

    // App usage counter for "Más usadas" sorting
    fun getUsageCounts(ctx: Context): Map<String, Int> {
        val raw = prefs(ctx).getString(KEY_APP_USAGE, "{}").orEmpty()
        val out = HashMap<String, Int>()
        runCatching {
            val o = JSONObject(raw)
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                out[k] = o.optInt(k, 0)
            }
        }
        return out
    }

    fun incrementUsage(ctx: Context, appKey: String) {
        val map = getUsageCounts(ctx).toMutableMap()
        map[appKey] = (map[appKey] ?: 0) + 1
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        prefs(ctx).edit().putString(KEY_APP_USAGE, o.toString()).apply()
    }

    // Privacy Vault PIN (SHA-256 + random salt)
    fun hasVaultPin(ctx: Context): Boolean =
        prefs(ctx).getString(KEY_PIN_HASH, "").orEmpty().isNotBlank()

    fun setVaultPin(ctx: Context, pin: String) {
        val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val salt = Base64.getEncoder().encodeToString(saltBytes)
        val hash = sha256Hex("$salt:$pin")
        prefs(ctx).edit()
            .putString(KEY_PIN_SALT, salt)
            .putString(KEY_PIN_HASH, hash)
            .apply()
    }

    fun verifyVaultPin(ctx: Context, pin: String): Boolean {
        val p = prefs(ctx)
        val salt = p.getString(KEY_PIN_SALT, "").orEmpty()
        val savedHash = p.getString(KEY_PIN_HASH, "").orEmpty()
        if (salt.isEmpty() || savedHash.isEmpty()) return false
        return sha256Hex("$salt:$pin") == savedHash
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // Full JSON Backup & Restore
    fun exportBackupJson(ctx: Context): String {
        val cfg = ensureLoaded(ctx)
        val root = JSONObject()
            .put("version", 1)
            .put("config", serializeConfig(cfg))
            .put("widgets", JSONArray(prefs(ctx).getString(KEY_WIDGETS, "[]").orEmpty().ifBlank { "[]" }))
            .put("customIcons", JSONObject(prefs(ctx).getString(KEY_CUSTOM_ICONS, "{}").orEmpty().ifBlank { "{}" }))
            .put("customLabels", JSONObject(ctx.getSharedPreferences("nexus_gamer_mode_prefs", Context.MODE_PRIVATE).getString("gamer_custom_labels", "{}").orEmpty().ifBlank { "{}" }))
            .put("folders", JSONObject(ctx.getSharedPreferences("nexus_gamer_mode_prefs", Context.MODE_PRIVATE).getString("gamer_app_folders", "{}").orEmpty().ifBlank { "{}" }))
        return root.toString(2)
    }

    fun importBackupJson(ctx: Context, rawJson: String): Result<Unit> = runCatching {
        val root = JSONObject(rawJson.trim())
        val cfgObj = root.optJSONObject("config") ?: throw IllegalArgumentException("Copia inválida: falta 'config'")
        val cfg = deserializeConfig(cfgObj)
        _configFlow.value = cfg
        val editor = prefs(ctx).edit().putString(KEY_JSON, serializeConfig(cfg).toString())
        root.optJSONArray("widgets")?.let { arr ->
            editor.putString(KEY_WIDGETS, arr.toString())
            _widgetsFlow.value = parseWidgets(arr)
        }
        root.optJSONObject("customIcons")?.let { editor.putString(KEY_CUSTOM_ICONS, it.toString()) }
        editor.apply()
        val gPrefs = ctx.getSharedPreferences("nexus_gamer_mode_prefs", Context.MODE_PRIVATE).edit()
        root.optJSONObject("customLabels")?.let { gPrefs.putString("gamer_custom_labels", it.toString()) }
        root.optJSONObject("folders")?.let { gPrefs.putString("gamer_app_folders", it.toString()) }
        gPrefs.apply()
    }

    private fun defaultWidgets(): List<LauncherWidgetItem> = listOf(
        LauncherWidgetItem("w_clock", LauncherWidgetKind.CLOCK, pageIndex = 0, spanCols = 4, spanRows = 1, stackGroup = "main_stack"),
        LauncherWidgetItem("w_tel", LauncherWidgetKind.TELEMETRY, pageIndex = 0, spanCols = 4, spanRows = 1, stackGroup = "main_stack"),
        LauncherWidgetItem("w_media", LauncherWidgetKind.MEDIA, pageIndex = 0, spanCols = 4, spanRows = 1),
        LauncherWidgetItem("w_ps5", LauncherWidgetKind.CONSOLE_SHORTCUT, pageIndex = 0, spanCols = 2, spanRows = 1),
        LauncherWidgetItem("w_focus", LauncherWidgetKind.FOCUS, pageIndex = 0, spanCols = 2, spanRows = 1),
        LauncherWidgetItem("w_radar", LauncherWidgetKind.RADAR, pageIndex = 1, spanCols = 2, spanRows = 2),
        LauncherWidgetItem("w_note", LauncherWidgetKind.NOTES, pageIndex = 1, spanCols = 2, spanRows = 1)
    )

    private fun loadWidgetsInternal(ctx: Context): List<LauncherWidgetItem> {
        val raw = prefs(ctx).getString(KEY_WIDGETS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching { parseWidgets(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    private fun parseWidgets(arr: JSONArray): List<LauncherWidgetItem> {
        val out = ArrayList<LauncherWidgetItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val kind = LauncherWidgetKind.entries.firstOrNull { it.id == o.optString("kind") } ?: continue
            out.add(
                LauncherWidgetItem(
                    id = o.optString("id", "w_$i"),
                    kind = kind,
                    pageIndex = o.optInt("page", 0).coerceIn(0, 8),
                    spanCols = o.optInt("cols", 2).coerceIn(1, 4),
                    spanRows = o.optInt("rows", 1).coerceIn(1, 2),
                    isFloating = o.optBoolean("float", false),
                    inDock = o.optBoolean("dock", false),
                    stackGroup = o.optString("stack", "")
                )
            )
        }
        return out
    }

    private fun loadConfigInternal(ctx: Context): LauncherConfig {
        val raw = prefs(ctx).getString(KEY_JSON, "").orEmpty()
        if (raw.isBlank()) return LauncherConfig()
        return runCatching { deserializeConfig(JSONObject(raw)) }.getOrDefault(LauncherConfig())
    }

    private fun serializeConfig(c: LauncherConfig): JSONObject = JSONObject()
        .put("gridCols", c.gridCols)
        .put("gridRows", c.gridRows)
        .put("iconScale", c.iconScale.toDouble())
        .put("labelScale", c.labelScale.toDouble())
        .put("showLabels", c.showLabels)
        .put("marginDp", c.marginDp)
        .put("itemSpacingDp", c.itemSpacingDp)
        .put("dockSpacingDp", c.dockSpacingDp)
        .put("layoutLocked", c.layoutLocked)
        .put("iconShape", c.iconShape.id)
        .put("normalizeIcons", c.normalizeIcons)
        .put("iconPackPkg", c.iconPackPkg)
        .put("badgeStyle", c.badgeStyle.id)
        .put("badgeSizeDp", c.badgeSizeDp)
        .put("badgeColorHex", c.badgeColorHex)
        .put("drawerStyle", c.drawerStyle.id)
        .put("drawerShowSearch", c.drawerShowSearch)
        .put("drawerSort", c.drawerSort.id)
        .put("dockIconCount", c.dockIconCount)
        .put("dockPages", c.dockPages)
        .put("dockShowLabels", c.dockShowLabels)
        .put("dockBgColorHex", c.dockBgColorHex)
        .put("dockOpacity", c.dockOpacity.toDouble())
        .put("dockCornerRadiusDp", c.dockCornerRadiusDp)
        .put("dockOverlayWidgets", c.dockOverlayWidgets)
        .put("folderCols", c.folderCols)
        .put("folderBgColorHex", c.folderBgColorHex)
        .put("folderOpacity", c.folderOpacity.toDouble())
        .put("smartFoldersEnabled", c.smartFoldersEnabled)
        .put("darkMode", c.darkMode)
        .put("accentHex", c.accentHex)
        .put("autoAccentFromWall", c.autoAccentFromWall)
        .put("fontStyle", c.fontStyle.id)
        .put("bgMode", c.bgMode.id)
        .put("bgMediaUri", c.bgMediaUri)
        .put("bgVideoAudio", c.bgVideoAudio)
        .put("parallaxEnabled", c.parallaxEnabled)
        .put("dimOverlayAlpha", c.dimOverlayAlpha.toDouble())
        .put("consoleBgMode", c.consoleBgMode.id)
        .put("consoleBgMediaUri", c.consoleBgMediaUri)
        .put("consoleBgVideoAudio", c.consoleBgVideoAudio)
        .put("consoleAutoCleanup", c.consoleAutoCleanup)
        .put("pageTransition", c.pageTransition.id)
        .put("appOpenAnim", c.appOpenAnim.id)
        .put("swipeUpAction", c.swipeUpAction.id)
        .put("swipeDownAction", c.swipeDownAction.id)
        .put("doubleTapAction", c.doubleTapAction.id)
        .put("pinchInAction", c.pinchInAction.id)
        .put("pinchOutAction", c.pinchOutAction.id)
        .put("twoFingerSwipeAction", c.twoFingerSwipeAction.id)
        .put("widgetPageCount", c.widgetPageCount)
        .put("autoRotateStacks", c.autoRotateStacks)
        .put("focusModeEnabled", c.focusModeEnabled)
        .put("focusHideIcons", c.focusHideIcons)
        .put("pausedPackages", JSONArray(c.pausedPackages.toList()))
        .put("focusMinutesLeft", c.focusMinutesLeft)
        .put("hiddenKeys", JSONArray(c.hiddenKeys.toList()))
        .put("vaultUseBiometric", c.vaultUseBiometric)
        .put("quickNote", c.quickNote)
        .put("activeThemeId", c.activeThemeId)

    private fun deserializeConfig(o: JSONObject): LauncherConfig {
        fun arrSet(key: String): Set<String> {
            val arr = o.optJSONArray(key) ?: return emptySet()
            return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
        }
        return LauncherConfig(
            gridCols = o.optInt("gridCols", 4).coerceIn(3, 7),
            gridRows = o.optInt("gridRows", 5).coerceIn(4, 8),
            iconScale = o.optDouble("iconScale", 1.0).toFloat().coerceIn(0.65f, 1.45f),
            labelScale = o.optDouble("labelScale", 1.0).toFloat().coerceIn(0.65f, 1.45f),
            showLabels = o.optBoolean("showLabels", true),
            marginDp = o.optInt("marginDp", 14).coerceIn(4, 32),
            itemSpacingDp = o.optInt("itemSpacingDp", 10).coerceIn(2, 24),
            dockSpacingDp = o.optInt("dockSpacingDp", 8).coerceIn(2, 20),
            layoutLocked = o.optBoolean("layoutLocked", false),
            iconShape = LauncherIconShape.entries.firstOrNull { it.id == o.optString("iconShape") } ?: LauncherIconShape.SQUIRCLE,
            normalizeIcons = o.optBoolean("normalizeIcons", true),
            iconPackPkg = o.optString("iconPackPkg", ""),
            badgeStyle = LauncherBadgeStyle.entries.firstOrNull { it.id == o.optString("badgeStyle") } ?: LauncherBadgeStyle.COUNT,
            badgeSizeDp = o.optInt("badgeSizeDp", 18).coerceIn(10, 26),
            badgeColorHex = o.optLong("badgeColorHex", 0xFFEF4444),
            drawerStyle = LauncherDrawerStyle.entries.firstOrNull { it.id == o.optString("drawerStyle") } ?: LauncherDrawerStyle.GRID,
            drawerShowSearch = o.optBoolean("drawerShowSearch", true),
            drawerSort = LauncherSortMode.entries.firstOrNull { it.id == o.optString("drawerSort") } ?: LauncherSortMode.ALPHA,
            dockIconCount = o.optInt("dockIconCount", 4).coerceIn(3, 6),
            dockPages = o.optInt("dockPages", 2).coerceIn(1, 5),
            dockShowLabels = o.optBoolean("dockShowLabels", false),
            dockBgColorHex = o.optLong("dockBgColorHex", 0xFF0E172A),
            dockOpacity = o.optDouble("dockOpacity", 0.78).toFloat().coerceIn(0.15f, 1f),
            dockCornerRadiusDp = o.optInt("dockCornerRadiusDp", 24).coerceIn(0, 36),
            dockOverlayWidgets = o.optBoolean("dockOverlayWidgets", false),
            folderCols = o.optInt("folderCols", 3).coerceIn(2, 4),
            folderBgColorHex = o.optLong("folderBgColorHex", 0xFF0D1528),
            folderOpacity = o.optDouble("folderOpacity", 0.92).toFloat().coerceIn(0.3f, 1f),
            smartFoldersEnabled = o.optBoolean("smartFoldersEnabled", true),
            darkMode = o.optBoolean("darkMode", true),
            accentHex = o.optLong("accentHex", 0xFF38BDF8),
            autoAccentFromWall = o.optBoolean("autoAccentFromWall", false),
            fontStyle = LauncherFontStyle.entries.firstOrNull { it.id == o.optString("fontStyle") } ?: LauncherFontStyle.DEFAULT,
            bgMode = LauncherBgMode.entries.firstOrNull { it.id == o.optString("bgMode") } ?: LauncherBgMode.PS_WAVE,
            bgMediaUri = o.optString("bgMediaUri", ""),
            bgVideoAudio = o.optBoolean("bgVideoAudio", false),
            parallaxEnabled = o.optBoolean("parallaxEnabled", true),
            dimOverlayAlpha = o.optDouble("dimOverlayAlpha", 0.25).toFloat().coerceIn(0f, 0.78f),
            consoleBgMode = LauncherBgMode.entries.firstOrNull { it.id == o.optString("consoleBgMode") } ?: LauncherBgMode.PS_WAVE,
            consoleBgMediaUri = o.optString("consoleBgMediaUri", ""),
            consoleBgVideoAudio = o.optBoolean("consoleBgVideoAudio", false),
            consoleAutoCleanup = o.optBoolean("consoleAutoCleanup", true),
            pageTransition = LauncherPageTransition.entries.firstOrNull { it.id == o.optString("pageTransition") } ?: LauncherPageTransition.SLIDE,
            appOpenAnim = LauncherAppOpenAnim.entries.firstOrNull { it.id == o.optString("appOpenAnim") } ?: LauncherAppOpenAnim.ZOOM,
            swipeUpAction = LauncherGestureAction.entries.firstOrNull { it.id == o.optString("swipeUpAction") } ?: LauncherGestureAction.OPEN_DRAWER,
            swipeDownAction = LauncherGestureAction.entries.firstOrNull { it.id == o.optString("swipeDownAction") } ?: LauncherGestureAction.OPEN_SEARCH,
            doubleTapAction = LauncherGestureAction.entries.firstOrNull { it.id == o.optString("doubleTapAction") } ?: LauncherGestureAction.TOGGLE_FOCUS,
            pinchInAction = LauncherGestureAction.entries.firstOrNull { it.id == o.optString("pinchInAction") } ?: LauncherGestureAction.OPEN_WALLS,
            pinchOutAction = LauncherGestureAction.entries.firstOrNull { it.id == o.optString("pinchOutAction") } ?: LauncherGestureAction.OPEN_CONSOLE,
            twoFingerSwipeAction = LauncherGestureAction.entries.firstOrNull { it.id == o.optString("twoFingerSwipeAction") } ?: LauncherGestureAction.EXPAND_NOTIFS,
            widgetPageCount = o.optInt("widgetPageCount", 2).coerceIn(1, 9),
            autoRotateStacks = o.optBoolean("autoRotateStacks", true),
            focusModeEnabled = o.optBoolean("focusModeEnabled", false),
            focusHideIcons = o.optBoolean("focusHideIcons", false),
            pausedPackages = arrSet("pausedPackages"),
            focusMinutesLeft = o.optInt("focusMinutesLeft", 25).coerceIn(5, 180),
            hiddenKeys = arrSet("hiddenKeys"),
            vaultUseBiometric = o.optBoolean("vaultUseBiometric", true),
            quickNote = o.optString("quickNote", "Mantén pulsado cualquier icono para personalizarlo."),
            activeThemeId = o.optString("activeThemeId", "ps5_blue")
        )
    }
}
