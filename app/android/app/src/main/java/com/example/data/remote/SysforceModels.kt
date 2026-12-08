package com.example.data.remote

import com.example.data.model.CordilleraBounds
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

enum class DataSourceKind(val label: String) {
    DEMO("Datos de prueba"),
    MODEL_ESTIMATE("Estimación del modelo"),
    OBSERVED("Observación medida"),
    PUBLISHED("Datos publicados")
}

data class DemoWindowInfo(
    val active: Boolean,
    val expiresAt: String?,
    val demoLabel: String?
)

data class SysforceManifest(
    val backendVersion: String?,
    val modelVersion: String?,
    val gridVersion: String?,
    val dataAvailable: Boolean,
    val demoWindow: DemoWindowInfo?,
    val isDemo: Boolean,
    val quality: String?,
    val demoLabel: String?,
    val validAt: String?,
    val expiresAt: String?,
    val tempUnit: String? = "C",
    val windUnit: String? = "km/h"
) {
    val hasDemoFlag: Boolean
        get() = isDemo ||
            quality.equals("demo", ignoreCase = true) ||
            !demoLabel.isNullOrBlank() ||
            (demoWindow?.active == true)
}

data class SysforceLocality(
    val id: String,
    val name: String,
    val region: String?,
    val latitude: Double?,
    val longitude: Double?,
    val elevationMeters: Int?,
    val isDemo: Boolean,
    val quality: String?,
    val demoLabel: String?,
    val dataAvailable: Boolean?,
    val validAt: String?,
    val expiresAt: String?,
    val modelVersion: String?,
    val gridVersion: String?,
    val tempCelsius: Float? = null,
    val humidityPercent: Int? = null,
    val windKmh: Float? = null,
    val gridRow: Int? = null,
    val gridCol: Int? = null
) {
    val hasDemoFlag: Boolean
        get() = isDemo || quality.equals("demo", ignoreCase = true) || !demoLabel.isNullOrBlank()
}

data class SysforceEstimate(
    val tempCelsius: Float?,
    val humidityPercent: Int?,
    val windKmh: Float?,
    val windDirDeg: Float?,
    val windDirLabel: String?,
    val conditionDesc: String?,
    val feltLabel: String?,
    val elevationMeters: Int?,
    val validAt: String?,
    val expiresAt: String?,
    val quality: String?,
    val isDemo: Boolean,
    val demoLabel: String?,
    val modelVersion: String?,
    val gridVersion: String?,
    val sourceKind: DataSourceKind
) {
    val hasDemoFlag: Boolean
        get() = isDemo || quality.equals("demo", ignoreCase = true) || !demoLabel.isNullOrBlank()

    val hasNumericMetrics: Boolean
        get() = tempCelsius != null || humidityPercent != null || windKmh != null
}

data class SysforceHistoryPoint(
    val validAt: String?,
    val label: String,
    val tempCelsius: Float?,
    val humidityPercent: Float?,
    val windKmh: Float?,
    val windDirDeg: Float?,
    val windDirName: String?,
    val quality: String?,
    val isDemo: Boolean,
    val demoLabel: String?,
    val modelVersion: String?,
    val gridVersion: String?,
    val expiresAt: String?
) {
    val hasDemoFlag: Boolean
        get() = isDemo || quality.equals("demo", ignoreCase = true) || !demoLabel.isNullOrBlank()
}

data class SysforceAlert(
    val id: String,
    val title: String,
    val valueText: String,
    val timeText: String,
    val placeName: String,
    val summary: String,
    val recommendation: String,
    val isFrost: Boolean,
    val isActive: Boolean,
    val validAt: String?,
    val expiresAt: String?,
    val quality: String?,
    val isDemo: Boolean,
    val demoLabel: String?,
    val modelVersion: String?,
    val gridVersion: String?
) {
    val hasDemoFlag: Boolean
        get() = isDemo || quality.equals("demo", ignoreCase = true) || !demoLabel.isNullOrBlank()
}

data class GridBounds(
    val northLat: Double = CordilleraBounds.NORTH_LAT,
    val southLat: Double = CordilleraBounds.SOUTH_LAT,
    val eastLon: Double = CordilleraBounds.EAST_LON,
    val westLon: Double = CordilleraBounds.WEST_LON
) {
    fun contains(lat: Double, lon: Double): Boolean =
        lat in southLat..northLat && lon in westLon..eastLon
}

data class GridAssetRef(
    val url: String,
    val assetKey: String,
    val rows: Int,
    val cols: Int,
    val channels: Int,
    val row0IsNorth: Boolean,
    val bounds: GridBounds
)

data class SysforceMapLayerInfo(
    val id: String,
    val title: String?,
    val tileUrlTemplate: String?,
    val imageUrl: String?,
    val minZoom: Float?,
    val maxZoom: Float?
)

data class SysforceMapManifest(
    val validAt: String?,
    val expiresAt: String?,
    val modelVersion: String?,
    val gridVersion: String?,
    val quality: String?,
    val isDemo: Boolean,
    val demoLabel: String?,
    val dataAvailable: Boolean,
    val layers: List<SysforceMapLayerInfo>,
    val northLat: Double?,
    val southLat: Double?,
    val eastLon: Double?,
    val westLon: Double?,
    val manifestUrl: String? = null,
    val staticAssetId: String? = null,
    val gfsGridRef: GridAssetRef? = null,
    val outputGridRef: GridAssetRef? = null,
    val terrainRef: GridAssetRef? = null
) {
    val hasDemoFlag: Boolean
        get() = isDemo || quality.equals("demo", ignoreCase = true) || !demoLabel.isNullOrBlank()

    val resolvedBounds: GridBounds
        get() = GridBounds(
            northLat = northLat ?: CordilleraBounds.NORTH_LAT,
            southLat = southLat ?: CordilleraBounds.SOUTH_LAT,
            eastLon = eastLon ?: CordilleraBounds.EAST_LON,
            westLon = westLon ?: CordilleraBounds.WEST_LON
        )
}

/**
 * Spatial weather or DEM grid matrix decoded from server `.npz` assets.
 * For 4-channel weather grids, channel order is: 0=RH (%), 1=T (K or °C), 2=U (m/s), 3=V (m/s).
 * For 1-channel terrain grids, channel 0 is elevation in meters.
 */
data class WeatherGrid2D(
    val rows: Int,
    val cols: Int,
    val channels: Int,
    val row0IsNorth: Boolean,
    val bounds: GridBounds,
    val data: FloatArray
) {
    fun rawAt(row: Int, col: Int, channel: Int = 0): Float {
        if (row !in 0 until rows || col !in 0 until cols || channel !in 0 until channels) return Float.NaN
        val idx = ((row * cols) + col) * channels + channel
        return if (idx in data.indices) data[idx] else Float.NaN
    }

    fun cellBounds(row: Int, col: Int): GridBounds {
        val dLat = (bounds.northLat - bounds.southLat) / rows.coerceAtLeast(1)
        val dLon = (bounds.eastLon - bounds.westLon) / cols.coerceAtLeast(1)
        val west = bounds.westLon + col * dLon
        val east = west + dLon
        val (south, north) = if (row0IsNorth) {
            val n = bounds.northLat - row * dLat
            (n - dLat) to n
        } else {
            val s = bounds.southLat + row * dLat
            s to (s + dLat)
        }
        return GridBounds(northLat = north, southLat = south, eastLon = east, westLon = west)
    }

    fun rowColForLatLon(lat: Double, lon: Double): Pair<Int, Int>? {
        if (!bounds.contains(lat, lon) || rows <= 0 || cols <= 0) return null
        val nx = ((lon - bounds.westLon) / (bounds.eastLon - bounds.westLon)).coerceIn(0.0, 0.999999)
        val col = floor(nx * cols).toInt().coerceIn(0, cols - 1)
        val nyFromNorth = ((bounds.northLat - lat) / (bounds.northLat - bounds.southLat)).coerceIn(0.0, 0.999999)
        val row = if (row0IsNorth) {
            floor(nyFromNorth * rows).toInt().coerceIn(0, rows - 1)
        } else {
            val nyFromSouth = 1.0 - nyFromNorth
            floor(nyFromSouth * rows).toInt().coerceIn(0, rows - 1)
        }
        return row to col
    }

    fun temperatureCelsiusAt(row: Int, col: Int): Float? {
        val t = if (channels >= 2) rawAt(row, col, 1) else rawAt(row, col, 0)
        if (!t.isFinite()) return null
        return if (t > 150f) t - 273.15f else t
    }

    fun humidityPctAt(row: Int, col: Int): Float? {
        val rh = rawAt(row, col, 0)
        if (!rh.isFinite()) return null
        val pct = if (rh in 0f..1.2f) rh * 100f else rh
        return pct.coerceIn(0f, 100f)
    }

    fun windKmhAt(row: Int, col: Int): Float? {
        if (channels < 4) return null
        val u = rawAt(row, col, 2)
        val v = rawAt(row, col, 3)
        if (!u.isFinite() || !v.isFinite()) return null
        return hypot(u, v) * 3.6f
    }

    fun windVectorAt(row: Int, col: Int): Pair<Float, Float>? {
        if (channels < 4) return null
        val u = rawAt(row, col, 2)
        val v = rawAt(row, col, 3)
        if (!u.isFinite() || !v.isFinite()) return null
        return u to v
    }

    fun windDirDegAt(row: Int, col: Int): Float? {
        val (u, v) = windVectorAt(row, col) ?: return null
        val deg = (Math.toDegrees(atan2(-u.toDouble(), -v.toDouble())) + 360.0) % 360.0
        return deg.toFloat()
    }

    fun elevationMetersAt(row: Int, col: Int): Float? {
        val elev = rawAt(row, col, 0)
        return if (elev.isFinite()) elev else null
    }

    fun minMax(extractor: (Int, Int) -> Float?): Pair<Float, Float>? {
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val v = extractor(r, c) ?: continue
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
        }
        return if (minV.isFinite() && maxV.isFinite()) minV to maxV else null
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WeatherGrid2D) return false
        return rows == other.rows &&
            cols == other.cols &&
            channels == other.channels &&
            row0IsNorth == other.row0IsNorth &&
            bounds == other.bounds &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = rows
        result = 31 * result + cols
        result = 31 * result + channels
        result = 31 * result + row0IsNorth.hashCode()
        result = 31 * result + bounds.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data class ServerMapGridBundle(
    val validAt: String?,
    val modelVersion: String?,
    val gridVersion: String?,
    val isDemo: Boolean,
    val gfsGrid: WeatherGrid2D?,
    val outputGrid: WeatherGrid2D?,
    val demGrid: WeatherGrid2D?
) {
    val hasAnyGrid: Boolean
        get() = gfsGrid != null || outputGrid != null || demGrid != null
}

data class SysforceLocalityPackage(
    val localityId: String,
    val locality: SysforceLocality?,
    val dataAvailable: Boolean,
    val latestEstimate: SysforceEstimate?,
    val hourlyHistory: List<SysforceHistoryPoint>,
    val dailyHistory: List<SysforceHistoryPoint>,
    val nearbyLocalities: List<SysforceLocality>,
    val alerts: List<SysforceAlert>,
    val mapManifest: SysforceMapManifest?,
    val quality: String?,
    val isDemo: Boolean,
    val demoLabel: String?,
    val expiresAt: String?,
    val validAt: String?,
    val modelVersion: String?,
    val gridVersion: String?
) {
    val hasDemoFlag: Boolean
        get() = isDemo ||
            quality.equals("demo", ignoreCase = true) ||
            !demoLabel.isNullOrBlank() ||
            (locality?.hasDemoFlag == true) ||
            (latestEstimate?.hasDemoFlag == true) ||
            (mapManifest?.hasDemoFlag == true) ||
            hourlyHistory.any { it.hasDemoFlag } ||
            dailyHistory.any { it.hasDemoFlag } ||
            alerts.any { it.hasDemoFlag }
}

sealed interface SysforceResult<out T> {
    data class Success<T>(val data: T) : SysforceResult<T>
    data class NoPublishedData(val code: String, val message: String) : SysforceResult<Nothing>
    data class NetworkError(val message: String, val httpCode: Int? = null) : SysforceResult<Nothing>
}

sealed interface LoadState<out T> {
    data object Idle : LoadState<Nothing>
    data object Loading : LoadState<Nothing>
    data class Success<T>(val data: T) : LoadState<T>
    data class NoData(val code: String, val message: String) : LoadState<Nothing>
    data class Error(val message: String) : LoadState<Nothing>
}
