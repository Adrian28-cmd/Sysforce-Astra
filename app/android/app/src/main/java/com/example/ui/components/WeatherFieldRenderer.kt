package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.data.model.WeatherLayer
import com.example.data.remote.GridBounds
import com.example.data.remote.WeatherGrid2D
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

data class RenderedFieldBitmap(
    val image: ImageBitmap,
    val bounds: GridBounds,
    val minValue: Float,
    val maxValue: Float
)

data class RenderedPixelBuffer(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val minValue: Float,
    val maxValue: Float
)

object WeatherFieldRenderer {

    private data class RgbaStop(val value: Float, val r: Float, val g: Float, val b: Float)

    private val TEMP_STOPS = listOf(
        RgbaStop(-4f, 59f, 130f, 246f),   // Glacial indigo-blue
        RgbaStop(0.5f, 125f, 211f, 252f), // Alpine frost cyan
        RgbaStop(5.0f, 20f, 184f, 166f),  // Andean turquoise-teal
        RgbaStop(9.5f, 52f, 211f, 153f),  // Temperate sage-emerald
        RgbaStop(13.5f, 250f, 204f, 21f), // Valley sunlit gold
        RgbaStop(17.5f, 249f, 115f, 22f), // Warm canyon orange
        RgbaStop(22.0f, 220f, 38f, 38f)   // Hot Santa gorge coral-red
    )

    private val HUMIDITY_STOPS = listOf(
        RgbaStop(25f, 217f, 119f, 6f),    // Dry ochre
        RgbaStop(48f, 132f, 204f, 22f),   // Valley olive
        RgbaStop(70f, 6f, 182f, 212f),    // Lagoon cyan
        RgbaStop(95f, 29f, 78f, 216f)     // Saturated cloud blue
    )

    private val WIND_STOPS = listOf(
        RgbaStop(0f, 14f, 165f, 233f),    // Calm sky
        RgbaStop(12f, 16f, 185f, 129f),   // Gentle valley breeze
        RgbaStop(24f, 245f, 158f, 11f),   // Mountain gust amber
        RgbaStop(42f, 220f, 38f, 38f)     // Strong ridge gale
    )

    private val ELEV_STOPS = listOf(
        RgbaStop(0.00f, 34f, 108f, 68f),   // Deep valley forest green
        RgbaStop(0.28f, 124f, 146f, 76f),  // Andean terraced slope
        RgbaStop(0.52f, 148f, 124f, 92f),  // Puna rocky ochre
        RgbaStop(0.75f, 156f, 163f, 175f), // High granite ridge
        RgbaStop(0.90f, 226f, 232f, 240f), // Glacial moraine
        RgbaStop(1.00f, 248f, 250f, 252f)  // Snow peaks
    )

    fun legendColorsForLayer(layer: WeatherLayer): List<Color> = when (layer) {
        WeatherLayer.TEMP -> listOf(
            Color(0xFF3B82F6),
            Color(0xFF7DD3FC),
            Color(0xFF14B8A6),
            Color(0xFF34D399),
            Color(0xFFFACC15),
            Color(0xFFF97316)
        )
        WeatherLayer.HUMIDITY -> listOf(
            Color(0xFFD97706),
            Color(0xFF84CC16),
            Color(0xFF06B6D4),
            Color(0xFF1D4ED8)
        )
        WeatherLayer.WIND -> listOf(
            Color(0xFF0EA5E9),
            Color(0xFF10B981),
            Color(0xFFF59E0B),
            Color(0xFFDC2626)
        )
        WeatherLayer.ALTITUDE -> listOf(
            Color(0xFF226C44),
            Color(0xFF7C924C),
            Color(0xFF947C5C),
            Color(0xFF9CA3AF),
            Color(0xFFF8FAFC)
        )
    }

    fun colorForTemperatureC(tempC: Float): Color = sampleComposeColor(tempC, TEMP_STOPS)
    fun colorForHumidityPct(rh: Float): Color = sampleComposeColor(rh, HUMIDITY_STOPS)
    fun colorForWindKmh(kmh: Float): Color = sampleComposeColor(kmh, WIND_STOPS)
    fun colorForElevationM(elev: Float, minM: Float = 115f, maxM: Float = 5780f): Color {
        val norm = ((elev - minM) / (maxM - minM).coerceAtLeast(100f)).coerceIn(0f, 1f)
        return sampleComposeColor(norm, ELEV_STOPS)
    }

    fun buildTerrainFusedImageBitmap(
        primaryGrid: WeatherGrid2D,
        demGrid: WeatherGrid2D?,
        layer: WeatherLayer,
        upsampleScale: Int = 6,
        hillshadeStrength: Float = 0.85f
    ): RenderedFieldBitmap {
        val width = (primaryGrid.cols * upsampleScale).coerceIn(140, 280)
        val height = (primaryGrid.rows * upsampleScale).coerceIn(280, 560)
        val buffer = renderTerrainFusedPixels(
            primaryGrid = primaryGrid,
            demGrid = demGrid,
            layer = layer,
            outWidth = width,
            outHeight = height,
            hillshadeStrength = hillshadeStrength
        )
        val bmp = Bitmap.createBitmap(buffer.pixels, buffer.width, buffer.height, Bitmap.Config.ARGB_8888)
        return RenderedFieldBitmap(
            image = bmp.asImageBitmap(),
            bounds = primaryGrid.bounds,
            minValue = buffer.minValue,
            maxValue = buffer.maxValue
        )
    }

    /**
     * Generates a bilinearly-interpolated, DEM-hillshaded, contour-enhanced ARGB_8888 pixel buffer
     * aligned strictly to Web Mercator projection over [primaryGrid.bounds].
     */
    fun renderTerrainFusedPixels(
        primaryGrid: WeatherGrid2D,
        demGrid: WeatherGrid2D?,
        layer: WeatherLayer,
        outWidth: Int,
        outHeight: Int,
        hillshadeStrength: Float = 0.85f
    ): RenderedPixelBuffer {
        val bounds = primaryGrid.bounds
        val reliefGrid = demGrid ?: primaryGrid.takeIf { layer == WeatherLayer.ALTITUDE }
        val elevMinMax = reliefGrid?.minMax { r, c -> reliefGrid.elevationMetersAt(r, c) }
        val minElev = elevMinMax?.first ?: 115f
        val maxElev = elevMinMax?.second ?: 5780f
        val elevSpan = (maxElev - minElev).coerceAtLeast(100f)

        val fieldMinMax = when (layer) {
            WeatherLayer.TEMP -> primaryGrid.minMax { r, c -> primaryGrid.temperatureCelsiusAt(r, c) } ?: (-2f to 19f)
            WeatherLayer.HUMIDITY -> primaryGrid.minMax { r, c -> primaryGrid.humidityPctAt(r, c) } ?: (30f to 100f)
            WeatherLayer.WIND -> primaryGrid.minMax { r, c -> primaryGrid.windKmhAt(r, c) } ?: (0f to 45f)
            WeatherLayer.ALTITUDE -> minElev to maxElev
        }

        // Precompute exact latitude per pixel row using Web Mercator inverse so canvas drawImage matches MercatorProjection sub-pixel accurately
        val wyNorth = latToWorldY(bounds.northLat)
        val wySouth = latToWorldY(bounds.southLat)
        val rowLats = DoubleArray(outHeight) { py ->
            val yFrac = (py + 0.5) / outHeight.toDouble()
            worldYToLat(wyNorth + yFrac * (wySouth - wyNorth))
        }
        val colLons = DoubleArray(outWidth) { px ->
            val xFrac = (px + 0.5) / outWidth.toDouble()
            bounds.westLon + xFrac * (bounds.eastLon - bounds.westLon)
        }

        // Physical distance step for DEM gradient (~half grid cell in meters)
        val midLatRad = Math.toRadians((bounds.northLat + bounds.southLat) * 0.5)
        val dLatDeg = if (reliefGrid != null) {
            (reliefGrid.bounds.northLat - reliefGrid.bounds.southLat) / reliefGrid.rows.coerceAtLeast(1)
        } else 0.025
        val dLonDeg = if (reliefGrid != null) {
            (reliefGrid.bounds.eastLon - reliefGrid.bounds.westLon) / reliefGrid.cols.coerceAtLeast(1)
        } else 0.025
        val stepLat = dLatDeg * 0.45
        val stepLon = dLonDeg * 0.45
        val runYMeters = (stepLat * 111_132.0 * 2.0).toFloat().coerceAtLeast(100f)
        val runXMeters = (stepLon * 111_320.0 * cos(midLatRad) * 2.0).toFloat().coerceAtLeast(100f)

        // NW sun direction (normalized) casting realistic SE shadows across the Cordillera Blanca
        val sunX = -0.62f
        val sunY = 0.56f
        val sunZ = 0.549f
        val zExaggeration = 2.15f

        val pixels = IntArray(outWidth * outHeight)

        for (py in 0 until outHeight) {
            val lat = rowLats[py]
            val yNormEdge = minOf(py.toFloat() / outHeight, (outHeight - 1 - py).toFloat() / outHeight)
            val edgeYAlpha = (yNormEdge / 0.025f).coerceIn(0f, 1f)

            for (px in 0 until outWidth) {
                val lon = colLons[px]
                val xNormEdge = minOf(px.toFloat() / outWidth, (outWidth - 1 - px).toFloat() / outWidth)
                val edgeAlpha = minOf(edgeYAlpha, (xNormEdge / 0.03f).coerceIn(0f, 1f))

                val rawValue = when (layer) {
                    WeatherLayer.TEMP -> bilinearSample(primaryGrid, lat, lon) { r, c -> primaryGrid.temperatureCelsiusAt(r, c) }
                    WeatherLayer.HUMIDITY -> bilinearSample(primaryGrid, lat, lon) { r, c -> primaryGrid.humidityPctAt(r, c) }
                    WeatherLayer.WIND -> bilinearSample(primaryGrid, lat, lon) { r, c -> primaryGrid.windKmhAt(r, c) }
                    WeatherLayer.ALTITUDE -> bilinearSample(reliefGrid ?: primaryGrid, lat, lon) { r, c ->
                        (reliefGrid ?: primaryGrid).elevationMetersAt(r, c)
                    }
                }

                if (rawValue == null || !rawValue.isFinite()) {
                    pixels[py * outWidth + px] = 0
                    continue
                }

                // Sample DEM elevation + slope normal for 3D terrain fusion
                val elev = reliefGrid?.let { g ->
                    bilinearSample(g, lat, lon) { r, c -> g.elevationMetersAt(r, c) }
                }

                var shadeLight = 1.0f
                var slopeMag = 0f
                var isMajorContour = false
                var isMinorContour = false

                if (reliefGrid != null && elev != null && elev.isFinite()) {
                    val eE = bilinearSample(reliefGrid, lat, lon + stepLon) { r, c -> reliefGrid.elevationMetersAt(r, c) } ?: elev
                    val eW = bilinearSample(reliefGrid, lat, lon - stepLon) { r, c -> reliefGrid.elevationMetersAt(r, c) } ?: elev
                    val eN = bilinearSample(reliefGrid, lat + stepLat, lon) { r, c -> reliefGrid.elevationMetersAt(r, c) } ?: elev
                    val eS = bilinearSample(reliefGrid, lat - stepLat, lon) { r, c -> reliefGrid.elevationMetersAt(r, c) } ?: elev

                    val dzDx = ((eE - eW) / runXMeters) * zExaggeration
                    val dzDy = ((eN - eS) / runYMeters) * zExaggeration
                    slopeMag = sqrt(dzDx * dzDx + dzDy * dzDy).coerceIn(0f, 2f)

                    val invLen = 1f / sqrt(dzDx * dzDx + dzDy * dzDy + 1f)
                    val nx = -dzDx * invLen
                    val ny = -dzDy * invLen
                    val nz = invLen

                    // Diffuse Lambertian dot product
                    val lambert = (nx * sunX + ny * sunY + nz * sunZ).coerceIn(0f, 1f)
                    // Map lambert [0..1] around neutral ~0.55 to realistic terrain lighting [0.58 .. 1.24]
                    val computedShade = 0.56f + lambert * 0.68f
                    shadeLight = 1.0f + (computedShade - 1.0f) * hillshadeStrength

                    // Subtle topographic contour rings every 400m / major every 1200m
                    val minorPhase = ((elev / 400f) % 1f + 1f) % 1f
                    val majorPhase = ((elev / 1200f) % 1f + 1f) % 1f
                    isMajorContour = majorPhase < 0.032f || majorPhase > 0.968f
                    isMinorContour = !isMajorContour && (minorPhase < 0.022f || minorPhase > 0.978f)
                }

                val rgb = when (layer) {
                    WeatherLayer.TEMP -> sampleRgb(rawValue, TEMP_STOPS)
                    WeatherLayer.HUMIDITY -> sampleRgb(rawValue, HUMIDITY_STOPS)
                    WeatherLayer.WIND -> sampleRgb(rawValue, WIND_STOPS)
                    WeatherLayer.ALTITUDE -> {
                        val normElev = ((rawValue - minElev) / elevSpan).coerceIn(0f, 1f)
                        sampleRgb(normElev, ELEV_STOPS)
                    }
                }

                var r = rgb[0]
                var g = rgb[1]
                var b = rgb[2]

                // Apply 3D terrain hillshade
                r *= shadeLight
                g *= shadeLight
                b *= shadeLight

                // High-altitude frost/ridge sheen for glacial peaks so ridges feel integrated with snow caps
                if (elev != null && elev > 4650f && (layer == WeatherLayer.TEMP || layer == WeatherLayer.ALTITUDE)) {
                    val snowBlend = ((elev - 4650f) / 1000f).coerceIn(0f, 0.36f)
                    r = r * (1f - snowBlend) + 245f * snowBlend
                    g = g * (1f - snowBlend) + 250f * snowBlend
                    b = b * (1f - snowBlend) + 255f * snowBlend
                }

                // Subtle contour line definition baked right into the field
                if (isMajorContour) {
                    r *= 0.80f
                    g *= 0.80f
                    b *= 0.82f
                } else if (isMinorContour) {
                    r *= 0.91f
                    g *= 0.91f
                    b *= 0.92f
                }

                // Relief-aware translucency: valleys remain clearer for rivers/roads, mountain slopes carry richer tint
                val elevAlphaBoost = if (elev != null) {
                    ((elev - minElev) / elevSpan).coerceIn(0f, 1f) * 0.14f + (slopeMag * 0.08f).coerceAtMost(0.12f)
                } else 0.08f
                val baseAlpha = when (layer) {
                    WeatherLayer.ALTITUDE -> 0.72f + elevAlphaBoost
                    else -> 0.64f + elevAlphaBoost
                }.coerceIn(0.55f, 0.88f)

                val finalA = (baseAlpha * edgeAlpha * 255f).roundToInt().coerceIn(0, 255)
                val finalR = r.roundToInt().coerceIn(0, 255)
                val finalG = g.roundToInt().coerceIn(0, 255)
                val finalB = b.roundToInt().coerceIn(0, 255)

                pixels[py * outWidth + px] = (finalA shl 24) or (finalR shl 16) or (finalG shl 8) or finalB
            }
        }

        return RenderedPixelBuffer(
            width = outWidth,
            height = outHeight,
            pixels = pixels,
            minValue = fieldMinMax.first,
            maxValue = fieldMinMax.second
        )
    }

    /**
     * Bilinear spatial interpolation across [grid] matching [WeatherGrid2D.row0IsNorth] orientation.
     */
    fun bilinearSample(
        grid: WeatherGrid2D,
        lat: Double,
        lon: Double,
        extractor: (Int, Int) -> Float?
    ): Float? {
        if (grid.rows <= 0 || grid.cols <= 0) return null
        val b = grid.bounds
        val dLat = (b.northLat - b.southLat) / grid.rows
        val dLon = (b.eastLon - b.westLon) / grid.cols
        if (dLat <= 0.0 || dLon <= 0.0) return null

        val fCol = ((lon - b.westLon) / dLon - 0.5).toFloat().coerceIn(0f, (grid.cols - 1).toFloat())
        val fRow = if (grid.row0IsNorth) {
            ((b.northLat - lat) / dLat - 0.5).toFloat().coerceIn(0f, (grid.rows - 1).toFloat())
        } else {
            ((lat - b.southLat) / dLat - 0.5).toFloat().coerceIn(0f, (grid.rows - 1).toFloat())
        }

        val r0 = floor(fRow).toInt().coerceIn(0, grid.rows - 1)
        val c0 = floor(fCol).toInt().coerceIn(0, grid.cols - 1)
        val r1 = (r0 + 1).coerceAtMost(grid.rows - 1)
        val c1 = (c0 + 1).coerceAtMost(grid.cols - 1)

        val dr = (fRow - r0).coerceIn(0f, 1f)
        val dc = (fCol - c0).coerceIn(0f, 1f)

        val v00 = extractor(r0, c0)
        val v01 = extractor(r0, c1)
        val v10 = extractor(r1, c0)
        val v11 = extractor(r1, c1)

        val w00 = (1f - dr) * (1f - dc)
        val w01 = (1f - dr) * dc
        val w10 = dr * (1f - dc)
        val w11 = dr * dc

        var sum = 0f
        var wSum = 0f
        if (v00 != null && v00.isFinite()) { sum += v00 * w00; wSum += w00 }
        if (v01 != null && v01.isFinite()) { sum += v01 * w01; wSum += w01 }
        if (v10 != null && v10.isFinite()) { sum += v10 * w10; wSum += w10 }
        if (v11 != null && v11.isFinite()) { sum += v11 * w11; wSum += w11 }

        return if (wSum > 0.0001f) sum / wSum else null
    }

    private fun sampleRgb(value: Float, stops: List<RgbaStop>): FloatArray {
        if (value <= stops.first().value) {
            val s = stops.first()
            return floatArrayOf(s.r, s.g, s.b)
        }
        if (value >= stops.last().value) {
            val s = stops.last()
            return floatArrayOf(s.r, s.g, s.b)
        }
        for (i in 0 until stops.lastIndex) {
            val s0 = stops[i]
            val s1 = stops[i + 1]
            if (value <= s1.value) {
                val t = ((value - s0.value) / (s1.value - s0.value).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
                return floatArrayOf(
                    s0.r + (s1.r - s0.r) * t,
                    s0.g + (s1.g - s0.g) * t,
                    s0.b + (s1.b - s0.b) * t
                )
            }
        }
        val s = stops.last()
        return floatArrayOf(s.r, s.g, s.b)
    }

    private fun sampleComposeColor(value: Float, stops: List<RgbaStop>): Color {
        val rgb = sampleRgb(value, stops)
        return Color(
            red = (rgb[0] / 255f).coerceIn(0f, 1f),
            green = (rgb[1] / 255f).coerceIn(0f, 1f),
            blue = (rgb[2] / 255f).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    private fun latToWorldY(lat: Double): Double {
        val rad = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return 0.5 - ln(tan(rad) + 1.0 / cos(rad)) / (2.0 * PI)
    }

    private fun worldYToLat(wy: Double): Double {
        val n = PI - 2.0 * PI * wy
        return Math.toDegrees(atan(sinh(n)))
    }
}
