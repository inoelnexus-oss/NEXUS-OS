package me.champdev.weblock

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.regex.Pattern

/**
 * Gestor central de beneficios del plan "Nexus VIP" (10.00 USDT / mes):
 * - Hilos simultáneos de descarga: Free = máx 2 · VIP = hasta 12 hilos al mismo tiempo.
 * - Calidad 4K+: Free = máx HD (1080p) · VIP = 4K (2160p) y superior (incluye torrents y add-ons).
 * - Bloqueo parental avanzado para adultos: PIN + Patrón + Huella biométrica.
 * - Insignias exclusivas por perfil y comentarios + Insignia Nivel Dios (∞).
 * - Temas futuristas VIP + Personalización visual completa de la interfaz.
 * - Detección automática del idioma del usuario para priorizar streams y subtítulos.
 */
object NexusVipEntitlements {

    const val PLAN_NAME = "Nexus VIP"
    const val PLAN_PRICE_USDT = 10.00
    const val OFFICIAL_USDT_BEP20_WALLET = "0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca"

    const val FREE_MAX_DOWNLOAD_THREADS = 2
    const val VIP_MIN_DOWNLOAD_THREADS = 3
    const val VIP_MAX_DOWNLOAD_THREADS = 12

    // Limite de velocidad de conexion en descargas: Free = 50 MB/s, Nexus VIP = ilimitada (0)
    const val FREE_MAX_DOWNLOAD_BYTES_PER_SEC = 50L * 1024L * 1024L
    const val VIP_UNLIMITED_DOWNLOAD_BYTES_PER_SEC = 0L

    const val FREE_MAX_VIDEO_HEIGHT = 1080
    const val VIP_MAX_VIDEO_HEIGHT = 4320

    const val FREE_MAX_ACCOUNTS = 1
    const val VIP_MAX_ACCOUNTS = 5

    @JvmField
    val GOD_MODE_EMAILS: List<String> = listOf(
        "yeusatorres78@gmail.com",
        "inoelnexus@gmail.com",
        "inoelnexus2@gmail.com"
    )

    private fun dp(c: Context, v: Int): Int = Home.dp(c, v.toFloat())

    private const val PREFS_NAME = "nexus_vip_custom_prefs"
    private const val KEY_THREADS = "vip_download_threads"
    private const val KEY_THEME_PRESET = "theme_preset_id"
    private const val KEY_CUSTOM_MODE = "visual_custom_mode"
    private const val KEY_CUSTOM_ACCENT = "visual_custom_accent"
    private const val KEY_CUSTOM_SECONDARY = "visual_custom_secondary"
    private const val KEY_CUSTOM_BG = "visual_custom_bg"
    private const val KEY_CUSTOM_CARD = "visual_custom_card"
    private const val KEY_CUSTOM_RADIUS = "visual_custom_radius"
    private const val KEY_CUSTOM_GLOW = "visual_custom_glow"
    private const val KEY_GLOBAL_BADGE = "vip_global_badge_id"

    private val ULTRA_HD_PATTERN: Pattern = Pattern.compile(
        "(?i)(?:^|[^0-9a-z])(4k|2160p?|1440p?|2k|uhd|ultra\\s*hd|4320p?|8k)(?:$|[^0-9a-z])"
    )
    private val HEIGHT_NUM_PATTERN: Pattern = Pattern.compile("(?i)(\\d{3,4})p")

    data class ThemePreset(
        val id: String,
        val name: String,
        val tagline: String,
        val isVip: Boolean,
        val bg: Int,
        val surface: Int,
        val card: Int,
        val cardHi: Int,
        val nav: Int,
        val accent: Int,
        val accentLight: Int,
        val borderBase: Int,
        val text: Int,
        val muted: Int
    )

    data class BadgeDef(
        val id: String,
        val emoji: String,
        val name: String,
        val description: String,
        val color: Int
    )

    data class NexusVisualConfig(
        val presetId: String = "cyber_default",
        val customMode: Boolean = false,
        val accentArgb: Int = 0xFF2979FF.toInt(),
        val secondaryGlowArgb: Int = 0xFF38BDF8.toInt(),
        val bgArgb: Int = 0xFF070B14.toInt(),
        val surfaceArgb: Int = 0xFF0D1424.toInt(),
        val cardArgb: Int = 0xFF111A2E.toInt(),
        val cardHiArgb: Int = 0xFF1B2845.toInt(),
        val navArgb: Int = 0xFF0B1120.toInt(),
        val textArgb: Int = 0xFFF1F5F9.toInt(),
        val mutedArgb: Int = 0xFF94A3B8.toInt(),
        val cornerRadiusDp: Int = 16,
        val borderGlowAlpha: Int = 48,
        val vipApplied: Boolean = false
    )

    @JvmField
    val THEME_PRESETS: List<ThemePreset> = listOf(
        ThemePreset(
            id = "cyber_default",
            name = "Nexus Cyber (Estándar)",
            tagline = "Pizarra nocturna y azul eléctrico",
            isVip = false,
            bg = 0xFF070B14.toInt(),
            surface = 0xFF0D1424.toInt(),
            card = 0xFF111A2E.toInt(),
            cardHi = 0xFF1B2845.toInt(),
            nav = 0xFF0B1120.toInt(),
            accent = 0xFF2979FF.toInt(),
            accentLight = 0xFF38BDF8.toInt(),
            borderBase = 0xFF38BDF8.toInt(),
            text = 0xFFF1F5F9.toInt(),
            muted = 0xFF94A3B8.toInt()
        ),
        ThemePreset(
            id = "quantum_hyperion",
            name = "Quantum Hyperion",
            tagline = "Cian cuántico y violeta plasma futurista",
            isVip = true,
            bg = 0xFF040712.toInt(),
            surface = 0xFF0A1026.toInt(),
            card = 0xFF0F1838.toInt(),
            cardHi = 0xFF1A2552.toInt(),
            nav = 0xFF070C1F.toInt(),
            accent = 0xFF7C3AED.toInt(),
            accentLight = 0xFF00F0FF.toInt(),
            borderBase = 0xFF00F0FF.toInt(),
            text = 0xFFF8FAFC.toInt(),
            muted = 0xFF93C5FD.toInt()
        ),
        ThemePreset(
            id = "obsidian_matrix",
            name = "Obsidian Matrix",
            tagline = "Carbono puro y neón esmeralda táctico",
            isVip = true,
            bg = 0xFF030A07.toInt(),
            surface = 0xFF07140F.toInt(),
            card = 0xFF0B2017.toInt(),
            cardHi = 0xFF123224.toInt(),
            nav = 0xFF050F0B.toInt(),
            accent = 0xFF10B981.toInt(),
            accentLight = 0xFF00FF9D.toInt(),
            borderBase = 0xFF00FF9D.toInt(),
            text = 0xFFECFDF5.toInt(),
            muted = 0xFF6EE7B7.toInt()
        ),
        ThemePreset(
            id = "crimson_overdrive",
            name = "Crimson Overdrive",
            tagline = "Sigilo oscuro y láser carmesí cyber",
            isVip = true,
            bg = 0xFF0D0408.toInt(),
            surface = 0xFF170810.toInt(),
            card = 0xFF220C18.toInt(),
            cardHi = 0xFF331224.toInt(),
            nav = 0xFF12060C.toInt(),
            accent = 0xFFFF2A6D.toInt(),
            accentLight = 0xFFFB7185.toInt(),
            borderBase = 0xFFFF2A6D.toInt(),
            text = 0xFFFFF1F2.toInt(),
            muted = 0xFFFDA4AF.toInt()
        ),
        ThemePreset(
            id = "hologram_titanium",
            name = "Hologram Titanium",
            tagline = "Titanio ártico con brillo holográfico",
            isVip = true,
            bg = 0xFF070B14.toInt(),
            surface = 0xFF101829.toInt(),
            card = 0xFF17223B.toInt(),
            cardHi = 0xFF223154.toInt(),
            nav = 0xFF0B1120.toInt(),
            accent = 0xFF6366F1.toInt(),
            accentLight = 0xFF60A5FA.toInt(),
            borderBase = 0xFF60A5FA.toInt(),
            text = 0xFFF8FAFC.toInt(),
            muted = 0xFFCBD5E1.toInt()
        ),
        ThemePreset(
            id = "aurum_sovereign",
            name = "Aurum Sovereign",
            tagline = "Ónice blindado con oro cibernético",
            isVip = true,
            bg = 0xFF0A0803.toInt(),
            surface = 0xFF141006.toInt(),
            card = 0xFF1F1808.toInt(),
            cardHi = 0xFF2E240B.toInt(),
            nav = 0xFF0F0B04.toInt(),
            accent = 0xFFF59E0B.toInt(),
            accentLight = 0xFFFBBF24.toInt(),
            borderBase = 0xFFFBBF24.toInt(),
            text = 0xFFFFFBEB.toInt(),
            muted = 0xFFFDE68A.toInt()
        )
    )

    @JvmField
    val VIP_BADGES: List<BadgeDef> = listOf(
        BadgeDef("crown", "👑", "Corona Soberana", "Insignia dorada de miembro Nexus VIP", 0xFFFBBF24.toInt()),
        BadgeDef("diamond", "💎", "Diamante Nexus", "Cristal cuántico exclusivo VIP", 0xFF38BDF8.toInt()),
        BadgeDef("bolt", "⚡", "Núcleo Overdrive", "Energía de 12 hilos y 4K UHD", 0xFF00F0FF.toInt()),
        BadgeDef("shield", "🛡️", "Centinela VIP", "Protección biométrica y privacidad", 0xFF34D399.toInt()),
        BadgeDef("dragon", "🐉", "Dragón Cósmico", "Emblema mítico para tu perfil", 0xFFF43F5E.toInt()),
        BadgeDef("rocket", "🚀", "Explorador Hyperion", "Velocidad máxima y personalización", 0xFFA78BFA.toInt())
    )

    @JvmField
    val CUSTOM_ACCENT_SWATCHES = intArrayOf(
        0xFF2979FF.toInt(),
        0xFF00F0FF.toInt(),
        0xFF7C3AED.toInt(),
        0xFF10B981.toInt(),
        0xFFFF2A6D.toInt(),
        0xFFFBBF24.toInt(),
        0xFFF97316.toInt(),
        0xFFEC4899.toInt()
    )

    @JvmField
    val CUSTOM_BG_SWATCHES = intArrayOf(
        0xFF070B14.toInt(),
        0xFF040712.toInt(),
        0xFF030A07.toInt(),
        0xFF0D0408.toInt(),
        0xFF0A0803.toInt(),
        0xFF0A0614.toInt()
    )

    private val _visualConfigFlow = MutableStateFlow(NexusVisualConfig())
    val visualConfigFlow: StateFlow<NexusVisualConfig> = _visualConfigFlow.asStateFlow()

    @JvmStatic
    fun isGodModeEmail(email: String?): Boolean {
        val clean = email?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return clean.isNotEmpty() && GOD_MODE_EMAILS.contains(clean)
    }

    @JvmStatic
    fun isGodModeActive(context: Context?): Boolean {
        val ctx = context ?: App.app ?: return false
        return NhostVipManager.isGodModeCached(ctx) || AppwriteVipManager.isGodModeCached(ctx)
    }

    @JvmStatic
    fun isVipUnlocked(context: Context?): Boolean {
        val ctx = context ?: App.app ?: return false
        return NhostVipManager.isVipCached(ctx)
            || NhostVipManager.isGodModeCached(ctx)
            || AppwriteVipManager.isVipCached(ctx)
            || AppwriteVipManager.isGodModeCached(ctx)
    }

    @JvmOverloads
    @JvmStatic
    fun detectedUserLanguageCode(context: Context? = null): String {
        val ctx = context ?: runCatching { App.app }.getOrNull()
        val savedPreferred = if (ctx != null) {
            runCatching { NhostVipManager.preferredLanguageRaw(ctx) }.getOrDefault("")
        } else {
            ""
        }
        val localeLang = savedPreferred.ifBlank {
            try {
                Locale.getDefault().language?.trim()?.lowercase(Locale.ROOT).orEmpty()
            } catch (_: Throwable) {
                ""
            }
        }
        val base = when {
            localeLang.startsWith("es") -> "es"
            localeLang.startsWith("pt") -> "pt"
            localeLang.startsWith("en") -> "en"
            localeLang.startsWith("fr") -> "fr"
            localeLang.startsWith("ja") -> "ja"
            localeLang.startsWith("ko") -> "ko"
            localeLang.startsWith("de") -> "de"
            localeLang.startsWith("it") -> "it"
            localeLang.isNotEmpty() -> localeLang.take(2)
            else -> "es"
        }
        val subPref = try {
            if (ctx != null) Subs.preferred().trim().lowercase(Locale.ROOT) else ""
        } catch (_: Throwable) {
            ""
        }
        return if (base.isNotEmpty()) base else subPref.ifEmpty { "es" }
    }

    @JvmOverloads
    @JvmStatic
    fun detectedUserLanguageDisplay(context: Context? = null): String {
        val code = detectedUserLanguageCode(context)
        return when (code) {
            "es" -> "Español"
            "en" -> "English"
            "pt" -> "Português"
            "fr" -> "Français"
            "ja" -> "日本語"
            "ko" -> "한국어"
            "de" -> "Deutsch"
            "it" -> "Italiano"
            else -> Locale(code).displayLanguage.replaceFirstChar { it.uppercaseChar() }
        }
    }

    @JvmOverloads
    @JvmStatic
    fun languageMatchScore(text: String?, context: Context? = null): Int {
        return languageMatchScore(text, detectedUserLanguageCode(context))
    }

    @JvmStatic
    fun languageMatchScore(text: String?, langCode: String?): Int {
        val raw = text?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (raw.isEmpty()) return 0
        val lang = langCode?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }
            ?: detectedUserLanguageCode(null)
        val keywords: List<String> = when (lang) {
            "es" -> listOf("latino", "lat", "español", "espanol", "castellano", "spa", "es-419", "es-es", "sub esp", "subtitulado", "vose", "audio esp", "[es]", "(es)")
            "en" -> listOf("english", "eng", "en-us", "en-gb", "audio eng", "[en]", "(en)")
            "pt" -> listOf("portugues", "português", "pt-br", "dublado", "legendado", "por", "[pt]")
            "fr" -> listOf("french", "français", "francais", "vf", "vostfr", "fre", "[fr]")
            "ja" -> listOf("japanese", "japones", "japonés", "jpn", "nihongo", "[ja]")
            "ko" -> listOf("korean", "coreano", "kor", "[ko]")
            "de" -> listOf("german", "deutsch", "ale", "ger", "[de]")
            "it" -> listOf("italian", "italiano", "ita", "[it]")
            else -> listOf(lang)
        }
        var score = 0
        for (kw in keywords) {
            if (raw.contains(kw)) {
                score += if (kw == "latino" || kw == "español" || kw == "castellano" || kw == "english" || kw == "dublado") 60 else 35
            }
        }
        if (raw.contains("dual") || raw.contains("multi")) score += 22
        return score
    }

    @JvmStatic
    fun resolveMaxDownloadThreads(isVip: Boolean, requestedThreads: Int): Int {
        if (!isVip) return FREE_MAX_DOWNLOAD_THREADS
        return requestedThreads.coerceIn(VIP_MIN_DOWNLOAD_THREADS, VIP_MAX_DOWNLOAD_THREADS)
    }

    @JvmStatic
    fun resolveMaxDownloadBytesPerSec(isVip: Boolean): Long {
        return if (isVip) VIP_UNLIMITED_DOWNLOAD_BYTES_PER_SEC else FREE_MAX_DOWNLOAD_BYTES_PER_SEC
    }

    @JvmStatic
    fun maxDownloadBytesPerSec(context: Context?): Long {
        return resolveMaxDownloadBytesPerSec(isVipUnlocked(context))
    }

    @JvmStatic
    fun isDownloadSpeedLimited(context: Context?): Boolean {
        return maxDownloadBytesPerSec(context) > 0L
    }

    @JvmStatic
    fun downloadSpeedLimitLabel(context: Context?): String {
        return if (isVipUnlocked(context)) "Velocidad Ilimitada (VIP)" else "Máx 50 MB/s (Plan Free)"
    }

    @JvmStatic
    fun effectiveDownloadThreads(context: Context?): Int {
        return maxDownloadThreads(context)
    }

    @JvmStatic
    fun maxDownloadThreads(context: Context?): Int {
        val ctx = context ?: App.app ?: return FREE_MAX_DOWNLOAD_THREADS
        val vip = isVipUnlocked(ctx)
        if (!vip) return FREE_MAX_DOWNLOAD_THREADS
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getInt(KEY_THREADS, VIP_MAX_DOWNLOAD_THREADS)
        return resolveMaxDownloadThreads(true, saved)
    }

    @JvmStatic
    fun getConfiguredVipThreads(context: Context?): Int {
        val ctx = context ?: App.app ?: return VIP_MAX_DOWNLOAD_THREADS
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_THREADS, VIP_MAX_DOWNLOAD_THREADS).coerceIn(1, VIP_MAX_DOWNLOAD_THREADS)
    }

    @JvmStatic
    fun setVipDownloadThreads(context: Context, threads: Int): Boolean {
        val vip = isVipUnlocked(context)
        val clamped = if (vip) {
            threads.coerceIn(1, VIP_MAX_DOWNLOAD_THREADS)
        } else {
            threads.coerceIn(1, FREE_MAX_DOWNLOAD_THREADS)
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_THREADS, clamped)
            .apply()
        return vip || threads <= FREE_MAX_DOWNLOAD_THREADS
    }

    @JvmStatic
    fun isQualityBlockedForPlan(isVip: Boolean, height: Int, qualityOrTitle: String?): Boolean {
        if (isVip) return false
        if (height > FREE_MAX_VIDEO_HEIGHT) return true
        val txt = qualityOrTitle?.trim().orEmpty()
        if (txt.isEmpty()) return false
        if (ULTRA_HD_PATTERN.matcher(txt).find()) return true
        val m = HEIGHT_NUM_PATTERN.matcher(txt)
        while (m.find()) {
            val parsed = m.group(1)?.toIntOrNull() ?: 0
            if (parsed > FREE_MAX_VIDEO_HEIGHT) return true
        }
        return false
    }

    @JvmStatic
    fun isQualityRequiresVip(context: Context?, height: Int, qualityOrTitle: String?): Boolean {
        return isQualityBlockedForPlan(isVipUnlocked(context), height, qualityOrTitle)
    }

    @JvmStatic
    fun maxAllowedVideoHeight(context: Context?): Int {
        return if (isVipUnlocked(context)) VIP_MAX_VIDEO_HEIGHT else FREE_MAX_VIDEO_HEIGHT
    }

    @JvmStatic
    fun canUseBiometricOrPatternLock(context: Context?): Boolean {
        return isVipUnlocked(context)
    }

    @JvmStatic
    fun canUseVipThemes(context: Context?): Boolean {
        return isVipUnlocked(context)
    }

    @JvmStatic
    fun maxAllowedAccounts(context: Context?): Int {
        return if (isVipUnlocked(context)) VIP_MAX_ACCOUNTS else FREE_MAX_ACCOUNTS
    }

    @JvmStatic
    fun activePreset(context: Context?): ThemePreset {
        val ctx = context ?: App.app
        val vip = isVipUnlocked(ctx)
        val prefs = ctx?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs?.getString(KEY_THEME_PRESET, "cyber_default").orEmpty()
        val found = THEME_PRESETS.firstOrNull { it.id == savedId } ?: THEME_PRESETS.first()
        return if (found.isVip && !vip) THEME_PRESETS.first() else found
    }

    @JvmStatic
    fun currentVisualConfig(context: Context?): NexusVisualConfig {
        val ctx = context ?: App.app
        val vip = isVipUnlocked(ctx)
        val defaultPreset = THEME_PRESETS.first()
        if (ctx == null) {
            return NexusVisualConfig(
                presetId = defaultPreset.id,
                accentArgb = defaultPreset.accent,
                secondaryGlowArgb = defaultPreset.accentLight,
                bgArgb = defaultPreset.bg,
                surfaceArgb = defaultPreset.surface,
                cardArgb = defaultPreset.card,
                cardHiArgb = defaultPreset.cardHi,
                navArgb = defaultPreset.nav,
                textArgb = defaultPreset.text,
                mutedArgb = defaultPreset.muted,
                vipApplied = false
            )
        }
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val preset = activePreset(ctx)
        val customMode = vip && prefs.getBoolean(KEY_CUSTOM_MODE, false)
        val radius = if (vip) prefs.getInt(KEY_CUSTOM_RADIUS, 16).coerceIn(8, 26) else 16
        val glow = if (vip) prefs.getInt(KEY_CUSTOM_GLOW, 48).coerceIn(20, 180) else 32

        val cfg = if (customMode) {
            val accent = prefs.getInt(KEY_CUSTOM_ACCENT, preset.accent)
            val secondary = prefs.getInt(KEY_CUSTOM_SECONDARY, preset.accentLight)
            val bg = prefs.getInt(KEY_CUSTOM_BG, preset.bg)
            val card = prefs.getInt(KEY_CUSTOM_CARD, shiftBrightness(bg, 1.85f, 0x11))
            val cardHi = shiftBrightness(card, 1.45f, 0x10)
            val surface = shiftBrightness(bg, 1.35f, 0x09)
            val nav = shiftBrightness(bg, 1.2f, 0x06)
            NexusVisualConfig(
                presetId = preset.id,
                customMode = true,
                accentArgb = accent,
                secondaryGlowArgb = secondary,
                bgArgb = bg,
                surfaceArgb = surface,
                cardArgb = card,
                cardHiArgb = cardHi,
                navArgb = nav,
                textArgb = 0xFFF8FAFC.toInt(),
                mutedArgb = 0xFF94A3B8.toInt(),
                cornerRadiusDp = radius,
                borderGlowAlpha = glow,
                vipApplied = true
            )
        } else {
            NexusVisualConfig(
                presetId = preset.id,
                customMode = false,
                accentArgb = preset.accent,
                secondaryGlowArgb = preset.accentLight,
                bgArgb = preset.bg,
                surfaceArgb = preset.surface,
                cardArgb = preset.card,
                cardHiArgb = preset.cardHi,
                navArgb = preset.nav,
                textArgb = preset.text,
                mutedArgb = preset.muted,
                cornerRadiusDp = radius,
                borderGlowAlpha = glow,
                vipApplied = vip && preset.isVip
            )
        }
        _visualConfigFlow.value = cfg
        return cfg
    }

    @JvmStatic
    fun selectThemePreset(context: Context, presetId: String): Boolean {
        val preset = THEME_PRESETS.firstOrNull { it.id == presetId } ?: THEME_PRESETS.first()
        val vip = isVipUnlocked(context)
        if (preset.isVip && !vip) return false
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_PRESET, preset.id)
            .putBoolean(KEY_CUSTOM_MODE, false)
            .apply()
        applyThemeToHomeConstants(context)
        return true
    }

    @JvmStatic
    fun saveCustomVisualStyle(
        context: Context,
        accentArgb: Int,
        secondaryArgb: Int,
        bgArgb: Int,
        cardArgb: Int,
        cornerRadiusDp: Int,
        borderGlowAlpha: Int
    ): Boolean {
        if (!isVipUnlocked(context)) return false
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CUSTOM_MODE, true)
            .putInt(KEY_CUSTOM_ACCENT, accentArgb)
            .putInt(KEY_CUSTOM_SECONDARY, secondaryArgb)
            .putInt(KEY_CUSTOM_BG, bgArgb)
            .putInt(KEY_CUSTOM_CARD, cardArgb)
            .putInt(KEY_CUSTOM_RADIUS, cornerRadiusDp.coerceIn(8, 26))
            .putInt(KEY_CUSTOM_GLOW, borderGlowAlpha.coerceIn(20, 180))
            .apply()
        applyThemeToHomeConstants(context)
        return true
    }

    @JvmStatic
    fun resetVisualCustomization(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_PRESET, "cyber_default")
            .putBoolean(KEY_CUSTOM_MODE, false)
            .putInt(KEY_CUSTOM_RADIUS, 16)
            .putInt(KEY_CUSTOM_GLOW, 48)
            .apply()
        applyThemeToHomeConstants(context)
    }

    @JvmStatic
    fun applyThemeToHomeConstants(context: Context?) {
        val cfg = currentVisualConfig(context)
        Home.BG = cfg.bgArgb
        Home.CARD = cfg.cardArgb
        Home.CARD_HI = cfg.cardHiArgb
        Home.NAV = cfg.navArgb
        Home.ACCENT = cfg.accentArgb
        Home.ACCENT_LIGHT = cfg.secondaryGlowArgb
        Home.BORDER = (cfg.secondaryGlowArgb and 0x00FFFFFF) or ((cfg.borderGlowAlpha and 0xFF) shl 24)
        Home.TEXT = cfg.textArgb
        Home.MUTED = cfg.mutedArgb
    }

    @JvmStatic
    fun badgeById(badgeId: String?): BadgeDef? {
        if (badgeId.isNullOrBlank()) return null
        return VIP_BADGES.firstOrNull { it.id == badgeId }
    }

    @JvmStatic
    fun selectedGlobalBadgeId(context: Context?): String {
        val ctx = context ?: App.app ?: return ""
        if (!isVipUnlocked(ctx)) return ""
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GLOBAL_BADGE, "")
            .orEmpty()
    }

    @JvmStatic
    fun setGlobalBadgeId(context: Context, badgeId: String): Boolean {
        if (!isVipUnlocked(context) && badgeId.isNotBlank()) return false
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GLOBAL_BADGE, badgeId)
            .apply()
        return true
    }

    @JvmStatic
    fun activeBadgeEmoji(context: Context?, profileBadgeId: String?): String {
        if (!isVipUnlocked(context)) return ""
        val chosen = profileBadgeId?.takeIf { it.isNotBlank() } ?: selectedGlobalBadgeId(context)
        val def = badgeById(chosen) ?: return "👑"
        return def.emoji
    }

    @JvmStatic
    fun activeBadgeLabel(context: Context?, profileBadgeId: String?): String {
        if (!isVipUnlocked(context)) return ""
        val chosen = profileBadgeId?.takeIf { it.isNotBlank() } ?: selectedGlobalBadgeId(context)
        val def = badgeById(chosen) ?: return "👑 VIP"
        return "${def.emoji} ${def.name}"
    }

    @JvmStatic
    fun showVipUpgradeDialog(activity: Activity?, featureReason: String) {
        if (activity == null || activity.isFinishing) return
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Home.BG)
            setPadding(dp(activity, 18), dp(activity, 14), dp(activity, 18), dp(activity, 12))
        }

        val banner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
            background = GradientDrawable().apply {
                setColor(0x26FBBF24)
                cornerRadius = dp(activity, 14).toFloat()
                setStroke(dp(activity, 1), 0x88FBBF24.toInt())
            }
        }
        banner.addView(TextView(activity).apply {
            text = "👑 $PLAN_NAME · ${String.format(Locale.US, "%.2f", PLAN_PRICE_USDT)} USDT / mes (BEP-20)"
            setTextColor(0xFFFBBF24.toInt())
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        banner.addView(TextView(activity).apply {
            text = featureReason
            setTextColor(Home.TEXT)
            textSize = 13f
            setPadding(0, dp(activity, 6), 0, 0)
        })
        box.addView(banner)

        box.addView(TextView(activity).apply {
            text = "\nIncluye en $PLAN_NAME:\n" +
                "• ⚡ Hasta 12 hilos simultáneos de descarga (Free: máx 2)\n" +
                "• 🚀 Conexión de descarga ilimitada (Free: máx 50 MB/s)\n" +
                "• 🎬 Contenido y torrents en 4K y más (Free: HD 1080p)\n" +
                "• 🛡️ Bloqueo parental con PIN, Patrón y Huella en perfiles adultos\n" +
                "• 👑 Insignias exclusivas para tus perfiles y comentarios\n" +
                "• 👥 Hasta 5 cuentas en este dispositivo con sesión persistente (Free: 1 cuenta)\n" +
                "• 🎨 Temas futuristas y personalización visual completa de la interfaz"
            setTextColor(Home.MUTED)
            textSize = 12.5f
        })

        AlertDialog.Builder(activity)
            .setTitle("Función VIP · $PLAN_NAME")
            .setView(box)
            .setPositiveButton("Ver Plan VIP (10 USDT/mes)") { _, _ ->
                activity.startActivity(NexusComposeActivity.open(activity, NexusComposeActivity.TAB_VIP))
            }
            .setNegativeButton("Seguir gratis", null)
            .show()
    }

    @JvmStatic
    fun showThemeCustomizerDialog(activity: Home?, onApplied: Runnable?) {
        if (activity == null || activity.isFinishing) return
        val vip = isVipUnlocked(activity)
        val cfg = currentVisualConfig(activity)

        val scroll = ScrollView(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Home.BG)
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
        }
        scroll.addView(root)

        root.addView(TextView(activity).apply {
            text = if (vip) {
                "👑 Modo Supporter VIP activo · Toca un tema o personaliza colores, bordes y radios en vivo."
            } else {
                "🔒 Los temas futuristas y la personalización visual forman parte de $PLAN_NAME (10.00 USDT/mes)."
            }
            setTextColor(if (vip) Home.GREEN else Home.AMBER)
            textSize = 12.5f
            setPadding(0, 0, 0, dp(activity, 10))
        })

        root.addView(TextView(activity).apply {
            text = "Temas Tecnológicos Predefinidos"
            setTextColor(Home.TEXT)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(activity, 6))
        })

        val selectedAccent = intArrayOf(cfg.accentArgb)
        val selectedSecondary = intArrayOf(cfg.secondaryGlowArgb)
        val selectedBg = intArrayOf(cfg.bgArgb)
        val selectedRadius = intArrayOf(cfg.cornerRadiusDp)
        val selectedGlow = intArrayOf(cfg.borderGlowAlpha)

        var activeDialog: AlertDialog? = null

        for (preset in THEME_PRESETS) {
            val isSel = !cfg.customMode && cfg.presetId == preset.id
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
                background = GradientDrawable().apply {
                    setColor(preset.card)
                    cornerRadius = dp(activity, 12).toFloat()
                    setStroke(dp(activity, if (isSel) 2 else 1), if (isSel) preset.accentLight else (preset.borderBase and 0x00FFFFFF) or 0x55000000)
                }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(activity, 8)
                }
            }
            val dot = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(preset.accentLight)
                    setStroke(dp(activity, 2), preset.accent)
                }
                layoutParams = LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 24)).apply {
                    rightMargin = dp(activity, 10)
                }
            }
            card.addView(dot)
            val txtCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            txtCol.addView(TextView(activity).apply {
                text = (if (preset.isVip) "👑 " else "") + preset.name + (if (isSel) "  ✓" else "")
                setTextColor(preset.text)
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            txtCol.addView(TextView(activity).apply {
                text = preset.tagline + (if (preset.isVip && !vip) " · Requiere VIP" else "")
                setTextColor(preset.muted)
                textSize = 11f
            })
            card.addView(txtCol)
            card.setOnClickListener {
                if (preset.isVip && !vip) {
                    activeDialog?.dismiss()
                    showVipUpgradeDialog(activity, "El tema «${preset.name}» es exclusivo de $PLAN_NAME.")
                    return@setOnClickListener
                }
                selectThemePreset(activity, preset.id)
                activeDialog?.dismiss()
                activity.applyVisualThemeColors()
                onApplied?.run()
                Toast.makeText(activity, "🎨 Tema aplicado: ${preset.name}", Toast.LENGTH_SHORT).show()
            }
            root.addView(card)
        }

        root.addView(TextView(activity).apply {
            text = "\nPersonalización Visual Libre (VIP)"
            setTextColor(Home.TEXT)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(activity, 4), 0, dp(activity, 6))
        })

        root.addView(TextView(activity).apply {
            text = "Color principal y acento neon:"
            setTextColor(Home.MUTED)
            textSize = 12f
        })
        root.addView(swatchRow(activity, CUSTOM_ACCENT_SWATCHES) { c ->
            selectedAccent[0] = c
            selectedSecondary[0] = shiftBrightness(c, 1.25f, 0x20)
        })

        root.addView(TextView(activity).apply {
            text = "Fondo oscuro base:"
            setTextColor(Home.MUTED)
            textSize = 12f
            setPadding(0, dp(activity, 8), 0, 0)
        })
        root.addView(swatchRow(activity, CUSTOM_BG_SWATCHES) { c ->
            selectedBg[0] = c
        })

        val radiusLbl = TextView(activity).apply {
            text = "Curvatura de tarjetas: ${selectedRadius[0]} dp"
            setTextColor(Home.MUTED)
            textSize = 12f
            setPadding(0, dp(activity, 10), 0, 2)
        }
        root.addView(radiusLbl)
        root.addView(SeekBar(activity).apply {
            max = 18 // 8..26
            progress = (selectedRadius[0] - 8).coerceIn(0, 18)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    selectedRadius[0] = 8 + p
                    radiusLbl.text = "Curvatura de tarjetas: ${selectedRadius[0]} dp"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        val glowLbl = TextView(activity).apply {
            text = "Intensidad de borde luminoso: ${selectedGlow[0]}"
            setTextColor(Home.MUTED)
            textSize = 12f
            setPadding(0, dp(activity, 8), 0, 2)
        }
        root.addView(glowLbl)
        root.addView(SeekBar(activity).apply {
            max = 160 // 20..180
            progress = (selectedGlow[0] - 20).coerceIn(0, 160)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    selectedGlow[0] = 20 + p
                    glowLbl.text = "Intensidad de borde luminoso: ${selectedGlow[0]}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        val builder = AlertDialog.Builder(activity)
            .setTitle("🎨 Temas VIP & Personalización")
            .setView(scroll)
            .setPositiveButton(if (vip) "Aplicar estilo libre" else "Obtener VIP (10 USDT)") { _, _ ->
                if (!vip) {
                    showVipUpgradeDialog(activity, "La personalización visual libre es exclusiva de $PLAN_NAME.")
                    return@setPositiveButton
                }
                val cardColor = shiftBrightness(selectedBg[0], 1.85f, 0x11)
                saveCustomVisualStyle(
                    activity,
                    selectedAccent[0],
                    selectedSecondary[0],
                    selectedBg[0],
                    cardColor,
                    selectedRadius[0],
                    selectedGlow[0]
                )
                activity.applyVisualThemeColors()
                onApplied?.run()
                Toast.makeText(activity, "✨ Apariencia personalizada aplicada", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Restaurar Cyber") { _, _ ->
                resetVisualCustomization(activity)
                activity.applyVisualThemeColors()
                onApplied?.run()
            }
            .setNegativeButton("Cerrar", null)

        activeDialog = builder.create()
        activeDialog.show()
    }

    private fun swatchRow(context: Context, colors: IntArray, onPick: (Int) -> Unit): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 6), 0, dp(context, 4))
            for (c in colors) {
                val btn = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                        setStroke(dp(context, 2), 0x66FFFFFF)
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30)).apply {
                        rightMargin = dp(context, 8)
                    }
                    setOnClickListener {
                        onPick(c)
                        Toast.makeText(context, "Color seleccionado", Toast.LENGTH_SHORT).show()
                    }
                }
                addView(btn)
            }
        }
    }

    private fun shiftBrightness(argb: Int, mult: Float, add: Int): Int {
        val r = (Color.red(argb) * mult + add).toInt().coerceIn(0, 255)
        val g = (Color.green(argb) * mult + add).toInt().coerceIn(0, 255)
        val b = (Color.blue(argb) * mult + add).toInt().coerceIn(0, 255)
        return Color.argb(255, r, g, b)
    }
}
