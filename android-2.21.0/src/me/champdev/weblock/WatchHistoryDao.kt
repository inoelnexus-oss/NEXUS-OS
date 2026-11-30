package me.champdev.weblock

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchHistoryDao {

    @Query("SELECT * FROM watch_history WHERE profile_id = :profileId ORDER BY updated_at DESC LIMIT :limit")
    fun observeHistory(profileId: String, limit: Int = 60): Flow<List<WatchHistoryEntity>>

    @Query(
        "SELECT * FROM watch_history " +
            "WHERE profile_id = :profileId AND completed = 0 AND (pos_ms > 0 OR updated_at > 0) " +
            "ORDER BY CASE WHEN pos_at > 0 THEN pos_at ELSE updated_at END DESC LIMIT :limit"
    )
    fun observeContinueWatching(profileId: String, limit: Int = 30): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM watch_history WHERE profile_id = :profileId ORDER BY updated_at DESC LIMIT :limit")
    suspend fun getAllForProfile(profileId: String, limit: Int = 60): List<WatchHistoryEntity>

    @Query(
        "SELECT * FROM watch_history " +
            "WHERE profile_id = :profileId AND completed = 0 AND pos_ms > 0 " +
            "ORDER BY pos_at DESC LIMIT :limit"
    )
    suspend fun getContinueWatching(profileId: String, limit: Int = 30): List<WatchHistoryEntity>

    @Query(
        "SELECT * FROM watch_history " +
            "WHERE profile_id = :profileId AND site = :site AND normalized_title = :normalizedTitle " +
            "LIMIT 1"
    )
    suspend fun findEntry(profileId: String, site: String, normalizedTitle: String): WatchHistoryEntity?

    @Query(
        "SELECT * FROM watch_history " +
            "WHERE profile_id = :profileId AND normalized_title = :normalizedTitle AND pos_episode = :posEpisode AND pos_at > 0 " +
            "ORDER BY pos_at DESC LIMIT 1"
    )
    suspend fun findBestResume(profileId: String, normalizedTitle: String, posEpisode: String): WatchHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<WatchHistoryEntity>)

    @Query(
        "UPDATE watch_history SET " +
            "pos_ms = :posMs, dur_ms = :durMs, pos_episode = :posEpisode, pos_at = :posAt, " +
            "updated_at = :posAt, completed = :completed " +
            "WHERE profile_id = :profileId AND site = :site AND normalized_title = :normalizedTitle"
    )
    suspend fun updatePlaybackPosition(
        profileId: String,
        site: String,
        normalizedTitle: String,
        posMs: Long,
        durMs: Long,
        posEpisode: String,
        posAt: Long,
        completed: Boolean
    )

    @Query("DELETE FROM watch_history WHERE profile_id = :profileId AND site = :site AND normalized_title = :normalizedTitle")
    suspend fun deleteEntry(profileId: String, site: String, normalizedTitle: String)

    @Query("DELETE FROM watch_history WHERE profile_id = :profileId")
    suspend fun clearProfile(profileId: String)

    @Query("SELECT COUNT(*) FROM watch_history WHERE profile_id = :profileId")
    suspend fun countForProfile(profileId: String): Int
}
