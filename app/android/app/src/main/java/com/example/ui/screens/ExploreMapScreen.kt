package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.data.model.CordilleraBounds
import com.example.data.model.WeatherLayer
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.data.remote.WeatherGrid2D
import com.example.ui.components.BottomTab
import com.example.ui.components.CordilleraGeoMap
import com.example.ui.components.MercatorProjection
import com.example.ui.components.RenderedFieldBitmap
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.SysforceLoadStateCard
import com.example.ui.components.SysforceSourceBadge
import com.example.ui.components.ThemeToggleButton
import com.example.ui.components.WayraBottomNavBar
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.components.WeatherFieldRenderer
import com.example.ui.state.MappedLocalityItem
import com.example.ui.state.SysforceLocalityMapper
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.LagoonTurquoise
import com.example.ui.theme.MountainBlue
import com.example.ui.theme.ValleyGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class ResolutionStage(val shortLabel: String, val progressValue: Float) {
    GFS("GFS ~27 km", 0f),
    RELIEF("+ Relieve", 0.5f),
    HIGH_RES("IA 3 km", 1f)
}

@Composable
fun ExploreMapScreen(
    initialPlaceName: String,
    reduceAnimations: Boolean,
    sysforceState: SysforceUiState,
    onSelectSysforceLocality: (localityId: String?, localityName: String) -> Unit,
    onRetrySysforce: () -> Unit,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenHistoryForPlace: (String) -> Unit,
    onBottomTabNavigate: (BottomTab) -> Unit
) {
    BackHandler(onBack = onBack)

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density

    val mappedLocalities = remember(sysforceState.localities) {
        SysforceLocalityMapper.toMappedList(sysforceState.localities)
    }
    val mapPins = remember(mappedLocalities) {
        mappedLocalities.map { it.mapProfile }
    }
    val livePinTemps = remember(sysforceState.localities, sysforceState.currentPackage) {
        SysforceLocalityMapper.buildLivePinTemps(sysforceState)
    }

    val initialGeoRef = remember(initialPlaceName, mappedLocalities) {
        val cleanTarget = SysforceLocalityMapper.cleanDisplayName(initialPlaceName)
        mappedLocalities.firstOrNull {
            (sysforceState.selectedLocalityId != null && it.stableId == sysforceState.selectedLocalityId) ||
                it.mapProfile.name.equals(cleanTarget, ignoreCase = true)
        }?.mapProfile ?: SysforceLocalityMapper.findCatalogGeoReference(cleanTarget)
    }

    var activeName by remember(initialPlaceName) {
        mutableStateOf(initialGeoRef?.name ?: SysforceLocalityMapper.cleanDisplayName(initialPlaceName))
    }
    var activeLat by remember(initialGeoRef) { mutableDoubleStateOf(initialGeoRef?.latitude ?: CordilleraBounds.centerLat) }
    var activeLon by remember(initialGeoRef) { mutableDoubleStateOf(initialGeoRef?.longitude ?: CordilleraBounds.centerLon) }
    var isCustomPoint by remember { mutableStateOf(false) }
    var outOfBoundsTap by remember { mutableStateOf<Pair<Double, Double>?>(null) }

    var activeLayer by remember { mutableStateOf(WeatherLayer.TEMP) }
    var is3D by remember { mutableStateOf(true) }
    var rotZ by remember { mutableFloatStateOf(-4f) }
    var centerLat by remember(initialGeoRef) { mutableDoubleStateOf(initialGeoRef?.latitude ?: CordilleraBounds.centerLat) }
    var centerLon by remember(initialGeoRef) { mutableDoubleStateOf(initialGeoRef?.longitude ?: CordilleraBounds.centerLon) }
    var mapZoom by remember { mutableFloatStateOf(9.4f) }

    var weatherOpacity by remember { mutableFloatStateOf(0.68f) }
    var sheetExpanded by remember { mutableStateOf(false) }

    // 0f = low-res GFS (~27 km), 0.5f = GFS + DEM terrain relief, 1f = high-res AI output (3 km)
    val resolutionProgress = remember { Animatable(0f) }
    var isAnimatingPipeline by remember { mutableStateOf(false) }
    var windAnimPhase by remember { mutableFloatStateOf(0f) }

    val pkg = sysforceState.currentPackage
    val manifestDataAvailable = sysforceState.manifest?.dataAvailable ?: true
    val hasPublishedPackage = sysforceState.packageState is LoadState.Success &&
        pkg != null &&
        pkg.dataAvailable &&
        (manifestDataAvailable || sysforceState.isShowingDemoData) &&
        !isCustomPoint
    val estimate = if (hasPublishedPackage) pkg?.latestEstimate else null
    val activeMapManifest = pkg?.mapManifest ?: sysforceState.currentMapManifest

    val gridBundle = sysforceState.currentMapGrids
    val rawGfsGrid = gridBundle?.gfsGrid
    val outputGrid = gridBundle?.outputGrid
    val demGrid = gridBundle?.demGrid
    val gfsGrid = remember(rawGfsGrid, outputGrid) {
        rawGfsGrid ?: outputGrid?.let { downsampleCoarseGrid(it) }
    }
    val isGfsAggregated = rawGfsGrid == null && outputGrid != null
    val hasServerGrids = gridBundle?.hasAnyGrid == true

    // Smooth terrain-fused high-res bitmap (bilinear + DEM hillshade + contours) computed off main thread
    val fusedOutputField by produceState<RenderedFieldBitmap?>(
        initialValue = null,
        key1 = outputGrid,
        key2 = demGrid,
        key3 = activeLayer
    ) {
        val primary = if (activeLayer == WeatherLayer.ALTITUDE) {
            demGrid ?: outputGrid
        } else {
            outputGrid
        }
        value = if (primary != null) {
            withContext(Dispatchers.Default) {
                WeatherFieldRenderer.buildTerrainFusedImageBitmap(
                    primaryGrid = primary,
                    demGrid = demGrid,
                    layer = activeLayer
                )
            }
        } else null
    }

    // Pure DEM relief terrain field for the "+ Relieve" intermediate stage
    val demReliefField by produceState<RenderedFieldBitmap?>(
        initialValue = null,
        key1 = demGrid
    ) {
        value = if (demGrid != null) {
            withContext(Dispatchers.Default) {
                WeatherFieldRenderer.buildTerrainFusedImageBitmap(
                    primaryGrid = demGrid,
                    demGrid = demGrid,
                    layer = WeatherLayer.ALTITUDE,
                    hillshadeStrength = 1.0f
                )
            }
        } else null
    }

    var autoSnappedInitial by remember { mutableStateOf(false) }
    LaunchedEffect(hasServerGrids, isGfsAggregated) {
        if (hasServerGrids && !autoSnappedInitial) {
            autoSnappedInitial = true
            if (isGfsAggregated) {
                resolutionProgress.snapTo(1f)
            }
        }
    }

    LaunchedEffect(activeLayer, reduceAnimations, hasServerGrids) {
        if (activeLayer == WeatherLayer.WIND && !reduceAnimations && hasServerGrids) {
            var prevNanos = 0L
            while (true) {
                withFrameNanos { time ->
                    if (prevNanos != 0L) {
                        val dt = (time - prevNanos) / 1_000_000_000f
                        windAnimPhase = (windAnimPhase + dt * 0.65f) % 1f
                    }
                    prevNanos = time
                }
            }
        }
    }

    // Real point sampling directly from server GFS (27 km), DEM terrain, and AI output (3 km)
    val pointGfsRc = remember(gfsGrid, activeLat, activeLon) {
        gfsGrid?.rowColForLatLon(activeLat, activeLon)
    }

    val gfsTempAtPoint = pointGfsRc?.let { (r, c) -> gfsGrid?.temperatureCelsiusAt(r, c) }
    val gfsHumAtPoint = pointGfsRc?.let { (r, c) -> gfsGrid?.humidityPctAt(r, c) }
    val gfsWindAtPoint = pointGfsRc?.let { (r, c) -> gfsGrid?.windKmhAt(r, c) }

    val outTempAtPoint = remember(outputGrid, activeLat, activeLon) {
        outputGrid?.takeIf { it.bounds.contains(activeLat, activeLon) }?.let { g ->
            WeatherFieldRenderer.bilinearSample(g, activeLat, activeLon) { r, c -> g.temperatureCelsiusAt(r, c) }
        }
    }
    val outHumAtPoint = remember(outputGrid, activeLat, activeLon) {
        outputGrid?.takeIf { it.bounds.contains(activeLat, activeLon) }?.let { g ->
            WeatherFieldRenderer.bilinearSample(g, activeLat, activeLon) { r, c -> g.humidityPctAt(r, c) }
        }
    }
    val outWindAtPoint = remember(outputGrid, activeLat, activeLon) {
        outputGrid?.takeIf { it.bounds.contains(activeLat, activeLon) }?.let { g ->
            WeatherFieldRenderer.bilinearSample(g, activeLat, activeLon) { r, c -> g.windKmhAt(r, c) }
        }
    }
    val demElevAtPoint = remember(demGrid, activeLat, activeLon) {
        demGrid?.takeIf { it.bounds.contains(activeLat, activeLon) }?.let { g ->
            WeatherFieldRenderer.bilinearSample(g, activeLat, activeLon) { r, c -> g.elevationMetersAt(r, c) }
        }
    }

    val resolvedDisplayElevM = estimate?.elevationMeters
        ?: pkg?.locality?.elevationMeters
        ?: demElevAtPoint?.roundToInt()
        ?: mappedLocalities.firstOrNull { it.mapProfile.name.equals(activeName, true) }?.mapProfile?.elevationMeters
        ?: 0

    // Real min/max range strings directly computed from active grid matrix
    val stageStats = remember(gridBundle, gfsGrid, isGfsAggregated, activeLayer, resolutionProgress.value) {
        val p = resolutionProgress.value
        val activeGrid = when {
            activeLayer == WeatherLayer.ALTITUDE -> demGrid ?: outputGrid ?: gfsGrid
            p < 0.45f -> gfsGrid ?: outputGrid
            else -> outputGrid ?: gfsGrid
        }
        val resLabel = when {
            activeLayer == WeatherLayer.ALTITUDE -> demGrid?.let { "Relieve DEM (${it.rows}×${it.cols})" } ?: "Relieve"
            p < 0.30f -> gfsGrid?.let {
                if (isGfsAggregated) "Baja res. ${it.rows}×${it.cols} (~27 km)"
                else "Entra: GFS ${it.rows}×${it.cols} (~27 km)"
            } ?: "Entrada GFS"
            p < 0.72f -> demGrid?.let { "Proceso: + Relieve DEM (${it.rows}×${it.cols})" } ?: "+ Relieve DEM"
            else -> outputGrid?.let { "Sale: IA ${it.rows}×${it.cols} (3 km)" } ?: "Salida IA 3 km"
        }
        val rangeText = if (activeGrid != null) {
            when (activeLayer) {
                WeatherLayer.TEMP -> activeGrid.minMax { r, c -> activeGrid.temperatureCelsiusAt(r, c) }
                    ?.let { (mn, mx) -> "${mn.roundToInt()} a ${mx.roundToInt()} °C" }
                WeatherLayer.HUMIDITY -> activeGrid.minMax { r, c -> activeGrid.humidityPctAt(r, c) }
                    ?.let { (mn, mx) -> "${mn.roundToInt()} a ${mx.roundToInt()} %" }
                WeatherLayer.WIND -> activeGrid.minMax { r, c -> activeGrid.windKmhAt(r, c) }
                    ?.let { (mn, mx) -> "${mn.roundToInt()} a ${mx.roundToInt()} km/h" }
                WeatherLayer.ALTITUDE -> (demGrid ?: activeGrid).minMax { r, c -> (demGrid ?: activeGrid).elevationMetersAt(r, c) }
                    ?.let { (mn, mx) -> "${formatIntCommas(mn.roundToInt())}–${formatIntCommas(mx.roundToInt())} m" }
            }
        } else null
        resLabel to rangeText
    }

    fun selectLocation(item: MappedLocalityItem) {
        val loc = item.mapProfile
        activeName = loc.name
        activeLat = loc.latitude
        activeLon = loc.longitude
        isCustomPoint = false
        outOfBoundsTap = null
        centerLat = loc.latitude
        centerLon = loc.longitude
        if (mapZoom < 10.6f) mapZoom = 11.2f
        sheetExpanded = true
        onSelectSysforceLocality(item.stableId, loc.name)
    }

    fun selectCustomCoordinate(lat: Double, lon: Double) {
        val latText = String.format(java.util.Locale.US, "%.3f", lat)
        val lonText = String.format(java.util.Locale.US, "%.3f", lon)
        activeName = "Punto ($latText, $lonText)"
        activeLat = lat
        activeLon = lon
        isCustomPoint = true
        outOfBoundsTap = null
        centerLat = lat
        centerLon = lon
        if (mapZoom < 10.2f) mapZoom = 10.8f
        sheetExpanded = true
    }

    fun resetOverview() {
        outOfBoundsTap = null
        centerLat = CordilleraBounds.centerLat
        centerLon = CordilleraBounds.centerLon
        mapZoom = MercatorProjection.OVERVIEW_ZOOM
        rotZ = 0f
    }

    fun jumpToStage(target: Float) {
        if (!hasServerGrids) return
        scope.launch {
            isAnimatingPipeline = true
            resolutionProgress.animateTo(
                targetValue = target,
                animationSpec = tween(
                    durationMillis = if (reduceAnimations) 160 else 550,
                    easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                )
            )
            isAnimatingPipeline = false
        }
    }

    fun togglePipelineAnimation() {
        if (isAnimatingPipeline || !hasServerGrids) return
        scope.launch {
            if (resolutionProgress.value >= 0.96f) {
                isAnimatingPipeline = true
                resolutionProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = if (reduceAnimations) 150 else 550)
                )
                isAnimatingPipeline = false
            } else {
                isAnimatingPipeline = true
                resolutionProgress.snapTo(0f)
                resolutionProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = if (reduceAnimations) 300 else 2200,
                        easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                    )
                )
                isAnimatingPipeline = false
            }
        }
    }

    val statusText = when {
        outOfBoundsTap != null -> "Fuera de límites"
        isAnimatingPipeline -> "Procesando IA…"
        sysforceState.mapGridsState is LoadState.Loading -> "Cargando mallas…"
        !hasServerGrids && sysforceState.mapGridsState is LoadState.NoData -> "Sin mallas publicadas"
        resolutionProgress.value >= 0.96f -> "IA 3 km · $activeName"
        resolutionProgress.value in 0.30f..0.72f -> "+ Relieve · $activeName"
        else -> "GFS ~27 km · $activeName"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            WayraBottomNavBar(
                currentTab = BottomTab.MAP,
                onNavigate = onBottomTabNavigate
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MountainBlue)
        ) {
            // Real 3D / 2D Interactive Geographic Map Stage with Server NPZ Grid Overlay
            CordilleraGeoMap(
                centerLat = centerLat,
                centerLon = centerLon,
                zoom = mapZoom,
                targetLat = activeLat,
                targetLon = activeLon,
                targetLabel = activeName,
                isCustomPoint = isCustomPoint,
                outOfBoundsMarker = outOfBoundsTap,
                localities = mapPins,
                selectedLocalityName = if (isCustomPoint) null else activeName,
                pinTempsByName = livePinTemps,
                onMapPanZoom = { dLat, dLon, newZoom ->
                    centerLat = (centerLat + dLat).coerceIn(-11.2, -7.6)
                    centerLon = (centerLon + dLon).coerceIn(-79.0, -76.2)
                    mapZoom = newZoom
                },
                onMapTapLatLon = { tLat, tLon ->
                    if (CordilleraBounds.contains(tLat, tLon)) {
                        selectCustomCoordinate(tLat, tLon)
                    } else {
                        outOfBoundsTap = tLat to tLon
                    }
                },
                onSelectLocality = { loc ->
                    mappedLocalities.firstOrNull { it.mapProfile.name == loc.name }?.let { selectLocation(it) }
                },
                onZoomIn = {
                    mapZoom = (mapZoom + 0.85f).coerceIn(MercatorProjection.MIN_ZOOM, MercatorProjection.MAX_ZOOM)
                },
                onZoomOut = {
                    mapZoom = (mapZoom - 0.85f).coerceIn(MercatorProjection.MIN_ZOOM, MercatorProjection.MAX_ZOOM)
                },
                onResetOverview = { resetOverview() },
                onTouchActiveChanged = {},
                rotX = if (is3D) 26f else 0f,
                rotZ = rotZ,
                onMapRotate = { dRot ->
                    rotZ = (rotZ + dRot).coerceIn(-45f, 45f)
                },
                showBuiltInControls = false,
                cornerRadiusDp = 0,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("explore_geo_map"),
                weatherOverlay = { cLat, cLon, z, _, _ ->
                    if (hasServerGrids && weatherOpacity > 0.02f) {
                        val phaseRead = windAnimPhase
                        val prog = resolutionProgress.value.coerceIn(0f, 1f)
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (activeLayer == WeatherLayer.ALTITUDE) {
                                val altField = fusedOutputField ?: demReliefField
                                if (altField != null) {
                                    drawRenderedFieldBitmap(
                                        field = altField,
                                        alpha = weatherOpacity.coerceIn(0f, 1f),
                                        cLat = cLat,
                                        cLon = cLon,
                                        z = z,
                                        density = density
                                    )
                                }
                            } else {
                                // Stage 1: Coarse GFS (~27 km) discrete blocks — visibly demonstrates low-res input
                                val gfsWeight = when {
                                    fusedOutputField == null && outputGrid == null -> 1f
                                    prog < 0.30f -> 1f
                                    prog < 0.68f -> 1f - ((prog - 0.30f) / 0.38f)
                                    else -> 0f
                                }
                                if (gfsGrid != null && gfsWeight > 0.02f) {
                                    drawCoarseGfsCells(
                                        grid = gfsGrid,
                                        layer = activeLayer,
                                        alpha = weatherOpacity * 0.80f * gfsWeight,
                                        borderAlpha = 0.34f * gfsWeight * weatherOpacity,
                                        cLat = cLat,
                                        cLon = cLon,
                                        z = z,
                                        density = density
                                    )
                                }

                                // Stage 2: Intermediate 3D DEM Terrain Relief (+ Relieve) smoothly emerging around prog == 0.5
                                val reliefWeight = when {
                                    demReliefField == null -> 0f
                                    prog in 0.18f..0.82f -> 1f - abs(prog - 0.5f) / 0.32f
                                    else -> 0f
                                }.coerceIn(0f, 1f)
                                val reliefField = demReliefField
                                if (reliefField != null && reliefWeight > 0.02f) {
                                    drawRenderedFieldBitmap(
                                        field = reliefField,
                                        alpha = weatherOpacity * 0.78f * reliefWeight,
                                        cLat = cLat,
                                        cLon = cLon,
                                        z = z,
                                        density = density
                                    )
                                }

                                // Stage 3: Terrain-fused high-res AI field (70x35 upsampled with DEM hillshade + contours)
                                val outWeight = when {
                                    gfsGrid == null -> 1f
                                    prog < 0.42f -> 0f
                                    prog < 0.82f -> (prog - 0.42f) / 0.40f
                                    else -> 1f
                                }.coerceIn(0f, 1f)
                                val outField = fusedOutputField
                                if (outField != null && outWeight > 0.02f) {
                                    drawRenderedFieldBitmap(
                                        field = outField,
                                        alpha = (weatherOpacity * 1.12f).coerceAtMost(0.95f) * outWeight,
                                        cLat = cLat,
                                        cLon = cLon,
                                        z = z,
                                        density = density
                                    )
                                }

                                // Real Server Wind Vector Arrows in WIND layer
                                if (activeLayer == WeatherLayer.WIND) {
                                    val vectorGrid = when {
                                        prog < 0.5f && gfsGrid != null -> gfsGrid
                                        outputGrid != null -> outputGrid
                                        else -> gfsGrid
                                    }
                                    if (vectorGrid != null) {
                                        val stride = when {
                                            vectorGrid.rows <= 25 -> 1
                                            z >= 10.8 -> 2
                                            else -> 3
                                        }
                                        drawServerWindVectors(
                                            grid = vectorGrid,
                                            stride = stride,
                                            phase = if (reduceAnimations) 0f else phaseRead,
                                            alpha = (0.58f + weatherOpacity * 0.42f).coerceIn(0f, 1f),
                                            cLat = cLat,
                                            cLon = cLon,
                                            z = z,
                                            density = density
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            )

            // Top Floating Controls + Layer Chips + Persistent Demo Banner
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        WayraCircleIconButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Volver al inicio",
                            onClick = onBack,
                            size = 44.dp,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (outOfBoundsTap != null) MaterialTheme.colorScheme.errorContainer
                            else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                            border = BorderStroke(
                                1.dp,
                                if (outOfBoundsTap != null) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            shadowElevation = 3.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (sysforceState.mapGridsState is LoadState.Loading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (outOfBoundsTap != null) MaterialTheme.colorScheme.onErrorContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isHdDone = resolutionProgress.value >= 0.96f && !isAnimatingPipeline
                        Surface(
                            onClick = { togglePipelineAnimation() },
                            shape = CircleShape,
                            color = if (!hasServerGrids) MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.72f)
                            else if (isHdDone) MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                            else MaterialTheme.colorScheme.primary,
                            contentColor = if (!hasServerGrids) MaterialTheme.colorScheme.onSurfaceVariant
                            else if (isHdDone) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onPrimary,
                            border = if (isHdDone || !hasServerGrids) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .testTag("explore_predict_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        isAnimatingPipeline -> Icons.Filled.HourglassTop
                                        isHdDone -> Icons.Filled.GridOn
                                        else -> Icons.Filled.AutoAwesome
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = when {
                                        isAnimatingPipeline -> "Refinando…"
                                        isHdDone -> "Ver GFS"
                                        else -> "IA 3 km"
                                    },
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }

                        ThemeToggleButton(
                            onToggle = onToggleTheme,
                            size = 44.dp,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                        )
                    }
                }

                // 4 Weather Layer Selector Pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WeatherLayer.entries.forEach { layer ->
                        val selected = layer == activeLayer
                        val icon = when (layer) {
                            WeatherLayer.TEMP -> Icons.Filled.Thermostat
                            WeatherLayer.HUMIDITY -> Icons.Filled.WaterDrop
                            WeatherLayer.WIND -> Icons.Filled.Air
                            WeatherLayer.ALTITUDE -> Icons.Filled.Terrain
                        }
                        Surface(
                            onClick = { activeLayer = layer },
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface,
                            border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shadowElevation = 3.dp,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("explore_layer_${layer.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = layer.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                if (sysforceState.isShowingDemoData) {
                    SysforceDemoBanner(compact = true)
                }

                // Grid error / no published grid banner when missing
                if (!hasServerGrids && (sysforceState.mapGridsState is LoadState.Error || sysforceState.mapGridsState is LoadState.NoData)) {
                    SysforceLoadStateCard(
                        state = sysforceState.mapGridsState,
                        emptyTitle = "Sin matrices publicadas para el mapa",
                        emptyMessage = "El servidor aún no publica las grillas GFS y de alta resolución.",
                        onRetry = onRetrySysforce
                    )
                }
            }

            // Right Camera Controls
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp, bottom = 72.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = { is3D = !is3D },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 3.dp,
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("explore_3d_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ViewInAr,
                            contentDescription = "Cambiar entre 3D y 2D",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (is3D) "3D" else "2D",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                WayraCircleIconButton(
                    icon = Icons.Filled.Explore,
                    contentDescription = "Orientar al norte",
                    onClick = { rotZ = 0f },
                    size = 44.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                )
                WayraCircleIconButton(
                    icon = Icons.Filled.ZoomOutMap,
                    contentDescription = "Ver toda la Cordillera Blanca",
                    onClick = { resetOverview() },
                    size = 44.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                )
                WayraCircleIconButton(
                    icon = Icons.Filled.Add,
                    contentDescription = "Acercar mapa",
                    onClick = {
                        mapZoom = (mapZoom + 0.85f).coerceIn(MercatorProjection.MIN_ZOOM, MercatorProjection.MAX_ZOOM)
                    },
                    size = 44.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                )
                WayraCircleIconButton(
                    icon = Icons.Filled.Remove,
                    contentDescription = "Alejar mapa (zoom negativo)",
                    onClick = {
                        mapZoom = (mapZoom - 0.85f).coerceIn(MercatorProjection.MIN_ZOOM, MercatorProjection.MAX_ZOOM)
                    },
                    size = 44.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                )
                WayraCircleIconButton(
                    icon = Icons.Filled.MyLocation,
                    contentDescription = "Centrar en localidad actual",
                    onClick = {
                        rotZ = 0f
                        mapZoom = 11.4f
                        val target = mappedLocalities.firstOrNull { it.mapProfile.name.equals(activeName, true) }
                            ?: mappedLocalities.firstOrNull()
                        if (target != null) {
                            selectLocation(target)
                        } else {
                            centerLat = activeLat
                            centerLon = activeLon
                        }
                    },
                    size = 44.dp,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    containerColor = MaterialTheme.colorScheme.primary,
                    outlined = false
                )
            }

            // Bottom Overlay Controls: Super-Resolution Pipeline Switcher + Opacity + Location Sheet
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasServerGrids) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Layers,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = stageStats.first,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!stageStats.second.isNullOrBlank()) {
                                    Text(
                                        text = stageStats.second!!,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            if (!stageStats.second.isNullOrBlank()) {
                                val legendColors = remember(activeLayer) {
                                    WeatherFieldRenderer.legendColorsForLayer(activeLayer)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(Brush.horizontalGradient(legendColors))
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val pVal = resolutionProgress.value
                                val selectedStage = when {
                                    pVal < 0.30f -> ResolutionStage.GFS
                                    pVal < 0.72f -> ResolutionStage.RELIEF
                                    else -> ResolutionStage.HIGH_RES
                                }
                                ResolutionStage.entries.forEach { stage ->
                                    val isSel = stage == selectedStage
                                    Surface(
                                        onClick = { jumpToStage(stage.progressValue) },
                                        shape = CircleShape,
                                        color = if (isSel) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerLow,
                                        contentColor = if (isSel) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 34.dp)
                                            .testTag("resolution_stage_${stage.name.lowercase()}")
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = stage.shortLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Opacity Slider pill
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 4.dp,
                    modifier = Modifier.padding(start = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Mapa",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Slider(
                            value = weatherOpacity,
                            onValueChange = { weatherOpacity = it },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = LagoonTurquoise,
                                activeTrackColor = LagoonTurquoise
                            ),
                            modifier = Modifier
                                .width(92.dp)
                                .height(32.dp)
                        )
                        Text(
                            text = "Capa",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // Expandable Bottom Sheet (reads real package OR real grid values at tapped point)
                Surface(
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        val elevLabel = SysforceLocalityMapper.formatMetersShort(resolvedDisplayElevM)
                        val displayTemp = estimate?.tempCelsius ?: outTempAtPoint ?: gfsTempAtPoint
                        val displayHum = estimate?.humidityPercent ?: outHumAtPoint?.roundToInt() ?: gfsHumAtPoint?.roundToInt()
                        val displayWind = estimate?.windKmh ?: outWindAtPoint ?: gfsWindAtPoint

                        val summaryLine = if (displayTemp != null || displayHum != null || displayWind != null) {
                            val t = displayTemp?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—"
                            val h = displayHum?.let { "Hum. $it %" } ?: "Hum. —"
                            val w = displayWind?.let { "Viento ${it.roundToInt()} km/h" } ?: "Viento —"
                            val utc = (estimate?.validAt ?: gridBundle?.validAt)?.let { SysforceTimeUtils.formatCompactUtcShort(it) } ?: ""
                            listOf(t, h, w, utc).filter { it.isNotBlank() }.joinToString(" · ")
                        } else {
                            String.format(
                                java.util.Locale.US,
                                "Sin datos en este punto · (%.3f, %.3f)",
                                activeLat,
                                activeLon
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { sheetExpanded = !sheetExpanded }
                                .testTag("explore_sheet_toggle"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(if (isCustomPoint) LagoonTurquoise else ValleyGreen)
                                    )
                                    Text(
                                        text = if (elevLabel != "—") "$activeName · $elevLabel" else activeName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = summaryLine,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = if (sheetExpanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                                contentDescription = if (sheetExpanded) "Ocultar detalles" else "Mostrar detalles",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = sheetExpanded) {
                            Column(
                                modifier = Modifier.padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                                if (estimate != null) {
                                    SysforceSourceBadge(
                                        sourceKind = sysforceState.activeSourceKind ?: estimate.sourceKind,
                                        validAt = estimate.validAt,
                                        modelVersion = estimate.modelVersion ?: activeMapManifest?.modelVersion,
                                        gridVersion = estimate.gridVersion ?: activeMapManifest?.gridVersion
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SheetMetricTile(
                                        "Temp.",
                                        displayTemp?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—",
                                        Modifier.weight(1f)
                                    )
                                    SheetMetricTile(
                                        "Hum.",
                                        displayHum?.let { "$it %" } ?: "—",
                                        Modifier.weight(1f)
                                    )
                                    SheetMetricTile(
                                        "Viento",
                                        displayWind?.let { "${it.roundToInt()} km/h" } ?: "—",
                                        Modifier.weight(1f)
                                    )
                                    SheetMetricTile(
                                        "Relieve",
                                        elevLabel,
                                        Modifier.weight(1f)
                                    )
                                }

                                // Real GFS (~27 km) -> DEM -> AI 3 km side-by-side comparison at exact point
                                if (hasServerGrids) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "Comparativa en este punto (Entra → Relieve → Sale)",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                val gfsPointText = when (activeLayer) {
                                                    WeatherLayer.TEMP -> gfsTempAtPoint?.let { String.format(java.util.Locale.US, "%.1f °C", it) }
                                                    WeatherLayer.HUMIDITY -> gfsHumAtPoint?.let { "${it.roundToInt()} %" }
                                                    WeatherLayer.WIND -> gfsWindAtPoint?.let { "${it.roundToInt()} km/h" }
                                                    WeatherLayer.ALTITUDE -> "—"
                                                } ?: "—"
                                                val outPointText = when (activeLayer) {
                                                    WeatherLayer.TEMP -> outTempAtPoint?.let { String.format(java.util.Locale.US, "%.1f °C", it) }
                                                    WeatherLayer.HUMIDITY -> outHumAtPoint?.let { "${it.roundToInt()} %" }
                                                    WeatherLayer.WIND -> outWindAtPoint?.let { "${it.roundToInt()} km/h" }
                                                    WeatherLayer.ALTITUDE -> demElevAtPoint?.let { "${formatIntCommas(it.roundToInt())} m" }
                                                } ?: "—"
                                                val demPointText = demElevAtPoint?.let { "${formatIntCommas(it.roundToInt())} m" } ?: "—"

                                                ComparisonCol("GFS 27 km", gfsPointText, Modifier.weight(1f))
                                                ComparisonCol("DEM", demPointText, Modifier.weight(1f))
                                                ComparisonCol("IA 3 km", outPointText, Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }

                                if (!isCustomPoint && estimate == null) {
                                    SysforceLoadStateCard(
                                        state = sysforceState.packageState,
                                        emptyTitle = "Sin datos publicados para $activeName",
                                        emptyMessage = "No hay datos meteorológicos disponibles para esta localidad.",
                                        onRetry = onRetrySysforce
                                    )
                                }

                                if (!isCustomPoint) {
                                    Button(
                                        onClick = { onOpenHistoryForPlace(activeName) },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.ShowChart,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = "Ver gráficos históricos de este lugar",
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawRenderedFieldBitmap(
    field: RenderedFieldBitmap,
    alpha: Float,
    cLat: Double,
    cLon: Double,
    z: Double,
    density: Float
) {
    val nw = MercatorProjection.latLonToScreenPx(
        lat = field.bounds.northLat,
        lon = field.bounds.westLon,
        centerLat = cLat,
        centerLon = cLon,
        zoom = z,
        viewportW = size.width,
        viewportH = size.height,
        density = density
    )
    val se = MercatorProjection.latLonToScreenPx(
        lat = field.bounds.southLat,
        lon = field.bounds.eastLon,
        centerLat = cLat,
        centerLon = cLon,
        zoom = z,
        viewportW = size.width,
        viewportH = size.height,
        density = density
    )
    val dstW = (se.x - nw.x).roundToInt()
    val dstH = (se.y - nw.y).roundToInt()
    if (dstW < 2 || dstH < 2 || se.x < 0f || nw.x > size.width || se.y < 0f || nw.y > size.height) return

    drawImage(
        image = field.image,
        dstOffset = IntOffset(nw.x.roundToInt(), nw.y.roundToInt()),
        dstSize = IntSize(dstW, dstH),
        alpha = alpha.coerceIn(0f, 1f),
        filterQuality = FilterQuality.High
    )
}

private fun DrawScope.drawCoarseGfsCells(
    grid: WeatherGrid2D,
    layer: WeatherLayer,
    alpha: Float,
    borderAlpha: Float,
    cLat: Double,
    cLon: Double,
    z: Double,
    density: Float
) {
    val minMaxElev = if (layer == WeatherLayer.ALTITUDE) {
        grid.minMax { r, c -> grid.elevationMetersAt(r, c) }
    } else null

    for (r in 0 until grid.rows) {
        for (c in 0 until grid.cols) {
            val cb = grid.cellBounds(r, c)
            val nw = MercatorProjection.latLonToScreenPx(
                lat = cb.northLat,
                lon = cb.westLon,
                centerLat = cLat,
                centerLon = cLon,
                zoom = z,
                viewportW = size.width,
                viewportH = size.height,
                density = density
            )
            val se = MercatorProjection.latLonToScreenPx(
                lat = cb.southLat,
                lon = cb.eastLon,
                centerLat = cLat,
                centerLon = cLon,
                zoom = z,
                viewportW = size.width,
                viewportH = size.height,
                density = density
            )
            if (se.x < 0f || nw.x > size.width || se.y < 0f || nw.y > size.height) continue

            val rawVal = when (layer) {
                WeatherLayer.TEMP -> grid.temperatureCelsiusAt(r, c)
                WeatherLayer.HUMIDITY -> grid.humidityPctAt(r, c)
                WeatherLayer.WIND -> grid.windKmhAt(r, c)
                WeatherLayer.ALTITUDE -> grid.elevationMetersAt(r, c)
            } ?: continue

            val cellColor = when (layer) {
                WeatherLayer.TEMP -> WeatherFieldRenderer.colorForTemperatureC(rawVal)
                WeatherLayer.HUMIDITY -> WeatherFieldRenderer.colorForHumidityPct(rawVal)
                WeatherLayer.WIND -> WeatherFieldRenderer.colorForWindKmh(rawVal)
                WeatherLayer.ALTITUDE -> WeatherFieldRenderer.colorForElevationM(
                    rawVal,
                    minM = minMaxElev?.first ?: 115f,
                    maxM = minMaxElev?.second ?: 5780f
                )
            }

            val cw = (se.x - nw.x).coerceAtLeast(1f)
            val ch = (se.y - nw.y).coerceAtLeast(1f)
            drawRect(
                color = cellColor.copy(alpha = alpha),
                topLeft = nw,
                size = Size(cw + 0.5f, ch + 0.5f)
            )
            if (borderAlpha > 0.02f) {
                drawRect(
                    color = Color.White.copy(alpha = borderAlpha),
                    topLeft = nw,
                    size = Size(cw, ch),
                    style = Stroke(width = 1.3f)
                )
            }
        }
    }
}

private fun DrawScope.drawServerWindVectors(
    grid: WeatherGrid2D,
    stride: Int,
    phase: Float,
    alpha: Float,
    cLat: Double,
    cLon: Double,
    z: Double,
    density: Float
) {
    for (r in 0 until grid.rows step stride) {
        for (c in 0 until grid.cols step stride) {
            val (u, v) = grid.windVectorAt(r, c) ?: continue
            val speedMag = hypot(u, v)
            if (speedMag < 0.05f) continue

            val cb = grid.cellBounds(r, c)
            val midLat = (cb.northLat + cb.southLat) * 0.5
            val midLon = (cb.westLon + cb.eastLon) * 0.5
            val center = MercatorProjection.latLonToScreenPx(
                lat = midLat,
                lon = midLon,
                centerLat = cLat,
                centerLon = cLon,
                zoom = z,
                viewportW = size.width,
                viewportH = size.height,
                density = density
            )
            if (center.x !in 0f..size.width || center.y !in 0f..size.height) continue

            // Screen Y points south, whereas V (>0 = northward) points up (-Y)
            val ux = u / speedMag
            val vyScreen = -v / speedMag
            val arrowLen = (11f + (speedMag * 3.6f).coerceIn(0f, 36f) * 0.45f) * (density / 2f).coerceAtLeast(1f)
            val shift = (phase - 0.5f) * arrowLen * 0.45f
            val start = Offset(center.x - ux * (arrowLen * 0.4f) + ux * shift, center.y - vyScreen * (arrowLen * 0.4f) + vyScreen * shift)
            val end = Offset(start.x + ux * arrowLen, start.y + vyScreen * arrowLen)

            val angle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())
            val headLen = arrowLen * 0.34f
            val a1 = angle + Math.toRadians(150.0)
            val a2 = angle - Math.toRadians(150.0)
            val head1 = Offset(end.x + (cos(a1) * headLen).toFloat(), end.y + (sin(a1) * headLen).toFloat())
            val head2 = Offset(end.x + (cos(a2) * headLen).toFloat(), end.y + (sin(a2) * headLen).toFloat())

            // Subtle dark outline halo for legibility over snow peaks & bright clouds
            val haloColor = Color(0xFF0F172A).copy(alpha = alpha * 0.45f)
            drawLine(haloColor, start, end, strokeWidth = 3.4f, cap = StrokeCap.Round)
            drawLine(haloColor, end, head1, strokeWidth = 3.4f, cap = StrokeCap.Round)
            drawLine(haloColor, end, head2, strokeWidth = 3.4f, cap = StrokeCap.Round)

            val arrowColor = Color.White.copy(alpha = alpha)
            drawLine(arrowColor, start, end, strokeWidth = 1.9f, cap = StrokeCap.Round)
            drawLine(arrowColor, end, head1, strokeWidth = 1.9f, cap = StrokeCap.Round)
            drawLine(arrowColor, end, head2, strokeWidth = 1.9f, cap = StrokeCap.Round)
        }
    }
}

private fun formatIntCommas(value: Int): String =
    String.format(java.util.Locale.US, "%,d", value)

@Composable
private fun SheetMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ComparisonCol(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

private fun downsampleCoarseGrid(
    source: WeatherGrid2D,
    targetRows: Int = 10,
    targetCols: Int = 5
): WeatherGrid2D {
    val rows = targetRows.coerceAtLeast(1)
    val cols = targetCols.coerceAtLeast(1)
    val ch = source.channels.coerceAtLeast(1)
    val out = FloatArray(rows * cols * ch)

    for (tr in 0 until rows) {
        val rStart = (tr * source.rows) / rows
        val rEnd = (((tr + 1) * source.rows) / rows).coerceAtLeast(rStart + 1).coerceAtMost(source.rows)
        for (tc in 0 until cols) {
            val cStart = (tc * source.cols) / cols
            val cEnd = (((tc + 1) * source.cols) / cols).coerceAtLeast(cStart + 1).coerceAtMost(source.cols)

            for (k in 0 until ch) {
                var sum = 0.0
                var count = 0
                for (r in rStart until rEnd) {
                    for (c in cStart until cEnd) {
                        val v = source.rawAt(r, c, k)
                        if (v.isFinite()) {
                            sum += v
                            count++
                        }
                    }
                }
                out[(tr * cols + tc) * ch + k] = if (count > 0) (sum / count).toFloat() else Float.NaN
            }
        }
    }

    return WeatherGrid2D(
        rows = rows,
        cols = cols,
        channels = ch,
        row0IsNorth = source.row0IsNorth,
        bounds = source.bounds,
        data = out
    )
}
