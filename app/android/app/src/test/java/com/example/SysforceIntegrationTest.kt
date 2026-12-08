package com.example

import com.example.data.remote.DataSourceKind
import com.example.data.remote.DemoWindowInfo
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceApiService
import com.example.data.remote.SysforceConfig
import com.example.data.remote.SysforceEstimate
import com.example.data.remote.SysforceJsonParser
import com.example.data.remote.SysforceLocality
import com.example.data.remote.SysforceLocalityPackage
import com.example.data.remote.SysforceManifest
import com.example.data.remote.SysforceMapLayerInfo
import com.example.data.remote.SysforceMapManifest
import com.example.data.remote.SysforceResult
import com.example.data.remote.SysforceTimeUtils
import com.example.data.repository.SysforceDataSource
import com.example.ui.state.SYSFORCE_DEMO_BADGE_TEXT
import com.example.ui.state.SysforceCoordinator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class SysforceIntegrationTest {

    private val parser = SysforceJsonParser()

    @Test
    fun `base url uses centralized https sysforce endpoint`() {
        assertEquals("https://13.185.181.113/", SysforceConfig.BASE_URL)
        assertTrue(SysforceConfig.BASE_URL.startsWith("https://"))
        assertFalse(SysforceConfig.BASE_URL.contains(":8000"))
    }

    @Test
    fun `valid_at YYYYMMDDHH parses strictly as UTC regardless of local timezone`() {
        val prevTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Lima")) // UTC-5
            val formattedShort = SysforceTimeUtils.formatCompactUtcShort("2026120617")
            val formattedFull = SysforceTimeUtils.formatCompactUtcFull("2026120617")
            assertEquals("17:00 UTC", formattedShort)
            assertEquals("06/12/2026 17:00 UTC", formattedFull)
        } finally {
            TimeZone.setDefault(prevTz)
        }
    }

    @Test
    fun `expires_at ISO 8601 UTC accurately detects expired vs active demo window`() {
        val exp = "2026-12-06T20:00:00Z"
        val before = SysforceTimeUtils.parseIso8601UtcMillis("2026-12-06T19:59:59Z")!!
        val after = SysforceTimeUtils.parseIso8601UtcMillis("2026-12-06T20:00:01Z")!!

        assertFalse(SysforceTimeUtils.isExpired(exp, before))
        assertTrue(SysforceTimeUtils.isExpired(exp, after))
    }

    @Test
    fun `parser handles manifest, localities, 404 NO_PUBLISHED_DATA, and demo package metadata`() {
        val manifestJson = """
            {
              "backend_version": "1.4.2",
              "model_version": "wrf-ancash-v2",
              "grid_version": "g-3km-v1",
              "data_available": true,
              "demo_window": {
                "active": true,
                "expires_at": "2026-12-06T22:00:00Z",
                "demo_label": "ventana-demo-1"
              }
            }
        """.trimIndent()
        val manifest = parser.parseManifest(manifestJson)
        assertEquals("1.4.2", manifest.backendVersion)
        assertEquals("wrf-ancash-v2", manifest.modelVersion)
        assertEquals("g-3km-v1", manifest.gridVersion)
        assertTrue(manifest.dataAvailable)
        assertTrue(manifest.hasDemoFlag)
        assertEquals("2026-12-06T22:00:00Z", manifest.demoWindow?.expiresAt)

        val localitiesJson = """
            {
              "localities": [
                {"id": "loc_huaraz", "name": "Huaraz", "region": "Áncash", "latitude": -9.5261, "longitude": -77.5288, "elevation_m": 3052, "is_demo": true},
                {"id": "loc_caraz", "name": "Caraz", "region": "Áncash", "is_demo": false}
              ]
            }
        """.trimIndent()
        val localities = parser.parseLocalities(localitiesJson)
        assertEquals(2, localities.size)
        assertEquals("loc_huaraz", localities[0].id)
        assertTrue(localities[0].hasDemoFlag)
        assertEquals("loc_caraz", localities[1].id)
        assertFalse(localities[1].hasDemoFlag)

        val errorJson = """{"detail": {"code": "NO_PUBLISHED_DATA", "message": "Sin publicaciones"}}"""
        val (code, msg) = parser.parseErrorDetail(errorJson)
        assertEquals("NO_PUBLISHED_DATA", code)
        assertEquals("Sin publicaciones", msg)

        val packageJson = """
            {
              "data_available": true,
              "quality": "demo",
              "is_demo": true,
              "demo_label": "synth-01",
              "valid_at": "2026120617",
              "expires_at": "2026-12-06T22:00:00Z",
              "model_version": "wrf-ancash-v2",
              "grid_version": "g-3km-v1",
              "locality": {"id": "loc_huaraz", "name": "Huaraz", "elevation_m": 3052},
              "latest_estimate": {
                "temperature_c": 14.2,
                "humidity_pct": 61,
                "wind_speed_kmh": 15.0,
                "source_type": "model_estimate",
                "valid_at": "2026120617"
              },
              "hourly_history": [
                {"valid_at": "2026120615", "temperature_c": 12.0, "humidity_pct": 65, "wind_speed_kmh": 10.0}
              ],
              "daily_history": [],
              "nearby_localities": [],
              "alerts": []
            }
        """.trimIndent()
        val pkg = parser.parseLocalityPackage("loc_huaraz", packageJson)
        assertTrue(pkg.dataAvailable)
        assertTrue(pkg.hasDemoFlag)
        assertEquals("synth-01", pkg.demoLabel)
        assertEquals("wrf-ancash-v2", pkg.modelVersion)
        assertEquals("g-3km-v1", pkg.gridVersion)
        assertEquals(DataSourceKind.DEMO, pkg.latestEstimate?.sourceKind)
        assertEquals(14.2f, pkg.latestEstimate?.tempCelsius ?: 0f, 0.01f)
        assertEquals("15:00", pkg.hourlyHistory.first().label)
    }

    @Test
    fun `coordinator handles NO_PUBLISHED_DATA without creating fallback weather values`() = runTest {
        val fake = FakeSysforceDataSource(
            manifestResult = SysforceResult.Success(
                SysforceManifest(
                    backendVersion = "1.0.0",
                    modelVersion = "m1",
                    gridVersion = "g1",
                    dataAvailable = false,
                    demoWindow = DemoWindowInfo(active = false, expiresAt = null, demoLabel = null),
                    isDemo = false,
                    quality = null,
                    demoLabel = null,
                    validAt = null,
                    expiresAt = null
                )
            ),
            localitiesResult = SysforceResult.Success(
                listOf(
                    SysforceLocality("loc_huaraz", "Huaraz", "Áncash", -9.52, -77.52, 3052, false, null, null, false, null, null, null, null)
                )
            ),
            packageProvider = {
                SysforceResult.NoPublishedData("NO_PUBLISHED_DATA", "Sin datos publicados")
            }
        )

        val coordinator = SysforceCoordinator(
            dataSource = fake,
            scope = this,
            enableExpiryTicker = false
        )
        coordinator.refreshAll(preferredLocalityName = "Huaraz")
        advanceUntilIdle()

        val state = coordinator.state.value
        assertEquals(true, state.isBackendHealthy)
        assertFalse(state.isDataAvailable)
        assertTrue(state.packageState is LoadState.NoData)
        assertNull(state.currentPackage)
        assertFalse(state.isShowingDemoData)
    }

    @Test
    fun `coordinator cancels stale locality package request when switching localities`() = runTest(StandardTestDispatcher()) {
        val gateHuaraz = CompletableDeferred<SysforceResult<SysforceLocalityPackage>>()
        val fake = FakeSysforceDataSource(
            manifestResult = SysforceResult.Success(
                SysforceManifest("1.0", "m1", "g1", true, null, false, "published", null, "2026120617", null)
            ),
            localitiesResult = SysforceResult.Success(
                listOf(
                    SysforceLocality("loc_huaraz", "Huaraz", "Áncash", -9.52, -77.52, 3052, false, "published", null, true, "2026120617", null, "m1", "g1"),
                    SysforceLocality("loc_yungay", "Yungay", "Áncash", -9.13, -77.74, 2458, false, "published", null, true, "2026120617", null, "m1", "g1")
                )
            ),
            packageProvider = { id ->
                if (id == "loc_huaraz") {
                    gateHuaraz.await()
                } else {
                    SysforceResult.Success(samplePackage("loc_yungay", "Yungay", 18.5f, isDemo = false, expiresAt = null))
                }
            }
        )

        val coordinator = SysforceCoordinator(
            dataSource = fake,
            scope = this,
            enableExpiryTicker = false
        )
        coordinator.refreshAll(preferredLocalityName = "Huaraz")
        advanceUntilIdle() // stops suspended waiting on Huaraz package

        // User switches to Yungay before Huaraz completes
        coordinator.selectLocality("loc_yungay", "Yungay")
        advanceUntilIdle()

        // Even if Huaraz somehow tried to deliver late, selected remains Yungay
        gateHuaraz.complete(
            SysforceResult.Success(samplePackage("loc_huaraz", "Huaraz", 11.0f, isDemo = false, expiresAt = null))
        )
        advanceUntilIdle()

        val state = coordinator.state.value
        assertEquals("loc_yungay", state.selectedLocalityId)
        assertEquals("Yungay", state.currentPackage?.locality?.name)
        assertEquals(18.5f, state.currentPackage?.latestEstimate?.tempCelsius ?: 0f, 0.01f)
    }

    @Test
    fun `coordinator displays demo badge when active and purges demo cache when window expires`() = runTest {
        var nowMillis = SysforceTimeUtils.parseIso8601UtcMillis("2026-12-06T18:00:00Z")!!
        val expiresAt = "2026-12-06T19:00:00Z"

        val fake = FakeSysforceDataSource(
            manifestResult = SysforceResult.Success(
                SysforceManifest(
                    backendVersion = "1.0",
                    modelVersion = "demo-v1",
                    gridVersion = "grid-v1",
                    dataAvailable = true,
                    demoWindow = DemoWindowInfo(active = true, expiresAt = expiresAt, demoLabel = "prueba-2h"),
                    isDemo = true,
                    quality = "demo",
                    demoLabel = "prueba-2h",
                    validAt = "2026120618",
                    expiresAt = expiresAt
                )
            ),
            localitiesResult = SysforceResult.Success(
                listOf(
                    SysforceLocality("loc_huaraz", "Huaraz", "Áncash", -9.52, -77.52, 3052, true, "demo", "prueba-2h", true, "2026120618", expiresAt, "demo-v1", "grid-v1")
                )
            ),
            mapManifestResult = SysforceResult.Success(
                SysforceMapManifest("2026120618", expiresAt, "demo-v1", "grid-v1", "demo", true, "prueba-2h", true, listOf(SysforceMapLayerInfo("t", "Temp", null, null, null, null)), null, null, null, null)
            ),
            packageProvider = {
                SysforceResult.Success(samplePackage("loc_huaraz", "Huaraz", 15.0f, isDemo = true, expiresAt = expiresAt))
            }
        )

        val coordinator = SysforceCoordinator(
            dataSource = fake,
            scope = this,
            nowMillisProvider = { nowMillis },
            enableExpiryTicker = false
        )
        coordinator.refreshAll(preferredLocalityName = "Huaraz")
        advanceUntilIdle()

        assertTrue(coordinator.state.value.isShowingDemoData)
        assertEquals("Datos de prueba", SYSFORCE_DEMO_BADGE_TEXT)
        assertEquals(15.0f, coordinator.state.value.currentPackage?.latestEstimate?.tempCelsius ?: 0f, 0.01f)

        // Advance clock past expires_at and enforce expiry
        nowMillis = SysforceTimeUtils.parseIso8601UtcMillis("2026-12-06T19:00:05Z")!!
        val purged = coordinator.enforceDemoExpiry()
        assertTrue(purged)

        val afterState = coordinator.state.value
        assertTrue(afterState.demoExpiredNotice)
        assertNull(afterState.currentPackage)
        assertNull(afterState.currentMapManifest)
        assertTrue(afterState.localities.isEmpty())
        assertTrue(afterState.packageState is LoadState.NoData)
    }

    @Test
    fun `parser handles nested alerts map, mps wind speed, and nested values object`() {
        val packageJson = """
            {
              "data": {
                "data_available": true,
                "locality": {"id": "demo-caraz", "name": "demo - Caraz", "elevation_m": 2256},
                "latest_estimate": {
                  "valid_at": "2026-12-06T17:00:00Z",
                  "values": {
                    "temperature_c": 16.5,
                    "relative_humidity": 52,
                    "wind_speed_ms": 5.0
                  }
                },
                "alerts": {
                  "active": [
                    {"id": "a1", "title": "Helada nocturna", "value": -1.5, "summary": "Descenso térmico"}
                  ],
                  "past": [
                    {"id": "a0", "title": "Viento fuerte", "summary": "Finalizado"}
                  ]
                }
              }
            }
        """.trimIndent()

        val pkg = parser.parseLocalityPackage("demo-caraz", packageJson)
        assertTrue(pkg.dataAvailable)
        assertEquals("demo - Caraz", pkg.locality?.name)
        assertEquals(16.5f, pkg.latestEstimate?.tempCelsius ?: 0f, 0.01f)
        assertEquals(52, pkg.latestEstimate?.humidityPercent)
        assertEquals(18.0f, pkg.latestEstimate?.windKmh ?: 0f, 0.01f)
        assertEquals(2, pkg.alerts.size)
        assertTrue(pkg.alerts[0].isActive)
        assertEquals("Helada nocturna", pkg.alerts[0].title)
        assertFalse(pkg.alerts[1].isActive)
        assertEquals("17:00 UTC", SysforceTimeUtils.formatCompactUtcShort(pkg.latestEstimate?.validAt))
    }

    @Test
    fun `coordinator enriches package from latest endpoint when package omits latest_estimate`() = runTest {
        val pkgWithoutLatest = SysforceLocalityPackage(
            localityId = "demo-caraz",
            locality = SysforceLocality("demo-caraz", "demo - Caraz", "Áncash", -9.04, -77.81, 2256, true, "demo", null, true, "2026120617", null, null, null),
            dataAvailable = true,
            latestEstimate = null,
            hourlyHistory = emptyList(),
            dailyHistory = emptyList(),
            nearbyLocalities = emptyList(),
            alerts = emptyList(),
            mapManifest = null,
            quality = "demo",
            isDemo = true,
            demoLabel = null,
            expiresAt = null,
            validAt = "2026120617",
            modelVersion = null,
            gridVersion = null
        )
        val latestEst = SysforceEstimate(
            tempCelsius = 17.4f,
            humidityPercent = 58,
            windKmh = 11f,
            windDirDeg = 90f,
            windDirLabel = "E",
            conditionDesc = "Despejado",
            feltLabel = "Templado",
            elevationMeters = 2256,
            validAt = "2026120617",
            expiresAt = null,
            quality = "demo",
            isDemo = true,
            demoLabel = null,
            modelVersion = "m1",
            gridVersion = "g1",
            sourceKind = DataSourceKind.DEMO
        )
        val fake = FakeSysforceDataSource(
            manifestResult = SysforceResult.Success(
                SysforceManifest("1.0", "m1", "g1", false, DemoWindowInfo(true, null, null), true, "demo", null, "2026120617", null)
            ),
            localitiesResult = SysforceResult.Success(
                listOf(pkgWithoutLatest.locality!!)
            ),
            packageProvider = { SysforceResult.Success(pkgWithoutLatest) },
            latestProvider = { SysforceResult.Success(latestEst) }
        )

        val coordinator = SysforceCoordinator(fake, this, enableExpiryTicker = false)
        coordinator.refreshAll(preferredLocalityName = "demo - Caraz")
        advanceUntilIdle()

        val state = coordinator.state.value
        assertTrue(state.isDataAvailable)
        assertEquals(17.4f, state.currentPackage?.latestEstimate?.tempCelsius ?: 0f, 0.01f)
    }

    @Test
    fun `coordinator keeps user locality selection when initial refreshAll finishes later`() = runTest(StandardTestDispatcher()) {
        val gateLocalities = CompletableDeferred<SysforceResult<List<SysforceLocality>>>()
        val fake = FakeSysforceDataSource(
            manifestResult = SysforceResult.Success(
                SysforceManifest("1.0", "m1", "g1", true, null, false, "published", null, "2026120617", null)
            ),
            localitiesResult = null,
            localitiesProvider = { gateLocalities.await() },
            packageProvider = { id ->
                if (id == "loc_caraz") {
                    SysforceResult.Success(samplePackage("loc_caraz", "demo - Caraz", 16.0f, isDemo = true, expiresAt = null))
                } else {
                    SysforceResult.Success(samplePackage("loc_huaraz", "Huaraz", 11.0f, isDemo = false, expiresAt = null))
                }
            }
        )

        val coordinator = SysforceCoordinator(fake, this, enableExpiryTicker = false)
        coordinator.refreshAll(preferredLocalityName = "Huaraz")
        advanceUntilIdle() // suspended awaiting localities

        // User chooses Caraz before initial refresh finishes
        coordinator.selectLocality("loc_caraz", "demo - Caraz")
        advanceUntilIdle()

        // Initial localities load finishes now -> must NOT revert back to Huaraz
        gateLocalities.complete(
            SysforceResult.Success(
                listOf(
                    SysforceLocality("loc_huaraz", "Huaraz", "Áncash", -9.52, -77.52, 3052, false, null, null, true, "2026120617", null, null, null),
                    SysforceLocality("loc_caraz", "demo - Caraz", "Áncash", -9.04, -77.81, 2256, true, "demo", null, true, "2026120617", null, null, null)
                )
            )
        )
        advanceUntilIdle()

        val state = coordinator.state.value
        assertEquals("loc_caraz", state.selectedLocalityId)
        assertEquals("demo - Caraz", state.selectedLocalityName)
        assertEquals(16.0f, state.currentPackage?.latestEstimate?.tempCelsius ?: 0f, 0.01f)
    }

    @Test
    fun `parser handles exact observed server schema with data_status, valid_time, quality objects, alerts, and npz manifest`() {
        val locJson = """
            {
              "items": [
                {
                  "id": "demo-caraz",
                  "name": "DEMO — Caraz",
                  "region": "DEMO — datos sintéticos",
                  "latitude": -9.047,
                  "longitude": -77.811,
                  "elevation_m": 2256,
                  "grid_row": 50,
                  "grid_col": 8,
                  "is_demo": true,
                  "demo_label": "DEMO — datos sintéticos"
                }
              ],
              "total": 1,
              "limit": 500,
              "offset": 0
            }
        """.trimIndent()
        val locs = parser.parseLocalities(locJson)
        assertEquals(1, locs.size)
        assertEquals("demo-caraz", locs[0].id)
        assertEquals(50, locs[0].gridRow)
        assertEquals(8, locs[0].gridCol)
        assertNull(locs[0].region) // technical demo region scrubbed

        val cleanList = com.example.ui.state.SysforceLocalityMapper.toMappedList(locs)
        assertEquals("Caraz", cleanList[0].mapProfile.name)
        assertTrue(cleanList[0].isDemo)

        val pkgJson = """
            {
              "locality_id": "demo-caraz",
              "is_demo": true,
              "data_status": "available",
              "valid_at": "2026120704",
              "locality": {
                "id": "demo-caraz",
                "name": "DEMO — Caraz",
                "region": "DEMO — datos sintéticos",
                "latitude": -9.047,
                "longitude": -77.811
              },
              "latest_estimate": {
                "valid_time": "2026120704",
                "quality_status": "demo",
                "is_demo": true,
                "quality": {
                  "is_demo": true,
                  "label": "DEMO — datos sintéticos",
                  "expires_at": "2026-12-07T07:42:52Z"
                },
                "values": {
                  "temperature_c": 14.62,
                  "relative_humidity_pct": 60.7,
                  "wind_speed_kmh": 8.66,
                  "wind_direction_deg": 345.8
                }
              },
              "alerts": [],
              "map_manifest": {
                "url": "/v1/maps/latest/manifest",
                "static_asset_id": "cordillera-v1"
              }
            }
        """.trimIndent()
        val pkg = parser.parseLocalityPackage("demo-caraz", pkgJson)
        assertTrue(pkg.dataAvailable)
        assertTrue(pkg.hasDemoFlag)
        assertEquals(14.62f, pkg.latestEstimate?.tempCelsius ?: 0f, 0.01f)
        assertEquals(61, pkg.latestEstimate?.humidityPercent)
        assertEquals(8.66f, pkg.latestEstimate?.windKmh ?: 0f, 0.01f)
        assertEquals("2026120704", pkg.latestEstimate?.validAt)
        assertEquals("/v1/maps/latest/manifest", pkg.mapManifest?.manifestUrl)

        val alertsJson = """{"locality_id":"demo-caraz","items":[]}"""
        val alerts = parser.parseAlertsResponse("demo-caraz", "Caraz", alertsJson)
        assertTrue(alerts.isEmpty())

        val mapManifestJson = """
            {
              "valid_at": "2026120704",
              "model_version": "downscale-v1",
              "grid_version": "wrf-v1",
              "is_demo": true,
              "gfs_grid": {
                "url": "/v1/maps/latest/gfs.npz",
                "npz_key": "X",
                "shape": [17, 13, 4],
                "row_order": "north_to_south"
              },
              "output_grid": {
                "url": "/v1/maps/latest/prediction.npz",
                "npz_key": "prediction",
                "shape": [70, 35, 4],
                "row_order": "south_to_north"
              },
              "terrain": {
                "url": "/v1/static/dem.npz",
                "npz_key": "dem",
                "shape": [70, 35]
              }
            }
        """.trimIndent()
        val mm = parser.parseMapManifest(mapManifestJson)
        assertEquals("/v1/maps/latest/gfs.npz", mm.gfsGridRef?.url)
        assertEquals("X", mm.gfsGridRef?.assetKey)
        assertEquals(true, mm.gfsGridRef?.row0IsNorth)
        assertEquals("/v1/maps/latest/prediction.npz", mm.outputGridRef?.url)
        assertEquals("prediction", mm.outputGridRef?.assetKey)
        assertEquals(false, mm.outputGridRef?.row0IsNorth)
        assertEquals("/v1/static/dem.npz", mm.terrainRef?.url)
        assertEquals("dem", mm.terrainRef?.assetKey)
    }

    @Test
    fun `npz parser decodes float32 3D grids and WeatherGrid2D converts Kelvin and UV wind accurately`() {
        val rows = 2
        val cols = 2
        val channels = 4
        // Cell (0,0): RH=65, T=283.15K (10C), U=3, V=4 (5 m/s = 18 km/h)
        // Cell (1,1): RH=80, T=273.15K (0C), U=0, V=0
        val floats = FloatArray(rows * cols * channels)
        floats[0] = 65f; floats[1] = 283.15f; floats[2] = 3f; floats[3] = 4f
        val base11 = ((1 * cols) + 1) * channels
        floats[base11] = 80f; floats[base11 + 1] = 273.15f; floats[base11 + 2] = 0f; floats[base11 + 3] = 0f

        val npzBytes = buildSingleEntryNpz("prediction.npy", intArrayOf(rows, cols, channels), floats)
        val parsed = com.example.data.remote.NpzParser.parseNpz(npzBytes)
        val arr = parsed["prediction"]!!
        assertEquals(3, arr.shape.size)
        assertEquals(2, arr.shape[0])
        assertEquals(2, arr.shape[1])
        assertEquals(4, arr.shape[2])

        val grid = com.example.data.remote.WeatherGrid2D(
            rows = 2,
            cols = 2,
            channels = 4,
            row0IsNorth = false, // row 0 is south
            bounds = com.example.data.remote.GridBounds(),
            data = arr.data
        )
        assertEquals(10.0f, grid.temperatureCelsiusAt(0, 0) ?: -99f, 0.05f)
        assertEquals(65.0f, grid.humidityPctAt(0, 0) ?: -99f, 0.05f)
        assertEquals(18.0f, grid.windKmhAt(0, 0) ?: -99f, 0.05f)
        assertEquals(0.0f, grid.temperatureCelsiusAt(1, 1) ?: -99f, 0.05f)

        // With row0IsNorth=false, southern half maps to row 0 and northern half maps to row 1
        val southWestRc = grid.rowColForLatLon(-10.0, -77.9)
        assertEquals(0 to 0, southWestRc)
        val northEastRc = grid.rowColForLatLon(-8.6, -77.2)
        assertEquals(1 to 1, northEastRc)
    }

    @Test
    fun `npz parser skips U10 string metadata entries and terrain descriptor resolves asset url and bounds`() {
        val zipOut = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zipOut).use { zos ->
            // 1) Write valid_time.npy with <U10 dtype (just like real backend output_grid)
            val u10Dict = "{'descr': '<U10', 'fortran_order': False, 'shape': (), }"
            val u10Pad = (16 - ((10 + u10Dict.length + 1) % 16)) % 16
            val u10Hdr = (u10Dict + " ".repeat(u10Pad) + "\n").toByteArray(Charsets.US_ASCII)
            zos.putNextEntry(java.util.zip.ZipEntry("valid_time.npy"))
            zos.write(byteArrayOf(0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte(), 1, 0))
            zos.write(u10Hdr.size and 0xFF)
            zos.write((u10Hdr.size shr 8) and 0xFF)
            zos.write(u10Hdr)
            zos.write(ByteArray(40)) // 10 UTF-32 chars
            zos.closeEntry()

            // 2) Write numeric prediction.npy
            val floats = FloatArray(70 * 35 * 4) { 285.15f }
            val pDict = "{'descr': '<f4', 'fortran_order': False, 'shape': (70, 35, 4), }"
            val pPad = (16 - ((10 + pDict.length + 1) % 16)) % 16
            val pHdr = (pDict + " ".repeat(pPad) + "\n").toByteArray(Charsets.US_ASCII)
            zos.putNextEntry(java.util.zip.ZipEntry("prediction.npy"))
            zos.write(byteArrayOf(0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte(), 1, 0))
            zos.write(pHdr.size and 0xFF)
            zos.write((pHdr.size shr 8) and 0xFF)
            zos.write(pHdr)
            val bb = java.nio.ByteBuffer.allocate(floats.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            floats.forEach { bb.putFloat(it) }
            zos.write(bb.array())
            zos.closeEntry()
        }

        val parsed = com.example.data.remote.NpzParser.parseNpz(zipOut.toByteArray())
        assertTrue(parsed.containsKey("prediction"))
        assertFalse(parsed.containsKey("valid_time"))
        assertEquals(70, parsed["prediction"]!!.shape[0])
        assertEquals(35, parsed["prediction"]!!.shape[1])

        // Verify manifest columns + row0 parsing AND /v1/terrain/dem-v1 descriptor parsing
        val realManifest = """
            {
              "valid_at": "2026120704",
              "is_demo": true,
              "gfs_grid": {"id": "gfs-v1", "rows": 17, "columns": 13, "row0": "north", "url": "/v1/assets/abc"},
              "output_grid": {"id": "wrf-v1", "rows": 70, "columns": 35, "row0": "south", "url": "/v1/assets/def"},
              "terrain": {"id": "dem-v1", "url": "/v1/terrain/dem-v1"}
            }
        """.trimIndent()
        val mm = parser.parseMapManifest(realManifest)
        assertEquals(13, mm.gfsGridRef?.cols)
        assertEquals(true, mm.gfsGridRef?.row0IsNorth)
        assertEquals(35, mm.outputGridRef?.cols)
        assertEquals(false, mm.outputGridRef?.row0IsNorth)
        assertEquals("/v1/terrain/dem-v1", mm.terrainRef?.url)

        val terrainJson = """
            {
              "id": "dem-v1",
              "url": "/v1/assets/static-grid-v1",
              "metadata": {
                "dem_shape": [70, 35],
                "gfs_lat_centers": [-7.25, -11.25],
                "gfs_lon_centers": [-79.0, -76.0],
                "wrf_lat_centers": [-10.2642, -8.4031],
                "wrf_lon_centers": [-78.0330, -77.1036]
              }
            }
        """.trimIndent()
        val td = parser.parseTerrainDescriptor(terrainJson)
        assertEquals("/v1/assets/static-grid-v1", td.assetUrl)
        assertEquals(70, td.demRows)
        assertEquals(35, td.demCols)
        assertEquals(-7.25 + 2.0, td.gfsBounds!!.northLat, 0.01)
    }

    @Test
    fun `WeatherFieldRenderer bilinearly interpolates, aligns north-south rows, and applies DEM hillshade`() {
        val bounds = com.example.data.remote.GridBounds(
            northLat = -8.5,
            southLat = -10.0,
            eastLon = -77.1,
            westLon = -78.0
        )
        // 4x4 grid with row0IsNorth = false: row 0 (South) = warm 18C valley, row 3 (North) = cold -1C peak
        val rows = 4
        val cols = 4
        val outData = FloatArray(rows * cols * 4)
        val demData = FloatArray(rows * cols)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val base = (r * cols + c) * 4
                val tempC = if (r <= 1) 18.0f else -1.0f
                outData[base] = 60f
                outData[base + 1] = tempC + 273.15f
                outData[base + 2] = 2f
                outData[base + 3] = 1f
                // Ridge rising sharply in the center-east column (cols 2..3) to trigger NW hillshade contrast
                demData[r * cols + c] = if (c >= 2) 5200f else 1800f
            }
        }
        val weatherGrid = com.example.data.remote.WeatherGrid2D(rows, cols, 4, row0IsNorth = false, bounds = bounds, data = outData)
        val demGrid = com.example.data.remote.WeatherGrid2D(rows, cols, 1, row0IsNorth = false, bounds = bounds, data = demData)

        // Bilinear sample midpoint between warm south row 1 and cold north row 2 -> ~8.5C
        val midTemp = com.example.ui.components.WeatherFieldRenderer.bilinearSample(
            weatherGrid,
            lat = -9.25,
            lon = -77.55
        ) { r, c -> weatherGrid.temperatureCelsiusAt(r, c) }!!
        assertEquals(8.5f, midTemp, 0.4f)

        val buf = com.example.ui.components.WeatherFieldRenderer.renderTerrainFusedPixels(
            primaryGrid = weatherGrid,
            demGrid = demGrid,
            layer = com.example.data.model.WeatherLayer.TEMP,
            outWidth = 40,
            outHeight = 60
        )
        assertEquals(-1.0f, buf.minValue, 0.05f)
        assertEquals(18.0f, buf.maxValue, 0.05f)

        // North row (py = 4) should be cold blue-cyan (B > R)
        val northPixel = buf.pixels[4 * buf.width + 10]
        val northR = (northPixel ushr 16) and 0xFF
        val northB = northPixel and 0xFF
        assertTrue("Expected cool blue dominance in north peak row, R=$northR B=$northB", northB > northR)

        // South row (py = 55) should be warm orange-red (R > B)
        val southPixel = buf.pixels[55 * buf.width + 10]
        val southR = (southPixel ushr 16) and 0xFF
        val southB = southPixel and 0xFF
        assertTrue("Expected warm red dominance in south valley row, R=$southR B=$southB", southR > southB)

        // Hillshade contrast: sunlit slope facing NW (around col ~17) vs flat valley (col ~4) should modulate luminance
        val valleyPixel = buf.pixels[50 * buf.width + 4]
        val slopePixel = buf.pixels[50 * buf.width + 18]
        assertTrue(valleyPixel != slopePixel)
    }

    private fun buildSingleEntryNpz(entryName: String, shape: IntArray, data: FloatArray): ByteArray {
        val dict = "{'descr': '<f4', 'fortran_order': False, 'shape': (${shape.joinToString(", ")}), }"
        val preambleLen = 10
        val rawHeaderBytes = (dict + "\n").toByteArray(Charsets.US_ASCII)
        val padLen = (16 - ((preambleLen + rawHeaderBytes.size) % 16)) % 16
        val headerStr = dict + " ".repeat(padLen) + "\n"
        val headerBytes = headerStr.toByteArray(Charsets.US_ASCII)

        val npyOut = java.io.ByteArrayOutputStream()
        npyOut.write(byteArrayOf(0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte()))
        npyOut.write(1)
        npyOut.write(0)
        npyOut.write(headerBytes.size and 0xFF)
        npyOut.write((headerBytes.size shr 8) and 0xFF)
        npyOut.write(headerBytes)

        val bb = java.nio.ByteBuffer.allocate(data.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.forEach { bb.putFloat(it) }
        npyOut.write(bb.array())

        val zipOut = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry(entryName))
            zos.write(npyOut.toByteArray())
            zos.closeEntry()
        }
        return zipOut.toByteArray()
    }

    private fun samplePackage(
        id: String,
        name: String,
        tempC: Float,
        isDemo: Boolean,
        expiresAt: String?
    ): SysforceLocalityPackage = SysforceLocalityPackage(
        localityId = id,
        locality = SysforceLocality(id, name, "Áncash", -9.5, -77.5, 3052, isDemo, if (isDemo) "demo" else "published", if (isDemo) "prueba" else null, true, "2026120617", expiresAt, "m1", "g1"),
        dataAvailable = true,
        latestEstimate = SysforceEstimate(
            tempCelsius = tempC,
            humidityPercent = 55,
            windKmh = 12f,
            windDirDeg = 45f,
            windDirLabel = "NE",
            conditionDesc = "Estimado",
            feltLabel = "Fresco",
            elevationMeters = 3052,
            validAt = "2026120617",
            expiresAt = expiresAt,
            quality = if (isDemo) "demo" else "published",
            isDemo = isDemo,
            demoLabel = if (isDemo) "prueba" else null,
            modelVersion = "m1",
            gridVersion = "g1",
            sourceKind = if (isDemo) DataSourceKind.DEMO else DataSourceKind.MODEL_ESTIMATE
        ),
        hourlyHistory = emptyList(),
        dailyHistory = emptyList(),
        nearbyLocalities = emptyList(),
        alerts = emptyList(),
        mapManifest = null,
        quality = if (isDemo) "demo" else "published",
        isDemo = isDemo,
        demoLabel = if (isDemo) "prueba" else null,
        expiresAt = expiresAt,
        validAt = "2026120617",
        modelVersion = "m1",
        gridVersion = "g1"
    )

    private class FakeSysforceDataSource(
        private val healthResult: SysforceResult<Boolean> = SysforceResult.Success(true),
        private val manifestResult: SysforceResult<SysforceManifest>,
        private val localitiesResult: SysforceResult<List<SysforceLocality>>? = null,
        private val localitiesProvider: (suspend () -> SysforceResult<List<SysforceLocality>>)? = null,
        private val mapManifestResult: SysforceResult<SysforceMapManifest> = SysforceResult.NoPublishedData("NO_PUBLISHED_DATA", "Sin mapa"),
        private val latestProvider: (suspend (String) -> SysforceResult<SysforceEstimate>)? = null,
        private val packageProvider: suspend (String) -> SysforceResult<SysforceLocalityPackage>
    ) : SysforceDataSource {
        override suspend fun checkHealth(): SysforceResult<Boolean> = healthResult
        override suspend fun fetchManifest(): SysforceResult<SysforceManifest> = manifestResult
        override suspend fun fetchLocalities(limit: Int): SysforceResult<List<SysforceLocality>> =
            localitiesProvider?.invoke() ?: localitiesResult!!
        override suspend fun fetchLocalityPackage(localityId: String): SysforceResult<SysforceLocalityPackage> =
            packageProvider(localityId)
        override suspend fun fetchLocalityLatest(localityId: String): SysforceResult<SysforceEstimate> =
            latestProvider?.invoke(localityId) ?: SysforceResult.NoPublishedData("NO_PUBLISHED_DATA", "Sin dato")
        override suspend fun fetchLatestMapManifest(): SysforceResult<SysforceMapManifest> = mapManifestResult
    }
}
