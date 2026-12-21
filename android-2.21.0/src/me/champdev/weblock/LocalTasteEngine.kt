package me.champdev.weblock

import android.content.Context
import android.util.Log
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Motor local matemático de recomendaciones para Nexus OS (cero IA/LLM).
 * - Calcula matriz de similitud coseno ítem-ítem sobre vectores de co-ocurrencia.
 * - Combina afinidad por género/tag, filtrado colaborativo ítem-ítem, popularidad y exploración.
 * - Ajusta pesos dinámicamente según el historial del usuario (arranque en frío -> activo).
 * - Cachea interacciones, similitudes y pesos en Room/SQLite y sincroniza con Nhost GraphQL.
 */
object LocalTasteEngine {
    private const val TAG = "LocalTasteEngine"
    private const val LOCAL_USER_FALLBACK = "local_guest"
    private const val MAX_SIMILARITIES_STORED = 2000

    const val EVENT_LIKE = "like"
    const val EVENT_DISLIKE = "dislike"
    const val EVENT_VIEW_START = "view_start"
    const val EVENT_VIEW_COMPLETE = "view_complete"
    const val EVENT_SKIP = "skip"

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var lastSyncMs: Long = 0L

    data class TasteLabel(
        val name: String,
        val percent: Int,
        val rawScore: Float = 0f
    )

    data class DynamicWeights(
        val wGenre: Double,
        val wItemCf: Double,
        val wPop: Double,
        val wRandom: Double,
        val stage: String
    )

    data class CandidateItem(
        val itemId: String,
        val title: String,
        val genres: List<String>,
        val tags: List<String> = emptyList(),
        val popularity: Double = 0.5,
        val mediaType: String = "movie"
    )

    data class ScoredCandidate(
        val item: CandidateItem,
        val totalScore: Double,
        val genreAffinity: Double,
        val itemSimilarity: Double,
        val popularityScore: Double,
        val randomNoise: Double
    )

    data class RankingResult(
        val ranked: List<ScoredCandidate>,
        val weights: DynamicWeights
    )

    fun eventWeight(eventType: String): Double = when (eventType.trim().lowercase(Locale.ROOT)) {
        EVENT_LIKE -> 3.0
        EVENT_VIEW_COMPLETE -> 2.5
        EVENT_VIEW_START -> 0.8
        EVENT_SKIP -> -1.0
        EVENT_DISLIKE -> -3.0
        else -> 0.0
    }

    /**
     * Pesos dinámicos según cantidad de interacciones del usuario:
     * - Arranque en frío (< 3): prioriza popularidad global.
     * - Crecimiento (3..14): balancea género + similitud ítem-ítem.
     * - Activo (>= 15): prioriza filtrado colaborativo ítem-ítem + afinidad de género.
     */
    fun dynamicWeightsForCount(interactionCount: Int): DynamicWeights = when {
        interactionCount < 3 -> DynamicWeights(
            wGenre = 0.25,
            wItemCf = 0.05,
            wPop = 0.60,
            wRandom = 0.10,
            stage = "cold_start"
        )
        interactionCount < 15 -> DynamicWeights(
            wGenre = 0.40,
            wItemCf = 0.25,
            wPop = 0.25,
            wRandom = 0.10,
            stage = "growing"
        )
        else -> DynamicWeights(
            wGenre = 0.40,
            wItemCf = 0.42,
            wPop = 0.10,
            wRandom = 0.08,
            stage = "active"
        )
    }

    fun normalizeToken(raw: String): String {
        val clean = raw.trim().lowercase(Locale.ROOT)
        return when (clean) {
            "sci-fi", "science fiction", "ciencia ficcion", "ciencia ficción", "scifi" -> "ciencia ficción"
            "action", "accion", "acción" -> "acción"
            "horror", "terror" -> "terror"
            "romance", "romantic", "romántica", "romantica" -> "romance"
            "drama" -> "drama"
            "comedy", "comedia" -> "comedia"
            "documentary", "documental" -> "documental"
            "anime", "animation", "animacion", "animación" -> "animación"
            "thriller", "suspense", "suspenso" -> "suspenso"
            "fantasy", "fantasia", "fantasía" -> "fantasía"
            "adventure", "aventura" -> "aventura"
            "crime", "crimen" -> "crimen"
            "mystery", "misterio" -> "misterio"
            "family", "familiar" -> "familiar"
            else -> clean
        }
    }

    fun displayToken(token: String): String {
        val n = normalizeToken(token)
        if (n.isEmpty()) return ""
        return n.split(" ").joinToString(" ") { part ->
            if (part.isEmpty()) "" else part.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }
    }

    fun splitCsv(csv: String?): List<String> {
        if (csv.isNullOrBlank()) return emptyList()
        return csv.split(",", ";", "|", "/")
            .map { normalizeToken(it) }
            .filter { it.isNotEmpty() && it != "null" }
            .distinct()
    }

    /**
     * Calcula la similitud coseno entre dos vectores dispersos (userId -> peso).
     */
    fun cosineSimilarity(vecA: Map<String, Double>, vecB: Map<String, Double>): Double {
        if (vecA.isEmpty() || vecB.isEmpty()) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for ((k, vA) in vecA) {
            normA += vA * vA
            val vB = vecB[k]
            if (vB != null) dot += vA * vB
        }
        for (vB in vecB.values) normB += vB * vB
        val denom = sqrt(normA) * sqrt(normB)
        if (denom <= 1e-12) return 0.0
        return (dot / denom).coerceIn(-1.0, 1.0)
    }

    /**
     * Construye la matriz de similitud coseno ítem-ítem usando vectores de interacción usuario -> peso.
     */
    fun buildItemSimilarityMatrix(
        interactions: List<TasteInteractionEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, Map<String, Double>> {
        val itemUserVectors = HashMap<String, HashMap<String, Double>>()
        for (ev in interactions) {
            val w = eventWeight(ev.eventType)
            if (w <= 0.0 || ev.itemId.isBlank() || ev.userId.isBlank()) continue
            val vec = itemUserVectors.getOrPut(ev.itemId) { HashMap() }
            vec[ev.userId] = (vec[ev.userId] ?: 0.0) + w
        }

        val items = itemUserVectors.keys.toList()
        val matrix = HashMap<String, HashMap<String, Double>>()
        for (i in items.indices) {
            val a = items[i]
            val vecA = itemUserVectors[a] ?: continue
            for (j in i + 1 until items.size) {
                val b = items[j]
                val vecB = itemUserVectors[b] ?: continue
                val sim = cosineSimilarity(vecA, vecB)
                if (sim > 0.01) {
                    matrix.getOrPut(a) { HashMap() }[b] = sim
                    matrix.getOrPut(b) { HashMap() }[a] = sim
                }
            }
        }
        return matrix
    }

    fun matrixToEntities(
        matrix: Map<String, Map<String, Double>>,
        nowMs: Long = System.currentTimeMillis()
    ): List<ItemSimilarityEntity> {
        val out = ArrayList<ItemSimilarityEntity>()
        for ((itemA, neighbors) in matrix) {
            neighbors.entries
                .sortedByDescending { it.value }
                .take(25)
                .forEach { (itemB, score) ->
                    out.add(ItemSimilarityEntity(itemA, itemB, score.toFloat(), nowMs))
                }
        }
        return out.sortedByDescending { it.cosineScore }.take(MAX_SIMILARITIES_STORED)
    }

    /**
     * Calcula los pesos de género y tag para un usuario combinando sus interacciones locales
     * y los pesos opcionales descargados de `user_taste_profile`.
     */
    fun computeTasteScores(
        userInteractions: List<TasteInteractionEntity>,
        externalGenreWeights: Map<String, Double> = emptyMap(),
        externalTagWeights: Map<String, Double> = emptyMap()
    ): Pair<Map<String, Double>, Map<String, Double>> {
        val genreScores = HashMap<String, Double>()
        val tagScores = HashMap<String, Double>()

        externalGenreWeights.forEach { (k, v) ->
            val tok = normalizeToken(k)
            if (tok.isNotEmpty()) genreScores[tok] = (genreScores[tok] ?: 0.0) + v
        }
        externalTagWeights.forEach { (k, v) ->
            val tok = normalizeToken(k)
            if (tok.isNotEmpty()) tagScores[tok] = (tagScores[tok] ?: 0.0) + v
        }

        for (ev in userInteractions) {
            val w = eventWeight(ev.eventType)
            if (w == 0.0) continue
            for (g in splitCsv(ev.genresCsv)) {
                genreScores[g] = (genreScores[g] ?: 0.0) + w
            }
            for (t in splitCsv(ev.tagsCsv)) {
                tagScores[t] = (tagScores[t] ?: 0.0) + w
            }
        }
        return genreScores to tagScores
    }

    /**
     * Convierte un mapa de afinidades crudas a etiquetas con porcentaje relativo (0..100%).
     */
    fun toPercentageLabels(rawWeights: Map<String, Double>, maxItems: Int = 6): List<TasteLabel> {
        val positives = rawWeights.entries
            .filter { it.value > 0.0 && it.key.isNotBlank() }
            .sortedByDescending { it.value }
        if (positives.isEmpty()) return emptyList()
        val maxVal = positives.first().value
        return positives.take(maxItems).map { (token, score) ->
            val pct = ((score / maxVal) * 100.0).toInt().coerceIn(1, 100)
            TasteLabel(name = displayToken(token), percent = pct, rawScore = score.toFloat())
        }
    }

    /**
     * Función pura matemática de ranking híbrido:
     * score = (w_genre * genreAffinity) + (w_itemcf * itemSimilarity) + (w_pop * globalPopularity) + (w_random * random)
     */
    fun rankCandidates(
        userId: String,
        candidates: List<CandidateItem>,
        userInteractions: List<TasteInteractionEntity>,
        globalInteractions: List<TasteInteractionEntity> = userInteractions,
        precomputedMatrix: Map<String, Map<String, Double>>? = null,
        externalGenreWeights: Map<String, Double> = emptyMap(),
        externalTagWeights: Map<String, Double> = emptyMap(),
        randomSeed: Long? = null
    ): RankingResult {
        val weights = dynamicWeightsForCount(userInteractions.size)
        val matrix = precomputedMatrix ?: buildItemSimilarityMatrix(globalInteractions)
        val (genreScores, tagScores) = computeTasteScores(
            userInteractions = userInteractions,
            externalGenreWeights = externalGenreWeights,
            externalTagWeights = externalTagWeights
        )

        val maxGenreAbs = max(1.0, genreScores.values.maxOfOrNull { kotlin.math.abs(it) } ?: 1.0)
        val maxTagAbs = max(1.0, tagScores.values.maxOfOrNull { kotlin.math.abs(it) } ?: 1.0)

        // Popularidad global calculada desde interacciones positivas
        val itemPopRaw = HashMap<String, Double>()
        for (ev in globalInteractions) {
            val w = eventWeight(ev.eventType)
            if (w > 0.0 && ev.itemId.isNotBlank()) {
                itemPopRaw[ev.itemId] = (itemPopRaw[ev.itemId] ?: 0.0) + w
            }
        }
        val maxPopRaw = max(1.0, itemPopRaw.values.maxOrNull() ?: 1.0)

        // Historial neto por ítem del usuario (para item-CF y penalizar dislikes directos)
        val userItemWeights = HashMap<String, Double>()
        val dislikedItems = HashSet<String>()
        for (ev in userInteractions) {
            val w = eventWeight(ev.eventType)
            if (ev.itemId.isNotBlank()) {
                userItemWeights[ev.itemId] = (userItemWeights[ev.itemId] ?: 0.0) + w
                if (ev.eventType.equals(EVENT_DISLIKE, ignoreCase = true)) {
                    dislikedItems.add(ev.itemId)
                }
            }
        }

        val rng = if (randomSeed != null) Random(randomSeed) else Random(userId.hashCode() * 31L + userInteractions.size)

        val scored = candidates.map { item ->
            val normGenres = item.genres.map { normalizeToken(it) }.filter { it.isNotEmpty() }.distinct()
            val normTags = item.tags.map { normalizeToken(it) }.filter { it.isNotEmpty() }.distinct()

            val gScore = if (normGenres.isNotEmpty()) {
                val avg = normGenres.sumOf { (genreScores[it] ?: 0.0) / maxGenreAbs } / normGenres.size
                avg.coerceIn(-1.0, 1.0)
            } else 0.0

            val tScore = if (normTags.isNotEmpty()) {
                val avg = normTags.sumOf { (tagScores[it] ?: 0.0) / maxTagAbs } / normTags.size
                avg.coerceIn(-1.0, 1.0)
            } else 0.0

            val genreAffinity = if (normTags.isNotEmpty()) {
                (gScore * 0.72 + tScore * 0.28).coerceIn(-1.0, 1.0)
            } else {
                gScore.coerceIn(-1.0, 1.0)
            }

            // Similitud colaborativa ítem-ítem ponderada por interacciones positivas del usuario
            var simSum = 0.0
            var weightSum = 0.0
            val neighbors = matrix[item.itemId]
            if (!neighbors.isNullOrEmpty()) {
                for ((otherId, sim) in neighbors) {
                    val uw = userItemWeights[otherId] ?: continue
                    if (uw > 0.0) {
                        simSum += sim * uw
                        weightSum += uw
                    }
                }
            }
            val itemSimilarity = if (weightSum > 0.0) {
                (simSum / weightSum).coerceIn(0.0, 1.0)
            } else 0.0

            val eventPop = ((itemPopRaw[item.itemId] ?: 0.0) / maxPopRaw).coerceIn(0.0, 1.0)
            val popScore = if (itemPopRaw.containsKey(item.itemId)) {
                (eventPop * 0.65 + item.popularity.coerceIn(0.0, 1.0) * 0.35).coerceIn(0.0, 1.0)
            } else {
                item.popularity.coerceIn(0.0, 1.0)
            }

            val noise = rng.nextDouble(0.0, 1.0)
            var total = (weights.wGenre * genreAffinity) +
                (weights.wItemCf * itemSimilarity) +
                (weights.wPop * popScore) +
                (weights.wRandom * noise)

            // Penalización fuerte si el usuario marcó "No me gusta" en este ítem
            if (dislikedItems.contains(item.itemId)) {
                total -= 1.25
            }

            ScoredCandidate(
                item = item,
                totalScore = total,
                genreAffinity = genreAffinity,
                itemSimilarity = itemSimilarity,
                popularityScore = popScore,
                randomNoise = noise
            )
        }.sortedByDescending { it.totalScore }

        return RankingResult(ranked = scored, weights = weights)
    }

    @JvmStatic
    fun currentUserId(context: Context): String {
        val uid = runCatching { NhostVipManager.currentUserId(context) }.getOrDefault("")
        return uid.ifBlank { LOCAL_USER_FALLBACK }
    }

    @JvmStatic
    @JvmOverloads
    fun recordInteractionAsync(
        context: Context,
        itemId: String,
        eventType: String,
        title: String = "",
        genres: String = "",
        tags: String = "",
        mediaType: String = ""
    ) {
        if (itemId.isBlank() || eventType.isBlank()) return
        val appCtx = context.applicationContext
        App.io.execute {
            runCatching {
                runBlocking {
                    recordInteraction(appCtx, itemId, eventType, title, genres, tags, mediaType)
                }
            }.onFailure {
                Log.w(TAG, "recordInteractionAsync failed", it)
            }
        }
    }

    suspend fun recordInteraction(
        context: Context,
        itemId: String,
        eventType: String,
        title: String = "",
        genres: String = "",
        tags: String = "",
        mediaType: String = ""
    ): TasteInteractionEntity {
        val db = LocalTasteDatabase.getInstance(context)
        val dao = db.tasteDao()
        val userId = currentUserId(context)
        val now = System.currentTimeMillis()
        val entity = TasteInteractionEntity(
            id = UUID.randomUUID().toString(),
            userId = userId,
            itemId = itemId.trim(),
            eventType = eventType.trim().lowercase(Locale.ROOT),
            title = title.trim(),
            genresCsv = splitCsv(genres).joinToString(","),
            tagsCsv = splitCsv(tags).joinToString(","),
            timestampMs = now,
            synced = false
        )
        dao.upsertInteraction(entity)
        recomputeLocalCache(dao, userId)

        // Intentar enviar a Nhost GraphQL (sin bloquear ni fallar si está offline)
        if (NhostVipManager.hasSession(context)) {
            val metadata = JSONObject().apply {
                if (entity.title.isNotEmpty()) put("title", entity.title)
                if (entity.genresCsv.isNotEmpty()) put("genres", JSONArray(splitCsv(entity.genresCsv)))
                if (entity.tagsCsv.isNotEmpty()) put("tags", JSONArray(splitCsv(entity.tagsCsv)))
                if (mediaType.isNotBlank()) put("media_type", mediaType)
            }
            val ok = pushInteractionToNhost(context, entity.itemId, entity.eventType, metadata)
            if (ok) dao.markSynced(entity.id)
        }
        return entity
    }

    suspend fun recomputeLocalCache(
        dao: LocalTasteDao,
        userId: String,
        externalGenreWeights: Map<String, Double> = emptyMap(),
        externalTagWeights: Map<String, Double> = emptyMap()
    ) {
        val all = dao.getAllInteractions(limit = 2000)
        val userRows = all.filter { it.userId == userId }
        val now = System.currentTimeMillis()

        val matrix = buildItemSimilarityMatrix(all, now)
        val simEntities = matrixToEntities(matrix, now)
        dao.clearSimilarities()
        if (simEntities.isNotEmpty()) dao.upsertSimilarities(simEntities)

        val (gScores, tScores) = computeTasteScores(userRows, externalGenreWeights, externalTagWeights)
        val gLabels = toPercentageLabels(gScores, maxItems = 12)
        val tLabels = toPercentageLabels(tScores, maxItems = 12)
        dao.clearWeightsForUser(userId)
        val weightEntities = ArrayList<TasteWeightEntity>()
        gLabels.forEach {
            weightEntities.add(TasteWeightEntity(userId, "genre", it.name, it.percent, it.rawScore, now))
        }
        tLabels.forEach {
            weightEntities.add(TasteWeightEntity(userId, "tag", it.name, it.percent, it.rawScore, now))
        }
        if (weightEntities.isNotEmpty()) dao.upsertWeights(weightEntities)
    }

    @JvmStatic
    fun getUserReactionSync(context: Context, itemId: String): String {
        if (itemId.isBlank()) return ""
        return runCatching {
            runBlocking {
                val userId = currentUserId(context)
                LocalTasteDatabase.getInstance(context).tasteDao()
                    .getLatestReaction(userId, itemId.trim())?.eventType.orEmpty()
            }
        }.getOrDefault("")
    }

    suspend fun topGenreProfile(context: Context, maxItems: Int = 6): List<TasteLabel> {
        val dao = LocalTasteDatabase.getInstance(context).tasteDao()
        val userId = currentUserId(context)
        val cached = dao.getTopWeights(userId, "genre", maxItems)
        if (cached.isNotEmpty()) {
            return cached.map { TasteLabel(it.name, it.weightPct, it.rawScore) }
        }
        val userRows = dao.getUserInteractions(userId, 500)
        if (userRows.isEmpty()) return emptyList()
        val (gScores, _) = computeTasteScores(userRows)
        return toPercentageLabels(gScores, maxItems)
    }

    suspend fun topTagProfile(context: Context, maxItems: Int = 6): List<TasteLabel> {
        val dao = LocalTasteDatabase.getInstance(context).tasteDao()
        val userId = currentUserId(context)
        val cached = dao.getTopWeights(userId, "tag", maxItems)
        if (cached.isNotEmpty()) {
            return cached.map { TasteLabel(it.name, it.weightPct, it.rawScore) }
        }
        val userRows = dao.getUserInteractions(userId, 500)
        if (userRows.isEmpty()) return emptyList()
        val (_, tScores) = computeTasteScores(userRows)
        return toPercentageLabels(tScores, maxItems)
    }

    @JvmStatic
    @JvmName("rankCatalogForHome")
    internal fun rankCatalogForHome(
        context: Context,
        titles: List<Catalog.Title>,
        limit: Int = 14,
        exploreOffset: Boolean = false
    ): List<Catalog.Title> {
        if (titles.isEmpty()) return emptyList()
        val distinct = LinkedHashMap<String, Catalog.Title>()
        for (t in titles) {
            if (t.id.isNotBlank() && !distinct.containsKey(t.id)) {
                distinct[t.id] = t
            }
        }
        val uniqueList = distinct.values.toList()
        if (uniqueList.isEmpty()) return emptyList()

        return runCatching {
            runBlocking {
                val dao = LocalTasteDatabase.getInstance(context).tasteDao()
                val userId = currentUserId(context)
                val userRows = dao.getUserInteractions(userId, 500)
                val allRows = dao.getAllInteractions(2000)

                val simRows = dao.getAllSimilarities()
                val cachedMatrix = if (simRows.isNotEmpty()) {
                    HashMap<String, HashMap<String, Double>>().apply {
                        simRows.forEach { e ->
                            getOrPut(e.itemA) { HashMap() }[e.itemB] = e.cosineScore.toDouble()
                        }
                    }
                } else null

                val candidates = uniqueList.map { t ->
                    val ratingNum = t.rating.toDoubleOrNull() ?: 6.5
                    val pop = (ratingNum / 10.0).coerceIn(0.1, 1.0)
                    CandidateItem(
                        itemId = t.id,
                        title = t.name,
                        genres = splitCsv(t.genres),
                        tags = buildList {
                            if (t.anime) add("animación")
                            if (t.dorama) add("dorama")
                            if (t.series()) add("serie") else add("película")
                        },
                        popularity = pop,
                        mediaType = t.type
                    )
                }

                val ranked = rankCandidates(
                    userId = userId,
                    candidates = candidates,
                    userInteractions = userRows,
                    globalInteractions = allRows,
                    precomputedMatrix = cachedMatrix
                ).ranked

                val ordered = if (exploreOffset && ranked.size > limit) {
                    ranked.drop(min(6, ranked.size - limit)).take(limit)
                } else {
                    ranked.take(limit)
                }
                ordered.mapNotNull { distinct[it.item.itemId] }
            }
        }.getOrElse {
            uniqueList.take(limit)
        }
    }

    @JvmStatic
    fun syncFromNhostAsync(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSyncMs < 45_000L) return
        val appCtx = context.applicationContext
        if (!NhostVipManager.hasSession(appCtx)) return
        lastSyncMs = now
        App.io.execute {
            runCatching {
                runBlocking { syncFromNhost(appCtx) }
            }.onFailure {
                Log.w(TAG, "syncFromNhostAsync failed", it)
            }
        }
    }

    suspend fun syncFromNhost(context: Context): Boolean {
        val cfg = NhostVipManager.getConfig(context)
        val token = NhostVipManager.accessToken(context)
        val userId = NhostVipManager.currentUserId(context)
        if (!cfg.isConfigured || token.isBlank() || userId.isBlank()) return false

        val dao = LocalTasteDatabase.getInstance(context).tasteDao()

        // 1) Subir interacciones locales pendientes
        val unsynced = dao.getUnsyncedInteractions(userId, 40)
        for (row in unsynced) {
            val meta = JSONObject().apply {
                if (row.title.isNotEmpty()) put("title", row.title)
                if (row.genresCsv.isNotEmpty()) put("genres", JSONArray(splitCsv(row.genresCsv)))
                if (row.tagsCsv.isNotEmpty()) put("tags", JSONArray(splitCsv(row.tagsCsv)))
            }
            if (pushInteractionToNhost(context, row.itemId, row.eventType, meta)) {
                dao.markSynced(row.id)
            }
        }

        // 2) Descargar user_interactions + user_taste_profile del usuario
        val query = """
            query SyncTasteProfile {
              user_interactions(order_by: {created_at: desc}, limit: 250) {
                id
                user_id
                item_id
                event_type
                metadata
                created_at
              }
              user_taste_profile(limit: 1) {
                genre_weights
                tag_weights
                updated_at
              }
            }
        """.trimIndent()

        val resp = executeGraphql(cfg.graphqlUrl, token, query, JSONObject()) ?: return false
        val data = resp.optJSONObject("data") ?: return false

        val interactionsJson = data.optJSONArray("user_interactions") ?: JSONArray()
        val fetched = ArrayList<TasteInteractionEntity>()
        for (i in 0 until interactionsJson.length()) {
            val o = interactionsJson.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            val uid = o.optString("user_id").ifBlank { userId }
            val itemId = o.optString("item_id")
            if (itemId.isBlank()) continue
            val eventType = o.optString("event_type")
            if (eventType.isBlank()) continue
            val meta = o.optJSONObject("metadata")
            val genres = jsonArrayOrStringToCsv(meta?.opt("genres"))
            val tags = jsonArrayOrStringToCsv(meta?.opt("tags"))
            val title = meta?.optString("title").orEmpty()
            fetched.add(
                TasteInteractionEntity(
                    id = id,
                    userId = uid,
                    itemId = itemId,
                    eventType = eventType,
                    title = title,
                    genresCsv = genres,
                    tagsCsv = tags,
                    timestampMs = System.currentTimeMillis() - (i * 1000L),
                    synced = true
                )
            )
        }
        if (fetched.isNotEmpty()) dao.upsertInteractions(fetched)

        val extGenres = HashMap<String, Double>()
        val extTags = HashMap<String, Double>()
        val profArr = data.optJSONArray("user_taste_profile")
        val profObj = profArr?.optJSONObject(0)
        profObj?.optJSONObject("genre_weights")?.let { gObj ->
            gObj.keys().forEach { k -> extGenres[normalizeToken(k)] = gObj.optDouble(k, 0.0) }
        }
        profObj?.optJSONObject("tag_weights")?.let { tObj ->
            tObj.keys().forEach { k -> extTags[normalizeToken(k)] = tObj.optDouble(k, 0.0) }
        }

        recomputeLocalCache(dao, userId, extGenres, extTags)
        return true
    }

    private fun pushInteractionToNhost(
        context: Context,
        itemId: String,
        eventType: String,
        metadata: JSONObject
    ): Boolean {
        val cfg = NhostVipManager.getConfig(context)
        val token = NhostVipManager.accessToken(context)
        if (!cfg.isConfigured || token.isBlank()) return false

        val mutation = """
            mutation InsertInteraction(${'$'}item_id: String!, ${'$'}event_type: String!, ${'$'}metadata: jsonb!) {
              insert_user_interactions_one(object: {
                item_id: ${'$'}item_id,
                event_type: ${'$'}event_type,
                metadata: ${'$'}metadata
              }) {
                id
              }
            }
        """.trimIndent()
        val vars = JSONObject().apply {
            put("item_id", itemId)
            put("event_type", eventType)
            put("metadata", metadata)
        }
        val resp = executeGraphql(cfg.graphqlUrl, token, mutation, vars) ?: return false
        return resp.optJSONArray("errors") == null
    }

    private fun executeGraphql(
        graphqlUrl: String,
        token: String,
        query: String,
        variables: JSONObject
    ): JSONObject? {
        return runCatching {
            val payload = JSONObject().apply {
                put("query", query)
                put("variables", variables)
            }
            val req = Request.Builder()
                .url(graphqlUrl)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val body = res.body?.string().orEmpty()
                if (body.isBlank()) null else JSONObject(body)
            }
        }.getOrNull()
    }

    private fun jsonArrayOrStringToCsv(raw: Any?): String = when (raw) {
        is JSONArray -> buildList {
            for (i in 0 until raw.length()) {
                val tok = normalizeToken(raw.optString(i))
                if (tok.isNotEmpty()) add(tok)
            }
        }.distinct().joinToString(",")
        is String -> splitCsv(raw).joinToString(",")
        else -> ""
    }
}
