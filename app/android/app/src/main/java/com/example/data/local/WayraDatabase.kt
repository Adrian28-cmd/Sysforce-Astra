package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SavedPlaceEntity::class, WeatherAlarmEntity::class],
    version = 1,
    exportSchema = false
)
abstract class WayraDatabase : RoomDatabase() {
    abstract fun savedPlaceDao(): SavedPlaceDao
    abstract fun weatherAlarmDao(): WeatherAlarmDao

    companion object {
        @Volatile
        private var INSTANCE: WayraDatabase? = null

        fun getInstance(context: Context): WayraDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    WayraDatabase::class.java,
                    "wayrago_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
