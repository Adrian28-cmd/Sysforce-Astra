package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedPlaceDao {
    @Query("SELECT * FROM saved_places ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<SavedPlaceEntity>>

    @Query("SELECT COUNT(*) FROM saved_places")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(place: SavedPlaceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(places: List<SavedPlaceEntity>)

    @Query("DELETE FROM saved_places WHERE id = :id")
    suspend fun deleteById(id: Int)
}

@Dao
interface WeatherAlarmDao {
    @Query("SELECT * FROM weather_alarms ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<WeatherAlarmEntity>>

    @Query("SELECT COUNT(*) FROM weather_alarms")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(alarm: WeatherAlarmEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(alarms: List<WeatherAlarmEntity>)

    @Query("UPDATE weather_alarms SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Int, enabled: Boolean)

    @Query("DELETE FROM weather_alarms WHERE id = :id")
    suspend fun deleteById(id: Int)
}
