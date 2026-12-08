package com.example.ui.state

import com.example.data.model.CordilleraBounds
import com.example.data.model.LocalityProfile
import com.example.data.model.WayraCatalog
import com.example.data.model.WeatherConditionType
import com.example.data.remote.SysforceLocality
import java.text.Normalizer
import kotlin.math.roundToInt

data class MappedLocalityItem(
    val sysforceLocality: SysforceLocality?,
    val mapProfile: LocalityProfile,
    val stableId: String?,
    val isDemo: Boolean
)

object SysforceLocalityMapper {
    private val DEMO_PREFIX_REGEX = Regex("^(?i)demo\\s*[—–\\-:]\\s*")

    fun cleanDisplayName(raw: String): String {
        val cleaned = raw.trim().replace(DEMO_PREFIX_REGEX, "").trim()
        return cleaned.ifBlank { raw.trim() }
    }

    private fun normalize(s: String): String =
        Normalizer.normalize(cleanDisplayName(s).lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

    fun findCatalogGeoReference(name: String): LocalityProfile? {
        val norm = normalize(name)
        if (norm.isBlank()) return null
        return WayraCatalog.localities.firstOrNull { normalize(it.name) == norm }
            ?: WayraCatalog.localities.firstOrNull {
                val cn = normalize(it.name)
                cn.contains(norm) || norm.contains(cn)
            }
    }

    fun toMappedList(sysforceLocalities: List<SysforceLocality>): List<MappedLocalityItem> {
        return sysforceLocalities.map { sf ->
            val displayName = cleanDisplayName(sf.name)
            val ref = findCatalogGeoReference(displayName)
            val lat = sf.latitude ?: ref?.latitude ?: CordilleraBounds.centerLat
            val lon = sf.longitude ?: ref?.longitude ?: CordilleraBounds.centerLon
            val elev = sf.elevationMeters ?: ref?.elevationMeters ?: 0
            val elevText = formatMetersShort(elev)
            val rawRegion = sf.region?.takeIf {
                it.isNotBlank() &&
                    !it.contains("datos sintéticos", ignoreCase = true) &&
                    !it.trim().startsWith("DEMO", ignoreCase = true)
            }
            val region = rawRegion ?: ref?.regionLabel ?: "Áncash"
            val subtitle = buildString {
                if (elev > 0) append("${formatMetersLong(elev)} · ")
                append(region)
                if (sf.hasDemoFlag) append(" · Datos de prueba")
            }

            val profile = LocalityProfile(
                name = displayName,
                regionLabel = region,
                elevationMeters = elev,
                elevationFormatted = elevText,
                tempCelsius = sf.tempCelsius?.roundToInt() ?: 0,
                humidityPercent = sf.humidityPercent ?: 0,
                windKmh = sf.windKmh?.roundToInt() ?: 0,
                windDirectionLabel = "—",
                conditionDesc = "Cordillera Blanca",
                feltLabel = "—",
                subtitleMeta = subtitle,
                conditionType = WeatherConditionType.PARTLY_CLOUDY,
                latitude = lat,
                longitude = lon,
                pinX = ((lon - CordilleraBounds.WEST_LON) / (CordilleraBounds.EAST_LON - CordilleraBounds.WEST_LON))
                    .toFloat().coerceIn(0.05f, 0.95f),
                pinY = ((CordilleraBounds.NORTH_LAT - lat) / (CordilleraBounds.NORTH_LAT - CordilleraBounds.SOUTH_LAT))
                    .toFloat().coerceIn(0.05f, 0.95f),
                camRotX = ref?.camRotX ?: 24f,
                camRotZ = ref?.camRotZ ?: 0f,
                camZoom = ref?.camZoom ?: 1.38f,
                coldX = ref?.coldX ?: 0.5f,
                coldY = ref?.coldY ?: 0.5f,
                warmth = ref?.warmth ?: 0f,
                pois = ref?.pois ?: emptyList(),
                showInLocalityPicker = true,
                showInExploreMap = true
            )

            MappedLocalityItem(
                sysforceLocality = sf,
                mapProfile = profile,
                stableId = sf.id,
                isDemo = sf.hasDemoFlag
            )
        }
    }

    fun buildLivePinTemps(state: SysforceUiState): Map<String, Float?> {
        val map = mutableMapOf<String, Float?>()
        state.localities.forEach { loc ->
            if (loc.tempCelsius != null) {
                map[loc.name] = loc.tempCelsius
                map[cleanDisplayName(loc.name)] = loc.tempCelsius
            }
        }
        val pkg = state.currentPackage
        if (pkg != null && pkg.dataAvailable) {
            pkg.nearbyLocalities.forEach { near ->
                if (near.tempCelsius != null) {
                    map[near.name] = near.tempCelsius
                    map[cleanDisplayName(near.name)] = near.tempCelsius
                }
            }
            val latestTemp = pkg.latestEstimate?.tempCelsius
            val pkgName = pkg.locality?.name ?: state.selectedLocalityName
            if (latestTemp != null) {
                map[pkgName] = latestTemp
                map[cleanDisplayName(pkgName)] = latestTemp
            }
        }
        return map
    }

    fun formatMetersShort(meters: Int): String {
        if (meters <= 0) return "—"
        val s = meters.toString()
        return if (s.length == 4) "${s[0]},${s.substring(1)} m" else "$s m"
    }

    fun formatMetersLong(meters: Int): String {
        if (meters <= 0) return "Sin altitud"
        val s = meters.toString()
        return if (s.length == 4) "${s[0]},${s.substring(1)} metros" else "$s metros"
    }
}
