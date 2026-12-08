package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.CordilleraBounds
import com.example.data.model.HistoryVar
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.ui.components.BottomTab
import com.example.ui.components.CordilleraGeoMap
import com.example.ui.components.SysforceConnectionBadge
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.SysforceLoadStateCard
import com.example.ui.components.SysforceSourceBadge
import com.example.ui.components.SysforceStatusNoticeCard
import com.example.ui.components.ThemeToggleButton
import com.example.ui.components.WariMascot
import com.example.ui.components.WariMood
import com.example.ui.components.WayraBottomNavBar
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.state.SysforceLocalityMapper
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.EarthOchre
import com.example.ui.theme.LagoonTurquoise
import com.example.ui.theme.ValleyGreen
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    selectedPlaceName: String,
    languageCode: String,
    showWari: Boolean,
    reduceAnimations: Boolean,
    sysforceState: SysforceUiState,
    onRetrySysforce: () -> Unit,
    onCycleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSelectLocality: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: (HistoryVar) -> Unit,
    onBottomTabNavigate: (BottomTab) -> Unit
) {
    val geoRef = remember(selectedPlaceName) { SysforceLocalityMapper.findCatalogGeoReference(selectedPlaceName) }
    val sfLocality = sysforceState.selectedLocality
    val pkg = sysforceState.currentPackage
    val manifestDataAvailable = sysforceState.manifest?.dataAvailable ?: true
    val hasPublishedPackage = sysforceState.packageState is LoadState.Success &&
        pkg != null &&
        pkg.dataAvailable &&
        (manifestDataAvailable || sysforceState.isShowingDemoData)
    val estimate = if (hasPublishedPackage) pkg?.latestEstimate else null

    val displayPlaceName = SysforceLocalityMapper.cleanDisplayName(pkg?.locality?.name ?: sfLocality?.name ?: selectedPlaceName)
    val displayRegion = pkg?.locality?.region ?: sfLocality?.region ?: geoRef?.regionLabel ?: "Áncash"
    val elevationMeters = estimate?.elevationMeters
        ?: pkg?.locality?.elevationMeters
        ?: sfLocality?.elevationMeters
        ?: geoRef?.elevationMeters
        ?: 0

    val targetLat = pkg?.locality?.latitude ?: sfLocality?.latitude ?: geoRef?.latitude ?: CordilleraBounds.centerLat
    val targetLon = pkg?.locality?.longitude ?: sfLocality?.longitude ?: geoRef?.longitude ?: CordilleraBounds.centerLon

    val mappedLocalities = remember(sysforceState.localities) {
        SysforceLocalityMapper.toMappedList(sysforceState.localities)
    }
    val mapProfiles = remember(mappedLocalities) { mappedLocalities.map { it.mapProfile } }
    val livePinTemps = remember(sysforceState.localities, sysforceState.currentPackage) {
        SysforceLocalityMapper.buildLivePinTemps(sysforceState)
    }

    var isCityMode by remember { mutableStateOf(true) }
    var is3D by remember { mutableStateOf(true) }
    var rotZ by remember { mutableFloatStateOf(0f) }
    var homeCenterLat by remember { mutableDoubleStateOf(targetLat) }
    var homeCenterLon by remember { mutableDoubleStateOf(targetLon) }
    var homeZoom by remember { mutableFloatStateOf(11.8f) }
    var isTouchingMap by remember { mutableStateOf(false) }
    var showWariBubble by remember { mutableStateOf(true) }

    LaunchedEffect(targetLat, targetLon) {
        homeCenterLat = targetLat
        homeCenterLon = targetLon
    }

    val infinite = rememberInfiniteTransition(label = "home_wari_ring")
    val ringScale by infinite.animateFloat(
        initialValue = 0.75f,
        targetValue = 1.9f,
        animationSpec = infiniteRepeatable(tween(2200), RepeatMode.Restart),
        label = "ring_scale"
    )
    val ringAlpha by infinite.animateFloat(
        initialValue = 0.85f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(2200), RepeatMode.Restart),
        label = "ring_alpha"
    )

    val quickLangBadge = when (languageCode) {
        "quh", "quc" -> "QU"
        "ay" -> "AY"
        "en" -> "EN"
        else -> "ES"
    }

    val scrollState = rememberScrollState()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            WayraBottomNavBar(
                currentTab = BottomTab.HOME,
                onNavigate = onBottomTabNavigate
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .verticalScroll(scrollState, enabled = !isTouchingMap)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenSelectLocality)
                        .padding(vertical = 4.dp)
                        .testTag("home_place_header")
                ) {
                    Text(
                        text = "WayraGo",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "$displayPlaceName · $displayRegion",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        onClick = onCycleLanguage,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("home_quick_lang_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = quickLangBadge,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    ThemeToggleButton(onToggle = onToggleTheme, size = 44.dp)

                    WayraCircleIconButton(
                        icon = Icons.Filled.Settings,
                        contentDescription = "Abrir ajustes",
                        onClick = onOpenSettings,
                        size = 44.dp,
                        modifier = Modifier.testTag("home_settings_button")
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Compact Connection Status + Optional Demo Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SysforceConnectionBadge(
                    sysforceState = sysforceState,
                    onRetry = onRetrySysforce
                )
                if (sysforceState.isShowingDemoData) {
                    SysforceDemoBanner(compact = true)
                }
            }

            if (!sysforceState.isShowingDemoData && sysforceState.demoExpiredNotice) {
                Spacer(modifier = Modifier.height(8.dp))
                SysforceStatusNoticeCard(
                    title = "Datos de prueba finalizados",
                    message = "El período de prueba finalizó y los datos temporales fueron retirados.",
                    isError = false,
                    onRetry = onRetrySysforce
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Protagonist Temperature Section
            Text(
                text = "Así está el clima en tu zona",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenHistory(HistoryVar.TEMP) }
                        .testTag("home_temp_hero")
                ) {
                    val tempText = estimate?.tempCelsius?.let { "${it.roundToInt()} °C" } ?: "— °C"
                    val feltText = when {
                        estimate != null -> estimate.feltLabel
                            ?: estimate.conditionDesc
                            ?: estimate.sourceKind.label
                        sysforceState.packageState is LoadState.Loading || sysforceState.isCheckingHealth ->
                            "Cargando clima…"
                        !manifestDataAvailable && !sysforceState.isShowingDemoData ->
                            "Sin datos disponibles"
                        sysforceState.packageState is LoadState.Error ->
                            "Sin conexión al servidor"
                        else -> "Sin datos publicados"
                    }
                    Text(
                        text = tempText,
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontSize = 54.sp,
                            lineHeight = 56.sp
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = feltText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.padding(bottom = 4.dp, start = 8.dp)
                ) {
                    Text(
                        text = estimate?.sourceKind?.label ?: "Actualización",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End
                    )
                    Text(
                        text = if (estimate?.validAt != null) {
                            SysforceTimeUtils.formatCompactUtcShort(estimate.validAt)
                        } else {
                            "—"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (estimate != null) {
                SysforceSourceBadge(
                    sourceKind = sysforceState.activeSourceKind ?: estimate.sourceKind,
                    validAt = estimate.validAt,
                    modelVersion = estimate.modelVersion ?: sysforceState.manifest?.modelVersion,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            } else if (sysforceState.packageState is LoadState.Loading || sysforceState.isCheckingHealth) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Actualizando datos de $displayPlaceName…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (!manifestDataAvailable && !sysforceState.isShowingDemoData && sysforceState.packageState is LoadState.Success) {
                SysforceStatusNoticeCard(
                    title = "Datos meteorológicos no disponibles",
                    message = "Aún no hay mediciones publicadas para esta localidad.",
                    isError = false,
                    onRetry = onRetrySysforce,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            } else if (sysforceState.packageState is LoadState.NoData || sysforceState.packageState is LoadState.Error) {
                SysforceLoadStateCard(
                    state = sysforceState.packageState,
                    emptyTitle = "Sin datos publicados para $displayPlaceName",
                    emptyMessage = "Esta localidad aún no tiene datos meteorológicos disponibles.",
                    onRetry = onRetrySysforce,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            // Interactive Live Geographic Map Card (top rounded)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(290.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                    )
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                CordilleraGeoMap(
                    centerLat = homeCenterLat,
                    centerLon = homeCenterLon,
                    zoom = homeZoom,
                    targetLat = targetLat,
                    targetLon = targetLon,
                    targetLabel = displayPlaceName,
                    isCustomPoint = false,
                    outOfBoundsMarker = null,
                    localities = mapProfiles,
                    selectedLocalityName = displayPlaceName,
                    pinTempsByName = livePinTemps,
                    onMapPanZoom = { dLat, dLon, newZoom ->
                        homeCenterLat = (homeCenterLat + dLat).coerceIn(-11.2, -7.6)
                        homeCenterLon = (homeCenterLon + dLon).coerceIn(-79.0, -76.2)
                        homeZoom = newZoom
                    },
                    onMapTapLatLon = { _, _ -> },
                    onSelectLocality = { loc ->
                        homeCenterLat = loc.latitude
                        homeCenterLon = loc.longitude
                        homeZoom = if (isCityMode) 11.8f else 9.8f
                    },
                    onZoomIn = {
                        homeZoom = (homeZoom + 0.85f).coerceIn(5.5f, 15.5f)
                    },
                    onZoomOut = {
                        homeZoom = (homeZoom - 0.85f).coerceIn(5.5f, 15.5f)
                    },
                    onResetOverview = {
                        homeCenterLat = targetLat
                        homeCenterLon = targetLon
                        homeZoom = if (isCityMode) 11.8f else 9.8f
                        rotZ = 0f
                    },
                    onTouchActiveChanged = { touching -> isTouchingMap = touching },
                    rotX = if (is3D) 18f else 0f,
                    rotZ = rotZ,
                    onMapRotate = { dRot ->
                        rotZ = (rotZ + dRot).coerceIn(-45f, 45f)
                    },
                    showBuiltInControls = false,
                    cornerRadiusDp = 0,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("home_interactive_map")
                )

                // Ciudad / Campo pill switcher
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                ) {
                    Row(modifier = Modifier.padding(3.dp)) {
                        EnvModePill(
                            label = "Ciudad",
                            selected = isCityMode,
                            onClick = {
                                isCityMode = true
                                homeCenterLat = targetLat
                                homeCenterLon = targetLon
                                homeZoom = 12.2f
                            },
                            testTag = "home_env_city"
                        )
                        EnvModePill(
                            label = "Campo",
                            selected = !isCityMode,
                            onClick = {
                                isCityMode = false
                                homeCenterLat = targetLat
                                homeCenterLon = targetLon
                                homeZoom = 9.8f
                            },
                            testTag = "home_env_rural"
                        )
                    }
                }

                // Right map controls
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MapSquareControl(
                        onClick = {
                            homeCenterLat = targetLat
                            homeCenterLon = targetLon
                            homeZoom = if (isCityMode) 11.8f else 9.8f
                            rotZ = 0f
                            is3D = true
                        },
                        contentDescription = "Centrar ubicación"
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = "Centrar ubicación",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    MapSquareControl(
                        onClick = { rotZ = 0f },
                        contentDescription = "Orientación norte"
                    ) {
                        Text(
                            text = "N ↑",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    MapSquareControl(
                        onClick = { is3D = !is3D },
                        contentDescription = "Cambiar vista 2D o 3D"
                    ) {
                        Text(
                            text = if (is3D) "3D" else "2D",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // Optional centered Wari badge when user clicks to toggle
                if (showWari) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        AnimatedVisibility(visible = showWariBubble) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                                shadowElevation = 3.dp,
                                modifier = Modifier.padding(bottom = 4.dp)
                            ) {
                                Text(
                                    text = displayPlaceName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .clickable { showWariBubble = !showWariBubble },
                            contentAlignment = Alignment.Center
                        ) {
                            if (!reduceAnimations) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .scale(ringScale)
                                        .alpha(ringAlpha)
                                        .border(2.dp, LagoonTurquoise, CircleShape)
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                                shadowElevation = 3.dp,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    WariMascot(
                                        mood = WariMood.MAP_PIN,
                                        size = 22.dp,
                                        reduceAnimations = reduceAnimations,
                                        contentDesc = "Wari en el mapa"
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom caption inside map
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, end = 64.dp, bottom = 10.dp)
                ) {
                    val nearbyCount = pkg?.nearbyLocalities?.size ?: 0
                    val caption = if (nearbyCount > 0) {
                        "$displayPlaceName · $nearbyCount localidades cercanas"
                    } else {
                        "Arrastra o pellizca para explorar el mapa"
                    }
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Integrated 3-column weather metrics under map (no fake fallback values)
            Surface(
                shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(vertical = 14.dp, horizontal = 8.dp)
                ) {
                    HomeMetricCell(
                        icon = Icons.Filled.WaterDrop,
                        iconTint = MaterialTheme.colorScheme.secondary,
                        label = "Humedad",
                        value = estimate?.humidityPercent?.let { "$it %" } ?: "—",
                        sublabel = if (estimate?.humidityPercent != null) "En el aire" else "Sin dato",
                        onClick = { onOpenHistory(HistoryVar.HUM) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_metric_hum")
                    )
                    VerticalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.fillMaxHeight()
                    )
                    HomeMetricCell(
                        icon = Icons.Filled.Air,
                        iconTint = ValleyGreen,
                        label = "Viento",
                        value = estimate?.windKmh?.let { "${it.roundToInt()} km/h" } ?: "—",
                        sublabel = estimate?.windDirLabel ?: if (estimate?.windKmh != null) "Velocidad" else "Sin dato",
                        onClick = { onOpenHistory(HistoryVar.WIND) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_metric_wind")
                    )
                    VerticalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.fillMaxHeight()
                    )
                    HomeMetricCell(
                        icon = Icons.Filled.Terrain,
                        iconTint = EarthOchre,
                        label = "Altura",
                        value = SysforceLocalityMapper.formatMetersShort(elevationMeters),
                        sublabel = "Del terreno",
                        onClick = { onOpenHistory(HistoryVar.ALT) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_metric_alt")
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Footer link to History
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenHistory(HistoryVar.TEMP) }
                    .padding(horizontal = 4.dp, vertical = 10.dp)
                    .testTag("home_history_link"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Ver gráficos e historial",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary
                )
                Icon(
                    imageVector = Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

@Composable
private fun EnvModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .heightIn(min = 36.dp)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun MapSquareControl(
    onClick: () -> Unit,
    contentDescription: String,
    content: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 2.dp,
        modifier = Modifier.size(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun HomeMetricCell(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    value: String,
    sublabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
        Text(
            text = sublabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
