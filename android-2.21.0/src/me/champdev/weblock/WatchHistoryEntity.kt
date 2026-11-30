package me.champdev.weblock

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "watch_history",
    primaryKeys = ["profile_id", "site", "normalized_title"],
    indices = [
        Index(value = ["profile_id", "updated_at"]),
        Index(value = ["profile_id", "completed", "pos_ms"]),
        Index(value = ["profile_id", "normalized_title"])
    ]
)
data class WatchHistoryEntity(
    @ColumnInfo(name = "profile_id") val profileId: String,
    @ColumnInfo(name = "site") val site: String,
    @ColumnInfo(name = "normalized_title") val normalizedTitle: String,
    @ColumnInfo(name = "site_url") val siteUrl: String = "",
    @ColumnInfo(name = "title") val title: String = "",
    @ColumnInfo(name = "url") val url: String = "",
    @ColumnInfo(name = "image") val image: String = "",
    @ColumnInfo(name = "episode") val episode: String = "",
    @ColumnInfo(name = "pos_ms") val posMs: Long = 0L,
    @ColumnInfo(name = "dur_ms") val durMs: Long = 0L,
    @ColumnInfo(name = "pos_episode") val posEpisode: String = "",
    @ColumnInfo(name = "pos_at") val posAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
    @ColumnInfo(name = "media_type") val mediaType: String = "movie",
    @ColumnInfo(name = "imdb_id") val imdbId: String = "",
    @ColumnInfo(name = "completed") val completed: Boolean = false
)
