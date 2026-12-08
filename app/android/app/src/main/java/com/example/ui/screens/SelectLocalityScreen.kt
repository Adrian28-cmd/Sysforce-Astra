package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ExploreOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.CordilleraBounds
import com.example.data.model.LocalityProfile
import com.example.data.model.WayraCatalog
import com.example.data.model.WeatherConditionType
import com.example.data.remote.LoadState
import com.example.ui.components.CordilleraGeoMap
import com.example.ui.components.MercatorProjection
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.SysforceLoadStateCard
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.state.MappedLocalityItem
import com.example.ui.state.SysforceLocalityMapper
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.LagoonTurquoise
import kotlin.math.roundToInt

@Composable
fun SelectLocalityScreen(
    initialPlace: String,
    sysforceState: SysforceUiState,
    onRetrySysforce: () -> Unit,
    onBack: () -> Unit,
    onOpenMyPlaces: () -> Unit,
    onConfirmPlace: (localityId: String?, placeName: String) -> Unit
) {
    BackHandler(onBack = onBack)

    val mappedLocalities = remember(sysforceState.localities) {
        SysforceLocalityMapper.toMappedList(sysforceState.localities)
    }
    val mapProfiles = remember(mappedLocalities) {
        mappedLocalities.map { it.mapProfile }
    }
    val livePinTemps = remember(sysforceState.localities, sysforceState.currentPackage) {
        SysforceLocalityMapper.buildLivePinTemps(sysforceState)
    }

    val initialMapped = remember(initialPlace, mappedLocalities) {
        mappedLocalities.firstOrNull {
            (sysforceState.selectedLocalityId != null && it.stableId == sysforceState.selectedLocalityId) ||
                it.mapProfile.name.equals(initialPlace, ignoreCase = true)
        } ?: mappedLocalities.firstOrNull()
    }

    var selectedId by remember(initialMapped) { mutableStateOf(initialMapped?.stableId) }
    var selectedProfile by remember(initialMapped) {
        mutableStateOf(
            initialMapped?.mapProfile ?: buildGeoOnlyProfile(
                name = initialPlace,
                ref = SysforceLocalityMapper.findCatalogGeoReference(initialPlace)
            )
        )
    }
    var selectedIsDemo by remember(initialMapped) { mutableStateOf(initialMapped?.isDemo ?: false) }
    var isCustomPoint by remember(initialMapped, mappedLocalities) {
        mutableStateOf(
            mappedLocalities.isNotEmpty() && mappedLocalities.none {
                it.mapProfile.name.equals(initialPlace, ignoreCase = true)
            }
        )
    }
    var searchQuery by remember { mutableStateOf("") }

    var centerLat by remember { mutableDoubleStateOf(CordilleraBounds.centerLat) }
    var centerLon by remember { mutableDoubleStateOf(CordilleraBounds.centerLon) }
    var mapZoom by remember { mutableFloatStateOf(MercatorProjection.OVERVIEW_ZOOM) }

    var outOfBoundsTap by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var isTouchingMap by remember { mutableStateOf(false) }

    fun focusCity(item: MappedLocalityItem) {
        selectedId = item.stableId
        selectedProfile = item.mapProfile
        selectedIsDemo = item.isDemo
        isCustomPoint = false
        outOfBoundsTap = null
        centerLat = item.mapProfile.latitude
        centerLon = item.mapProfile.longitude
        mapZoom = MercatorProjection.CITY_FOCUS_ZOOM
    }

    fun focusCustomPoint(lat: Double, lon: Double) {
        val latText = String.format(java.util.Locale.US, "%.3f", lat)
        val lonText = String.format(java.util.Locale.US, "%.3f", lon)
        selectedId = null
        selectedIsDemo = false
        selectedProfile = buildGeoOnlyProfile(
            name = "Punto ($latText, $lonText)",
            ref = null,
            overrideLat = lat,
            overrideLon = lon
        )
        isCustomPoint = true
        outOfBoundsTap = null
        centerLat = lat
        centerLon = lon
        if (mapZoom < MercatorProjection.POINT_FOCUS_ZOOM) {
            mapZoom = MercatorProjection.POINT_FOCUS_ZOOM
        }
    }

    fun resetOverview() {
        outOfBoundsTap = null
        centerLat = CordilleraBounds.centerLat
        centerLon = CordilleraBounds.centerLon
        mapZoom = MercatorProjection.OVERVIEW_ZOOM
    }

    val parsedCoords = remember(searchQuery) { WayraCatalog.parseCoordinateInput(searchQuery) }
    val parsedCoordsInBounds = remember(parsedCoords) {
        parsedCoords?.let { (la, lo) -> CordilleraBounds.contains(la, lo) } ?: false
    }

    val filteredPlaces = remember(searchQuery, mappedLocalities) {
        val q = searchQuery.trim()
        if (q.isEmpty()) mappedLocalities
        else mappedLocalities.filter {
            it.mapProfile.name.contains(q, ignoreCase = true) ||
                it.mapProfile.subtitleMeta.contains(q, ignoreCase = true) ||
                it.stableId.orEmpty().contains(q, ignoreCase = true)
        }
    }

    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .verticalScroll(scrollState, enabled = !isTouchingMap)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WayraCircleIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Volver",
                onClick = onBack,
                size = 48.dp,
                modifier = Modifier.testTag("select_locality_back_button")
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "CORDILLERA BLANCA",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Elige tu localidad",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        if (sysforceState.isShowingDemoData || selectedIsDemo) {
            SysforceDemoBanner(
                compact = true,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        // Spacious Interactive Geographic Map (with real tiles, negative zoom, bounds & tap-to-point)
        CordilleraGeoMap(
            centerLat = centerLat,
            centerLon = centerLon,
            zoom = mapZoom,
            targetLat = selectedProfile.latitude,
            targetLon = selectedProfile.longitude,
            targetLabel = selectedProfile.name,
            isCustomPoint = isCustomPoint,
            outOfBoundsMarker = outOfBoundsTap,
            localities = mapProfiles,
            selectedLocalityName = if (isCustomPoint) null else selectedProfile.name,
            pinTempsByName = livePinTemps,
            onMapPanZoom = { dLat, dLon, newZoom ->
                centerLat = (centerLat + dLat).coerceIn(-11.2, -7.6)
                centerLon = (centerLon + dLon).coerceIn(-79.0, -76.2)
                mapZoom = newZoom
            },
            onMapTapLatLon = { tLat, tLon ->
                if (CordilleraBounds.contains(tLat, tLon)) {
                    focusCustomPoint(tLat, tLon)
                } else {
                    outOfBoundsTap = tLat to tLon
                }
            },
            onSelectLocality = { profile ->
                val matched = mappedLocalities.firstOrNull { it.mapProfile.name == profile.name }
                if (matched != null) {
                    focusCity(matched)
                }
            },
            onZoomIn = {
                mapZoom = (mapZoom + 0.85f).coerceIn(MercatorProjection.MIN_ZOOM, MercatorProjection.MAX_ZOOM)
            },
            onZoomOut = {
                mapZoom = (mapZoom - 0.85f).coerceIn(MercatorProjection.MIN_ZOOM, MercatorProjection.MAX_ZOOM)
            },
            onResetOverview = { resetOverview() },
            onTouchActiveChanged = { touching -> isTouchingMap = touching },
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .height(360.dp)
                .testTag("select_locality_map")
        )

        // Out-of-bounds tap alert
        AnimatedVisibility(visible = outOfBoundsTap != null) {
            val oob = outOfBoundsTap
            if (oob != null) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .padding(horizontal = 20.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ExploreOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Punto fuera de los límites",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = String.format(
                                    java.util.Locale.US,
                                    "Tocaste (%.4f, %.4f). Elige un punto dentro de Lat [-10.2642 a -8.4031] y Lon [-78.0330 a -77.1036].",
                                    oob.first,
                                    oob.second
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }

        // Selected Location / Point Preview Card (never fabricates temperatures)
        val previewTemp = if (!isCustomPoint) livePinTemps[selectedProfile.name] else null
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 1.dp,
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isCustomPoint) LagoonTurquoise.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.primaryContainer
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isCustomPoint) Icons.Filled.MyLocation else Icons.Filled.LocationOn,
                            contentDescription = null,
                            tint = if (isCustomPoint) LagoonTurquoise else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        val elevLabel = SysforceLocalityMapper.formatMetersLong(selectedProfile.elevationMeters)
                        Text(
                            text = if (selectedProfile.elevationMeters > 0) "${selectedProfile.name} · $elevLabel" else selectedProfile.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = String.format(
                                java.util.Locale.US,
                                "%.4f, %.4f%s",
                                selectedProfile.latitude,
                                selectedProfile.longitude,
                                if (selectedIsDemo) " · Datos de prueba" else ""
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = previewTemp?.let { "${it.roundToInt()} °C" } ?: "— °C",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Search Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Buscar ciudad o coordenadas (-9.35, -77.60)…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("locality_search_input")
            )

            if (parsedCoords != null && parsedCoordsInBounds) {
                Surface(
                    onClick = { focusCustomPoint(parsedCoords.first, parsedCoords.second) },
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = String.format(
                                java.util.Locale.US,
                                "Apuntar en el mapa a (%.4f, %.4f)",
                                parsedCoords.first,
                                parsedCoords.second
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            AnimatedVisibility(visible = sysforceState.localitiesState is LoadState.Success && filteredPlaces.isEmpty() && searchQuery.isNotBlank() && !parsedCoordsInBounds) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ExploreOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text(
                                    text = if (parsedCoords != null) {
                                        "Coordenadas fuera de cobertura"
                                    } else {
                                        "No se encontraron localidades publicadas para \"$searchQuery\""
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = "WayraGo cubre la Cordillera Blanca (N -8.4031 · S -10.2642 · E -77.1036 · O -78.0330).",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                        Surface(
                            onClick = { searchQuery = "" },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = "Ver zonas disponibles",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Available places list from Sysforce /v1/localities?limit=500
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ZONAS DISPONIBLES (${mappedLocalities.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Mis lugares",
                    style = MaterialTheme.typography.labelSmall.copy(textDecoration = TextDecoration.Underline),
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenMyPlaces)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }

            if (sysforceState.localitiesState !is LoadState.Success) {
                SysforceLoadStateCard(
                    state = sysforceState.localitiesState,
                    emptyTitle = "Sin localidades disponibles",
                    emptyMessage = "El servicio no devolvió localidades disponibles.",
                    onRetry = onRetrySysforce
                )
            } else if (mappedLocalities.isEmpty()) {
                SysforceLoadStateCard(
                    state = LoadState.NoData("NO_PUBLISHED_DATA", "No hay localidades disponibles en este momento."),
                    emptyTitle = "Sin localidades disponibles",
                    emptyMessage = "Aún no hay localidades registradas.",
                    onRetry = onRetrySysforce
                )
            } else if (filteredPlaces.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column {
                        filteredPlaces.forEachIndexed { index, item ->
                            val isSelected = !isCustomPoint && (
                                (selectedId != null && item.stableId == selectedId) ||
                                    item.mapProfile.name == selectedProfile.name
                                )
                            LocalityRowItem(
                                item = item,
                                liveTemp = livePinTemps[item.mapProfile.name],
                                isSelected = isSelected,
                                onClick = { focusCity(item) }
                            )
                            if (index < filteredPlaces.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { onConfirmPlace(selectedId, selectedProfile.name) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .testTag("confirm_locality_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Ver clima de ${selectedProfile.name}",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalityRowItem(
    item: MappedLocalityItem,
    liveTemp: Float?,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val profile = item.mapProfile
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("locality_row_${profile.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.secondaryContainer
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Cloud,
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (item.isDemo) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFFFFF6DC),
                            border = BorderStroke(1.dp, Color(0xFFD97706).copy(alpha = 0.65f))
                        ) {
                            Text(
                                text = "Prueba",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF78350F),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = profile.subtitleMeta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            text = liveTemp?.let { "${it.roundToInt()} °C" } ?: "—",
            style = MaterialTheme.typography.titleLarge,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun buildGeoOnlyProfile(
    name: String,
    ref: LocalityProfile?,
    overrideLat: Double? = null,
    overrideLon: Double? = null
): LocalityProfile {
    val lat = overrideLat ?: ref?.latitude ?: CordilleraBounds.centerLat
    val lon = overrideLon ?: ref?.longitude ?: CordilleraBounds.centerLon
    val elev = ref?.elevationMeters ?: 0
    return LocalityProfile(
        name = name,
        regionLabel = ref?.regionLabel ?: "Áncash",
        elevationMeters = elev,
        elevationFormatted = SysforceLocalityMapper.formatMetersShort(elev),
        tempCelsius = 0,
        humidityPercent = 0,
        windKmh = 0,
        windDirectionLabel = "—",
        conditionDesc = "Cordillera Blanca",
        feltLabel = "—",
        subtitleMeta = ref?.subtitleMeta ?: "Cordillera Blanca",
        conditionType = WeatherConditionType.PARTLY_CLOUDY,
        latitude = lat,
        longitude = lon,
        pinX = 0.5f,
        pinY = 0.5f,
        camRotX = 24f,
        camRotZ = 0f,
        camZoom = 1.38f,
        coldX = 0.5f,
        coldY = 0.5f,
        warmth = 0f
    )
}
