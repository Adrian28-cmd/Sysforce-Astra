package com.example.data.model

object WayraImages {
    const val WELCOME_LANDSCAPE =
        "https://lh3.googleusercontent.com/aida/ALJJyrDwMY2xCGC2JaWY4MoTMy5HHI1ZOJbSuVgoWWXNZxiovD7C2-iXStMX4NkFN38YzYl-fVXEp8SPIAqjDU2KSCSjeGbJdvsGywSTAnkQVASqOtoqKmoNVE-QW2OkfVdXzhnGr2W20FfnF3f-11Z2j1lytWj7JBiMt7R9qJ5q7nbTSd4U9T4OSXoiBUukUVWRkiHQ5EYyQttUHB6eV-W0DftbuY_L4NZXQRX5Xhjs0_4rGQwDf0sAFeP_CCk75G_21O_54Dg"
    const val TERRAIN_3D =
        "https://lh3.googleusercontent.com/aida/ALJJyrB1iZMJzh_IpQVq9KEJ8qUgR1UniKZeLMJajraqcypquWF9sP29WA7maxRQnJJmKhQBSvIM7pWGibwqq-xQhRPSQr6k8ncMwXLhCF8ipafUpvVEafkxmXYhLAaKdUrC-kNRu-ECnC3oMNWkPScZxJKVZ6DPNjOI5alLntczwJsWmXWvYsxh0-dcO1L0kYD5qCBRsaa5we95zxTqkEdQvAajRQOozTmSc0csyqV9nXOz0qzIERBZHypnAirPTg"
    const val MAP_CITY =
        "https://lh3.googleusercontent.com/aida/ALJJyrABxt2T7weX0XvsQDMuiXQ17a1qm6QaR9gmdNHSvv7KdJx2xl8UZgalSvbXzkoMSgO4jy8KYmxi0-KXTr4GPgTx_ygKr8kryQ0Yo3m7eG7-tfbnKQkndovHieA3YYVezrAKlhqRjH6pxYFcv3XCXsQuzHCluzhS5al7MmL3oiBgfmbQeT5hLdiM2DMD1wyXSuLrFmiBTsQapUN7Z8GWbwji36A_yKkwn4HsNBITDVxUnvbZBrrP-SiuJpM"
    const val MAP_RURAL =
        "https://lh3.googleusercontent.com/aida/ALJJyrCXynJ-k4PzAaM3RHLei6hAoWO7-hCUP1cryIBDgaqRANVa0P9SoytohsE7q30dQmMS-WdDwZDhVNxIDazQDo-xslxmLlcFnfmKNtGmXiWBYvss_meugxpAvMub37zhLw5G-uOd4KMp_L87u4pypYrPZiukX9U447AW6NUb9tq4hJLJQ5X73Xw4svmqxImoWONNJaD_ucQ0qqichvc3P0E3fbHoWZEhYNNtRAPAD9EtTnwxRWfwy9zbl1mu"
    const val MAP_2D =
        "https://lh3.googleusercontent.com/aida/ALJJyrCOyU1Cijq-Gj4v4pAHUcx8L5MzdvtKi-BkN05AxjXMWpq1DMpKW0OZisFvWyRIuyP6rHAvBi2P7wTMx4gAl3scFvAzNmmiQ5NQrpQCkhjiwqYV6hVJb5mC3hPa8oWvVt5DwXvOAh8mKNTY68Tyyq-71KJXsFTKiHO2TRQqUUW9yc1Cy-QWuPa2DV7--Yq-o79qnHhm4RaS3PyWMX2V5nGBPAJXRbJHOHHK6sXoX5-A5x1jQmILVTwJLtN3frWylxQOMQ"
}

enum class WeatherConditionType {
    PARTLY_CLOUDY, SUNNY, COLD, CLOUDY
}

data class LocalityPoi(
    val iconKey: String,
    val label: String,
    val dxFraction: Float,
    val dyFraction: Float,
    val toneType: String
)

object CordilleraBounds {
    const val NORTH_LAT = -8.403100
    const val SOUTH_LAT = -10.264200
    const val EAST_LON = -77.103600
    const val WEST_LON = -78.032997

    val centerLat: Double = (NORTH_LAT + SOUTH_LAT) / 2.0
    val centerLon: Double = (EAST_LON + WEST_LON) / 2.0

    fun contains(lat: Double, lon: Double): Boolean =
        lat in SOUTH_LAT..NORTH_LAT && lon in WEST_LON..EAST_LON

    fun clamp(lat: Double, lon: Double): Pair<Double, Double> =
        lat.coerceIn(SOUTH_LAT, NORTH_LAT) to lon.coerceIn(WEST_LON, EAST_LON)
}

data class LocalityProfile(
    val name: String,
    val regionLabel: String,
    val elevationMeters: Int,
    val elevationFormatted: String,
    val tempCelsius: Int,
    val humidityPercent: Int,
    val windKmh: Int,
    val windDirectionLabel: String,
    val conditionDesc: String,
    val feltLabel: String,
    val subtitleMeta: String,
    val conditionType: WeatherConditionType,
    val latitude: Double,
    val longitude: Double,
    val pinX: Float,
    val pinY: Float,
    val camRotX: Float,
    val camRotZ: Float,
    val camZoom: Float,
    val coldX: Float,
    val coldY: Float,
    val warmth: Float,
    val pois: List<LocalityPoi> = emptyList(),
    val showInLocalityPicker: Boolean = true,
    val showInExploreMap: Boolean = true
)

enum class WeatherLayer(val label: String) {
    TEMP("Temp."),
    HUMIDITY("Hum."),
    WIND("Viento"),
    ALTITUDE("Altura")
}

enum class HistoryVar(val shortLabel: String, val unit: String, val minAxis: Float, val maxAxis: Float, val note: String) {
    TEMP(
        shortLabel = "Temp.",
        unit = "°C",
        minAxis = -2f,
        maxAxis = 22f,
        note = "Azul indica temperaturas muy bajas; verde, ambiente templado; y naranja, mayor calidez. Los tramos sin señal quedan en blanco sin datos inventados."
    ),
    HUM(
        shortLabel = "Humedad",
        unit = "%",
        minAxis = 0f,
        maxAxis = 100f,
        note = "La humedad relativa indica cuánta agua hay en el aire (de 0 % a 100 %). No significa probabilidad de lluvia."
    ),
    WIND(
        shortLabel = "Viento",
        unit = "km/h",
        minAxis = 0f,
        maxAxis = 35f,
        note = "Velocidad y dirección registradas por hora. Desliza sobre la línea para ver cómo gira la brújula."
    ),
    ALT(
        shortLabel = "Altura",
        unit = "m",
        minAxis = 2000f,
        maxAxis = 7000f,
        note = "Perfil topográfico transversal desde el valle del Santa hasta la Cordillera Blanca. La elevación del lugar no varía durante el día."
    )
}

enum class HistoryPeriod(val label: String) {
    ULTIMAS("Últimas horas"),
    HOY("Hoy"),
    AYER("Ayer"),
    SIETE_DIAS("7 días"),
    FECHA("Fecha")
}

data class ChartDataPoint(
    val label: String,
    val value: Float?,
    val windDirDeg: Float = 0f,
    val windDirName: String = ""
)

data class WeatherAlertItem(
    val id: String,
    val title: String,
    val valueText: String,
    val timeText: String,
    val placeName: String,
    val summary: String,
    val recommendation: String,
    val isFrost: Boolean,
    val isActive: Boolean
)

data class HelpTopic(
    val title: String,
    val body: String
)

data class LanguageOption(
    val code: String,
    val displayName: String,
    val subtitle: String,
    val isRegional: Boolean
)

data class WelcomeCopy(
    val hello: String,
    val title: String,
    val subtitle: String,
    val langHeading: String,
    val cta: String,
    val noAccountNote: String
)

object WayraCatalog {
    val localities: List<LocalityProfile> = listOf(
        LocalityProfile(
            name = "Huaraz",
            regionLabel = "Áncash",
            elevationMeters = 3052,
            elevationFormatted = "3,052 m",
            tempCelsius = 16,
            humidityPercent = 58,
            windKmh = 14,
            windDirectionLabel = "Del noreste",
            conditionDesc = "Ciudad andina · Cielo parcial",
            feltLabel = "Hace fresco",
            subtitleMeta = "3,052 metros · Callejón de Huaylas",
            conditionType = WeatherConditionType.PARTLY_CLOUDY,
            latitude = -9.5261,
            longitude = -77.5288,
            pinX = 0.52f,
            pinY = 0.46f,
            camRotX = 24f,
            camRotZ = -4f,
            camZoom = 1.38f,
            coldX = 0.48f,
            coldY = 0.56f,
            warmth = 0.04f,
            pois = listOf(
                LocalityPoi("school", "Col. La Libertad", -0.14f, -0.11f, "warm"),
                LocalityPoi("church", "Catedral", 0.13f, -0.09f, "tertiary"),
                LocalityPoi("local_police", "Comisaría", -0.15f, 0.10f, "primary"),
                LocalityPoi("local_hospital", "Hospital", 0.14f, 0.11f, "secondary")
            ),
            showInLocalityPicker = true,
            showInExploreMap = true
        ),
        LocalityProfile(
            name = "Yungay",
            regionLabel = "Áncash",
            elevationMeters = 2458,
            elevationFormatted = "2,458 m",
            tempCelsius = 18,
            humidityPercent = 52,
            windKmh = 12,
            windDirectionLabel = "Del norte",
            conditionDesc = "Pie de nevado · Brisa suave",
            feltLabel = "Ambiente templado",
            subtitleMeta = "2,458 metros · Valle interandino",
            conditionType = WeatherConditionType.SUNNY,
            latitude = -9.1394,
            longitude = -77.7439,
            pinX = 0.42f,
            pinY = 0.34f,
            camRotX = 27f,
            camRotZ = 6f,
            camZoom = 1.44f,
            coldX = 0.62f,
            coldY = 0.34f,
            warmth = 0.18f,
            pois = listOf(
                LocalityPoi("school", "I.E. Santa Inés", -0.14f, -0.10f, "warm"),
                LocalityPoi("church", "Santuario", 0.13f, -0.09f, "tertiary"),
                LocalityPoi("local_police", "Comisaría", -0.13f, 0.11f, "primary"),
                LocalityPoi("park", "Plaza de Armas", 0.13f, 0.10f, "valley")
            ),
            showInLocalityPicker = true,
            showInExploreMap = true
        ),
        LocalityProfile(
            name = "Caraz",
            regionLabel = "Áncash",
            elevationMeters = 2256,
            elevationFormatted = "2,256 m",
            tempCelsius = 19,
            humidityPercent = 49,
            windKmh = 11,
            windDirectionLabel = "Del valle",
            conditionDesc = "Valle templado · Soleado",
            feltLabel = "Cálido y agradable",
            subtitleMeta = "2,256 metros · Zona agrícola",
            conditionType = WeatherConditionType.SUNNY,
            latitude = -9.0468,
            longitude = -77.8105,
            pinX = 0.25f,
            pinY = 0.20f,
            camRotX = 23f,
            camRotZ = 10f,
            camZoom = 1.48f,
            coldX = 0.66f,
            coldY = 0.25f,
            warmth = 0.22f,
            pois = listOf(
                LocalityPoi("school", "Col. 2 de Mayo", 0.14f, -0.08f, "warm"),
                LocalityPoi("church", "Catedral Caraz", -0.10f, 0.11f, "tertiary"),
                LocalityPoi("local_police", "Comisaría", 0.15f, 0.09f, "primary"),
                LocalityPoi("local_hospital", "Hosp. San Juan", -0.11f, -0.09f, "secondary")
            ),
            showInLocalityPicker = true,
            showInExploreMap = false
        ),
        LocalityProfile(
            name = "Recuay",
            regionLabel = "Áncash",
            elevationMeters = 3394,
            elevationFormatted = "3,394 m",
            tempCelsius = 12,
            humidityPercent = 64,
            windKmh = 18,
            windDirectionLabel = "Del sur",
            conditionDesc = "Zona alta · Aire frío",
            feltLabel = "Hace frío",
            subtitleMeta = "3,394 metros · Zona alta",
            conditionType = WeatherConditionType.COLD,
            latitude = -9.7231,
            longitude = -77.4567,
            pinX = 0.64f,
            pinY = 0.62f,
            camRotX = 29f,
            camRotZ = -8f,
            camZoom = 1.42f,
            coldX = 0.44f,
            coldY = 0.60f,
            warmth = -0.12f,
            pois = listOf(
                LocalityPoi("school", "I.E. Liberación", -0.14f, -0.10f, "warm"),
                LocalityPoi("church", "Iglesia Matriz", 0.13f, -0.09f, "tertiary"),
                LocalityPoi("local_police", "Comisaría", -0.13f, 0.10f, "primary"),
                LocalityPoi("storefront", "Mercado", 0.13f, 0.10f, "valley")
            ),
            showInLocalityPicker = true,
            showInExploreMap = false
        ),
        LocalityProfile(
            name = "Chavín",
            regionLabel = "Áncash",
            elevationMeters = 3137,
            elevationFormatted = "3,137 m",
            tempCelsius = 13,
            humidityPercent = 61,
            windKmh = 11,
            windDirectionLabel = "Del este",
            conditionDesc = "Vertiente oriental · Nublado",
            feltLabel = "Fresco y nublado",
            subtitleMeta = "3,137 metros · Vertiente oriental",
            conditionType = WeatherConditionType.CLOUDY,
            latitude = -9.5861,
            longitude = -77.1778,
            pinX = 0.78f,
            pinY = 0.30f,
            camRotX = 26f,
            camRotZ = -11f,
            camZoom = 1.44f,
            coldX = 0.72f,
            coldY = 0.35f,
            warmth = -0.05f,
            pois = listOf(
                LocalityPoi("school", "I.E. Izaguirre", -0.15f, -0.10f, "warm"),
                LocalityPoi("church", "Iglesia Chavín", -0.14f, 0.10f, "tertiary"),
                LocalityPoi("local_police", "Puesto Policial", 0.10f, 0.11f, "primary"),
                LocalityPoi("museum", "Monumento", 0.11f, -0.10f, "secondary")
            ),
            showInLocalityPicker = true,
            showInExploreMap = false
        ),
        LocalityProfile(
            name = "Carhuaz",
            regionLabel = "Áncash",
            elevationMeters = 2638,
            elevationFormatted = "2,638 m",
            tempCelsius = 17,
            humidityPercent = 54,
            windKmh = 13,
            windDirectionLabel = "Del noreste",
            conditionDesc = "Valle del Santa · Templado",
            feltLabel = "Templado",
            subtitleMeta = "2,638 metros · Callejón de Huaylas",
            conditionType = WeatherConditionType.SUNNY,
            latitude = -9.2819,
            longitude = -77.6447,
            pinX = 0.42f,
            pinY = 0.48f,
            camRotX = 24f,
            camRotZ = 2f,
            camZoom = 1.38f,
            coldX = 0.58f,
            coldY = 0.45f,
            warmth = 0.12f,
            showInLocalityPicker = false,
            showInExploreMap = true
        ),
        LocalityProfile(
            name = "Huascarán",
            regionLabel = "Áncash",
            elevationMeters = 6768,
            elevationFormatted = "6,768 m",
            tempCelsius = -6,
            humidityPercent = 78,
            windKmh = 34,
            windDirectionLabel = "Del suroeste",
            conditionDesc = "Alta montaña · Helada continua",
            feltLabel = "Frío extremo",
            subtitleMeta = "6,768 metros · Nevado",
            conditionType = WeatherConditionType.COLD,
            latitude = -9.1222,
            longitude = -77.6042,
            pinX = 0.56f,
            pinY = 0.22f,
            camRotX = 28f,
            camRotZ = -4f,
            camZoom = 1.48f,
            coldX = 0.54f,
            coldY = 0.28f,
            warmth = -0.25f,
            showInLocalityPicker = false,
            showInExploreMap = true
        )
    )

    private val coordRegex = Regex("""(-?\d+(?:\.\d+)?)\s*[,;\s]\s*(-?\d+(?:\.\d+)?)""")

    fun parseCoordinateInput(raw: String): Pair<Double, Double>? {
        val match = coordRegex.find(raw.trim()) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
    }

    fun profileForCoordinate(lat: Double, lon: Double, customLabel: String? = null): LocalityProfile {
        val (clampedLat, clampedLon) = CordilleraBounds.clamp(lat, lon)
        val nearest = localities.minByOrNull { loc ->
            val dLat = loc.latitude - clampedLat
            val dLon = loc.longitude - clampedLon
            dLat * dLat + dLon * dLon
        } ?: localities.first()

        // Distance-weighted interpolation for realistic microclimate across the Cordillera Blanca
        var wSum = 0.0
        var elevSum = 0.0
        var tempSum = 0.0
        var humSum = 0.0
        var windSum = 0.0
        localities.forEach { loc ->
            val dLat = loc.latitude - clampedLat
            val dLon = loc.longitude - clampedLon
            val dist2 = dLat * dLat + dLon * dLon
            val w = 1.0 / (dist2 + 0.0025)
            wSum += w
            elevSum += loc.elevationMeters * w
            tempSum += loc.tempCelsius * w
            humSum += loc.humidityPercent * w
            windSum += loc.windKmh * w
        }

        val elev = (elevSum / wSum).toInt().coerceIn(1900, 6768)
        val temp = (tempSum / wSum).toInt()
        val hum = (humSum / wSum).toInt().coerceIn(30, 95)
        val wind = (windSum / wSum).toInt().coerceIn(6, 40)
        val formattedElev = if (elev >= 1000) {
            val s = elev.toString()
            "${s[0]},${s.substring(1)} m"
        } else {
            "$elev m"
        }
        val condType = when {
            temp <= 6 -> WeatherConditionType.COLD
            temp >= 17 -> WeatherConditionType.SUNNY
            hum >= 62 -> WeatherConditionType.CLOUDY
            else -> WeatherConditionType.PARTLY_CLOUDY
        }
        val condDesc = when (condType) {
            WeatherConditionType.COLD -> "Alta montaña · Aire frío"
            WeatherConditionType.SUNNY -> "Cerca de ${nearest.name} · Soleado"
            WeatherConditionType.CLOUDY -> "Cerca de ${nearest.name} · Nublado"
            WeatherConditionType.PARTLY_CLOUDY -> "Cerca de ${nearest.name} · Cielo parcial"
        }
        val felt = when {
            temp <= 4 -> "Frío intenso"
            temp <= 12 -> "Hace frío"
            temp <= 16 -> "Hace fresco"
            else -> "Ambiente templado"
        }
        val pinX = ((clampedLon - CordilleraBounds.WEST_LON) / (CordilleraBounds.EAST_LON - CordilleraBounds.WEST_LON))
            .toFloat().coerceIn(0.08f, 0.92f)
        val pinY = ((CordilleraBounds.NORTH_LAT - clampedLat) / (CordilleraBounds.NORTH_LAT - CordilleraBounds.SOUTH_LAT))
            .toFloat().coerceIn(0.08f, 0.92f)
        val latText = String.format(java.util.Locale.US, "%.3f", clampedLat)
        val lonText = String.format(java.util.Locale.US, "%.3f", clampedLon)
        val displayName = customLabel ?: "Punto ($latText, $lonText)"

        return LocalityProfile(
            name = displayName,
            regionLabel = "Áncash",
            elevationMeters = elev,
            elevationFormatted = formattedElev,
            tempCelsius = temp,
            humidityPercent = hum,
            windKmh = wind,
            windDirectionLabel = nearest.windDirectionLabel,
            conditionDesc = condDesc,
            feltLabel = felt,
            subtitleMeta = "${formattedElev.replace(" m", " metros")} · Cerca de ${nearest.name}",
            conditionType = condType,
            latitude = clampedLat,
            longitude = clampedLon,
            pinX = pinX,
            pinY = pinY,
            camRotX = 22f,
            camRotZ = 0f,
            camZoom = 1.25f,
            coldX = pinX,
            coldY = pinY,
            warmth = ((temp - 15) / 25f).coerceIn(-0.3f, 0.3f),
            pois = emptyList(),
            showInLocalityPicker = false,
            showInExploreMap = false
        )
    }

    fun findLocality(name: String): LocalityProfile {
        localities.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
        parseCoordinateInput(name)?.let { (lat, lon) ->
            return profileForCoordinate(lat, lon, customLabel = name)
        }
        return localities.first()
    }

    val welcomeTranslations: Map<String, WelcomeCopy> = mapOf(
        "es" to WelcomeCopy(
            hello = "¡Hola! Soy Wari",
            title = "Conoce cómo está el clima cerca de ti",
            subtitle = "Información clara de temperatura, humedad, viento y altura para tu vida diaria en la Cordillera Blanca.",
            langHeading = "Elige tu idioma",
            cta = "Continuar",
            noAccountNote = "Sin registro ni contraseñas"
        ),
        "quh" to WelcomeCopy(
            hello = "Allillanchu! Wari kani",
            title = "Llaqtaykipa climanta sumaqta riksiy",
            subtitle = "Chiri, ruphay, wayra, sayayninpis sutilla qawarinaykipaq.",
            langHeading = "Rimayta akllay",
            cta = "Qatipay",
            noAccountNote = "Mana cuentawan qillqakuyta mañanchu"
        ),
        "quc" to WelcomeCopy(
            hello = "Allillanchu! Wari kani",
            title = "Markaykipa climanta allita riksiy",
            subtitle = "Chiri, rupay, wayra, alturapis sutilla rikanaykipaq.",
            langHeading = "Rimayta akllay",
            cta = "Qatipay",
            noAccountNote = "Mana qillqakuyta mañanchu"
        )
    )

    val allLanguages: List<LanguageOption> = listOf(
        LanguageOption("es", "Español", "Idioma completo", true),
        LanguageOption("quh", "Quechua (Áncash)", "Variedad regional · En revisión", true),
        LanguageOption("quc", "Quechua (Cusco-Collao)", "Variedad regional · En revisión", true),
        LanguageOption("ay", "Aimara", "Lengua andina", true),
        LanguageOption("cni", "Asháninka", "Lengua amazónica", true),
        LanguageOption("agr", "Awajún", "Lengua amazónica", true),
        LanguageOption("en", "English", "International", false),
        LanguageOption("pt", "Português", "Internacional", false),
        LanguageOption("fr", "Français", "International", false)
    )

    val activeAlert = WeatherAlertItem(
        id = "frost_huaraz_0530",
        title = "Temperatura muy baja",
        valueText = "0 °C",
        timeText = "05:30",
        placeName = "Huaraz",
        summary = "Condiciones que podrían favorecer una helada. Cubre cultivos sensibles y abriga bien a niños y adultos mayores.",
        recommendation = "Cubre tus cultivos sensibles y abriga bien a niños y adultos mayores al salir temprano.",
        isFrost = true,
        isActive = true
    )

    val secondaryAlert = WeatherAlertItem(
        id = "wind_huaraz_recent",
        title = "Viento moderado · 24 km/h",
        valueText = "24 km/h",
        timeText = "Hace 25 min",
        placeName = "Laderas de Huaraz",
        summary = "Brisas moderadas descendiendo desde las quebradas orientales.",
        recommendation = "Asegura cobertizos ligeros y toldos en zonas abiertas.",
        isFrost = false,
        isActive = true
    )

    val pastAlerts: List<WeatherAlertItem> = listOf(
        WeatherAlertItem(
            id = "past_1",
            title = "Temperatura muy baja (0 °C)",
            valueText = "0 °C",
            timeText = "Miércoles, 05:45",
            placeName = "Huaraz",
            summary = "Condiciones favorables para helada en el valle.",
            recommendation = "Protege almácigos y pastos jóvenes antes del amanecer.",
            isFrost = true,
            isActive = false
        ),
        WeatherAlertItem(
            id = "past_2",
            title = "Viento fuerte (31 km/h)",
            valueText = "31 km/h",
            timeText = "Lunes, 14:15",
            placeName = "Huaraz y Carhuaz",
            summary = "Ráfagas registradas en Huaraz y Carhuaz.",
            recommendation = "Evita quemas agrícolas durante la tarde.",
            isFrost = false,
            isActive = false
        )
    )

    val helpTopics: List<HelpTopic> = listOf(
        HelpTopic("Mapa 3D", "Arrastra el dedo para rotar e inclinar las montañas de la Cordillera Blanca y toca cualquier localidad para ver sus datos."),
        HelpTopic("Colores", "Azul muestra frío intenso (cerca de 0 °C); verde, clima templado; y naranja, mayor calidez."),
        HelpTopic("Gráficos", "Desliza el dedo sobre la curva de temperatura, humedad, viento o perfil de altura para ver el valor exacto."),
        HelpTopic("Sin señal", "Si pierdes la conexión, WayraGo muestra un aviso claro con la fecha y hora de los últimos datos guardados."),
        HelpTopic("Alarmas", "En Avisos > Mis alarmas puedes configurar alertas con botones grandes."),
        HelpTopic("Datos", "Elige Descarga manual en Internet y descargas para no gastar datos móviles innecesariamente."),
        HelpTopic("Idiomas", "Selecciona Español, Quechua, Aimara u otros idiomas sin banderas desde Ajustes."),
        HelpTopic("Voz alta", "Pulsa Escuchar en las pantallas para oír el resumen del clima."),
        HelpTopic("Lugares", "Guarda tu casa, chacra o comunidad en Mis lugares sin crear cuenta.")
    )

    fun historySeries(variable: HistoryVar, period: HistoryPeriod, placeName: String): List<ChartDataPoint> {
        val loc = findLocality(placeName)
        val tempOffset = (loc.tempCelsius - 16).toFloat()
        val humOffset = (loc.humidityPercent - 58).toFloat()
        val windOffset = (loc.windKmh - 14).toFloat()
        val periodShift = when (period) {
            HistoryPeriod.ULTIMAS -> 0f
            HistoryPeriod.HOY -> 0.5f
            HistoryPeriod.AYER -> -1f
            HistoryPeriod.SIETE_DIAS -> 1f
            HistoryPeriod.FECHA -> -0.5f
        }

        return when (variable) {
            HistoryVar.TEMP -> {
                if (period == HistoryPeriod.SIETE_DIAS) {
                    listOf(
                        ChartDataPoint("Lun", 14f + tempOffset),
                        ChartDataPoint("Mar", 15f + tempOffset),
                        ChartDataPoint("Mié", 12f + tempOffset),
                        ChartDataPoint("Jue", null),
                        ChartDataPoint("Vie", 16f + tempOffset),
                        ChartDataPoint("Sáb", 17f + tempOffset),
                        ChartDataPoint("Dom", loc.tempCelsius.toFloat())
                    )
                } else {
                    listOf(
                        ChartDataPoint("00:00", 4f + tempOffset + periodShift),
                        ChartDataPoint("02:00", null),
                        ChartDataPoint("04:00", 2f + tempOffset + periodShift),
                        ChartDataPoint("06:00", 1f + tempOffset + periodShift),
                        ChartDataPoint("09:00", 9f + tempOffset + periodShift),
                        ChartDataPoint("12:00", 15f + tempOffset + periodShift),
                        ChartDataPoint("14:00", loc.tempCelsius.toFloat())
                    )
                }
            }
            HistoryVar.HUM -> listOf(
                ChartDataPoint("00:00", (78f + humOffset).coerceIn(20f, 99f)),
                ChartDataPoint("02:00", (82f + humOffset).coerceIn(20f, 99f)),
                ChartDataPoint("04:00", (84f + humOffset).coerceIn(20f, 99f)),
                ChartDataPoint("06:00", (86f + humOffset).coerceIn(20f, 99f)),
                ChartDataPoint("09:00", (68f + humOffset).coerceIn(20f, 99f)),
                ChartDataPoint("12:00", (54f + humOffset).coerceIn(20f, 99f)),
                ChartDataPoint("14:00", loc.humidityPercent.toFloat())
            )
            HistoryVar.WIND -> listOf(
                ChartDataPoint("00:00", (8f + windOffset).coerceAtLeast(2f), 190f, "Sur (S)"),
                ChartDataPoint("02:00", (7f + windOffset).coerceAtLeast(2f), 170f, "Sur (S)"),
                ChartDataPoint("04:00", (6f + windOffset).coerceAtLeast(2f), 120f, "Sureste (SE)"),
                ChartDataPoint("06:00", (6f + windOffset).coerceAtLeast(2f), 90f, "Este (E)"),
                ChartDataPoint("09:00", (11f + windOffset).coerceAtLeast(3f), 60f, "Noreste (NE)"),
                ChartDataPoint("12:00", (15f + windOffset).coerceAtLeast(4f), 45f, "Noreste (NE)"),
                ChartDataPoint("14:00", loc.windKmh.toFloat(), 35f, "Noreste (NE)")
            )
            HistoryVar.ALT -> listOf(
                ChartDataPoint("Valle", 2458f),
                ChartDataPoint("Carhuaz", 2638f),
                ChartDataPoint(loc.name, loc.elevationMeters.toFloat()),
                ChartDataPoint("Ladera", 3820f),
                ChartDataPoint("Glaciar", 5120f),
                ChartDataPoint("Huascarán", 6768f)
            )
        }
    }
}
