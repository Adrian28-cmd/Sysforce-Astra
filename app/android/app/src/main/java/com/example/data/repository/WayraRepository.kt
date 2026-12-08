package com.example.data.repository

import com.example.data.local.SavedPlaceDao
import com.example.data.local.SavedPlaceEntity
import com.example.data.local.WeatherAlarmDao
import com.example.data.local.WeatherAlarmEntity
import kotlinx.coroutines.flow.Flow

class WayraRepository(
    private val savedPlaceDao: SavedPlaceDao,
    private val weatherAlarmDao: WeatherAlarmDao
) {
    val savedPlaces: Flow<List<SavedPlaceEntity>> = savedPlaceDao.observeAll()
    val weatherAlarms: Flow<List<WeatherAlarmEntity>> = weatherAlarmDao.observeAll()

    suspend fun ensureSeeded() {
        if (savedPlaceDao.count() == 0) {
            val baseTime = System.currentTimeMillis()
            savedPlaceDao.insertAll(
                listOf(
                    SavedPlaceEntity(
                        shortName = "Mi casa",
                        localityName = "Huaraz",
                        iconType = "home",
                        tempCelsius = Int.MIN_VALUE,
                        humidityPercent = -1,
                        windKmh = -1,
                        statusLabel = "Marcador guardado",
                        isSynced = false,
                        createdAt = baseTime + 400
                    ),
                    SavedPlaceEntity(
                        shortName = "Mi comunidad",
                        localityName = "Carhuaz",
                        iconType = "groups",
                        tempCelsius = Int.MIN_VALUE,
                        humidityPercent = -1,
                        windKmh = -1,
                        statusLabel = "Marcador guardado",
                        isSynced = false,
                        createdAt = baseTime + 300
                    ),
                    SavedPlaceEntity(
                        shortName = "Mi chacra",
                        localityName = "Yungay",
                        iconType = "agriculture",
                        tempCelsius = Int.MIN_VALUE,
                        humidityPercent = -1,
                        windKmh = -1,
                        statusLabel = "Marcador guardado",
                        isSynced = false,
                        createdAt = baseTime + 200
                    ),
                    SavedPlaceEntity(
                        shortName = "Mi trabajo",
                        localityName = "Chavín",
                        iconType = "work",
                        tempCelsius = Int.MIN_VALUE,
                        humidityPercent = -1,
                        windKmh = -1,
                        statusLabel = "Marcador guardado",
                        isSynced = false,
                        createdAt = baseTime + 100
                    )
                )
            )
        }
        if (weatherAlarmDao.count() == 0) {
            val baseTime = System.currentTimeMillis()
            weatherAlarmDao.insertAll(
                listOf(
                    WeatherAlarmEntity(
                        title = "Menos de 2 °C",
                        subtitle = "Huaraz · Activa",
                        thresholdValue = 2,
                        isWindAlarm = false,
                        isEnabled = true,
                        createdAt = baseTime + 200
                    ),
                    WeatherAlarmEntity(
                        title = "Viento mayor a 30 km/h",
                        subtitle = "Mi chacra · Activa",
                        thresholdValue = 30,
                        isWindAlarm = true,
                        isEnabled = true,
                        createdAt = baseTime + 100
                    )
                )
            )
        }
    }

    suspend fun addSavedPlace(shortName: String, localityName: String) {
        savedPlaceDao.insert(
            SavedPlaceEntity(
                shortName = shortName.ifBlank { "Mi nuevo lugar" },
                localityName = localityName,
                iconType = "place",
                tempCelsius = Int.MIN_VALUE,
                humidityPercent = -1,
                windKmh = -1,
                statusLabel = "Marcador guardado",
                isSynced = false
            )
        )
    }

    suspend fun deleteSavedPlace(id: Int) {
        savedPlaceDao.deleteById(id)
    }

    suspend fun addTemperatureAlarm(thresholdCelsius: Int, placeName: String) {
        weatherAlarmDao.insert(
            WeatherAlarmEntity(
                title = "Menos de $thresholdCelsius °C",
                subtitle = "$placeName · Activa",
                thresholdValue = thresholdCelsius,
                isWindAlarm = false,
                isEnabled = true
            )
        )
    }

    suspend fun toggleAlarm(id: Int, enabled: Boolean) {
        weatherAlarmDao.setEnabled(id, enabled)
    }
}
