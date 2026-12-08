package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val shortName: String,
    val localityName: String,
    val iconType: String,
    val tempCelsius: Int,
    val humidityPercent: Int,
    val windKmh: Int,
    val statusLabel: String,
    val isSynced: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "weather_alarms")
data class WeatherAlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val subtitle: String,
    val thresholdValue: Int,
    val isWindAlarm: Boolean = false,
    val isEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)
