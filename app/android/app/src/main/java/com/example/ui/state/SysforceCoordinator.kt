package com.example.ui.state

import com.example.data.remote.DataSourceKind
import com.example.data.remote.DemoWindowInfo
import com.example.data.remote.LoadState
import com.example.data.remote.ServerMapGridBundle
import com.example.data.remote.SysforceLocality
import com.example.data.remote.SysforceLocalityPackage
import com.example.data.remote.SysforceManifest
import com.example.data.remote.SysforceMapManifest
import com.example.data.remote.SysforceResult
import com.example.data.remote.SysforceTimeUtils
import com.example.data.repository.SysforceDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.Normalizer

const val SYSFORCE_DEMO_BADGE_TEXT = "Datos de prueba"

data class SysforceUiState(
    val isCheckingHealth: Boolean = false,
    val isBackendHealthy: Boolean? = null,
    val healthMessage: String? = null,
    val manifestState: LoadState<SysforceManifest> = LoadState.Idle,
    val localitiesState: LoadState<List<SysforceLocality>> = LoadState.Idle,
    val packageState: LoadState<SysforceLocalityPackage> = LoadState.Idle,
    val mapManifestState: LoadState<SysforceMapManifest> = LoadState.Idle,
    val mapGridsState: LoadState<ServerMapGridBundle> = LoadState.Idle,
    val selectedLocalityId: String? = null,
    val selectedLocalityName: String = "Huaraz",
    val demoExpiredNotice: Boolean = false,
    val lastSyncUtcLabel: String = "Sin sincronizar"
) {
    val manifest: SysforceManifest?
        get() = (manifestState as? LoadState.Success)?.data

    val localities: List<SysforceLocality>
        get() = (localitiesState as? LoadState.Success)?.data.orEmpty()

    val currentPackage: SysforceLocalityPackage?
        get() = (packageState as? LoadState.Success)?.data

    val currentMapManifest: SysforceMapManifest?
        get() = (mapManifestState as? LoadState.Success)?.data

    val currentMapGrids: ServerMapGridBundle?
        get() = (mapGridsState as? LoadState.Success)?.data

    val selectedLocality: SysforceLocality?
        get() = localities.firstOrNull {
            (selectedLocalityId != null && it.id == selectedLocalityId) ||
                SysforceLocalityMapper.cleanDisplayName(it.name)
                    .equals(SysforceLocalityMapper.cleanDisplayName(selectedLocalityName), ignoreCase = true) ||
                it.name.equals(selectedLocalityName, ignoreCase = true)
        }

    val isLoadingAny: Boolean
        get() = isCheckingHealth ||
            manifestState is LoadState.Loading ||
            localitiesState is LoadState.Loading ||
            packageState is LoadState.Loading ||
            mapGridsState is LoadState.Loading

    fun hasDemoContent(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val demoWin = manifest?.demoWindow
        val demoWindowActive = demoWin?.active == true &&
            !SysforceTimeUtils.isExpired(demoWin.expiresAt, nowMillis)
        return demoWindowActive ||
            (manifest?.hasDemoFlag == true && demoWin?.active != false) ||
            (currentPackage?.hasDemoFlag == true) ||
            (currentMapManifest?.hasDemoFlag == true) ||
            (currentMapGrids?.isDemo == true) ||
            (selectedLocality?.hasDemoFlag == true)
    }

    val isShowingDemoData: Boolean
        get() = hasDemoContent()

    val activeDemoLabel: String?
        get() = listOfNotNull(
            currentPackage?.demoLabel,
            currentPackage?.latestEstimate?.demoLabel,
            manifest?.demoWindow?.demoLabel,
            manifest?.demoLabel,
            currentMapManifest?.demoLabel,
            selectedLocality?.demoLabel
        ).firstOrNull { it.isNotBlank() }

    val activeDemoExpiresAt: String?
        get() = listOfNotNull(
            currentPackage?.expiresAt,
            currentPackage?.latestEstimate?.expiresAt,
            manifest?.demoWindow?.expiresAt,
            manifest?.expiresAt,
            currentMapManifest?.expiresAt,
            selectedLocality?.expiresAt
        ).firstOrNull { it.isNotBlank() }

    val activeSourceKind: DataSourceKind?
        get() = when {
            isShowingDemoData -> DataSourceKind.DEMO
            currentPackage?.latestEstimate != null -> currentPackage?.latestEstimate?.sourceKind
            currentPackage?.dataAvailable == true -> DataSourceKind.PUBLISHED
            else -> null
        }

    val isDataAvailable: Boolean
        get() {
            val pkg = currentPackage ?: return false
            if (!pkg.dataAvailable) return false
            val manifestBlocked = manifest?.dataAvailable == false && !hasDemoContent()
            return !manifestBlocked
        }
}

class SysforceCoordinator(
    private val dataSource: SysforceDataSource,
    private val scope: CoroutineScope,
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() },
    enableExpiryTicker: Boolean = true
) {
    private val _state = MutableStateFlow(SysforceUiState())
    val state: StateFlow<SysforceUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null
    private var packageJob: Job? = null
    private var gridJob: Job? = null
    private var expiryTickerJob: Job? = null
    private var selectionEpoch: Long = 0L

    init {
        if (enableExpiryTicker) {
            expiryTickerJob = scope.launch {
                while (isActive) {
                    delay(15_000L)
                    enforceDemoExpiry()
                }
            }
        }
    }

    fun refreshAll(
        preferredLocalityId: String? = null,
        preferredLocalityName: String? = null
    ) {
        refreshJob?.cancel()
        packageJob?.cancel()
        gridJob?.cancel()
        val capturedEpoch = ++selectionEpoch

        refreshJob = scope.launch {
            val targetName = preferredLocalityName?.takeIf { it.isNotBlank() }
                ?: _state.value.selectedLocalityName
            val targetIdHint = preferredLocalityId ?: _state.value.selectedLocalityId

            _state.update {
                it.copy(
                    isCheckingHealth = true,
                    manifestState = LoadState.Loading,
                    localitiesState = LoadState.Loading,
                    mapManifestState = LoadState.Loading,
                    selectedLocalityName = targetName
                )
            }

            val healthDeferred = async { dataSource.checkHealth() }
            val manifestDeferred = async { dataSource.fetchManifest() }
            val localitiesDeferred = async { dataSource.fetchLocalities(500) }
            val mapManifestDeferred = async { dataSource.fetchLatestMapManifest() }

            val healthResult = healthDeferred.await()
            val manifestResult = manifestDeferred.await()
            val localitiesResult = localitiesDeferred.await()
            val mapManifestResult = mapManifestDeferred.await()

            val now = nowMillisProvider()

            val (healthy, healthMsg) = when (healthResult) {
                is SysforceResult.Success -> healthResult.data to if (healthResult.data) {
                    "Servicio meteorológico en línea"
                } else {
                    "El servidor respondió con estado no disponible."
                }
                is SysforceResult.NoPublishedData -> false to healthResult.message
                is SysforceResult.NetworkError -> false to healthResult.message
            }

            val rawManifestState: LoadState<SysforceManifest> = when (manifestResult) {
                is SysforceResult.Success -> LoadState.Success(manifestResult.data)
                is SysforceResult.NoPublishedData -> LoadState.NoData(manifestResult.code, manifestResult.message)
                is SysforceResult.NetworkError -> LoadState.Error(manifestResult.message)
            }

            val manifestObj = (rawManifestState as? LoadState.Success)?.data
            val demoPurgeNeeded = shouldPurgeDemo(manifestObj, now)

            val nextLocalitiesState: LoadState<List<SysforceLocality>> = when (localitiesResult) {
                is SysforceResult.Success -> {
                    val items = if (demoPurgeNeeded) {
                        localitiesResult.data.filterNot { it.hasDemoFlag }
                    } else {
                        localitiesResult.data
                    }
                    if (items.isEmpty() && localitiesResult.data.isNotEmpty() && demoPurgeNeeded) {
                        LoadState.NoData(
                            "DEMO_EXPIRED",
                            "Los datos de prueba vencieron y fueron retirados."
                        )
                    } else {
                        LoadState.Success(items)
                    }
                }
                is SysforceResult.NoPublishedData -> LoadState.NoData(localitiesResult.code, localitiesResult.message)
                is SysforceResult.NetworkError -> LoadState.Error(localitiesResult.message)
            }

            val nextMapManifestState: LoadState<SysforceMapManifest> = when (mapManifestResult) {
                is SysforceResult.Success -> {
                    val mm = mapManifestResult.data
                    if (isEntryDemoExpired(mm.hasDemoFlag, mm.expiresAt, manifestObj?.demoWindow, now)) {
                        LoadState.NoData("DEMO_EXPIRED", "Los mapas de prueba vencieron y fueron retirados.")
                    } else {
                        LoadState.Success(mm)
                    }
                }
                is SysforceResult.NoPublishedData -> LoadState.NoData(mapManifestResult.code, mapManifestResult.message)
                is SysforceResult.NetworkError -> LoadState.Error(mapManifestResult.message)
            }

            val userChangedSelection = selectionEpoch != capturedEpoch
            val effectiveTargetId = if (userChangedSelection) _state.value.selectedLocalityId else targetIdHint
            val effectiveTargetName = if (userChangedSelection) _state.value.selectedLocalityName else targetName

            val resolvedLocality = resolveLocality(
                list = (nextLocalitiesState as? LoadState.Success)?.data.orEmpty(),
                idHint = effectiveTargetId,
                nameHint = effectiveTargetName
            )

            val nextSelectedId = resolvedLocality?.id ?: effectiveTargetId
            val nextSelectedName = resolvedLocality?.let {
                if (effectiveTargetName.equals(it.name, ignoreCase = true)) it.name else effectiveTargetName
            } ?: effectiveTargetName
            val syncStamp = SysforceTimeUtils.formatIsoUtc(currentIsoUtc(now))

            val existingPkg = _state.value.currentPackage
            val clearedStaleDemo = demoPurgeNeeded &&
                (existingPkg?.hasDemoFlag == true ||
                    _state.value.currentMapManifest?.hasDemoFlag == true ||
                    _state.value.currentMapGrids?.isDemo == true)

            _state.update { prev ->
                prev.copy(
                    isCheckingHealth = false,
                    isBackendHealthy = healthy,
                    healthMessage = healthMsg,
                    manifestState = rawManifestState,
                    localitiesState = nextLocalitiesState,
                    mapManifestState = nextMapManifestState,
                    mapGridsState = when {
                        clearedStaleDemo -> LoadState.NoData(
                            "DEMO_EXPIRED",
                            "Los mapas de prueba vencieron y fueron retirados."
                        )
                        nextMapManifestState is LoadState.NoData -> nextMapManifestState
                        nextMapManifestState is LoadState.Error -> nextMapManifestState
                        else -> prev.mapGridsState
                    },
                    selectedLocalityId = nextSelectedId,
                    selectedLocalityName = nextSelectedName,
                    demoExpiredNotice = clearedStaleDemo || (demoPurgeNeeded && prev.demoExpiredNotice),
                    packageState = if (clearedStaleDemo) {
                        LoadState.NoData("DEMO_EXPIRED", "La prueba temporal venció y los datos de prueba fueron retirados.")
                    } else {
                        prev.packageState
                    },
                    lastSyncUtcLabel = if (healthy) "Sincronizado · $syncStamp" else prev.lastSyncUtcLabel
                )
            }

            // Download spatial grids (GFS 17x13 + DEM 70x35 + AI prediction 70x35) if manifest is active
            val activeMm = (nextMapManifestState as? LoadState.Success)?.data
            if (activeMm != null) {
                launchGridBundleFetch(activeMm, manifestObj)
            }

            if (nextSelectedId != null) {
                fetchPackageInternal(nextSelectedId, nextSelectedName, manifestObj)
            } else {
                val locState = nextLocalitiesState
                _state.update {
                    it.copy(
                        packageState = when (locState) {
                            is LoadState.Error -> LoadState.Error(locState.message)
                            is LoadState.NoData -> locState
                            else -> LoadState.NoData(
                                "NO_PUBLISHED_DATA",
                                "No hay una localidad seleccionada disponible."
                            )
                        }
                    )
                }
            }
        }
    }

    fun selectLocality(localityId: String?, localityName: String) {
        val currentList = _state.value.localities
        val resolved = resolveLocality(currentList, localityId, localityName)
        val effectiveId = localityId ?: resolved?.id
        val effectiveName = resolved?.let {
            if (localityName.equals(it.name, ignoreCase = true)) it.name else localityName
        } ?: localityName

        selectionEpoch++
        packageJob?.cancel()

        if (effectiveId.isNullOrBlank()) {
            _state.update {
                it.copy(
                    selectedLocalityId = null,
                    selectedLocalityName = effectiveName,
                    packageState = LoadState.NoData(
                        "NO_PUBLISHED_DATA",
                        "No hay datos publicados disponibles para ${SysforceLocalityMapper.cleanDisplayName(effectiveName)}."
                    )
                )
            }
            return
        }

        _state.update {
            it.copy(
                selectedLocalityId = effectiveId,
                selectedLocalityName = effectiveName,
                packageState = LoadState.Loading
            )
        }

        packageJob = scope.launch {
            fetchPackageInternal(effectiveId, effectiveName, _state.value.manifest)
        }
    }

    fun selectLocalityByName(localityName: String) {
        val resolved = resolveLocality(_state.value.localities, null, localityName)
        selectLocality(resolved?.id, resolved?.name ?: localityName)
    }

    fun retryPackage() {
        val current = _state.value
        val id = current.selectedLocalityId
        if (id.isNullOrBlank()) {
            refreshAll(preferredLocalityName = current.selectedLocalityName)
        } else {
            selectLocality(id, current.selectedLocalityName)
            val mm = current.currentMapManifest
            if (mm != null && current.mapGridsState !is LoadState.Success) {
                launchGridBundleFetch(mm, current.manifest)
            }
        }
    }

    fun enforceDemoExpiry(): Boolean {
        val now = nowMillisProvider()
        val current = _state.value
        val manifestObj = current.manifest
        val demoWin = manifestObj?.demoWindow

        val pkg = current.currentPackage
        val mm = current.currentMapManifest
        val grids = current.currentMapGrids
        val locs = current.localities

        val windowExpired = demoWin != null && (!demoWin.active || SysforceTimeUtils.isExpired(demoWin.expiresAt, now))
        val pkgDemoExpired = pkg?.hasDemoFlag == true && (
            windowExpired || SysforceTimeUtils.isExpired(pkg.expiresAt ?: pkg.latestEstimate?.expiresAt, now)
            )
        val mapDemoExpired = (mm?.hasDemoFlag == true && (windowExpired || SysforceTimeUtils.isExpired(mm.expiresAt, now))) ||
            (grids?.isDemo == true && windowExpired)
        val locsHadExpiredDemo = locs.any {
            it.hasDemoFlag && (windowExpired || SysforceTimeUtils.isExpired(it.expiresAt, now))
        }

        if (!pkgDemoExpired && !mapDemoExpired && !locsHadExpiredDemo) {
            return false
        }

        _state.update { prev ->
            prev.copy(
                packageState = if (pkgDemoExpired) {
                    LoadState.NoData(
                        "DEMO_EXPIRED",
                        "Los datos de prueba vencieron y fueron retirados."
                    )
                } else {
                    prev.packageState
                },
                mapManifestState = if (mapDemoExpired) {
                    LoadState.NoData(
                        "DEMO_EXPIRED",
                        "El mapa de prueba venció y fue retirado."
                    )
                } else {
                    prev.mapManifestState
                },
                mapGridsState = if (mapDemoExpired) {
                    LoadState.NoData(
                        "DEMO_EXPIRED",
                        "Las grillas de prueba vencieron y fueron retiradas."
                    )
                } else {
                    prev.mapGridsState
                },
                localitiesState = if (locsHadExpiredDemo) {
                    val remaining = locs.filterNot { it.hasDemoFlag }
                    if (remaining.isEmpty()) {
                        LoadState.NoData("DEMO_EXPIRED", "Las localidades de prueba vencieron y fueron retiradas.")
                    } else {
                        LoadState.Success(remaining)
                    }
                } else {
                    prev.localitiesState
                },
                demoExpiredNotice = true
            )
        }
        return true
    }

    fun dismissDemoExpiredNotice() {
        _state.update { it.copy(demoExpiredNotice = false) }
    }

    private fun launchGridBundleFetch(
        manifest: SysforceMapManifest,
        serviceManifest: SysforceManifest?
    ) {
        gridJob?.cancel()
        gridJob = scope.launch {
            _state.update { it.copy(mapGridsState = LoadState.Loading) }
            val resolvedManifest = if (
                manifest.gfsGridRef == null &&
                manifest.outputGridRef == null &&
                manifest.terrainRef == null &&
                !manifest.manifestUrl.isNullOrBlank()
            ) {
                when (val fetched = dataSource.fetchMapManifestByUrl(manifest.manifestUrl)) {
                    is SysforceResult.Success -> {
                        _state.update { it.copy(mapManifestState = LoadState.Success(fetched.data)) }
                        fetched.data
                    }
                    is SysforceResult.NoPublishedData -> {
                        _state.update { it.copy(mapGridsState = LoadState.NoData(fetched.code, fetched.message)) }
                        return@launch
                    }
                    is SysforceResult.NetworkError -> {
                        _state.update { it.copy(mapGridsState = LoadState.Error(fetched.message)) }
                        return@launch
                    }
                }
            } else {
                manifest
            }

            val now = nowMillisProvider()
            if (isEntryDemoExpired(resolvedManifest.hasDemoFlag, resolvedManifest.expiresAt, serviceManifest?.demoWindow, now)) {
                _state.update {
                    it.copy(
                        mapGridsState = LoadState.NoData("DEMO_EXPIRED", "Las grillas de prueba vencieron.")
                    )
                }
                return@launch
            }

            val bundleRes = dataSource.fetchGridBundle(resolvedManifest)
            val nextGridState: LoadState<ServerMapGridBundle> = when (bundleRes) {
                is SysforceResult.Success -> LoadState.Success(bundleRes.data)
                is SysforceResult.NoPublishedData -> LoadState.NoData(bundleRes.code, bundleRes.message)
                is SysforceResult.NetworkError -> LoadState.Error(bundleRes.message)
            }
            _state.update { it.copy(mapGridsState = nextGridState) }
        }
    }

    private suspend fun fetchPackageInternal(
        localityId: String,
        localityName: String,
        manifestObj: SysforceManifest?
    ) {
        _state.update { it.copy(packageState = LoadState.Loading) }
        val result = dataSource.fetchLocalityPackage(localityId)
        val now = nowMillisProvider()

        if (_state.value.selectedLocalityId != localityId) return

        var pkgMapManifestForGrids: SysforceMapManifest? = null

        val nextPackageState: LoadState<SysforceLocalityPackage> = when (result) {
            is SysforceResult.Success -> {
                var pkg = result.data
                val demoExpired = isEntryDemoExpired(
                    hasDemoFlag = pkg.hasDemoFlag,
                    entryExpiresAt = pkg.expiresAt ?: pkg.latestEstimate?.expiresAt,
                    demoWindow = manifestObj?.demoWindow,
                    nowMillis = now
                )
                if (demoExpired) {
                    _state.update { it.copy(demoExpiredNotice = true) }
                    LoadState.NoData(
                        "DEMO_EXPIRED",
                        "Los datos de prueba vencieron; no se muestran registros caducados."
                    )
                } else if (!pkg.dataAvailable) {
                    LoadState.NoData(
                        "NO_PUBLISHED_DATA",
                        "Aún no hay datos publicados para ${SysforceLocalityMapper.cleanDisplayName(localityName)}."
                    )
                } else {
                    if (pkg.latestEstimate == null || !pkg.latestEstimate!!.hasNumericMetrics) {
                        val latestRes = dataSource.fetchLocalityLatest(localityId)
                        if (_state.value.selectedLocalityId != localityId) return
                        if (latestRes is SysforceResult.Success && latestRes.data.hasNumericMetrics) {
                            pkg = pkg.copy(latestEstimate = latestRes.data)
                        }
                    }
                    if (pkg.alerts.isEmpty()) {
                        val alertsRes = dataSource.fetchLocalityAlerts(
                            localityId = localityId,
                            defaultPlace = SysforceLocalityMapper.cleanDisplayName(pkg.locality?.name ?: localityName)
                        )
                        if (_state.value.selectedLocalityId != localityId) return
                        if (alertsRes is SysforceResult.Success && alertsRes.data.isNotEmpty()) {
                            pkg = pkg.copy(alerts = alertsRes.data)
                        }
                    }
                    pkgMapManifestForGrids = pkg.mapManifest
                    LoadState.Success(pkg)
                }
            }
            is SysforceResult.NoPublishedData -> LoadState.NoData(result.code, result.message)
            is SysforceResult.NetworkError -> LoadState.Error(result.message)
        }

        _state.update { prev ->
            if (prev.selectedLocalityId != localityId) prev
            else prev.copy(
                packageState = nextPackageState,
                lastSyncUtcLabel = if (nextPackageState is LoadState.Success) {
                    val validAt = nextPackageState.data.latestEstimate?.validAt ?: nextPackageState.data.validAt
                    if (!validAt.isNullOrBlank()) {
                        "Válido: ${SysforceTimeUtils.formatCompactUtcFull(validAt)}"
                    } else {
                        prev.lastSyncUtcLabel
                    }
                } else {
                    prev.lastSyncUtcLabel
                }
            )
        }

        val mm = pkgMapManifestForGrids
        if (mm != null && _state.value.mapGridsState !is LoadState.Success && _state.value.mapGridsState !is LoadState.Loading) {
            launchGridBundleFetch(mm, manifestObj)
        }
    }

    private fun shouldPurgeDemo(manifest: SysforceManifest?, nowMillis: Long): Boolean {
        val demoWin = manifest?.demoWindow ?: return false
        return !demoWin.active || SysforceTimeUtils.isExpired(demoWin.expiresAt, nowMillis)
    }

    private fun isEntryDemoExpired(
        hasDemoFlag: Boolean,
        entryExpiresAt: String?,
        demoWindow: DemoWindowInfo?,
        nowMillis: Long
    ): Boolean {
        if (!hasDemoFlag) return false
        if (demoWindow != null && (!demoWindow.active || SysforceTimeUtils.isExpired(demoWindow.expiresAt, nowMillis))) {
            return true
        }
        return SysforceTimeUtils.isExpired(entryExpiresAt, nowMillis)
    }

    private fun resolveLocality(
        list: List<SysforceLocality>,
        idHint: String?,
        nameHint: String
    ): SysforceLocality? {
        if (list.isEmpty()) return null
        if (!idHint.isNullOrBlank()) {
            list.firstOrNull { it.id == idHint }?.let { return it }
        }
        val normTarget = normalizeName(nameHint)
        list.firstOrNull { normalizeName(it.name) == normTarget }?.let { return it }
        list.firstOrNull { normalizeName(it.id) == normTarget }?.let { return it }
        return list.firstOrNull {
            val cand = normalizeName(it.name)
            cand.contains(normTarget) || normTarget.contains(cand)
        }
    }

    private fun normalizeName(raw: String): String =
        Normalizer.normalize(
            SysforceLocalityMapper.cleanDisplayName(raw).lowercase(),
            Normalizer.Form.NFD
        ).replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

    private fun currentIsoUtc(nowMillis: Long): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        return fmt.format(nowMillis)
    }

    fun close() {
        refreshJob?.cancel()
        packageJob?.cancel()
        gridJob?.cancel()
        expiryTickerJob?.cancel()
    }
}
