package me.champdev.weblock

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

@Entity(
    tableName = "taste_interactions",
    primaryKeys = ["id"]
)
data class TasteInteractionEntity(
    val id: String,
    val userId: String,
    val itemId: String,
    val eventType: String,
    val title: String = "",
    val genresCsv: String = "",
    val tagsCsv: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val synced: Boolean = false
)

@Entity(
    tableName = "item_similarity",
    primaryKeys = ["itemA", "itemB"]
)
data class ItemSimilarityEntity(
    val itemA: String,
    val itemB: String,
    val cosineScore: Float,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "taste_weights",
    primaryKeys = ["userId", "category", "name"]
)
data class TasteWeightEntity(
    val userId: String,
    val category: String, // "genre" or "tag"
    val name: String,
    val weightPct: Int,
    val rawScore: Float = 0f,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Dao
interface LocalTasteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInteraction(entity: TasteInteractionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInteractions(entities: List<TasteInteractionEntity>)

    @Query("SELECT * FROM taste_interactions WHERE userId = :userId ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getUserInteractions(userId: String, limit: Int = 500): List<TasteInteractionEntity>

    @Query("SELECT * FROM taste_interactions ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getAllInteractions(limit: Int = 2000): List<TasteInteractionEntity>

    @Query("SELECT * FROM taste_interactions WHERE userId = :userId AND itemId = :itemId AND eventType IN ('like', 'dislike') ORDER BY timestampMs DESC LIMIT 1")
    suspend fun getLatestReaction(userId: String, itemId: String): TasteInteractionEntity?

    @Query("SELECT * FROM taste_interactions WHERE synced = 0 AND userId = :userId ORDER BY timestampMs ASC LIMIT :limit")
    suspend fun getUnsyncedInteractions(userId: String, limit: Int = 50): List<TasteInteractionEntity>

    @Query("UPDATE taste_interactions SET synced = 1 WHERE id = :id")
    suspend fun markSynced(id: String)

    @Query("DELETE FROM item_similarity")
    suspend fun clearSimilarities()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSimilarities(entities: List<ItemSimilarityEntity>)

    @Query("SELECT * FROM item_similarity WHERE itemA = :itemId ORDER BY cosineScore DESC LIMIT :limit")
    suspend fun getSimilarItems(itemId: String, limit: Int = 50): List<ItemSimilarityEntity>

    @Query("SELECT * FROM item_similarity ORDER BY cosineScore DESC")
    suspend fun getAllSimilarities(): List<ItemSimilarityEntity>

    @Query("DELETE FROM taste_weights WHERE userId = :userId")
    suspend fun clearWeightsForUser(userId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWeights(entities: List<TasteWeightEntity>)

    @Query("SELECT * FROM taste_weights WHERE userId = :userId AND category = :category ORDER BY weightPct DESC, rawScore DESC LIMIT :limit")
    suspend fun getTopWeights(userId: String, category: String = "genre", limit: Int = 10): List<TasteWeightEntity>
}

@Database(
    entities = [
        TasteInteractionEntity::class,
        ItemSimilarityEntity::class,
        TasteWeightEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class LocalTasteDatabase : RoomDatabase() {
    abstract fun tasteDao(): LocalTasteDao

    companion object {
        @Volatile
        private var INSTANCE: LocalTasteDatabase? = null

        fun getInstance(context: Context): LocalTasteDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalTasteDatabase::class.java,
                    "nexus_local_taste.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }

        fun inMemoryForTest(context: Context): LocalTasteDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                LocalTasteDatabase::class.java
            ).allowMainThreadQueries().build()
        }
    }
}
