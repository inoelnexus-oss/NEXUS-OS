package me.champdev.weblock

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [WatchHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class WatchHistoryDatabase : RoomDatabase() {
    abstract fun watchHistoryDao(): WatchHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: WatchHistoryDatabase? = null

        fun getInstance(context: Context): WatchHistoryDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    WatchHistoryDatabase::class.java,
                    "nexus_watch_history.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }

        fun inMemoryForTest(context: Context): WatchHistoryDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                WatchHistoryDatabase::class.java
            ).allowMainThreadQueries().build()
        }
    }
}
