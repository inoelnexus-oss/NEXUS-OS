package me.champdev.weblock

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.regex.Pattern

/**
 * Gestor de comentarios por película, serie, anime o dorama.
 * - Solo permite texto normal, emojis normales y emojis/símbolos raros o kaomoji.
 * - Bloquea estrictamente fotos, enlaces de imágenes, data:image, URIs file:// o content:// y HTML.
 * - Funciona sin cuenta obligatoria (almacenamiento local) y sincroniza con Appwrite si hay sesión.
 */
object ContentCommentsManager {

    private const val PREFS_NAME = "nexus_content_comments_prefs"
    private const val MAX_LEN = 500
    private const val MAX_PER_TITLE = 80
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val FORBIDDEN_PHOTO_OR_LINK_PATTERNS: List<Pattern> = listOf(
        Pattern.compile("(?i)data\\s*:\\s*(image|video|audio)/"),
        Pattern.compile("(?i)<\\s*(img|image|picture|svg|video|iframe|script)\\b"),
        Pattern.compile("(?i)<\\s*/?[a-z][^>]*>"),
        Pattern.compile("(?i)!\\[[^\\]]*]\\([^)]*\\)"),
        Pattern.compile("(?i)\\[img\\b"),
        Pattern.compile("(?i)(?:content|file|asset)://"),
        Pattern.compile("(?i)(?:/storage/|/sdcard/|dcim/)"),
        Pattern.compile("(?i)https?://"),
        Pattern.compile("(?i)\\S+\\.(?:jpg|jpeg|png|webp|gif|bmp|svg|avif|heic)(?:\\?\\S*)?")
    )

    @JvmField
    val QUICK_NORMAL_AND_RARE_EMOJIS: List<String> = listOf(
        "🔥", "❤️", "😂", "😭", "🤯", "👑", "⚡", "👀", "💀", "🍿",
        "👾", "🛸", "🧬", "☄️", "👁️👄👁️", "ʕ•ᴥ•ʔ", "¯\\_(ツ)_/¯",
        "(╯°□°）╯︵ ┻━┻", "✧･ﾟ:*✧", "꧁༺⚡༻꧂", "༼ つ ◕_◕ ༽つ", "𒀱"
    )

    data class ValidationResult(
        val valid: Boolean,
        val sanitizedText: String = "",
        val errorMessage: String = ""
    )

    @JvmStatic
    fun normalizeContentId(rawId: String?, type: String?, title: String?): String {
        val cleanId = rawId?.trim().orEmpty()
        if (cleanId.isNotEmpty() && !cleanId.equals("null", ignoreCase = true)) {
            return cleanId.take(150)
        }
        val t = type?.trim().orEmpty().ifEmpty { "movie" }
        val n = title?.trim()?.lowercase(Locale.ROOT)?.replace(Regex("\\s+"), "_").orEmpty()
        return "$t:$n".take(150)
    }

    @JvmStatic
    fun validateCommentText(rawInput: String?): ValidationResult {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return ValidationResult(false, "", "Escribe un comentario con texto o emojis antes de publicar.")
        }
        val collapsed = trimmed.replace(Regex("\r\n?"), "\n").replace(Regex("\n{3,}"), "\n\n")
        if (collapsed.length > MAX_LEN) {
            return ValidationResult(false, "", "Máximo $MAX_LEN caracteres por comentario.")
        }
        for (pat in FORBIDDEN_PHOTO_OR_LINK_PATTERNS) {
            if (pat.matcher(collapsed).find()) {
                return ValidationResult(
                    false,
                    "",
                    "🚫 No se permiten fotos, imágenes ni enlaces. Solo texto, emojis normales y emojis raros."
                )
            }
        }
        return ValidationResult(true, collapsed, "")
    }

    @JvmStatic
    fun loadLocalComments(context: Context?, contentId: String): List<CloudComment> {
        val ctx = context ?: App.app ?: return emptyList()
        if (contentId.isBlank()) return emptyList()
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("comments_$contentId", "[]").orEmpty()
        val out = ArrayList<CloudComment>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val txt = o.optString("text", "")
                if (txt.isBlank()) continue
                out.add(
                    CloudComment(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        contentId = o.optString("contentId", contentId),
                        contentTitle = o.optString("contentTitle", ""),
                        contentType = o.optString("contentType", "movie"),
                        userId = o.optString("userId", ""),
                        authorName = o.optString("authorName", "Invitado Nexus"),
                        authorBadge = o.optString("authorBadge", ""),
                        text = txt,
                        createdAt = o.optString("createdAt", ""),
                        syncedToCloud = o.optBoolean("synced", false)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun saveLocalComments(context: Context, contentId: String, list: List<CloudComment>) {
        val arr = JSONArray()
        for (c in list.take(MAX_PER_TITLE)) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("contentId", c.contentId)
                    .put("contentTitle", c.contentTitle)
                    .put("contentType", c.contentType)
                    .put("userId", c.userId)
                    .put("authorName", c.authorName)
                    .put("authorBadge", c.authorBadge)
                    .put("text", c.text)
                    .put("createdAt", c.createdAt)
                    .put("synced", c.syncedToCloud)
            )
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("comments_$contentId", arr.toString())
            .apply()
    }

    @JvmStatic
    fun loadAndSyncComments(
        context: Context,
        contentId: String,
        onResult: (List<CloudComment>) -> Unit
    ) {
        val local = loadLocalComments(context, contentId)
        scope.launch {
            val cloud = AppwriteVipManager.fetchComments(context, contentId)
            val merged = mergeComments(cloud, local)
            if (cloud.isNotEmpty()) {
                saveLocalComments(context, contentId, merged)
            }
            withContext(Dispatchers.Main) {
                onResult(merged)
            }
        }
    }

    @JvmStatic
    fun submitComment(
        context: Context,
        contentId: String,
        contentTitle: String,
        contentType: String,
        rawText: String,
        onComplete: (Boolean, String, List<CloudComment>) -> Unit
    ) {
        val validation = validateCommentText(rawText)
        if (!validation.valid) {
            onComplete(false, validation.errorMessage, loadLocalComments(context, contentId))
            return
        }

        val profile = try {
            Profiles.current()
        } catch (_: Throwable) {
            null
        }
        val authorName = profile?.name?.takeIf { it.isNotBlank() } ?: "Invitado Nexus"
        val badgeEmoji = NexusVipEntitlements.activeBadgeEmoji(context, profile?.vipBadgeId)
        val nowIso = isoUtcNow()

        val newComment = CloudComment(
            id = "loc_" + UUID.randomUUID().toString().replace("-", "").take(16),
            contentId = contentId,
            contentTitle = contentTitle.take(180),
            contentType = contentType.ifBlank { "movie" },
            userId = "",
            authorName = authorName,
            authorBadge = badgeEmoji,
            text = validation.sanitizedText,
            createdAt = nowIso,
            syncedToCloud = false
        )

        val currentLocal = loadLocalComments(context, contentId).toMutableList()
        currentLocal.add(0, newComment)
        saveLocalComments(context, contentId, currentLocal)

        scope.launch {
            val cloudCreated = AppwriteVipManager.postComment(context, newComment)
            val updated = loadLocalComments(context, contentId).toMutableList()
            if (cloudCreated != null) {
                val idx = updated.indexOfFirst { it.id == newComment.id }
                if (idx >= 0) updated[idx] = cloudCreated
                saveLocalComments(context, contentId, updated)
            }
            val msg = if (cloudCreated != null) {
                "✓ Comentario publicado y sincronizado"
            } else {
                "✓ Comentario publicado"
            }
            withContext(Dispatchers.Main) {
                onComplete(true, msg, updated)
            }
        }
    }

    private fun mergeComments(cloud: List<CloudComment>, local: List<CloudComment>): List<CloudComment> {
        if (cloud.isEmpty()) return local
        val seenIds = HashSet<String>()
        val seenSignatures = HashSet<String>()
        val merged = ArrayList<CloudComment>()
        for (c in cloud) {
            if (seenIds.add(c.id)) {
                seenSignatures.add("${c.authorName}|${c.text}|${c.createdAt.take(16)}")
                merged.add(c)
            }
        }
        for (c in local) {
            val sig = "${c.authorName}|${c.text}|${c.createdAt.take(16)}"
            if (!c.syncedToCloud && seenIds.add(c.id) && seenSignatures.add(sig)) {
                merged.add(c)
            }
        }
        return merged.sortedByDescending { it.createdAt }.take(MAX_PER_TITLE)
    }

    @JvmStatic
    fun formatTimestamp(iso: String?): String {
        if (iso.isNullOrBlank()) return "Ahora"
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = sdf.parse(iso.take(19)) ?: return iso.take(10)
            SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(parsed)
        } catch (_: Exception) {
            iso.take(16).replace("T", " ")
        }
    }

    private fun isoUtcNow(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }
}
