package me.champdev.weblock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalTasteEngineTest {

    private lateinit var db: LocalTasteDatabase
    private lateinit var dao: LocalTasteDao

    private val catalog = listOf(
        LocalTasteEngine.CandidateItem("sf1", "Interstellar", listOf("Ciencia Ficción", "Drama"), listOf("espacio", "película"), 0.90),
        LocalTasteEngine.CandidateItem("sf2", "Blade Runner 2049", listOf("Ciencia Ficción", "Suspenso"), listOf("cyberpunk", "película"), 0.85),
        LocalTasteEngine.CandidateItem("sf3", "Dune", listOf("Ciencia Ficción", "Aventura"), listOf("espacio", "película"), 0.88),
        LocalTasteEngine.CandidateItem("ho1", "The Conjuring", listOf("Terror", "Misterio"), listOf("sobrenatural", "película"), 0.82),
        LocalTasteEngine.CandidateItem("ho2", "Hereditary", listOf("Terror", "Drama"), listOf("sobrenatural", "película"), 0.80),
        LocalTasteEngine.CandidateItem("ho3", "Get Out", listOf("Terror", "Suspenso"), listOf("psicológico", "película"), 0.86),
        LocalTasteEngine.CandidateItem("ro1", "Pride & Prejudice", listOf("Romance", "Drama"), listOf("clásico", "película"), 0.79),
        LocalTasteEngine.CandidateItem("ro2", "La La Land", listOf("Romance", "Comedia"), listOf("musical", "película"), 0.84),
        LocalTasteEngine.CandidateItem("ro3", "Crash Landing on You", listOf("Romance", "Comedia"), listOf("dorama", "serie"), 0.87),
        LocalTasteEngine.CandidateItem("an1", "Attack on Titan", listOf("Animación", "Acción"), listOf("anime", "serie"), 0.93),
        LocalTasteEngine.CandidateItem("an2", "Demon Slayer", listOf("Animación", "Fantasía"), listOf("anime", "serie"), 0.91),
        LocalTasteEngine.CandidateItem("an3", "Jujutsu Kaisen", listOf("Animación", "Acción"), listOf("anime", "serie"), 0.89),
        LocalTasteEngine.CandidateItem("dc1", "Planet Earth II", listOf("Documental", "Familiar"), listOf("naturaleza", "serie"), 0.92),
        LocalTasteEngine.CandidateItem("dc2", "Our Planet", listOf("Documental", "Aventura"), listOf("naturaleza", "serie"), 0.85),
        LocalTasteEngine.CandidateItem("co1", "Superbad", listOf("Comedia"), listOf("humor", "película"), 0.77)
    )

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = LocalTasteDatabase.inMemoryForTest(ctx)
        dao = db.tasteDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun interaction(
        id: String,
        userId: String,
        itemId: String,
        event: String,
        genres: String,
        tags: String = ""
    ) = TasteInteractionEntity(
        id = id,
        userId = userId,
        itemId = itemId,
        eventType = event,
        title = itemId,
        genresCsv = genres,
        tagsCsv = tags,
        timestampMs = System.currentTimeMillis(),
        synced = true
    )

    @Test
    fun fiveUsers_receiveDistinctCoherentRecommendations_andRoomCachesCosineMatrix() = runBlocking {
        // 5 usuarios con gustos bien diferenciados + compañeros para co-ocurrencia colaborativa
        val allInteractions = listOf(
            // Usuario 1: Sci-Fi fan
            interaction("u1_1", "u1_scifi", "sf1", "like", "ciencia ficción,drama", "espacio"),
            interaction("u1_2", "u1_scifi", "sf2", "view_complete", "ciencia ficción,suspenso", "cyberpunk"),
            interaction("u1_3", "u1_scifi", "ho1", "dislike", "terror,misterio", "sobrenatural"),
            // Par colaborativo Sci-Fi (vincula sf1/sf2 -> sf3)
            interaction("p1_1", "peer_scifi", "sf1", "like", "ciencia ficción,drama", "espacio"),
            interaction("p1_2", "peer_scifi", "sf2", "like", "ciencia ficción,suspenso", "cyberpunk"),
            interaction("p1_3", "peer_scifi", "sf3", "like", "ciencia ficción,aventura", "espacio"),

            // Usuario 2: Terror fan
            interaction("u2_1", "u2_horror", "ho1", "like", "terror,misterio", "sobrenatural"),
            interaction("u2_2", "u2_horror", "ho2", "view_complete", "terror,drama", "sobrenatural"),
            interaction("u2_3", "u2_horror", "ro1", "dislike", "romance,drama", "clásico"),
            interaction("p2_1", "peer_horror", "ho1", "like", "terror,misterio", "sobrenatural"),
            interaction("p2_2", "peer_horror", "ho2", "like", "terror,drama", "sobrenatural"),
            interaction("p2_3", "peer_horror", "ho3", "like", "terror,suspenso", "psicológico"),

            // Usuario 3: Romance/Dorama fan
            interaction("u3_1", "u3_romance", "ro1", "like", "romance,drama", "clásico"),
            interaction("u3_2", "u3_romance", "ro2", "view_complete", "romance,comedia", "musical"),
            interaction("u3_3", "u3_romance", "an1", "skip", "animación,acción", "anime"),
            interaction("p3_1", "peer_romance", "ro1", "like", "romance,drama", "clásico"),
            interaction("p3_2", "peer_romance", "ro3", "like", "romance,comedia", "dorama"),

            // Usuario 4: Anime/Acción fan
            interaction("u4_1", "u4_anime", "an1", "like", "animación,acción", "anime"),
            interaction("u4_2", "u4_anime", "an2", "view_complete", "animación,fantasía", "anime"),
            interaction("u4_3", "u4_anime", "dc1", "dislike", "documental,familiar", "naturaleza"),
            interaction("p4_1", "peer_anime", "an1", "like", "animación,acción", "anime"),
            interaction("p4_2", "peer_anime", "an3", "like", "animación,acción", "anime"),

            // Usuario 5: Documentales fan
            interaction("u5_1", "u5_doc", "dc1", "like", "documental,familiar", "naturaleza"),
            interaction("u5_2", "u5_doc", "dc2", "view_complete", "documental,aventura", "naturaleza"),
            interaction("u5_3", "u5_doc", "ho2", "dislike", "terror,drama", "sobrenatural"),
            interaction("p5_1", "peer_doc", "dc1", "like", "documental,familiar", "naturaleza"),
            interaction("p5_2", "peer_doc", "dc2", "like", "documental,aventura", "naturaleza")
        )

        dao.upsertInteractions(allInteractions)
        LocalTasteEngine.recomputeLocalCache(dao, "u1_scifi")

        // Verificar que la matriz de similitud coseno quedó cacheada en Room
        val sfNeighbors = dao.getSimilarItems("sf1", 10)
        assertTrue("Expected sf1 to have cached cosine similarity neighbors", sfNeighbors.isNotEmpty())
        assertTrue("Expected sf3 in sf1 neighbors", sfNeighbors.any { it.itemB == "sf3" && it.cosineScore > 0.4f })

        val users = listOf("u1_scifi", "u2_horror", "u3_romance", "u4_anime", "u5_doc")
        val expectedGenre = mapOf(
            "u1_scifi" to "Ciencia Ficción",
            "u2_horror" to "Terror",
            "u3_romance" to "Romance",
            "u4_anime" to "Animación",
            "u5_doc" to "Documental"
        )

        val topRecsByUser = mutableMapOf<String, List<String>>()
        for (uid in users) {
            val uRows = allInteractions.filter { it.userId == uid }
            val result = LocalTasteEngine.rankCandidates(
                userId = uid,
                candidates = catalog,
                userInteractions = uRows,
                globalInteractions = allInteractions,
                randomSeed = 42L
            )
            val top3 = result.ranked.take(3)
            topRecsByUser[uid] = top3.map { it.item.itemId }
            val want = expectedGenre[uid]!!
            assertTrue(
                "User $uid top recommendations ${top3.map { it.item.title }} should feature $want",
                top3.count { it.item.genres.contains(want) } >= 2
            )
        }

        // Los 5 usuarios deben recibir listas Top-1 distintas entre sí
        val distinctTop1 = topRecsByUser.values.map { it.first() }.toSet()
        assertEquals("All 5 users should have distinct #1 recommendations", 5, distinctTop1.size)

        // Verificar etiquetas de porcentaje para Perfil de Gustos
        val u1TopWeights = dao.getTopWeights("u1_scifi", "genre", 5)
        assertTrue(u1TopWeights.isNotEmpty())
        assertEquals("Ciencia Ficción", u1TopWeights.first().name)
        assertEquals(100, u1TopWeights.first().weightPct)
    }

    @Test
    fun dynamicWeights_adaptFromColdStartToActive_andNewLikeShiftsRanking() {
        val cold = LocalTasteEngine.dynamicWeightsForCount(0)
        val growing = LocalTasteEngine.dynamicWeightsForCount(6)
        val active = LocalTasteEngine.dynamicWeightsForCount(20)

        assertEquals("cold_start", cold.stage)
        assertTrue("Cold start should prioritize global popularity", cold.wPop > cold.wGenre && cold.wPop > cold.wItemCf)

        assertEquals("growing", growing.stage)
        assertTrue("Growing stage should increase genre/itemCF weight", growing.wGenre + growing.wItemCf > cold.wGenre + cold.wItemCf)

        assertEquals("active", active.stage)
        assertTrue("Active stage should prioritize item-CF + genre over popularity", active.wItemCf > active.wPop && active.wGenre > active.wPop)

        // Arranque en frío: domina popularidad (an1 = 0.93)
        val beforeRes = LocalTasteEngine.rankCandidates(
            userId = "u_shift",
            candidates = catalog,
            userInteractions = emptyList(),
            globalInteractions = emptyList(),
            randomSeed = 7L
        )
        val beforeTopId = beforeRes.ranked.first().item.itemId
        assertNotEquals("co1", beforeTopId)

        // Tras dar 3 'like' a Comedia + Documental, el ranking debe cambiar inmediatamente
        val afterInteractions = listOf(
            interaction("l1", "u_shift", "co1", "like", "comedia", "humor"),
            interaction("l2", "u_shift", "ro2", "like", "romance,comedia", "musical"),
            interaction("l3", "u_shift", "ro3", "like", "romance,comedia", "dorama")
        )
        val afterRes = LocalTasteEngine.rankCandidates(
            userId = "u_shift",
            candidates = catalog,
            userInteractions = afterInteractions,
            globalInteractions = afterInteractions,
            randomSeed = 7L
        )
        val afterTopId = afterRes.ranked.first().item.itemId
        assertNotEquals("New 'like' interactions should shift top recommendation", beforeTopId, afterTopId)
        assertTrue(
            "Top recommendation should reflect newly liked comedy/romance genre",
            afterTopId in setOf("ro2", "ro3", "co1")
        )
    }
}
