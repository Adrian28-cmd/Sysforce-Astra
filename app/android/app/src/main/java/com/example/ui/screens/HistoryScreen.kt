package com.example.ui.screens

import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ChartDataPoint
import com.example.data.model.HistoryPeriod
import com.example.data.model.HistoryVar
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.ui.components.BottomTab
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.SysforceLoadStateCard
import com.example.ui.components.SysforceSourceBadge
import com.example.ui.components.SysforceStatusNoticeCard
import com.example.ui.components.ThemeToggleButton
import com.example.ui.components.WayraBottomNavBar
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.state.SysforceLocalityMapper
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.TempCold
import com.example.ui.theme.TempHigh
import com.example.ui.theme.TempVeryCold
import com.example.ui.theme.ValleyGreen
import com.example.ui.theme.WariNavy
import com.example.ui.theme.WariTeal
import kotlin.math.roundToInt

@Composable
fun HistoryScreen(
    selectedPlaceName: String,
    initialVar: HistoryVar,
    sysforceState: SysforceUiState,
    onRetrySysforce: () -> Unit,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onBottomTabNavigate: (BottomTab) -> Unit
) {
    BackHandler(onBack = onBack)

    val isDark = LocalIsDarkTheme.current
    val density = LocalDensity.current.density

    var activeVar by remember(initialVar) { mutableStateOf(initialVar) }
    var activePeriod by remember { mutableStateOf(HistoryPeriod.ULTIMAS) }

    val pkg = sysforceState.currentPackage
    val manifestOk = sysforceState.manifest?.dataAvailable ?: true
    val hasPublishedPackage = sysforceState.packageState is LoadState.Success &&
        pkg != null &&
        pkg.dataAvailable &&
        (manifestOk || sysforceState.isShowingDemoData)

    val displayPlaceName = SysforceLocalityMapper.cleanDisplayName(
        pkg?.locality?.name ?: sysforceState.selectedLocality?.name ?: selectedPlaceName
    )
    val geoRef = remember(displayPlaceName) { SysforceLocalityMapper.findCatalogGeoReference(displayPlaceName) }
    val localityElev = pkg?.latestEstimate?.elevationMeters
        ?: pkg?.locality?.elevationMeters
        ?: sysforceState.selectedLocality?.elevationMeters
        ?: geoRef?.elevationMeters
        ?: 0

    val points = remember(activeVar, activePeriod, pkg, hasPublishedPackage, localityElev) {
        if (activeVar == HistoryVar.ALT) {
            if (localityElev > 0) {
                listOf(
                    ChartDataPoint("Valle", 2458f),
                    ChartDataPoint("Carhuaz", 2638f),
                    ChartDataPoint(displayPlaceName, localityElev.toFloat()),
                    ChartDataPoint("Ladera", 3820f),
                    ChartDataPoint("Glaciar", 5120f),
                    ChartDataPoint("Huascarán", 6768f)
                )
            } else {
                emptyList()
            }
        } else if (!hasPublishedPackage || pkg == null) {
            emptyList()
        } else {
            val rawList = if (activePeriod == HistoryPeriod.SIETE_DIAS) {
                pkg.dailyHistory
            } else {
                pkg.hourlyHistory
            }
            rawList.map { pt ->
                val displayLabel = if (!pt.validAt.isNullOrBlank()) {
                    SysforceTimeUtils.formatCompactUtcShort(pt.validAt).removeSuffix(" UTC")
                } else {
                    pt.label
                }
                val v = when (activeVar) {
                    HistoryVar.TEMP -> pt.tempCelsius
                    HistoryVar.HUM -> pt.humidityPercent
                    HistoryVar.WIND -> pt.windKmh
                    HistoryVar.ALT -> null
                }
                ChartDataPoint(
                    label = displayLabel,
                    value = v,
                    windDirDeg = pt.windDirDeg ?: 0f,
                    windDirName = pt.windDirName.orEmpty()
                )
            }
        }
    }

    var scrubIdx by remember(activeVar, activePeriod, points.size) {
        mutableIntStateOf((points.size - 1).coerceAtLeast(0))
    }

    LaunchedEffect(points.size) {
        if (scrubIdx >= points.size) {
            scrubIdx = (points.size - 1).coerceAtLeast(0)
        }
    }

    val safeIdx = scrubIdx.coerceIn(0, (points.size - 1).coerceAtLeast(0))
    val selectedPoint = points.getOrNull(safeIdx)
    val validValues = points.mapNotNull { it.value }
    val maxVal = validValues.maxOrNull()
    val minVal = validValues.minOrNull()

    val animCompassDeg by animateFloatAsState(
        targetValue = selectedPoint?.windDirDeg ?: 0f,
        animationSpec = tween(300),
        label = "compass_deg"
    )

    val sourceSubtitle = when {
        activeVar == HistoryVar.ALT -> "$displayPlaceName · Elevación fija del terreno"
        sysforceState.isShowingDemoData -> "$displayPlaceName · Datos de prueba (UTC)"
        hasPublishedPackage && pkg?.latestEstimate != null ->
            "$displayPlaceName · ${pkg.latestEstimate.sourceKind.label} (UTC)"
        else -> "$displayPlaceName · Sin historial publicado"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            WayraBottomNavBar(
                currentTab = BottomTab.HISTORY,
                onNavigate = onBottomTabNavigate
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    WayraCircleIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Volver al inicio",
                        onClick = onBack,
                        size = 44.dp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Gráficos del clima",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = sourceSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                ThemeToggleButton(onToggle = onToggleTheme, size = 44.dp)
            }

            if (sysforceState.isShowingDemoData && activeVar != HistoryVar.ALT) {
                SysforceDemoBanner(
                    compact = true,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            // Variable Selector (4 instruments)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HistoryVar.entries.forEach { variable ->
                    val on = variable == activeVar
                    Surface(
                        onClick = { activeVar = variable },
                        shape = CircleShape,
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        border = if (on) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("history_var_${variable.name.lowercase()}")
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(
                                text = variable.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Period Selector (hidden in Altura)
            AnimatedVisibility(visible = activeVar != HistoryVar.ALT) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HistoryPeriod.entries.forEach { period ->
                        val on = period == activePeriod
                        Surface(
                            onClick = { activePeriod = period },
                            shape = CircleShape,
                            color = if (on) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            contentColor = if (on) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("history_period_${period.name.lowercase()}")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                                Text(
                                    text = period.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (activeVar != HistoryVar.ALT && pkg != null && hasPublishedPackage) {
                SysforceSourceBadge(
                    sourceKind = sysforceState.activeSourceKind ?: pkg.latestEstimate?.sourceKind,
                    validAt = pkg.validAt ?: pkg.latestEstimate?.validAt,
                    modelVersion = pkg.modelVersion ?: sysforceState.manifest?.modelVersion,
                    gridVersion = pkg.gridVersion ?: sysforceState.manifest?.gridVersion,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            // Show Empty/Error/Loading if no chart points available
            if (points.isEmpty() || validValues.isEmpty()) {
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    if (activeVar != HistoryVar.ALT && sysforceState.packageState !is LoadState.Success) {
                        SysforceLoadStateCard(
                            state = sysforceState.packageState,
                            emptyTitle = "Sin historial disponible para $displayPlaceName",
                            emptyMessage = "Esta localidad no tiene registros históricos disponibles.",
                            onRetry = onRetrySysforce
                        )
                    } else {
                        val periodName = if (activePeriod == HistoryPeriod.SIETE_DIAS) "diario" else "por horas"
                        SysforceStatusNoticeCard(
                            title = "Sin serie $periodName disponible",
                            message = "No hay datos de ${activeVar.shortLabel.lowercase()} registrados para este período.",
                            isError = false,
                            onRetry = onRetrySysforce
                        )
                    }
                }
            } else {
                // Live Scrubbed Reading
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            text = if (activeVar == HistoryVar.ALT) {
                                "Punto: ${selectedPoint?.label.orEmpty()}"
                            } else {
                                "Hora UTC seleccionada · ${selectedPoint?.label.orEmpty()}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = selectedPoint?.value?.let {
                                "${formatValue(it)} ${activeVar.unit}"
                            } ?: "Sin dato",
                            style = MaterialTheme.typography.displayLarge.copy(fontSize = 40.sp, lineHeight = 46.sp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Máx: ${maxVal?.let { "${formatValue(it)} ${activeVar.unit}" } ?: "—"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isDark) TempHigh else MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "Mín: ${minVal?.let { "${formatValue(it)} ${activeVar.unit}" } ?: "—"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isDark) TempCold else TempVeryCold
                        )
                    }
                }

                // Interactive Scrubbable Chart Card
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 1.dp,
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        val gridColor = if (isDark) Color(0xFF263F53) else Color(0xFFDCE5EC)
                        val axisTextColor = if (isDark) Color(0xFFB2C5D3) else Color(0xFF435B6B)
                        val axisMin = minOf(activeVar.minAxis, minVal ?: activeVar.minAxis)
                        val axisMax = maxOf(activeVar.maxAxis, maxVal ?: activeVar.maxAxis)
                        val axisSpan = (axisMax - axisMin).coerceAtLeast(1f)

                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(250.dp)
                                .pointerInput(points) {
                                    detectTapGestures { offset ->
                                        val padL = 38f * density
                                        val padR = 16f * density
                                        val gw = (size.width - padL - padR).coerceAtLeast(1f)
                                        val rel = ((offset.x - padL) / gw).coerceIn(0f, 1f)
                                        scrubIdx = (rel * (points.size - 1).coerceAtLeast(1)).roundToInt()
                                            .coerceIn(0, (points.size - 1).coerceAtLeast(0))
                                    }
                                }
                                .pointerInput(points) {
                                    detectHorizontalDragGestures { change, _ ->
                                        change.consume()
                                        val padL = 38f * density
                                        val padR = 16f * density
                                        val gw = (size.width - padL - padR).coerceAtLeast(1f)
                                        val rel = ((change.position.x - padL) / gw).coerceIn(0f, 1f)
                                        scrubIdx = (rel * (points.size - 1).coerceAtLeast(1)).roundToInt()
                                            .coerceIn(0, (points.size - 1).coerceAtLeast(0))
                                    }
                                }
                                .testTag("history_chart_canvas")
                        ) {
                            val padL = 38f * density
                            val padR = 16f * density
                            val padT = 18f * density
                            val padB = 28f * density
                            val gw = (size.width - padL - padR).coerceAtLeast(1f)
                            val gh = (size.height - padT - padB).coerceAtLeast(1f)

                            val textPaint = Paint().apply {
                                isAntiAlias = true
                                color = axisTextColor.toArgb()
                                textSize = 11f * density
                            }

                            for (s in 0..4) {
                                val y = padT + (s / 4f) * gh
                                val valLabel = (axisMax - (s / 4f) * axisSpan).roundToInt()
                                drawLine(
                                    color = gridColor,
                                    start = Offset(padL, y),
                                    end = Offset(size.width - padR, y),
                                    strokeWidth = 1.2f * density
                                )
                                drawContext.canvas.nativeCanvas.drawText(
                                    valLabel.toString(),
                                    4f * density,
                                    y + 4f * density,
                                    textPaint
                                )
                            }

                            val coords = points.mapIndexed { i, pt ->
                                val x = if (points.size == 1) {
                                    padL + gw / 2f
                                } else {
                                    padL + (i.toFloat() / (points.size - 1).coerceAtLeast(1)) * gw
                                }
                                val y = pt.value?.let {
                                    padT + gh - ((it - axisMin) / axisSpan) * gh
                                }
                                Triple(x, y, pt)
                            }

                            if (coords.isNotEmpty()) {
                                if (activeVar == HistoryVar.ALT) {
                                    val areaPath = Path().apply {
                                        moveTo(coords.first().first, padT + gh)
                                        coords.forEach { (x, y, _) ->
                                            if (y != null) lineTo(x, y)
                                        }
                                        lineTo(coords.last().first, padT + gh)
                                        close()
                                    }
                                    drawPath(
                                        path = areaPath,
                                        brush = Brush.verticalGradient(
                                            colors = listOf(Color(0xFFF4F8FA), Color(0xFF7D95A5), ValleyGreen),
                                            startY = padT,
                                            endY = padT + gh
                                        )
                                    )
                                } else {
                                    val fillBrush = if (activeVar == HistoryVar.TEMP) {
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color(0x52F97316),
                                                Color(0x47487C53),
                                                Color(0x401D4ED8)
                                            ),
                                            startY = padT,
                                            endY = padT + gh
                                        )
                                    } else {
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color(0x59279C9C),
                                                Color(0x1A1D4ED8)
                                            ),
                                            startY = padT,
                                            endY = padT + gh
                                        )
                                    }

                                    var currentSegment = mutableListOf<Pair<Float, Float>>()
                                    coords.forEachIndexed { idx, (x, y, _) ->
                                        if (y != null) {
                                            currentSegment.add(x to y)
                                        }
                                        val isEnd = idx == coords.lastIndex || coords[idx + 1].second == null
                                        if (isEnd && currentSegment.size >= 2) {
                                            val segPath = Path().apply {
                                                moveTo(currentSegment.first().first, padT + gh)
                                                currentSegment.forEach { (sx, sy) -> lineTo(sx, sy) }
                                                lineTo(currentSegment.last().first, padT + gh)
                                                close()
                                            }
                                            drawPath(path = segPath, brush = fillBrush)
                                            currentSegment = mutableListOf()
                                        } else if (isEnd) {
                                            currentSegment = mutableListOf()
                                        }
                                    }
                                }

                                val strokeColor = when (activeVar) {
                                    HistoryVar.TEMP -> WariTeal
                                    HistoryVar.HUM -> TempVeryCold
                                    HistoryVar.WIND -> ValleyGreen
                                    HistoryVar.ALT -> WariNavy
                                }
                                val linePath = Path()
                                var penDown = false
                                coords.forEach { (x, y, _) ->
                                    if (y == null) {
                                        penDown = false
                                    } else {
                                        if (!penDown) {
                                            linePath.moveTo(x, y)
                                            penDown = true
                                        } else {
                                            linePath.lineTo(x, y)
                                        }
                                    }
                                }
                                drawPath(
                                    path = linePath,
                                    color = strokeColor,
                                    style = Stroke(width = 3.5f * density, cap = StrokeCap.Round)
                                )

                                val xLabelPaint = Paint().apply {
                                    isAntiAlias = true
                                    color = axisTextColor.toArgb()
                                    textSize = 11f * density
                                    textAlign = Paint.Align.CENTER
                                }
                                val labelStep = (coords.size / 6).coerceAtLeast(1)
                                coords.forEachIndexed { i, (x, y, pt) ->
                                    if (i % labelStep == 0 || i == coords.lastIndex) {
                                        drawContext.canvas.nativeCanvas.drawText(
                                            pt.label,
                                            x,
                                            size.height - 6f * density,
                                            xLabelPaint
                                        )
                                    }
                                    if (y != null) {
                                        val r = if (i == safeIdx) 6.5f * density else 4f * density
                                        drawCircle(
                                            color = if (i == safeIdx) WariTeal else Color.White,
                                            radius = r,
                                            center = Offset(x, y)
                                        )
                                        drawCircle(
                                            color = WariNavy,
                                            radius = r,
                                            center = Offset(x, y),
                                            style = Stroke(width = 2f * density)
                                        )
                                    }
                                }

                                val selX = coords.getOrNull(safeIdx)?.first ?: padL
                                drawLine(
                                    color = WariTeal.copy(alpha = 0.65f),
                                    start = Offset(selX, padT),
                                    end = Offset(selX, padT + gh),
                                    strokeWidth = 1.5f * density,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * density, 4f * density))
                                )
                            }
                        }

                        Text(
                            text = if (activeVar == HistoryVar.ALT) {
                                "Desliza sobre el perfil para ver la altura del terreno"
                            } else {
                                "Desliza el dedo sobre la curva para consultar cada hora UTC"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                        )
                    }
                }

                // Wind Compass Panel (visible in WIND when direction exists)
                AnimatedVisibility(visible = activeVar == HistoryVar.WIND) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            val outlineClr = MaterialTheme.colorScheme.outlineVariant
                            val labelClr = MaterialTheme.colorScheme.onSurfaceVariant
                            Canvas(modifier = Modifier.size(92.dp)) {
                                val r = size.minDimension / 2f
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                drawCircle(
                                    color = outlineClr,
                                    radius = r * 0.88f,
                                    center = Offset(cx, cy),
                                    style = Stroke(width = 2f * density)
                                )
                                val p = Paint().apply {
                                    isAntiAlias = true
                                    color = labelClr.toArgb()
                                    textSize = 11f * density
                                    textAlign = Paint.Align.CENTER
                                }
                                drawContext.canvas.nativeCanvas.drawText("N", cx, cy - r * 0.65f, p)
                                drawContext.canvas.nativeCanvas.drawText("S", cx, cy + r * 0.80f, p)
                                drawContext.canvas.nativeCanvas.drawText("E", cx + r * 0.72f, cy + 4f * density, p)
                                drawContext.canvas.nativeCanvas.drawText("O", cx - r * 0.72f, cy + 4f * density, p)

                                rotate(degrees = animCompassDeg, pivot = Offset(cx, cy)) {
                                    val northNeedle = Path().apply {
                                        moveTo(cx, cy - r * 0.62f)
                                        lineTo(cx + r * 0.12f, cy + r * 0.04f)
                                        lineTo(cx, cy - r * 0.08f)
                                        lineTo(cx - r * 0.12f, cy + r * 0.04f)
                                        close()
                                    }
                                    val southNeedle = Path().apply {
                                        moveTo(cx, cy + r * 0.62f)
                                        lineTo(cx + r * 0.10f, cy + r * 0.04f)
                                        lineTo(cx, cy + r * 0.12f)
                                        lineTo(cx - r * 0.10f, cy + r * 0.04f)
                                        close()
                                    }
                                    drawPath(northNeedle, color = WariTeal)
                                    drawPath(southNeedle, color = Color(0xFF7D95A5))
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Dirección del viento",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = selectedPoint?.windDirName?.ifBlank { "Sin dirección publicada" } ?: "Sin dirección publicada",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Al seleccionar otra hora en el gráfico, la brújula gira según la dirección registrada.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Secondary Explanation
            Text(
                text = activeVar.note,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
    }
}

private fun formatValue(value: Float): String {
    val rounded = value.roundToInt()
    return if (rounded >= 1000) {
        val s = rounded.toString()
        "${s[0]},${s.substring(1)}"
    } else {
        rounded.toString()
    }
}
