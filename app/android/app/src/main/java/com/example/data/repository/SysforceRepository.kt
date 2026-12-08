package com.example.data.repository

import com.example.data.remote.GridAssetRef
import com.example.data.remote.GridBounds
import com.example.data.remote.LoadState
import com.example.data.remote.NpyArray
import com.example.data.remote.NpzParser
import com.example.data.remote.ServerMapGridBundle
import com.example.data.remote.SysforceAlert
import com.example.data.remote.SysforceApiService
import com.example.data.remote.SysforceConfig
import com.example.data.remote.SysforceEstimate
import com.example.data.remote.SysforceJsonParser
import com.example.data.remote.SysforceLocality
import com.example.data.remote.SysforceLocalityPackage
import com.example.data.remote.SysforceManifest
import com.example.data.remote.SysforceMapManifest
import com.example.data.remote.SysforceResult
import com.example.data.remote.WeatherGrid2D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

interface SysforceDataSource {
    suspend fun checkHealth(): SysforceResult<Boolean>
    suspend fun fetchManifest(): SysforceResult<SysforceManifest>
    suspend fun fetchLocalities(limit: Int = 500): SysforceResult<List<SysforceLocality>>
    suspend fun fetchLocalityPackage(localityId: String): SysforceResult<SysforceLocalityPackage>
    suspend fun fetchLocalityLatest(localityId: String): SysforceResult<SysforceEstimate>
    suspend fun fetchLocalityAlerts(
        localityId: String,
        defaultPlace: String = localityId
    ): SysforceResult<List<SysforceAlert>> = SysforceResult.Success(emptyList())

    suspend fun fetchLatestMapManifest(): SysforceResult<SysforceMapManifest>
    suspend fun fetchMapManifestByUrl(url: String): SysforceResult<SysforceMapManifest> =
        fetchLatestMapManifest()

    suspend fun fetchGridBundle(manifest: SysforceMapManifest): SysforceResult<ServerMapGridBundle> =
        SysforceResult.NoPublishedData("NO_PUBLISHED_DATA", "No hay cuadrículas disponibles.")
}

private data class CachedBinaryAsset(
    val etag: String?,
    val bytes: ByteArray
)

private data class LoadedGridAsset(
    val grid: WeatherGrid2D,
    val gfsBounds: GridBounds? = null,
    val wrfBounds: GridBounds? = null
)

class SysforceRepository(
    private val api: SysforceApiService = SysforceApiService.create(),
    private val parser: SysforceJsonParser = SysforceJsonParser()
) : SysforceDataSource {

    private val binaryCache = ConcurrentHashMap<String, CachedBinaryAsset>()

    override suspend fun checkHealth(): SysforceResult<Boolean> = executeCall {
        val resp = api.getHealthz()
        if (resp.isSuccessful) {
            val body = resp.body()?.string()
            SysforceResult.Success(parser.parseHealthz(body))
        } else {
            SysforceResult.NetworkError("El servidor respondió con estado HTTP ${resp.code()}", resp.code())
        }
    }

    override suspend fun fetchManifest(): SysforceResult<SysforceManifest> = executeCall {
        handleResponse(api.getManifest()) { raw ->
            parser.parseManifest(raw)
        }
    }

    override suspend fun fetchLocalities(limit: Int): SysforceResult<List<SysforceLocality>> = executeCall {
        handleResponse(api.getLocalities(limit)) { raw ->
            parser.parseLocalities(raw)
        }
    }

    override suspend fun fetchLocalityPackage(localityId: String): SysforceResult<SysforceLocalityPackage> =
        executeCall {
            handleResponse(api.getLocalityPackage(localityId)) { raw ->
                parser.parseLocalityPackage(localityId, raw)
            }
        }

    override suspend fun fetchLocalityLatest(localityId: String): SysforceResult<SysforceEstimate> =
        executeCall {
            handleResponse(api.getLocalityLatest(localityId)) { raw ->
                parser.parseLatestEstimate(raw)
            }
        }

    override suspend fun fetchLocalityAlerts(
        localityId: String,
        defaultPlace: String
    ): SysforceResult<List<SysforceAlert>> = executeCall {
        handleResponse(api.getLocalityAlerts(localityId)) { raw ->
            parser.parseAlertsResponse(localityId, defaultPlace, raw)
        }
    }

    override suspend fun fetchLatestMapManifest(): SysforceResult<SysforceMapManifest> = executeCall {
        handleResponse(api.getLatestMapManifest()) { raw ->
            parser.parseMapManifest(raw)
        }
    }

    override suspend fun fetchMapManifestByUrl(url: String): SysforceResult<SysforceMapManifest> = executeCall {
        handleResponse(api.getJsonByUrl(resolveAssetUrl(url))) { raw ->
            parser.parseMapManifest(raw)
        }
    }

    override suspend fun fetchGridBundle(manifest: SysforceMapManifest): SysforceResult<ServerMapGridBundle> =
        executeCall {
            val resolvedManifest = if (
                manifest.gfsGridRef == null &&
                manifest.outputGridRef == null &&
                manifest.terrainRef == null &&
                !manifest.manifestUrl.isNullOrBlank()
            ) {
                when (val subRes = fetchMapManifestByUrl(manifest.manifestUrl)) {
                    is SysforceResult.Success -> subRes.data
                    is SysforceResult.NoPublishedData -> return@executeCall subRes
                    is SysforceResult.NetworkError -> return@executeCall subRes
                }
            } else {
                manifest
            }

            if (resolvedManifest.gfsGridRef == null &&
                resolvedManifest.outputGridRef == null &&
                resolvedManifest.terrainRef == null
            ) {
                return@executeCall SysforceResult.NoPublishedData(
                    "NO_PUBLISHED_DATA",
                    "No hay matrices de pronóstico o relieve publicadas para este mapa."
                )
            }

            coroutineScope {
                val gfsDeferred = resolvedManifest.gfsGridRef?.let { ref -> async { loadGridAsset(ref) } }
                val outDeferred = resolvedManifest.outputGridRef?.let { ref -> async { loadGridAsset(ref) } }
                val demDeferred = resolvedManifest.terrainRef?.let { ref -> async { loadGridAsset(ref) } }

                val gfsRes = gfsDeferred?.await()
                val outRes = outDeferred?.await()
                val demRes = demDeferred?.await()

                val gfsLoaded = (gfsRes as? SysforceResult.Success)?.data
                val outLoaded = (outRes as? SysforceResult.Success)?.data
                val demLoaded = (demRes as? SysforceResult.Success)?.data

                // Apply exact GFS/WRF cell bounds discovered from terrain metadata or static-grid NPZ
                val exactGfsBounds = demLoaded?.gfsBounds
                val exactWrfBounds = demLoaded?.wrfBounds

                val gfsGrid = gfsLoaded?.grid?.let { g ->
                    if (exactGfsBounds != null) g.copy(bounds = exactGfsBounds) else g
                }
                val outputGrid = outLoaded?.grid?.let { g ->
                    if (exactWrfBounds != null) g.copy(bounds = exactWrfBounds) else g
                }
                val demGrid = demLoaded?.grid?.let { g ->
                    if (exactWrfBounds != null) g.copy(bounds = exactWrfBounds) else g
                }

                if (gfsGrid != null || outputGrid != null || demGrid != null) {
                    SysforceResult.Success(
                        ServerMapGridBundle(
                            validAt = resolvedManifest.validAt,
                            modelVersion = resolvedManifest.modelVersion,
                            gridVersion = resolvedManifest.gridVersion,
                            isDemo = resolvedManifest.hasDemoFlag,
                            gfsGrid = gfsGrid,
                            outputGrid = outputGrid,
                            demGrid = demGrid
                        )
                    )
                } else {
                    val firstError = listOfNotNull(outRes, demRes, gfsRes)
                        .firstOrNull { it !is SysforceResult.Success }
                    when (firstError) {
                        is SysforceResult.NoPublishedData -> firstError
                        is SysforceResult.NetworkError -> firstError
                        else -> SysforceResult.NoPublishedData(
                            "NO_PUBLISHED_DATA",
                            "No se pudieron cargar las grillas del servidor."
                        )
                    }
                }
            }
        }

    private suspend fun loadGridAsset(ref: GridAssetRef): SysforceResult<LoadedGridAsset> {
        var currentUrl = resolveAssetUrl(ref.url)
        var terrainDescriptor: SysforceJsonParser.TerrainDescriptor? = null

        var bytes = when (val dl = downloadWithEtag(currentUrl, ref.assetKey)) {
            is SysforceResult.Success -> dl.data
            is SysforceResult.NoPublishedData -> return dl
            is SysforceResult.NetworkError -> return dl
        }

        // Endpoints such as /v1/terrain/dem-v1 return a JSON descriptor pointing to /v1/assets/static-grid-v1
        if (looksLikeJson(bytes)) {
            val jsonText = String(bytes, Charsets.UTF_8)
            val desc = parser.parseTerrainDescriptor(jsonText)
            terrainDescriptor = desc
            val nestedUrl = desc.assetUrl
                ?: return SysforceResult.NoPublishedData("NO_PUBLISHED_DATA", "Descriptor de grilla sin URL binaria.")
            currentUrl = resolveAssetUrl(nestedUrl)
            bytes = when (val dl = downloadWithEtag(currentUrl, ref.assetKey)) {
                is SysforceResult.Success -> dl.data
                is SysforceResult.NoPublishedData -> return dl
                is SysforceResult.NetworkError -> return dl
            }
        }

        val wantedKeys = setOf(ref.assetKey, "gfs_lats", "gfs_lons", "wrf_lats", "wrf_lons")
        val arrays = NpzParser.parseNpz(bytes, targetKeys = wantedKeys)
            .ifEmpty { NpzParser.parseNpz(bytes, targetKeys = null) }

        val npy = arrays[ref.assetKey]
            ?: arrays.entries.firstOrNull { it.key.equals(ref.assetKey, ignoreCase = true) }?.value
            ?: arrays.values.firstOrNull { it.shape.size >= 2 }
            ?: arrays.values.firstOrNull()
            ?: return SysforceResult.NetworkError("El archivo NPZ no contiene la matriz '${ref.assetKey}'.")

        val rows = npy.shape.getOrNull(0) ?: terrainDescriptor?.demRows ?: ref.rows
        val cols = npy.shape.getOrNull(1) ?: terrainDescriptor?.demCols ?: ref.cols
        val channels = if (npy.shape.size >= 3) npy.shape[2] else ref.channels.coerceAtLeast(1)

        val gfsBoundsFromNpz = boundsFromNpyPair(arrays["gfs_lats"], arrays["gfs_lons"])
        val wrfBoundsFromNpz = boundsFromNpyPair(arrays["wrf_lats"], arrays["wrf_lons"])
        val resolvedGfsBounds = terrainDescriptor?.gfsBounds ?: gfsBoundsFromNpz
        val resolvedWrfBounds = terrainDescriptor?.wrfBounds ?: wrfBoundsFromNpz

        val gridBounds = if (ref.assetKey == "dem" || ref.assetKey == "prediction") {
            resolvedWrfBounds ?: ref.bounds
        } else {
            resolvedGfsBounds ?: ref.bounds
        }

        return SysforceResult.Success(
            LoadedGridAsset(
                grid = WeatherGrid2D(
                    rows = rows,
                    cols = cols,
                    channels = channels,
                    row0IsNorth = ref.row0IsNorth,
                    bounds = gridBounds,
                    data = npy.data
                ),
                gfsBounds = resolvedGfsBounds,
                wrfBounds = resolvedWrfBounds
            )
        )
    }

    private suspend fun downloadWithEtag(
        fullUrl: String,
        assetLabel: String
    ): SysforceResult<ByteArray> {
        val cached = binaryCache[fullUrl]
        val response = api.downloadBinaryAsset(fullUrl, cached?.etag)

        return when {
            response.code() == 304 && cached != null -> SysforceResult.Success(cached.bytes)
            response.isSuccessful -> {
                val downloaded = response.body()?.bytes()
                    ?: return SysforceResult.NetworkError("Archivo vacío al descargar $assetLabel.")
                val newEtag = response.headers()["ETag"] ?: response.headers()["etag"]
                binaryCache[fullUrl] = CachedBinaryAsset(etag = newEtag, bytes = downloaded)
                SysforceResult.Success(downloaded)
            }
            response.code() == 404 -> {
                val errRaw = runCatching { response.errorBody()?.string() }.getOrNull()
                val (code, msg) = parser.parseErrorDetail(errRaw)
                SysforceResult.NoPublishedData(
                    code ?: "NO_PUBLISHED_DATA",
                    msg ?: "No hay datos de grilla publicados."
                )
            }
            else -> {
                SysforceResult.NetworkError(
                    "Error HTTP ${response.code()} al descargar $assetLabel.",
                    response.code()
                )
            }
        }
    }

    private fun looksLikeJson(bytes: ByteArray): Boolean {
        for (b in bytes) {
            val c = b.toInt().toChar()
            if (!c.isWhitespace()) {
                return c == '{' || c == '['
            }
        }
        return false
    }

    private fun boundsFromNpyPair(latsArr: NpyArray?, lonsArr: NpyArray?): GridBounds? {
        if (latsArr == null || lonsArr == null || latsArr.data.isEmpty() || lonsArr.data.isEmpty()) return null
        val minLat = latsArr.data.minOrNull()?.toDouble() ?: return null
        val maxLat = latsArr.data.maxOrNull()?.toDouble() ?: return null
        val minLon = lonsArr.data.minOrNull()?.toDouble() ?: return null
        val maxLon = lonsArr.data.maxOrNull()?.toDouble() ?: return null
        val dLat = if (latsArr.data.size > 1) (maxLat - minLat) / (latsArr.data.size - 1) else 0.05
        val dLon = if (lonsArr.data.size > 1) (maxLon - minLon) / (lonsArr.data.size - 1) else 0.05
        return GridBounds(
            northLat = maxLat + dLat * 0.5,
            southLat = minLat - dLat * 0.5,
            eastLon = maxLon + dLon * 0.5,
            westLon = minLon - dLon * 0.5
        )
    }

    private fun resolveAssetUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        return SysforceConfig.BASE_URL.trimEnd('/') + "/" + trimmed.trimStart('/')
    }

    private fun <T> handleResponse(
        response: Response<ResponseBody>,
        parseBlock: (String) -> T
    ): SysforceResult<T> {
        if (response.isSuccessful) {
            val raw = response.body()?.string().orEmpty()
            return SysforceResult.Success(parseBlock(raw))
        }
        val errRaw = runCatching { response.errorBody()?.string() }.getOrNull()
        val (detailCode, detailMsg) = parser.parseErrorDetail(errRaw)

        if (response.code() == 404) {
            val resolvedCode = detailCode ?: "NO_PUBLISHED_DATA"
            val resolvedMsg = if (resolvedCode == "NO_PUBLISHED_DATA") {
                detailMsg ?: "Esta localidad no tiene datos meteorológicos publicados."
            } else {
                detailMsg ?: "Recurso sin datos publicados."
            }
            return SysforceResult.NoPublishedData(resolvedCode, resolvedMsg)
        }

        return SysforceResult.NetworkError(
            message = detailMsg ?: "Error HTTP ${response.code()} al consultar el servicio.",
            httpCode = response.code()
        )
    }

    private suspend fun <T> executeCall(block: suspend () -> SysforceResult<T>): SysforceResult<T> =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: IOException) {
                SysforceResult.NetworkError("Sin conexión con el servidor del clima.")
            } catch (e: Exception) {
                SysforceResult.NetworkError(e.message ?: "Error al obtener los datos meteorológicos.")
            }
        }
}

fun <T> SysforceResult<T>.toLoadState(): LoadState<T> = when (this) {
    is SysforceResult.Success -> LoadState.Success(data)
    is SysforceResult.NoPublishedData -> LoadState.NoData(code, message)
    is SysforceResult.NetworkError -> LoadState.Error(message)
}
