package com.example.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlin.math.roundToInt

private data class QualityMeta(
    val qualityStatus: String?,
    val isDemo: Boolean,
    val demoLabel: String?,
    val expiresAt: String?
)

class SysforceJsonParser(
    moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
) {
    private val mapType = Types.newParameterizedType(
        Map::class.java,
        String::class.java,
        Any::class.java
    )
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(mapType)

    private val listType = Types.newParameterizedType(List::class.java, Any::class.java)
    private val listAdapter = moshi.adapter<List<Any?>>(listType)

    fun parseErrorDetail(rawJson: String?): Pair<String?, String?> {
        if (rawJson.isNullOrBlank()) return null to null
        val root = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull() ?: return null to null
        val detailAny = root["detail"]
        return when (detailAny) {
            is Map<*, *> -> {
                val m = detailAny.toStringMap()
                m.strAny("code", "error_code") to (m.strAny("message", "detail", "error"))
            }
            is String -> null to detailAny
            else -> root.strAny("code") to root.strAny("message")
        }
    }

    fun parseHealthz(rawJson: String?): Boolean {
        if (rawJson.isNullOrBlank()) return true
        val root = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull() ?: return true
        val ok = root.boolAny("ok", "healthy", "alive")
        if (ok != null) return ok
        val status = root.strAny("status")?.lowercase()
        return status == null || status in setOf("ok", "healthy", "up", "alive")
    }

    fun parseManifest(rawJson: String): SysforceManifest {
        val rawRoot = mapAdapter.fromJson(rawJson).orEmpty()
        val root = unwrapPayload(rawRoot, "manifest", "data", "payload", "result")
        val demoWinMap = root.mapAny("demo_window", "demoWindow")
        val demoWin = demoWinMap?.let {
            DemoWindowInfo(
                active = it.boolAny("active", "enabled") ?: false,
                expiresAt = it.strAny("expires_at", "expiresAt"),
                demoLabel = it.strAny("demo_label", "demoLabel", "label")
                    ?: root.strAny("demo_label", "demoLabel")
            )
        }
        val modelMap = root.mapAny("model")
        val gridMap = root.mapAny("grid")
        val publicUnitsMap = root.mapAny("public_units", "publicUnits")
        val unitsMap = root.mapAny("units")

        val qMeta = root.readQualityMeta(demoWin = demoWin)
        val explicitDataAvailable = root.boolAny("data_available", "dataAvailable", "available", "has_data")
        val dataAvailable = explicitDataAvailable ?: (demoWin?.active == true || !root.strAny("valid_at", "valid_time").isNullOrBlank())

        return SysforceManifest(
            backendVersion = root.strAny("backend_version", "version", "api_version", "service_version"),
            modelVersion = root.strAny("model_version", "modelVersion") ?: modelMap?.strAny("version", "model_version"),
            gridVersion = root.strAny("grid_version", "gridVersion") ?: gridMap?.strAny("version", "grid_version"),
            dataAvailable = dataAvailable,
            demoWindow = demoWin,
            isDemo = qMeta.isDemo,
            quality = qMeta.qualityStatus,
            demoLabel = qMeta.demoLabel,
            validAt = root.strAny("valid_at", "validAt", "valid_time"),
            expiresAt = qMeta.expiresAt ?: demoWin?.expiresAt,
            tempUnit = publicUnitsMap?.strAny("temperature", "T", "temp")
                ?: unitsMap?.strAny("T", "temperature")
                ?: "°C",
            windUnit = publicUnitsMap?.strAny("wind_speed", "wind")
                ?: unitsMap?.strAny("U", "wind")
                ?: "km/h"
        )
    }

    fun parseLocalities(rawJson: String): List<SysforceLocality> {
        val trimmed = rawJson.trim()
        val items: List<Map<String, Any?>> = if (trimmed.startsWith("[")) {
            listAdapter.fromJson(trimmed).orEmpty().mapNotNull { it.asStringMapOrNull() }
        } else {
            val root = mapAdapter.fromJson(trimmed).orEmpty()
            val arr = root.listOrNull("localities")
                ?: root.listOrNull("items")
                ?: root.listOrNull("data")
                ?: root.listOrNull("results")
                ?: emptyList()
            arr.mapNotNull { it.asStringMapOrNull() }
        }
        return items.mapNotNull { parseLocalityMap(it) }
    }

    fun parseMapManifest(rawJson: String): SysforceMapManifest {
        val rawRoot = mapAdapter.fromJson(rawJson).orEmpty()
        val root = unwrapPayload(rawRoot, "map_manifest", "manifest", "data", "payload", "result")
        val manifestMap = root.mapAny("map_manifest", "manifest") ?: root
        return parseMapManifestMap(manifestMap, fallbackParent = root)
    }

    fun parseLatestEstimate(rawJson: String): SysforceEstimate {
        val rawRoot = mapAdapter.fromJson(rawJson).orEmpty()
        val root = unwrapPayload(rawRoot, "data", "payload", "result")
        val estMap = root.mapAny(
            "latest_estimate",
            "latest",
            "estimate",
            "current",
            "current_estimate",
            "observation",
            "weather"
        ) ?: root
        return parseEstimateMap(estMap, fallbackParent = root)
    }

    fun parseAlertsResponse(
        localityId: String,
        defaultPlace: String,
        rawJson: String
    ): List<SysforceAlert> {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return emptyList()
        if (trimmed.startsWith("[")) {
            val list = listAdapter.fromJson(trimmed).orEmpty().mapNotNull { it.asStringMapOrNull() }
            return list.mapIndexed { idx, m -> parseAlertMap(m, defaultPlace, idx, emptyMap(), true) }
        }
        val rawRoot = mapAdapter.fromJson(trimmed).orEmpty()
        val root = unwrapPayload(rawRoot, "data", "payload", "result")
        val items = root.listOrNull("items") ?: root.listOrNull("alerts")
        if (items != null) {
            return items.mapNotNull { it.asStringMapOrNull() }
                .mapIndexed { idx, m -> parseAlertMap(m, defaultPlace, idx, root, true) }
        }
        return extractAlerts(root = root, latestMap = null, defaultPlace = defaultPlace)
    }

    fun parseLocalityPackage(localityId: String, rawJson: String): SysforceLocalityPackage {
        val rawRoot = mapAdapter.fromJson(rawJson).orEmpty()
        val root = unwrapPayload(rawRoot, "package", "data", "payload", "result")
        val qMeta = root.readQualityMeta()
        val validAt = root.strAny("valid_at", "validAt", "valid_time")
        val modelVersion = root.strAny("model_version", "modelVersion")
        val gridVersion = root.strAny("grid_version", "gridVersion")

        val locMap = root.mapAny("locality", "location", "place")
        val locality = locMap?.let { parseLocalityMap(it, fallbackParent = root) }
            ?: if (root.strAny("name", "locality_name", "locality_id", "id") != null) {
                parseLocalityMap(root)
            } else {
                null
            }

        val latestMap = root.mapAny(
            "latest_estimate",
            "latest",
            "current",
            "current_estimate",
            "estimate",
            "observation",
            "latest_observation",
            "weather"
        )
        val latestEstimate = latestMap?.let { parseEstimateMap(it, fallbackParent = root) }
            ?: if (root.hasEstimateMetricKeys()) parseEstimateMap(root, fallbackParent = rawRoot) else null

        val hourlyRaw = extractHistoryList(
            root,
            "hourly_history",
            "hourly",
            "hourly_estimates",
            "history_hourly",
            "history"
        )
        val hourlyList = hourlyRaw
            .map { parseHistoryPoint(it, fallbackParent = root, isDaily = false) }
            .sortedBy { it.validAt?.let { v -> SysforceTimeUtils.parseUtcAnyMillis(v) } ?: Long.MAX_VALUE }

        val dailyRaw = extractHistoryList(
            root,
            "daily_history",
            "daily",
            "daily_estimates",
            "history_daily"
        )
        val dailyList = dailyRaw
            .map { parseHistoryPoint(it, fallbackParent = root, isDaily = true) }
            .sortedBy { it.validAt?.let { v -> SysforceTimeUtils.parseUtcAnyMillis(v) } ?: Long.MAX_VALUE }

        val nearby = (root.listOrNull("nearby_localities") ?: root.listOrNull("nearby").orEmpty())
            .mapNotNull { it.asStringMapOrNull() }
            .mapNotNull { parseLocalityMap(it, fallbackParent = root) }

        val placeDisplay = locality?.name ?: localityId
        val alertsList = extractAlerts(
            root = root,
            latestMap = latestMap,
            defaultPlace = placeDisplay
        )

        val mapManifest = root.mapAny("map_manifest", "map")?.let {
            parseMapManifestMap(it, fallbackParent = root)
        }

        val dataStatusStr = root.strAny("data_status", "status")?.lowercase()
        val dataAvailable = when (dataStatusStr) {
            "no_data", "unavailable", "empty" -> false
            "available", "ok" -> root.boolAny("data_available", "dataAvailable")
                ?: (latestEstimate != null || hourlyList.isNotEmpty() || dailyList.isNotEmpty() || alertsList.isNotEmpty() || mapManifest != null)
            else -> root.boolAny("data_available", "dataAvailable")
                ?: (latestEstimate != null || hourlyList.isNotEmpty() || dailyList.isNotEmpty() || alertsList.isNotEmpty())
        }

        return SysforceLocalityPackage(
            localityId = locality?.id ?: localityId,
            locality = locality,
            dataAvailable = dataAvailable,
            latestEstimate = latestEstimate,
            hourlyHistory = hourlyList,
            dailyHistory = dailyList,
            nearbyLocalities = nearby,
            alerts = alertsList,
            mapManifest = mapManifest,
            quality = qMeta.qualityStatus ?: latestEstimate?.quality,
            isDemo = qMeta.isDemo || (latestEstimate?.hasDemoFlag == true),
            demoLabel = qMeta.demoLabel ?: latestEstimate?.demoLabel,
            expiresAt = qMeta.expiresAt ?: latestEstimate?.expiresAt,
            validAt = validAt ?: latestEstimate?.validAt,
            modelVersion = modelVersion ?: latestEstimate?.modelVersion,
            gridVersion = gridVersion ?: latestEstimate?.gridVersion
        )
    }

    private fun parseLocalityMap(
        m: Map<String, Any?>,
        fallbackParent: Map<String, Any?> = emptyMap()
    ): SysforceLocality? {
        val id = m.strAny("locality_id", "id", "slug", "code") ?: return null
        val name = m.strAny("name", "locality_name", "title") ?: id
        val coords = m.mapAny("coordinates", "coord", "location", "point")
        val metrics = m.mapAny("latest", "latest_estimate", "values", "metrics", "weather") ?: emptyMap()

        val qMeta = m.readQualityMeta(fallbackParent)
        val tempC = (m.dblAny("temperature_c", "temp_c", "t2m_c", "temperature", "temp")
            ?: metrics.dblAny("temperature_c", "temp_c", "t2m_c", "temperature", "temp"))?.toFloat()
        val hum = (m.dblAny("humidity_pct", "relative_humidity_pct", "relative_humidity", "rh_pct", "humidity")
            ?: metrics.dblAny("humidity_pct", "relative_humidity_pct", "relative_humidity", "rh_pct", "humidity"))?.roundToInt()
        val windKmh = (m.readWindKmh() ?: metrics.readWindKmh())

        val rawRegion = m.strAny("region", "province", "department")
        val cleanedRegion = rawRegion?.takeUnless {
            it.contains("datos sintéticos", ignoreCase = true) ||
                it.trim().startsWith("DEMO", ignoreCase = true)
        }

        return SysforceLocality(
            id = id,
            name = name,
            region = cleanedRegion,
            latitude = m.dblAny("latitude", "lat") ?: coords?.dblAny("latitude", "lat"),
            longitude = m.dblAny("longitude", "lon", "lng") ?: coords?.dblAny("longitude", "lon", "lng"),
            elevationMeters = (m.dblAny("elevation_m", "elevation", "altitude_m", "altitude"))?.roundToInt(),
            isDemo = qMeta.isDemo,
            quality = qMeta.qualityStatus,
            demoLabel = qMeta.demoLabel,
            dataAvailable = m.boolAny("data_available", "dataAvailable"),
            validAt = m.strAny("valid_at", "validAt", "valid_time") ?: fallbackParent.strAny("valid_at", "validAt", "valid_time"),
            expiresAt = qMeta.expiresAt,
            modelVersion = m.strAny("model_version", "modelVersion") ?: fallbackParent.strAny("model_version", "modelVersion"),
            gridVersion = m.strAny("grid_version", "gridVersion") ?: fallbackParent.strAny("grid_version", "gridVersion"),
            tempCelsius = tempC,
            humidityPercent = hum,
            windKmh = windKmh,
            gridRow = m.intAny("grid_row", "row"),
            gridCol = m.intAny("grid_col", "col")
        )
    }

    private fun parseEstimateMap(
        m: Map<String, Any?>,
        fallbackParent: Map<String, Any?> = emptyMap()
    ): SysforceEstimate {
        val sub = m.mapAny("values", "metrics", "variables", "measurements", "weather", "conditions") ?: emptyMap()
        val windSub = m.mapAny("wind") ?: sub.mapAny("wind") ?: emptyMap()

        val qMeta = m.readQualityMeta(sub, fallbackParent)
        val tempC = (m.dblAny("temperature_c", "temp_c", "t2m_c", "t2m", "temperature", "temp", "temperature_2m")
            ?: sub.dblAny("temperature_c", "temp_c", "t2m_c", "t2m", "temperature", "temp", "temperature_2m"))?.toFloat()
        val hum = (m.dblAny("humidity_pct", "relative_humidity_pct", "relative_humidity", "rh_pct", "rh", "humidity")
            ?: sub.dblAny("humidity_pct", "relative_humidity_pct", "relative_humidity", "rh_pct", "rh", "humidity"))?.roundToInt()
        val wind = m.readWindKmh() ?: sub.readWindKmh() ?: windSub.readWindKmh()
        val windDeg = (m.dblAny("wind_direction_deg", "wind_dir_deg", "wind_deg", "wind_direction_degrees")
            ?: sub.dblAny("wind_direction_deg", "wind_dir_deg", "wind_deg")
            ?: windSub.dblAny("direction_deg", "deg", "degrees"))?.toFloat()
        val windLabel = m.strAny("wind_direction_label", "wind_dir_label", "wind_dir", "wind_direction")
            ?: sub.strAny("wind_direction_label", "wind_dir_label", "wind_dir", "wind_direction")
            ?: windSub.strAny("direction_label", "label", "cardinal")
        val elev = (m.dblAny("elevation_m", "elevation", "altitude_m", "altitude")
            ?: sub.dblAny("elevation_m", "elevation", "altitude_m")
            ?: fallbackParent.dblAny("elevation_m", "elevation", "altitude_m"))?.roundToInt()
        val cond = m.strAny("condition", "condition_desc", "summary", "weather_summary", "description")
            ?: sub.strAny("condition", "condition_desc", "summary")
        val felt = m.strAny("felt_label", "thermal_sensation", "feels_like_label")

        val sourceStr = (m.strAny("source_type", "data_type")
            ?: fallbackParent.strAny("source_type", "data_type")
            ?: qMeta.qualityStatus)?.lowercase()
        val sourceKind = when {
            qMeta.isDemo -> DataSourceKind.DEMO
            sourceStr in setOf("observed", "observation", "measured", "station") -> DataSourceKind.OBSERVED
            sourceStr in setOf("estimate", "model", "model_estimate", "gridded") -> DataSourceKind.MODEL_ESTIMATE
            sourceStr == "published" -> DataSourceKind.PUBLISHED
            else -> DataSourceKind.MODEL_ESTIMATE
        }

        val validAt = m.strAny("valid_at", "validAt", "valid_time", "validTime", "timestamp", "observed_at", "time")
            ?: sub.strAny("valid_at", "valid_time", "timestamp")
            ?: fallbackParent.strAny("valid_at", "validAt", "valid_time")

        return SysforceEstimate(
            tempCelsius = tempC,
            humidityPercent = hum,
            windKmh = wind,
            windDirDeg = windDeg,
            windDirLabel = windLabel,
            conditionDesc = cond,
            feltLabel = felt,
            elevationMeters = elev,
            validAt = validAt,
            expiresAt = qMeta.expiresAt,
            quality = qMeta.qualityStatus,
            isDemo = qMeta.isDemo,
            demoLabel = qMeta.demoLabel,
            modelVersion = m.strAny("model_version", "modelVersion") ?: fallbackParent.strAny("model_version", "modelVersion"),
            gridVersion = m.strAny("grid_version", "gridVersion") ?: fallbackParent.strAny("grid_version", "gridVersion"),
            sourceKind = sourceKind
        )
    }

    private fun parseHistoryPoint(
        m: Map<String, Any?>,
        fallbackParent: Map<String, Any?>,
        isDaily: Boolean
    ): SysforceHistoryPoint {
        val sub = m.mapAny("values", "metrics", "variables", "measurements", "weather") ?: emptyMap()
        val validAt = m.strAny("valid_at", "validAt", "valid_time", "validTime", "timestamp", "time", "datetime")
        val dateLabel = m.strAny("date", "label")
        val label = when {
            !validAt.isNullOrBlank() -> {
                val millis = SysforceTimeUtils.parseUtcAnyMillis(validAt)
                if (millis != null) {
                    val fmt = java.text.SimpleDateFormat(
                        if (isDaily) "dd/MM" else "HH:mm",
                        java.util.Locale.US
                    ).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                    fmt.format(millis)
                } else {
                    dateLabel ?: validAt
                }
            }
            !dateLabel.isNullOrBlank() -> dateLabel
            else -> "—"
        }
        val qMeta = m.readQualityMeta(sub, fallbackParent)

        val minT = (m.dblAny("temp_min_c", "temperature_min_c", "min_temp_c")
            ?: sub.dblAny("temp_min_c", "temperature_min_c", "min_temp_c"))
        val maxT = (m.dblAny("temp_max_c", "temperature_max_c", "max_temp_c")
            ?: sub.dblAny("temp_max_c", "temperature_max_c", "max_temp_c"))
        val tempC = (m.dblAny("temperature_c", "temp_c", "t2m_c", "temp_avg_c", "temperature_avg_c", "avg_temp_c", "temperature", "temp")
            ?: sub.dblAny("temperature_c", "temp_c", "t2m_c", "temp_avg_c", "temperature_avg_c", "avg_temp_c", "temperature", "temp")
            ?: if (minT != null && maxT != null) (minT + maxT) / 2.0 else maxT ?: minT)?.toFloat()
        val hum = (m.dblAny("humidity_pct", "relative_humidity_pct", "relative_humidity", "rh_pct", "humidity")
            ?: sub.dblAny("humidity_pct", "relative_humidity_pct", "relative_humidity", "rh_pct", "humidity"))?.toFloat()
        val wind = m.readWindKmh() ?: sub.readWindKmh()

        return SysforceHistoryPoint(
            validAt = validAt ?: dateLabel,
            label = label,
            tempCelsius = tempC,
            humidityPercent = hum,
            windKmh = wind,
            windDirDeg = (m.dblAny("wind_direction_deg", "wind_dir_deg", "wind_deg")
                ?: sub.dblAny("wind_direction_deg", "wind_dir_deg", "wind_deg"))?.toFloat(),
            windDirName = m.strAny("wind_direction_label", "wind_dir_label", "wind_dir", "wind_direction")
                ?: sub.strAny("wind_direction_label", "wind_dir_label", "wind_dir", "wind_direction"),
            quality = qMeta.qualityStatus,
            isDemo = qMeta.isDemo,
            demoLabel = qMeta.demoLabel,
            modelVersion = m.strAny("model_version", "modelVersion") ?: fallbackParent.strAny("model_version", "modelVersion"),
            gridVersion = m.strAny("grid_version", "gridVersion") ?: fallbackParent.strAny("grid_version", "gridVersion"),
            expiresAt = qMeta.expiresAt
        )
    }

    private fun extractAlerts(
        root: Map<String, Any?>,
        latestMap: Map<String, Any?>?,
        defaultPlace: String
    ): List<SysforceAlert> {
        val collected = mutableListOf<Pair<Map<String, Any?>, Boolean>>()

        fun addAlertEntries(raw: Any?, defaultActive: Boolean) {
            when (raw) {
                is List<*> -> {
                    raw.mapNotNull { it.asStringMapOrNull() }.forEach { m ->
                        collected.add(m to defaultActive)
                    }
                }
                is Map<*, *> -> {
                    val m = raw.toStringMap()
                    val activeKeys = listOf("active", "current", "items", "data", "alerts", "list")
                    val pastKeys = listOf("past", "previous", "history", "expired", "inactive", "archived")
                    var matchedNested = false
                    activeKeys.forEach { key ->
                        m.listOrNull(key)?.let { list ->
                            matchedNested = true
                            addAlertEntries(list, true)
                        }
                    }
                    pastKeys.forEach { key ->
                        m.listOrNull(key)?.let { list ->
                            matchedNested = true
                            addAlertEntries(list, false)
                        }
                    }
                    if (!matchedNested && (m.strAny("title", "headline", "alert_id", "id", "summary", "message") != null)) {
                        collected.add(m to defaultActive)
                    }
                }
            }
        }

        listOf("alerts", "active_alerts", "warnings", "avisos", "advisories").forEach { k ->
            addAlertEntries(root[k], true)
        }
        listOf("past_alerts", "previous_alerts", "expired_alerts").forEach { k ->
            addAlertEntries(root[k], false)
        }
        if (latestMap != null) {
            listOf("alerts", "active_alerts", "warnings", "avisos").forEach { k ->
                addAlertEntries(latestMap[k], true)
            }
        }

        val seenIds = mutableSetOf<String>()
        return collected.mapIndexedNotNull { idx, (alertMap, defaultActive) ->
            val parsed = parseAlertMap(alertMap, defaultPlace, idx, root, defaultActive)
            if (seenIds.add(parsed.id)) parsed else null
        }
    }

    private fun parseAlertMap(
        m: Map<String, Any?>,
        defaultPlace: String,
        index: Int,
        fallbackParent: Map<String, Any?>,
        defaultActive: Boolean = true
    ): SysforceAlert {
        val qMeta = m.readQualityMeta(fallbackParent)
        val validAt = m.strAny("valid_at", "validAt", "valid_time", "issued_at", "timestamp", "starts_at")
            ?: fallbackParent.strAny("valid_at", "validAt", "valid_time")
        val typeStr = (m.strAny("type", "alert_type", "category", "kind", "hazard") ?: "").lowercase()
        val title = m.strAny("title", "headline", "name", "event", "alert_title") ?: "Aviso meteorológico"
        val isFrost = typeStr.contains("frost") || typeStr.contains("helada") || typeStr.contains("cold") ||
            title.contains("helada", ignoreCase = true) || title.contains("baja", ignoreCase = true) ||
            title.contains("frío", ignoreCase = true) || title.contains("frost", ignoreCase = true)

        val statusStr = m.strAny("status", "state")?.lowercase()
        val isActive = when {
            m.boolAny("is_active", "active") != null -> m.boolAny("is_active", "active")!!
            statusStr in setOf("expired", "past", "inactive", "resolved", "ended", "closed") -> false
            statusStr in setOf("active", "current", "open", "published") -> true
            else -> defaultActive
        }

        val valueText = m.strAny("value_text", "value", "threshold", "level", "severity")?.uppercase()
            ?: m.dblAny("value", "threshold", "temperature_c")?.let { "${it.roundToInt()} °C" }
            ?: ""

        return SysforceAlert(
            id = m.strAny("id", "alert_id", "code") ?: "alert_$index",
            title = title,
            valueText = valueText,
            timeText = validAt?.let { SysforceTimeUtils.formatCompactUtcShort(it) }
                ?: m.strAny("time_text", "time")
                ?: "—",
            placeName = m.strAny("place_name", "locality_name", "locality") ?: defaultPlace,
            summary = m.strAny("summary", "description", "message", "detail", "body") ?: "",
            recommendation = m.strAny("recommendation", "advice", "action", "instructions") ?: "",
            isFrost = isFrost,
            isActive = isActive,
            validAt = validAt,
            expiresAt = m.strAny("expires_at", "expiresAt", "ends_at") ?: qMeta.expiresAt,
            quality = qMeta.qualityStatus,
            isDemo = qMeta.isDemo,
            demoLabel = qMeta.demoLabel,
            modelVersion = m.strAny("model_version", "modelVersion") ?: fallbackParent.strAny("model_version", "modelVersion"),
            gridVersion = m.strAny("grid_version", "gridVersion") ?: fallbackParent.strAny("grid_version", "gridVersion")
        )
    }

    private fun parseMapManifestMap(
        m: Map<String, Any?>,
        fallbackParent: Map<String, Any?> = emptyMap()
    ): SysforceMapManifest {
        val qMeta = m.readQualityMeta(fallbackParent)

        val layersRaw = m.listOrNull("layers") ?: m.listOrNull("resources") ?: emptyList()
        val layers = layersRaw.mapNotNull { it.asStringMapOrNull() }.mapIndexed { idx, lm ->
            SysforceMapLayerInfo(
                id = lm.strAny("id", "layer") ?: "layer_$idx",
                title = lm.strAny("title", "name"),
                tileUrlTemplate = lm.strAny("tile_url_template", "tile_url", "url"),
                imageUrl = lm.strAny("image_url", "preview_url"),
                minZoom = lm.dblAny("min_zoom")?.toFloat(),
                maxZoom = lm.dblAny("max_zoom")?.toFloat()
            )
        }
        val topBounds = parseBounds(m) ?: parseBounds(fallbackParent) ?: GridBounds()
        val gfsRef = m.mapAny("gfs_grid", "gfs", "input_grid")?.let {
            parseGridAssetRef(
                m = it,
                defaultAssetKey = "X",
                defaultRows = 17,
                defaultCols = 13,
                defaultChannels = 4,
                defaultRow0IsNorth = true,
                fallbackBounds = topBounds
            )
        }
        val outputRef = m.mapAny("output_grid", "prediction_grid", "wrf_grid", "high_res_grid")?.let {
            parseGridAssetRef(
                m = it,
                defaultAssetKey = "prediction",
                defaultRows = 70,
                defaultCols = 35,
                defaultChannels = 4,
                defaultRow0IsNorth = false,
                fallbackBounds = topBounds
            )
        }
        val terrainRef = m.mapAny("terrain", "dem", "terrain_grid")?.let {
            parseGridAssetRef(
                m = it,
                defaultAssetKey = "dem",
                defaultRows = 70,
                defaultCols = 35,
                defaultChannels = 1,
                defaultRow0IsNorth = false,
                fallbackBounds = topBounds
            )
        }

        val effectiveBounds = outputRef?.bounds ?: gfsRef?.bounds ?: topBounds

        return SysforceMapManifest(
            validAt = m.strAny("valid_at", "validAt", "valid_time") ?: fallbackParent.strAny("valid_at", "validAt", "valid_time"),
            expiresAt = qMeta.expiresAt,
            modelVersion = m.strAny("model_version", "modelVersion") ?: fallbackParent.strAny("model_version", "modelVersion"),
            gridVersion = m.strAny("grid_version", "gridVersion") ?: fallbackParent.strAny("grid_version", "gridVersion"),
            quality = qMeta.qualityStatus,
            isDemo = qMeta.isDemo,
            demoLabel = qMeta.demoLabel,
            dataAvailable = m.boolAny("data_available", "dataAvailable") ?: true,
            layers = layers,
            northLat = effectiveBounds.northLat,
            southLat = effectiveBounds.southLat,
            eastLon = effectiveBounds.eastLon,
            westLon = effectiveBounds.westLon,
            manifestUrl = m.strAny("url", "manifest_url", "href"),
            staticAssetId = m.strAny("static_asset_id", "staticAssetId"),
            gfsGridRef = gfsRef,
            outputGridRef = outputRef,
            terrainRef = terrainRef
        )
    }

    data class TerrainDescriptor(
        val assetUrl: String?,
        val gfsBounds: GridBounds?,
        val wrfBounds: GridBounds?,
        val demRows: Int?,
        val demCols: Int?
    )

    fun parseTerrainDescriptor(rawJson: String): TerrainDescriptor {
        val rawRoot = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull().orEmpty()
        val root = unwrapPayload(rawRoot, "data", "terrain")
        val md = root.mapAny("metadata") ?: emptyMap()
        val gfsLats = md.listOrNull("gfs_lat_centers")?.mapNotNull { (it as? Number)?.toDouble() }.orEmpty()
        val gfsLons = md.listOrNull("gfs_lon_centers")?.mapNotNull { (it as? Number)?.toDouble() }.orEmpty()
        val wrfLats = md.listOrNull("wrf_lat_centers")?.mapNotNull { (it as? Number)?.toDouble() }.orEmpty()
        val wrfLons = md.listOrNull("wrf_lon_centers")?.mapNotNull { (it as? Number)?.toDouble() }.orEmpty()
        val demShape = md.listOrNull("dem_shape")?.mapNotNull { (it as? Number)?.toInt() }.orEmpty()

        return TerrainDescriptor(
            assetUrl = root.strAny("url", "asset_url", "npz_url", "href"),
            gfsBounds = boundsFromCenters(gfsLats, gfsLons),
            wrfBounds = boundsFromCenters(wrfLats, wrfLons),
            demRows = demShape.getOrNull(0),
            demCols = demShape.getOrNull(1)
        )
    }

    private fun boundsFromCenters(lats: List<Double>, lons: List<Double>): GridBounds? {
        if (lats.isEmpty() || lons.isEmpty()) return null
        val minLat = lats.minOrNull()!!
        val maxLat = lats.maxOrNull()!!
        val minLon = lons.minOrNull()!!
        val maxLon = lons.maxOrNull()!!
        val dLat = if (lats.size > 1) (maxLat - minLat) / (lats.size - 1) else 0.05
        val dLon = if (lons.size > 1) (maxLon - minLon) / (lons.size - 1) else 0.05
        return GridBounds(
            northLat = maxLat + dLat * 0.5,
            southLat = minLat - dLat * 0.5,
            eastLon = maxLon + dLon * 0.5,
            westLon = minLon - dLon * 0.5
        )
    }

    private fun parseGridAssetRef(
        m: Map<String, Any?>,
        defaultAssetKey: String,
        defaultRows: Int,
        defaultCols: Int,
        defaultChannels: Int,
        defaultRow0IsNorth: Boolean,
        fallbackBounds: GridBounds
    ): GridAssetRef? {
        val url = m.strAny("url", "npz_url", "asset_url", "href", "path") ?: return null
        val assetKey = m.strAny("npz_key", "key", "array_key", "variable") ?: defaultAssetKey
        val shapeList = m.listOrNull("shape")?.mapNotNull { (it as? Number)?.toInt() }.orEmpty()
        val rows = shapeList.getOrNull(0) ?: m.intAny("rows", "height", "ny", "n_lat") ?: defaultRows
        val cols = shapeList.getOrNull(1) ?: m.intAny("cols", "columns", "width", "nx", "n_lon") ?: defaultCols
        val channels = shapeList.getOrNull(2) ?: m.intAny("channels", "n_vars", "bands") ?: defaultChannels
        val row0Raw = m.strAny("row0", "row_0")?.lowercase()
        val rowOrder = m.strAny("row_order", "origin", "lat_order")?.lowercase()
        val row0IsNorth = when {
            row0Raw == "north" || row0Raw == "top" -> true
            row0Raw == "south" || row0Raw == "bottom" -> false
            rowOrder != null && (rowOrder.contains("north_to_south") || (rowOrder.contains("north") && rowOrder.indexOf("north") < rowOrder.indexOf("south").let { if (it < 0) Int.MAX_VALUE else it }) || rowOrder == "upper" || rowOrder == "top_down") -> true
            rowOrder != null && (rowOrder.contains("south_to_north") || rowOrder == "lower" || rowOrder == "bottom_up") -> false
            else -> m.boolAny("row0_is_north", "north_first") ?: defaultRow0IsNorth
        }
        val bounds = parseBounds(m) ?: fallbackBounds
        return GridAssetRef(
            url = url,
            assetKey = assetKey,
            rows = rows,
            cols = cols,
            channels = channels,
            row0IsNorth = row0IsNorth,
            bounds = bounds
        )
    }

    private fun parseBounds(m: Map<String, Any?>): GridBounds? {
        val raw = m["bounds"] ?: m["bbox"] ?: m["extent"] ?: return null
        when (raw) {
            is Map<*, *> -> {
                val bm = raw.toStringMap()
                val n = bm.dblAny("north", "north_lat", "max_lat", "lat_max")
                val s = bm.dblAny("south", "south_lat", "min_lat", "lat_min")
                val e = bm.dblAny("east", "east_lon", "max_lon", "lon_max")
                val w = bm.dblAny("west", "west_lon", "min_lon", "lon_min")
                if (n != null && s != null && e != null && w != null) {
                    return GridBounds(northLat = n, southLat = s, eastLon = e, westLon = w)
                }
            }
            is List<*> -> {
                val nums = raw.mapNotNull { (it as? Number)?.toDouble() }
                if (nums.size >= 4) {
                    // GeoJSON bbox order: [west, south, east, north]
                    return GridBounds(
                        westLon = nums[0],
                        southLat = nums[1],
                        eastLon = nums[2],
                        northLat = nums[3]
                    )
                }
            }
        }
        return null
    }

    private fun Map<String, Any?>.readQualityMeta(
        vararg fallbacks: Map<String, Any?>,
        demoWin: DemoWindowInfo? = null
    ): QualityMeta {
        val maps = listOf(this) + fallbacks.toList()
        var status: String? = null
        var isDemo = demoWin?.active == true
        var demoLabel: String? = demoWin?.demoLabel
        var expiresAt: String? = demoWin?.expiresAt

        for (mp in maps) {
            if (mp.isEmpty()) continue
            val qVal = mp["quality"]
            when (qVal) {
                is String -> if (status == null && qVal.isNotBlank()) status = qVal
                is Map<*, *> -> {
                    val qm = qVal.toStringMap()
                    if (status == null) status = qm.strAny("status", "quality_status", "type")
                    if (qm.boolAny("is_demo", "isDemo") == true) isDemo = true
                    if (demoLabel == null) demoLabel = qm.strAny("label", "demo_label", "demoLabel")
                    if (expiresAt == null) expiresAt = qm.strAny("expires_at", "expiresAt")
                }
            }
            if (status == null) status = mp.strAny("quality_status", "qualityStatus")
            if (mp.boolAny("is_demo", "isDemo") == true) isDemo = true
            if (demoLabel == null) demoLabel = mp.strAny("demo_label", "demoLabel")
            if (expiresAt == null) expiresAt = mp.strAny("expires_at", "expiresAt")
        }
        if (status.equals("demo", ignoreCase = true) || !demoLabel.isNullOrBlank()) {
            isDemo = true
        }
        return QualityMeta(
            qualityStatus = status,
            isDemo = isDemo,
            demoLabel = demoLabel,
            expiresAt = expiresAt
        )
    }

    private fun extractHistoryList(
        root: Map<String, Any?>,
        vararg keys: String
    ): List<Map<String, Any?>> {
        for (key in keys) {
            when (val raw = root[key]) {
                is List<*> -> {
                    val items = raw.mapNotNull { it.asStringMapOrNull() }
                    if (items.isNotEmpty()) return items
                }
                is Map<*, *> -> {
                    val m = raw.toStringMap()
                    val inner = m.listOrNull("items")
                        ?: m.listOrNull("points")
                        ?: m.listOrNull("series")
                        ?: m.listOrNull("data")
                        ?: m.listOrNull("values")
                    val items = inner.orEmpty().mapNotNull { it.asStringMapOrNull() }
                    if (items.isNotEmpty()) return items
                }
            }
        }
        return emptyList()
    }

    private fun unwrapPayload(
        rawRoot: Map<String, Any?>,
        vararg envelopeKeys: String
    ): Map<String, Any?> {
        for (key in envelopeKeys) {
            val inner = rawRoot.mapOrNull(key)
            if (inner != null && inner.isNotEmpty()) {
                val merged = rawRoot.toMutableMap()
                merged.putAll(inner)
                return merged
            }
        }
        return rawRoot
    }

    private fun Map<String, Any?>.hasEstimateMetricKeys(): Boolean =
        dblAny("temperature_c", "temp_c", "t2m_c", "temperature", "humidity_pct", "wind_speed_kmh", "wind_speed_ms") != null

    private fun Map<String, Any?>.readWindKmh(): Float? {
        val kmh = dblAny("wind_speed_kmh", "wind_kmh", "wind_speed", "wind", "ws_kmh")
        if (kmh != null) return kmh.toFloat()
        val ms = dblAny("wind_speed_ms", "wind_ms", "ws_ms", "wind_speed_mps")
        return ms?.let { (it * 3.6).toFloat() }
    }

    private fun Map<*, *>.toStringMap(): Map<String, Any?> =
        entries.mapNotNull { (k, v) -> (k as? String)?.let { it to v } }.toMap()

    private fun Any?.asStringMapOrNull(): Map<String, Any?>? =
        (this as? Map<*, *>)?.toStringMap()

    private fun Map<String, Any?>.str(key: String): String? =
        (this[key] as? String)?.takeIf { it.isNotBlank() }

    private fun Map<String, Any?>.strAny(vararg keys: String): String? {
        for (k in keys) {
            str(k)?.let { return it }
        }
        return null
    }

    private fun Map<String, Any?>.dbl(key: String): Double? = when (val v = this[key]) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull()
        else -> null
    }

    private fun Map<String, Any?>.dblAny(vararg keys: String): Double? {
        for (k in keys) {
            dbl(k)?.let { return it }
        }
        return null
    }

    private fun Map<String, Any?>.intAny(vararg keys: String): Int? =
        dblAny(*keys)?.toInt()

    private fun Map<String, Any?>.boolOrNull(key: String): Boolean? = when (val v = this[key]) {
        is Boolean -> v
        is String -> v.equals("true", ignoreCase = true)
        is Number -> v.toInt() != 0
        else -> null
    }

    private fun Map<String, Any?>.boolAny(vararg keys: String): Boolean? {
        for (k in keys) {
            boolOrNull(k)?.let { return it }
        }
        return null
    }

    private fun Map<String, Any?>.mapOrNull(key: String): Map<String, Any?>? =
        this[key].asStringMapOrNull()

    private fun Map<String, Any?>.mapAny(vararg keys: String): Map<String, Any?>? {
        for (k in keys) {
            mapOrNull(k)?.let { return it }
        }
        return null
    }

    private fun Map<String, Any?>.listOrNull(key: String): List<Any?>? =
        this[key] as? List<Any?>
}
