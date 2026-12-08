package com.example.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.model.CordilleraBounds
import com.example.data.model.LocalityProfile
import com.example.ui.theme.LagoonTurquoise
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.MountainBlue
import com.example.ui.theme.TempCold
import com.example.ui.theme.TempWarm
import com.example.ui.theme.ValleyGreen
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

object MercatorProjection {
    const val MIN_ZOOM = 5.5f
    const val OVERVIEW_ZOOM = 7.95f
    const val CITY_FOCUS_ZOOM = 11.8f
    const val POINT_FOCUS_ZOOM = 11.2f
    const val MAX_ZOOM = 15.5f

    fun lonToWorldX(lon: Double): Double = (lon + 180.0) / 360.0

    fun latToWorldY(lat: Double): Double {
        val rad = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return 0.5 - ln(tan(rad) + 1.0 / cos(rad)) / (2.0 * PI)
    }

    fun worldXToLon(wx: Double): Double = wx * 360.0 - 180.0

    fun worldYToLat(wy: Double): Double {
        val n = PI - 2.0 * PI * wy
        return Math.toDegrees(atan(sinh(n)))
    }

    fun worldPxSize(zoom: Double, density: Float): Double = 256.0 * density * 2.0.pow(zoom)

    fun latLonToScreenPx(
        lat: Double,
        lon: Double,
        centerLat: Double,
        centerLon: Double,
        zoom: Double,
        viewportW: Float,
        viewportH: Float,
        density: Float
    ): Offset {
        val worldPx = worldPxSize(zoom, density)
        val cx = lonToWorldX(centerLon) * worldPx
        val cy = latToWorldY(centerLat) * worldPx
        val px = lonToWorldX(lon) * worldPx
        val py = latToWorldY(lat) * worldPx
        return Offset(
            x = (viewportW / 2f + (px - cx)).toFloat(),
            y = (viewportH / 2f + (py - cy)).toFloat()
        )
    }

    fun screenPxToLatLon(
        x: Float,
        y: Float,
        centerLat: Double,
        centerLon: Double,
        zoom: Double,
        viewportW: Float,
        viewportH: Float,
        density: Float
    ): Pair<Double, Double> {
        val worldPx = worldPxSize(zoom, density)
        val cx = lonToWorldX(centerLon) * worldPx
        val cy = latToWorldY(centerLat) * worldPx
        val wx = (cx + (x - viewportW / 2f)) / worldPx
        val wy = (cy + (y - viewportH / 2f)) / worldPx
        return worldYToLat(wy) to worldXToLon(wx)
    }
}

private data class GeoPeak(val name: String, val elev: String, val lat: Double, val lon: Double)
private data class GeoLagoon(val name: String, val lat: Double, val lon: Double)

private object AncashGeoData {
    val santaRiver: List<Pair<Double, Double>> = listOf(
        -10.125 to -77.285, // Conococha
        -9.950 to -77.380,
        -9.810 to -77.450,  // Catac
        -9.723 to -77.457,  // Recuay
        -9.526 to -77.529,  // Huaraz
        -9.410 to -77.575,
        -9.282 to -77.645,  // Carhuaz
        -9.139 to -77.744,  // Yungay
        -9.047 to -77.811,  // Caraz
        -8.890 to -77.845,  // Huallanca
        -8.760 to -77.960   // Canon del Pato
    )

    val mosnaRiver: List<Pair<Double, Double>> = listOf(
        -9.680 to -77.210,
        -9.586 to -77.178,  // Chavin
        -9.440 to -77.160,
        -9.250 to -77.140
    )

    val roadPe3N: List<Pair<Double, Double>> = listOf(
        -10.220 to -77.310,
        -10.120 to -77.295,
        -9.825 to -77.448,
        -9.723 to -77.457,
        -9.526 to -77.529,
        -9.282 to -77.645,
        -9.139 to -77.744,
        -9.047 to -77.811,
        -8.860 to -77.850
    )

    val roadPe14A: List<Pair<Double, Double>> = listOf(
        -9.810 to -77.450, // Catac
        -9.740 to -77.330,
        -9.685 to -77.245, // Tunel Cahuish
        -9.586 to -77.178, // Chavin
        -9.470 to -77.170
    )

    val roadPe14Coast: List<Pair<Double, Double>> = listOf(
        -9.526 to -77.529,
        -9.560 to -77.690,
        -9.575 to -77.860,
        -9.540 to -78.020
    )

    val cordilleraBlancaCrest: List<Pair<Double, Double>> = listOf(
        -8.879 to -77.653, // Alpamayo
        -8.980 to -77.620,
        -9.087 to -77.574, // Chopicalqui
        -9.122 to -77.604, // Huascaran
        -9.260 to -77.520,
        -9.390 to -77.420,
        -9.516 to -77.310, // Huantsan
        -9.720 to -77.260,
        -9.921 to -77.194  // Pastoruri
    )

    val peaks: List<GeoPeak> = listOf(
        GeoPeak("Alpamayo", "5,947m", -8.8792, -77.6531),
        GeoPeak("Huascarán", "6,768m", -9.1222, -77.6042),
        GeoPeak("Huantsán", "6,369m", -9.5158, -77.3100),
        GeoPeak("Pastoruri", "5,240m", -9.9214, -77.1939)
    )

    val lagoons: List<GeoLagoon> = listOf(
        GeoLagoon("Lag. Parón", -8.9950, -77.6730),
        GeoLagoon("Llanganuco", -9.0690, -77.6480),
        GeoLagoon("Lag. 69", -9.0120, -77.6110),
        GeoLagoon("Querococha", -9.7220, -77.3260),
        GeoLagoon("Conococha", -10.1230, -77.2830)
    )
}

@Composable
fun CordilleraGeoMap(
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    targetLat: Double,
    targetLon: Double,
    targetLabel: String,
    isCustomPoint: Boolean,
    outOfBoundsMarker: Pair<Double, Double>?,
    localities: List<LocalityProfile>,
    selectedLocalityName: String?,
    onMapPanZoom: (dLat: Double, dLon: Double, newZoom: Float) -> Unit,
    onMapTapLatLon: (lat: Double, lon: Double) -> Unit,
    onSelectLocality: (LocalityProfile) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onResetOverview: () -> Unit,
    onTouchActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    rotX: Float = 0f,
    rotZ: Float = 0f,
    onMapRotate: ((Float) -> Unit)? = null,
    showBuiltInControls: Boolean = true,
    cornerRadiusDp: Int = 24,
    pinTempsByName: Map<String, Float?> = emptyMap(),
    weatherOverlay: (@Composable BoxWithConstraintsScope.(cLat: Double, cLon: Double, z: Double, vpW: Float, vpH: Float) -> Unit)? = null
) {
    val context = LocalContext.current
    val localDensity = LocalDensity.current
    val density = localDensity.density
    val isDark = LocalIsDarkTheme.current

    var camLat by remember { mutableDoubleStateOf(centerLat) }
    var camLon by remember { mutableDoubleStateOf(centerLon) }
    var camZoom by remember { mutableFloatStateOf(zoom) }
    var isTouchingMap by remember { mutableStateOf(false) }

    LaunchedEffect(centerLat, centerLon, zoom, isTouchingMap) {
        if (isTouchingMap) return@LaunchedEffect
        val startLat = camLat
        val startLon = camLon
        val startZoom = camZoom
        val latDiff = abs(centerLat - startLat)
        val lonDiff = abs(centerLon - startLon)
        val zoomDiff = abs(zoom - startZoom)
        if (latDiff > 0.0001 || lonDiff > 0.0001 || zoomDiff > 0.01f) {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(220, easing = FastOutSlowInEasing)
            ) { t, _ ->
                if (!isTouchingMap) {
                    camLat = startLat + (centerLat - startLat) * t
                    camLon = startLon + (centerLon - startLon) * t
                    camZoom = startZoom + (zoom - startZoom) * t
                }
            }
        } else {
            camLat = centerLat
            camLon = centerLon
            camZoom = zoom
        }
    }

    val animRotX by animateFloatAsState(
        targetValue = rotX,
        animationSpec = tween(260, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        label = "geo_rx"
    )
    val animRotZ by animateFloatAsState(
        targetValue = rotZ,
        animationSpec = tween(220, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        label = "geo_rz"
    )
    val perspectivePadScale = 1f + (animRotX / 120f)

    val latestOnPanZoom by rememberUpdatedState(onMapPanZoom)
    val latestOnTapLatLon by rememberUpdatedState(onMapTapLatLon)
    val latestOnRotate by rememberUpdatedState(onMapRotate)
    val latestOnTouchChanged by rememberUpdatedState(onTouchActiveChanged)
    val latestRotX by rememberUpdatedState(animRotX)
    val latestRotZ by rememberUpdatedState(animRotZ)
    val latestPadScale by rememberUpdatedState(perspectivePadScale)

    val pulse = rememberInfiniteTransition(label = "target_pulse")
    val pulseRadius by pulse.animateFloat(
        initialValue = 12f,
        targetValue = 28f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_r"
    )
    val pulseAlpha by pulse.animateFloat(
        initialValue = 0.65f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_a"
    )

    val shape = RoundedCornerShape(cornerRadiusDp.dp)
    BoxWithConstraints(
        modifier = modifier
            .then(if (cornerRadiusDp > 0) Modifier.clip(shape) else Modifier)
            .clipToBounds()
            .then(if (cornerRadiusDp > 0) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) else Modifier)
            .background(if (isDark) Color(0xFF14211C) else Color(0xFFE7EDE4))
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    isTouchingMap = true
                    latestOnTouchChanged(true)
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        isTouchingMap = false
                        latestOnTouchChanged(false)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTransformGestures(panZoomLock = false) { centroid, pan, zoomChange, rotationChange ->
                    val oldLat = camLat
                    val oldLon = camLon
                    val oldZoom = camZoom
                    val padScale = latestPadScale.coerceAtLeast(1f)
                    val rotZDeg = latestRotZ
                    val rotXDeg = latestRotX

                    val nextZoom = (oldZoom + ln(zoomChange.coerceAtLeast(0.01f).toDouble()).toFloat() / ln(2.0).toFloat())
                        .coerceIn(MercatorProjection.MIN_ZOOM, MercatorProjection.MAX_ZOOM)

                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val cosTilt = cos(Math.toRadians(rotXDeg.toDouble())).toFloat().coerceAtLeast(0.45f)
                    val rad = Math.toRadians(-rotZDeg.toDouble())
                    val cosR = cos(rad)
                    val sinR = sin(rad)

                    // Convert centroid offset from screen center to unrotated map px
                    val cxOff = (centroid.x - w / 2f) / padScale
                    val cyOff = (centroid.y - h / 2f) / (padScale * cosTilt)
                    val ux = cxOff * cosR - cyOff * sinR
                    val uy = cxOff * sinR + cyOff * cosR

                    // Convert pan delta to unrotated map px
                    val panX = pan.x / padScale
                    val panY = pan.y / (padScale * cosTilt)
                    val rotPanX = panX * cosR - panY * sinR
                    val rotPanY = panX * sinR + panY * cosR

                    val oldWorldPx = MercatorProjection.worldPxSize(oldZoom.toDouble(), density)
                    val newWorldPx = MercatorProjection.worldPxSize(nextZoom.toDouble(), density)

                    val anchorWx = MercatorProjection.lonToWorldX(oldLon) + ux / oldWorldPx
                    val anchorWy = MercatorProjection.latToWorldY(oldLat) + uy / oldWorldPx

                    val nextWx = anchorWx - (ux + rotPanX) / newWorldPx
                    val nextWy = anchorWy - (uy + rotPanY) / newWorldPx

                    val nextLat = MercatorProjection.worldYToLat(nextWy).coerceIn(-11.2, -7.6)
                    val nextLon = MercatorProjection.worldXToLon(nextWx).coerceIn(-79.0, -76.2)

                    camLat = nextLat
                    camLon = nextLon
                    camZoom = nextZoom
                    latestOnPanZoom(nextLat - oldLat, nextLon - oldLon, nextZoom)

                    val rotateHandler = latestOnRotate
                    if (rotateHandler != null && abs(rotationChange) > 1.2f) {
                        rotateHandler(rotationChange)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val padScale = latestPadScale.coerceAtLeast(1f)
                    val dx = (offset.x - w / 2f) / padScale
                    val dyTilted = (offset.y - h / 2f) / padScale
                    val cosTilt = cos(Math.toRadians(latestRotX.toDouble())).toFloat().coerceAtLeast(0.45f)
                    val dy = dyTilted / cosTilt
                    val rad = Math.toRadians(-latestRotZ.toDouble())
                    val ux = (dx * cos(rad) - dy * sin(rad)).toFloat()
                    val uy = (dx * sin(rad) + dy * cos(rad)).toFloat()
                    val (tLat, tLon) = MercatorProjection.screenPxToLatLon(
                        x = w / 2f + ux,
                        y = h / 2f + uy,
                        centerLat = camLat,
                        centerLon = camLon,
                        zoom = camZoom.toDouble(),
                        viewportW = w,
                        viewportH = h,
                        density = density
                    )
                    latestOnTapLatLon(tLat, tLon)
                }
            }
    ) {
        val vpW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val vpH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val cLat = camLat
        val cLon = camLon
        val z = camZoom.toDouble()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationX = animRotX
                    rotationZ = animRotZ
                    scaleX = perspectivePadScale
                    scaleY = perspectivePadScale
                    cameraDistance = 16f * density
                }
        ) {
        // 1) Offline-ready geographic vector cartography base
        Canvas(modifier = Modifier.fillMaxSize()) {
            val bgTop = if (isDark) Color(0xFF16241E) else Color(0xFFE7EFE6)
            val bgBottom = if (isDark) Color(0xFF101B16) else Color(0xFFD8E4D7)
            drawRect(Brush.verticalGradient(listOf(bgTop, bgBottom)))

            fun toPx(lat: Double, lon: Double): Offset =
                MercatorProjection.latLonToScreenPx(lat, lon, cLat, cLon, z, size.width, size.height, density)

            // Cordillera Blanca massif shaded band
            val massifPoints = AncashGeoData.cordilleraBlancaCrest.map { (la, lo) -> toPx(la, lo) }
            if (massifPoints.size >= 2) {
                val massifPath = Path().apply {
                    moveTo(massifPoints.first().x, massifPoints.first().y)
                    massifPoints.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(
                    path = massifPath,
                    color = if (isDark) Color(0xFF284339) else Color(0xFFD2DDD5),
                    style = Stroke(width = (34f * (z / 8.0).toFloat()).coerceIn(22f, 90f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = massifPath,
                    color = if (isDark) Color(0xFF5D7A72) else Color(0xFFF6FAFC),
                    style = Stroke(width = (14f * (z / 8.0).toFloat()).coerceIn(8f, 36f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // Rivers
            fun drawPolyline(coords: List<Pair<Double, Double>>, color: Color, strokeWidth: Float, dashed: Boolean = false) {
                if (coords.size < 2) return
                val path = Path().apply {
                    val p0 = toPx(coords[0].first, coords[0].second)
                    moveTo(p0.x, p0.y)
                    coords.drop(1).forEach {
                        val pt = toPx(it.first, it.second)
                        lineTo(pt.x, pt.y)
                    }
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 8f)) else null
                    )
                )
            }

            drawPolyline(AncashGeoData.santaRiver, LagoonTurquoise.copy(alpha = 0.72f), 4.5f)
            drawPolyline(AncashGeoData.mosnaRiver, LagoonTurquoise.copy(alpha = 0.65f), 3.2f)

            // Roads
            val roadColor = if (isDark) Color(0xFFCCA45A).copy(alpha = 0.7f) else Color(0xFFD59B3E).copy(alpha = 0.85f)
            drawPolyline(AncashGeoData.roadPe3N, roadColor, 3.0f)
            drawPolyline(AncashGeoData.roadPe14A, roadColor, 2.5f, dashed = true)
            drawPolyline(AncashGeoData.roadPe14Coast, roadColor.copy(alpha = 0.55f), 2.2f, dashed = true)

            // Urban street grid when zoomed into a locality
            if (z >= 10.8) {
                val streetColor = if (isDark) Color.White.copy(alpha = 0.14f) else Color(0xFF4A5D54).copy(alpha = 0.20f)
                val gridAlpha = ((z - 10.8) / 1.5).toFloat().coerceIn(0f, 1f)
                localities.forEach { loc ->
                    val center = toPx(loc.latitude, loc.longitude)
                    if (center.x in -180f..(size.width + 180f) && center.y in -180f..(size.height + 180f)) {
                        val spacing = (14f * 2.0.pow(z - 11.2)).toFloat().coerceIn(10f, 44f)
                        for (i in -3..3) {
                            drawLine(
                                color = streetColor.copy(alpha = streetColor.alpha * gridAlpha),
                                start = Offset(center.x - spacing * 3.5f, center.y + i * spacing),
                                end = Offset(center.x + spacing * 3.5f, center.y + i * spacing),
                                strokeWidth = 1.6f
                            )
                            drawLine(
                                color = streetColor.copy(alpha = streetColor.alpha * gridAlpha),
                                start = Offset(center.x + i * spacing, center.y - spacing * 3.5f),
                                end = Offset(center.x + i * spacing, center.y + spacing * 3.5f),
                                strokeWidth = 1.6f
                            )
                        }
                    }
                }
            }

            // Lagoons
            AncashGeoData.lagoons.forEach { lag ->
                val pt = toPx(lag.lat, lag.lon)
                drawCircle(color = LagoonTurquoise, radius = 5.5f, center = pt)
                drawCircle(color = Color.White.copy(alpha = 0.7f), radius = 5.5f, center = pt, style = Stroke(1.2f))
            }

            // Peaks
            val textPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                textSize = 10f * density
                color = if (isDark) android.graphics.Color.argb(215, 225, 236, 230) else android.graphics.Color.argb(215, 30, 52, 42)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            AncashGeoData.peaks.forEach { peak ->
                val pt = toPx(peak.lat, peak.lon)
                val tri = Path().apply {
                    moveTo(pt.x, pt.y - 8f)
                    lineTo(pt.x - 7f, pt.y + 5f)
                    lineTo(pt.x + 7f, pt.y + 5f)
                    close()
                }
                drawPath(tri, color = if (isDark) Color(0xFFDCEAE5) else MountainBlue)
                if (z >= 8.2) {
                    drawContext.canvas.nativeCanvas.drawText(
                        "▲ ${peak.name}",
                        pt.x + 9f,
                        pt.y + 3f,
                        textPaint
                    )
                }
            }
        }

        // 2) Real Slippy Topographic Map Tiles (World Topo Map) positioned by exact Mercator tile bounds
        val tileZoom = floor(z).toInt().coerceIn(6, 15)
        val nTiles = 1 shl tileZoom
        val worldPx = MercatorProjection.worldPxSize(z, density)
        val tileScreenPx = (worldPx / nTiles).toFloat()

        val (topLat, leftLon) = MercatorProjection.screenPxToLatLon(0f, 0f, cLat, cLon, z, vpW, vpH, density)
        val (botLat, rightLon) = MercatorProjection.screenPxToLatLon(vpW, vpH, cLat, cLon, z, vpW, vpH, density)

        val minTx = floor(MercatorProjection.lonToWorldX(leftLon) * nTiles).toInt().coerceIn(0, nTiles - 1)
        val maxTx = floor(MercatorProjection.lonToWorldX(rightLon) * nTiles).toInt().coerceIn(0, nTiles - 1)
        val minTy = floor(MercatorProjection.latToWorldY(topLat) * nTiles).toInt().coerceIn(0, nTiles - 1)
        val maxTy = floor(MercatorProjection.latToWorldY(botLat) * nTiles).toInt().coerceIn(0, nTiles - 1)

        val cxPx = MercatorProjection.lonToWorldX(cLon) * worldPx
        val cyPx = MercatorProjection.latToWorldY(cLat) * worldPx

        if ((maxTx - minTx + 1) * (maxTy - minTy + 1) <= 24) {
            val tileSizeDp = with(localDensity) { ceil(tileScreenPx + 1f).toDp() }
            for (ty in minTy..maxTy) {
                for (tx in minTx..maxTx) {
                    key(tileZoom, tx, ty) {
                        val tileLeft = (vpW / 2f + (tx * tileScreenPx - cxPx)).roundToInt()
                        val tileTop = (vpH / 2f + (ty * tileScreenPx - cyPx)).roundToInt()
                        val tileUrl = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/$tileZoom/$ty/$tx"
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(tileUrl)
                                .crossfade(120)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            alpha = if (isDark) 0.72f else 0.90f,
                            modifier = Modifier
                                .offset { IntOffset(tileLeft, tileTop) }
                                .size(tileSizeDp)
                        )
                    }
                }
            }
        }

        // 2b) Optional weather layer overlay (anchored to the geographic stage)
        weatherOverlay?.invoke(this@BoxWithConstraints, cLat, cLon, z, vpW, vpH)

        // 3) Geographic Grid, Coverage Limits Box (-8.4031..-10.2642, -78.0330..-77.1036), & Target Reticle
        Canvas(modifier = Modifier.fillMaxSize()) {
            fun toPx(lat: Double, lon: Double): Offset =
                MercatorProjection.latLonToScreenPx(lat, lon, cLat, cLon, z, size.width, size.height, density)

            // Coverage limits rectangle in screen space
            val nw = toPx(CordilleraBounds.NORTH_LAT, CordilleraBounds.WEST_LON)
            val se = toPx(CordilleraBounds.SOUTH_LAT, CordilleraBounds.EAST_LON)
            val boundsRect = Rect(
                left = nw.x,
                top = nw.y,
                right = se.x,
                bottom = se.y
            )

            // Subtle lat/lon graticule
            val gridStep = if (z >= 10.5) 0.2 else 0.5
            val gridColor = if (isDark) Color.White.copy(alpha = 0.14f) else MountainBlue.copy(alpha = 0.14f)
            var gLat = -10.5
            while (gLat <= -8.0) {
                val py = toPx(gLat, CordilleraBounds.centerLon).y
                if (py in 0f..size.height) {
                    drawLine(gridColor, Offset(0f, py), Offset(size.width, py), strokeWidth = 1f)
                }
                gLat += gridStep
            }
            var gLon = -78.5
            while (gLon <= -76.5) {
                val px = toPx(CordilleraBounds.centerLat, gLon).x
                if (px in 0f..size.width) {
                    drawLine(gridColor, Offset(px, 0f), Offset(px, size.height), strokeWidth = 1f)
                }
                gLon += gridStep
            }

            // Dim outside coverage area so the exact limits are unmistakable
            val outsideMask = if (isDark) Color(0xFF070D0A).copy(alpha = 0.45f) else Color(0xFF16251F).copy(alpha = 0.24f)
            if (boundsRect.top > 0f) {
                drawRect(outsideMask, Offset.Zero, Size(size.width, boundsRect.top.coerceAtMost(size.height)))
            }
            if (boundsRect.bottom < size.height) {
                drawRect(
                    outsideMask,
                    Offset(0f, boundsRect.bottom.coerceAtLeast(0f)),
                    Size(size.width, size.height - boundsRect.bottom.coerceAtLeast(0f))
                )
            }
            val midTop = boundsRect.top.coerceIn(0f, size.height)
            val midBot = boundsRect.bottom.coerceIn(0f, size.height)
            if (midBot > midTop) {
                if (boundsRect.left > 0f) {
                    drawRect(
                        outsideMask,
                        Offset(0f, midTop),
                        Size(boundsRect.left.coerceAtMost(size.width), midBot - midTop)
                    )
                }
                if (boundsRect.right < size.width) {
                    drawRect(
                        outsideMask,
                        Offset(boundsRect.right.coerceAtLeast(0f), midTop),
                        Size(size.width - boundsRect.right.coerceAtLeast(0f), midBot - midTop)
                    )
                }
            }

            // Coverage limits dashed border
            drawRect(
                color = ValleyGreen,
                topLeft = boundsRect.topLeft,
                size = boundsRect.size,
                style = Stroke(
                    width = 2.5f * density / 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f))
                )
            )

            // Target pointer crosshairs + pulsing beacon at (targetLat, targetLon)
            val targetPx = toPx(targetLat, targetLon)
            clipRect {
                drawLine(
                    color = ValleyGreen.copy(alpha = 0.42f),
                    start = Offset(targetPx.x, 0f),
                    end = Offset(targetPx.x, size.height),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                )
                drawLine(
                    color = ValleyGreen.copy(alpha = 0.42f),
                    start = Offset(0f, targetPx.y),
                    end = Offset(size.width, targetPx.y),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                )

                // Pulsing ring
                drawCircle(
                    color = (if (isCustomPoint) LagoonTurquoise else ValleyGreen).copy(alpha = pulseAlpha),
                    radius = pulseRadius * density,
                    center = targetPx
                )
                drawCircle(
                    color = Color.White,
                    radius = 9f * density,
                    center = targetPx
                )
                drawCircle(
                    color = if (isCustomPoint) LagoonTurquoise else ValleyGreen,
                    radius = 6.5f * density,
                    center = targetPx
                )
                drawCircle(
                    color = Color.White,
                    radius = 2.2f * density,
                    center = targetPx
                )
            }

            // Out-of-bounds tap feedback marker
            outOfBoundsMarker?.let { (oobLat, oobLon) ->
                val oobPx = toPx(oobLat, oobLon)
                drawCircle(color = Color(0xFFBA1A1A).copy(alpha = 0.25f), radius = 16f * density, center = oobPx)
                drawCircle(color = Color(0xFFBA1A1A), radius = 10f * density, center = oobPx, style = Stroke(2.5f))
                drawLine(
                    color = Color(0xFFBA1A1A),
                    start = Offset(oobPx.x - 5f * density, oobPx.y - 5f * density),
                    end = Offset(oobPx.x + 5f * density, oobPx.y + 5f * density),
                    strokeWidth = 2.5f * density / 2f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = Color(0xFFBA1A1A),
                    start = Offset(oobPx.x + 5f * density, oobPx.y - 5f * density),
                    end = Offset(oobPx.x - 5f * density, oobPx.y + 5f * density),
                    strokeWidth = 2.5f * density / 2f,
                    cap = StrokeCap.Round
                )
            }
        }

        // 4) Interactive Town Pins positioned by exact lat/lon
        localities.forEach { place ->
            val pos = MercatorProjection.latLonToScreenPx(
                lat = place.latitude,
                lon = place.longitude,
                centerLat = cLat,
                centerLon = cLon,
                zoom = z,
                viewportW = vpW,
                viewportH = vpH,
                density = density
            )
            if (pos.x in -80f..(vpW + 80f) && pos.y in -60f..(vpH + 60f)) {
                val isSelected = !isCustomPoint && place.name == selectedLocalityName
                Surface(
                    onClick = { onSelectLocality(place) },
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
                    contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(
                        if (isSelected) 2.dp else 1.dp,
                        if (isSelected) Color.White else MaterialTheme.colorScheme.outlineVariant
                    ),
                    shadowElevation = if (isSelected) 6.dp else 2.dp,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (pos.x - 42f * density).roundToInt(),
                                y = (pos.y - 34f * density).roundToInt()
                            )
                        }
                        .testTag("locality_pin_${place.name}")
                ) {
                    val pinTemp = pinTempsByName[place.name]
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = place.name,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                        if (pinTemp != null) {
                            Text(
                                text = "${pinTemp.roundToInt()}°",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                else if (pinTemp <= 12f) TempCold else TempWarm
                            )
                        }
                    }
                }
            }
        }

        // Custom point floating callout right above target pin when user taps any point in bounds
        if (isCustomPoint) {
            val targetPos = MercatorProjection.latLonToScreenPx(
                lat = targetLat,
                lon = targetLon,
                centerLat = cLat,
                centerLon = cLon,
                zoom = z,
                viewportW = vpW,
                viewportH = vpH,
                density = density
            )
            if (targetPos.x in -100f..(vpW + 100f) && targetPos.y in -60f..(vpH + 60f)) {
                Surface(
                    shape = CircleShape,
                    color = LagoonTurquoise,
                    contentColor = Color.White,
                    border = BorderStroke(1.5.dp, Color.White),
                    shadowElevation = 5.dp,
                    modifier = Modifier.offset {
                        IntOffset(
                            x = (targetPos.x - 62f * density).roundToInt().coerceIn(8, (vpW - 130f * density).roundToInt().coerceAtLeast(8)),
                            y = (targetPos.y - 38f * density).roundToInt().coerceIn(8, (vpH - 40f * density).roundToInt().coerceAtLeast(8))
                        )
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = targetLabel,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        } // end 3D/2D map stage graphicsLayer

        if (showBuiltInControls) {
        // 5) Top-left coordinate + zoom readout pill
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 2.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
        ) {
            Text(
                text = String.format(
                    java.util.Locale.US,
                    "%.3f°, %.3f° · z%.1f",
                    targetLat,
                    targetLon,
                    zoom
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }

        // 6) Top-right "Ver todo" button (Negative zoom / fit bounds)
        Surface(
            onClick = onResetOverview,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 2.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .testTag("map_fit_bounds_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ZoomOutMap,
                    contentDescription = "Ver toda la zona",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Ver todo",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // 7) Bottom-right Zoom In (+) / Negative Zoom (-) Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WayraCircleIconButton(
                icon = Icons.Filled.Add,
                contentDescription = "Acercar mapa",
                onClick = onZoomIn,
                size = 44.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                modifier = Modifier.testTag("map_zoom_in_button")
            )
            WayraCircleIconButton(
                icon = Icons.Filled.Remove,
                contentDescription = "Alejar mapa (zoom negativo)",
                onClick = onZoomOut,
                size = 44.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f),
                modifier = Modifier.testTag("map_zoom_out_button")
            )
        }

        // 8) Bottom-left tap hint badge
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp)
        ) {
            Text(
                text = "Toca un punto o arrastra",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
        } // end showBuiltInControls
    }
}
