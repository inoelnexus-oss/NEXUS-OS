package me.champdev.weblock

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class GamerTheme(val id: String, val label: String) {
    PS_WAVE("ps_wave", "Consola Azul (Wave)"),
    OBSIDIAN("obsidian", "Obsidian Cyber"),
    SUNSET("sunset", "Sunset Handheld")
}

enum class GamerTab(val label: String) {
    STREAMING("Streaming"),
    GAMES("Juegos"),
    APPS("Apps")
}

data class GamerAppItem(
    val packageName: String,
    val activityName: String,
    val originalLabel: String,
    val displayLabel: String,
    val isGame: Boolean,
    val isPinnedGame: Boolean,
    val isSystemApp: Boolean,
    val folderName: String,
    val icon: Bitmap?
) {
    val key: String get() = "$packageName/$activityName"
}

data class NexusQuickTile(
    val id: String,
    val title: String,
    val subtitle: String,
    val accentHex: Long,
    val kind: String
)

object GamerModeRepository {

    private const val PREFS = "nexus_gamer_mode_prefs"
    private const val KEY_THEME = "gamer_theme_id"
    private const val KEY_PINNED_GAMES = "gamer_pinned_games"
    private const val KEY_UNPINNED_GAMES = "gamer_unpinned_games"
    private const val KEY_CUSTOM_LABELS = "gamer_custom_labels"
    private const val KEY_FOLDERS = "gamer_app_folders"
    private const val KEY_RECENT_SEARCHES = "gamer_recent_searches"
    private const val KEY_RECENTS_LAUNCHED = "gamer_recent_launched"
    private const val KEY_NEVER_ASK_HOME = "gamer_never_ask_default_home"

    private val GAME_HINTS = listOf(
        "game", "play.", "pubg", "freefire", "dts.freefire", "cod", "roblox", "minecraft",
        "mojang", "genshin", "hoyoverse", "brawl", "clash", "supercell", "fortnite", "epicgames",
        "fifa", "efootball", "pes", "konami", "asphalt", "gameloft", "ea.", "ubisoft", "rockstar",
        "ppsspp", "retroarch", "duckstation", "aethersx2", "dolphinemu", "citra", "yuzu", "skyline",
        "drastic", "myboy", "mupen", "emulator", "steam", "moonlight", "chiaki", "geforcenow", "xbox"
    )

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @JvmStatic
    fun isDefaultLauncher(ctx: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = ctx.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    return rm.isRoleHeld(RoleManager.ROLE_HOME)
                }
            }
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val info = ctx.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            info?.activityInfo?.packageName == ctx.packageName &&
                info.activityInfo.name.endsWith("GamerModeActivity")
        } catch (_: Throwable) {
            false
        }
    }

    fun shouldPromptDefaultLauncher(ctx: Context): Boolean {
        if (isDefaultLauncher(ctx)) return false
        return !prefs(ctx).getBoolean(KEY_NEVER_ASK_HOME, false)
    }

    fun setNeverAskDefaultLauncher(ctx: Context, neverAsk: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_NEVER_ASK_HOME, neverAsk).apply()
    }

    fun buildDefaultLauncherIntent(ctx: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = ctx.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                return rm.createRequestRoleIntent(RoleManager.ROLE_HOME)
            }
        }
        val homeSettings = Intent(Settings.ACTION_HOME_SETTINGS)
        return if (homeSettings.resolveActivity(ctx.packageManager) != null) {
            homeSettings
        } else {
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        }
    }

    fun getTheme(ctx: Context): GamerTheme {
        val id = prefs(ctx).getString(KEY_THEME, GamerTheme.PS_WAVE.id).orEmpty()
        return GamerTheme.entries.firstOrNull { it.id == id } ?: GamerTheme.PS_WAVE
    }

    fun setTheme(ctx: Context, theme: GamerTheme) {
        prefs(ctx).edit().putString(KEY_THEME, theme.id).apply()
    }

    fun readBatteryPercent(ctx: Context): Int {
        return try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batt = ctx.applicationContext.registerReceiver(null, filter) ?: return -1
            val level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) (level * 100) / scale else -1
        } catch (_: Throwable) {
            -1
        }
    }

    fun readStringSet(ctx: Context, key: String): MutableSet<String> =
        HashSet(prefs(ctx).getStringSet(key, emptySet()).orEmpty())

    private fun readJsonMap(ctx: Context, key: String): MutableMap<String, String> {
        val raw = prefs(ctx).getString(key, "{}").orEmpty()
        val map = LinkedHashMap<String, String>()
        runCatching {
            val o = JSONObject(raw)
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                map[k] = o.optString(k, "")
            }
        }
        return map
    }

    private fun writeJsonMap(ctx: Context, key: String, map: Map<String, String>) {
        val o = JSONObject()
        map.forEach { (k, v) -> if (v.isNotBlank()) o.put(k, v) }
        prefs(ctx).edit().putString(key, o.toString()).apply()
    }

    fun togglePinnedGame(ctx: Context, appKey: String, markAsGame: Boolean) {
        val pinned = readStringSet(ctx, KEY_PINNED_GAMES)
        val unpinned = readStringSet(ctx, KEY_UNPINNED_GAMES)
        if (markAsGame) {
            pinned.add(appKey)
            unpinned.remove(appKey)
        } else {
            pinned.remove(appKey)
            unpinned.add(appKey)
        }
        prefs(ctx).edit()
            .putStringSet(KEY_PINNED_GAMES, pinned)
            .putStringSet(KEY_UNPINNED_GAMES, unpinned)
            .apply()
    }

    fun setCustomLabel(ctx: Context, appKey: String, newLabel: String) {
        val map = readJsonMap(ctx, KEY_CUSTOM_LABELS)
        val clean = newLabel.trim().take(40)
        if (clean.isEmpty()) map.remove(appKey) else map[appKey] = clean
        writeJsonMap(ctx, KEY_CUSTOM_LABELS, map)
    }

    fun setFolder(ctx: Context, appKey: String, folderName: String) {
        val map = readJsonMap(ctx, KEY_FOLDERS)
        val clean = folderName.trim().take(28)
        if (clean.isEmpty()) map.remove(appKey) else map[appKey] = clean
        writeJsonMap(ctx, KEY_FOLDERS, map)
    }

    fun resetCustomization(ctx: Context, appKey: String) {
        val labels = readJsonMap(ctx, KEY_CUSTOM_LABELS)
        labels.remove(appKey)
        writeJsonMap(ctx, KEY_CUSTOM_LABELS, labels)
        val folders = readJsonMap(ctx, KEY_FOLDERS)
        folders.remove(appKey)
        writeJsonMap(ctx, KEY_FOLDERS, folders)
        val pinned = readStringSet(ctx, KEY_PINNED_GAMES)
        val unpinned = readStringSet(ctx, KEY_UNPINNED_GAMES)
        pinned.remove(appKey)
        unpinned.remove(appKey)
        prefs(ctx).edit()
            .putStringSet(KEY_PINNED_GAMES, pinned)
            .putStringSet(KEY_UNPINNED_GAMES, unpinned)
            .apply()
    }

    fun getRecentSearches(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(KEY_RECENT_SEARCHES, "[]").orEmpty()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    fun addRecentSearch(ctx: Context, query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        val cur = getRecentSearches(ctx).filterNot { it.equals(clean, ignoreCase = true) }.toMutableList()
        cur.add(0, clean)
        val trimmed = cur.take(8)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs(ctx).edit().putString(KEY_RECENT_SEARCHES, arr.toString()).apply()
    }

    fun getRecentLaunchedKeys(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(KEY_RECENTS_LAUNCHED, "[]").orEmpty()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    fun recordLaunch(ctx: Context, appKey: String) {
        val cur = getRecentLaunchedKeys(ctx).filterNot { it == appKey }.toMutableList()
        cur.add(0, appKey)
        val arr = JSONArray()
        cur.take(12).forEach { arr.put(it) }
        prefs(ctx).edit().putString(KEY_RECENTS_LAUNCHED, arr.toString()).apply()
    }

    fun loadInstalledApps(ctx: Context): List<GamerAppItem> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolves: List<ResolveInfo> = try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Throwable) {
            emptyList()
        }
        val pinned = readStringSet(ctx, KEY_PINNED_GAMES)
        val unpinned = readStringSet(ctx, KEY_UNPINNED_GAMES)
        val labels = readJsonMap(ctx, KEY_CUSTOM_LABELS)
        val folders = readJsonMap(ctx, KEY_FOLDERS)
        val seen = HashSet<String>()
        val out = ArrayList<GamerAppItem>(resolves.size)

        for (ri in resolves) {
            val ai = ri.activityInfo ?: continue
            val pkg = ai.packageName ?: continue
            val act = ai.name ?: continue
            val key = "$pkg/$act"
            if (!seen.add(key)) continue
            if (pkg == ctx.packageName && act.endsWith("GamerModeActivity")) continue

            val origLabel = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg).trim().ifEmpty { pkg }
            val appInfo = ai.applicationInfo
            val isSys = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val detectedGame = isLikelyGame(pkg, origLabel, appInfo)
            val isPinnedGame = pinned.contains(key)
            val isGame = (detectedGame && !unpinned.contains(key)) || isPinnedGame
            val iconBmp = runCatching { drawableToBitmap(ri.loadIcon(pm), 128) }.getOrNull()

            out.add(
                GamerAppItem(
                    packageName = pkg,
                    activityName = act,
                    originalLabel = origLabel,
                    displayLabel = labels[key]?.ifBlank { origLabel } ?: origLabel,
                    isGame = isGame,
                    isPinnedGame = isPinnedGame,
                    isSystemApp = isSys,
                    folderName = folders[key].orEmpty(),
                    icon = iconBmp
                )
            )
        }
        out.sortBy { it.displayLabel.lowercase(Locale.ROOT) }
        return out
    }

    private fun isLikelyGame(pkg: String, label: String, appInfo: ApplicationInfo?): Boolean {
        if (appInfo != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (appInfo.category == ApplicationInfo.CATEGORY_GAME) return true
        }
        @Suppress("DEPRECATION")
        if (appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0) return true
        val hay = "${pkg.lowercase(Locale.ROOT)} ${label.lowercase(Locale.ROOT)}"
        return GAME_HINTS.any { hay.contains(it) }
    }

    private fun drawableToBitmap(drawable: Drawable?, sizePx: Int): Bitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }

    fun launchApp(ctx: Context, item: GamerAppItem): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(item.packageName, item.activityName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            ctx.startActivity(intent)
            recordLaunch(ctx, item.key)
            true
        } catch (_: Throwable) {
            try {
                val fallback = ctx.packageManager.getLaunchIntentForPackage(item.packageName) ?: return false
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(fallback)
                recordLaunch(ctx, item.key)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun openAppInfo(ctx: Context, pkg: String) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun requestUninstall(ctx: Context, pkg: String) {
        runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun nexusStreamingTiles(): List<NexusQuickTile> = listOf(
        NexusQuickTile("nexus_home", "Nexus OS", "Películas, Series y Cine 4K", 0xFF2979FF, "home"),
        NexusQuickTile("nexus_tube", "Nexus-Tube", "Videos y canales de YouTube", 0xFFEF4444, "youtube"),
        NexusQuickTile("nexus_iptv", "IPTV / TV en vivo", "Canales de todo el mundo", 0xFF22D3EE, "iptv"),
        NexusQuickTile("nexus_doramas", "Doramas y Anime", "K-Dramas, J-Dramas y Anime", 0xFFF472B6, "doramas"),
        NexusQuickTile("nexus_dl", "Descargas", "Videos y subtítulos offline", 0xFF34D399, "downloads"),
        NexusQuickTile("nexus_player", "Nexus Player", "Música y videos locales", 0xFF6366F1, "player")
    )
}
