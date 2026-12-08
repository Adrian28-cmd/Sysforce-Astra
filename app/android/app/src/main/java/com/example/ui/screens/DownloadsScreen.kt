package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AutoConnectionType
import com.example.data.local.DownloadMode
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.SysforceStatusNoticeCard
import com.example.ui.components.ThemeToggleButton
import com.example.ui.components.WariMascot
import com.example.ui.components.WariMood
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.EarthOchre
import com.example.ui.theme.LagoonTurquoise
import com.example.ui.theme.ValleyGreen

@Composable
fun DownloadsScreen(
    selectedPlaceName: String,
    isSyncing: Boolean,
    lastSyncDone: Boolean,
    lastSyncLabel: String,
    downloadMode: DownloadMode,
    autoConnection: AutoConnectionType,
    heavyMapsWifiOnly: Boolean,
    showWari: Boolean,
    reduceAnimations: Boolean,
    sysforceState: SysforceUiState,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onSyncNow: () -> Unit,
    onSetDownloadMode: (DownloadMode) -> Unit,
    onSetAutoConnection: (AutoConnectionType) -> Unit,
    onSetHeavyMapsWifiOnly: (Boolean) -> Unit
) {
    BackHandler(onBack = onBack)

    val isDisconnected = sysforceState.isBackendHealthy == false
    val manifest = sysforceState.manifest
    val mapManifest = sysforceState.currentMapManifest

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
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
                    size = 44.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    outlined = false
                )
                Text(
                    text = "Internet y descargas",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ThemeToggleButton(
                onToggle = onToggleTheme,
                size = 44.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        }

        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (sysforceState.isShowingDemoData) {
                SysforceDemoBanner(compact = true)
            } else if (sysforceState.demoExpiredNotice) {
                SysforceStatusNoticeCard(
                    title = "Datos de prueba finalizados",
                    message = "El período de prueba finalizó y los datos temporales fueron retirados.",
                    isError = false,
                    onRetry = onSyncNow
                )
            }

            // Disconnected Banner (based on real /healthz status)
            AnimatedVisibility(visible = isDisconnected) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .size(width = 4.dp, height = 76.dp)
                                .background(EarthOchre)
                        )
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudOff,
                                contentDescription = null,
                                tint = EarthOchre,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = "Sin conexión con el servidor",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = sysforceState.healthMessage ?: lastSyncLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Connection status row with Wari
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                if (showWari) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        WariMascot(
                            mood = if (isDisconnected) WariMood.OFFLINE else WariMood.ONLINE,
                            size = 40.dp,
                            reduceAnimations = reduceAnimations,
                            contentDesc = "Estado de conexión con Wari"
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    val connTitle = when {
                        sysforceState.isCheckingHealth -> "Conectando al servidor…"
                        sysforceState.isBackendHealthy == true && manifest?.dataAvailable == false && !sysforceState.isShowingDemoData ->
                            "Conectado · Sin datos publicados"
                        sysforceState.isBackendHealthy == true -> "Conectado al servicio del clima"
                        isDisconnected -> "Sin conexión al servicio"
                        else -> "Verificando estado del servicio"
                    }
                    val connSub = when {
                        sysforceState.isBackendHealthy == true && manifest?.dataAvailable == false && !sysforceState.isShowingDemoData ->
                            "El servicio responde, pero aún no hay datos publicados."
                        sysforceState.isBackendHealthy == true ->
                            sysforceState.lastSyncUtcLabel
                        else ->
                            sysforceState.healthMessage ?: "Pulsa Actualizar ahora para reintentar."
                    }
                    Text(
                        text = connTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = connSub,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Sync Button wired to real refresh
            Button(
                onClick = onSyncNow,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("downloads_sync_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = when {
                            isSyncing || sysforceState.isLoadingAny -> "Actualizando datos…"
                            lastSyncDone && !isDisconnected -> "Actualizar ahora"
                            else -> "Reintentar conexión"
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Download Mode Section
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "¿Cómo actualizar los datos?",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val autoSelected = downloadMode == DownloadMode.AUTO
                    DownloadModeCard(
                        title = "Descarga automática",
                        subtitle = "Se actualiza sola",
                        selected = autoSelected,
                        onClick = { onSetDownloadMode(DownloadMode.AUTO) },
                        modifier = Modifier.weight(1f)
                    )
                    DownloadModeCard(
                        title = "Descarga manual",
                        subtitle = "Solo cuando pulses",
                        selected = !autoSelected,
                        onClick = { onSetDownloadMode(DownloadMode.MANUAL) },
                        modifier = Modifier.weight(1f)
                    )
                }

                AnimatedVisibility(visible = downloadMode == DownloadMode.AUTO) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "¿Qué conexión quieres utilizar?",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val wifiOnly = autoConnection == AutoConnectionType.WIFI_ONLY
                            ConnectionPill(
                                label = "Solo Wi-Fi",
                                selected = wifiOnly,
                                onClick = { onSetAutoConnection(AutoConnectionType.WIFI_ONLY) },
                                modifier = Modifier.weight(1f)
                            )
                            ConnectionPill(
                                label = "Wi-Fi y datos móviles",
                                selected = !wifiOnly,
                                onClick = { onSetAutoConnection(AutoConnectionType.WIFI_AND_MOBILE) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mapas pesados solo con Wi-Fi",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Ahorra tus datos móviles",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = heavyMapsWifiOnly,
                        onCheckedChange = onSetHeavyMapsWifiOnly,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LagoonTurquoise
                        )
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Live Service Status
            Column {
                Text(
                    text = "Estado de los datos meteorológicos",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                val healthRow = Triple(
                    "Conexión del servicio",
                    sysforceState.healthMessage ?: "Sin verificar",
                    sysforceState.isBackendHealthy == true
                )
                val manifestSub = if (manifest != null) {
                    buildList {
                        add(if (manifest.dataAvailable) "Datos disponibles" else "Sin datos generales")
                        manifest.modelVersion?.let { add("modelo $it") }
                        manifest.gridVersion?.let { add("malla $it") }
                        if (manifest.demoWindow?.active == true) add("datos de prueba activos")
                    }.joinToString(" · ")
                } else {
                    (sysforceState.manifestState as? LoadState.Error)?.message ?: "Sin información"
                }
                val manifestRow = Triple(
                    "Disponibilidad general",
                    manifestSub,
                    manifest != null
                )
                val localitiesRow = Triple(
                    "Localidades",
                    if (sysforceState.localitiesState is LoadState.Success) {
                        "${sysforceState.localities.size} localidades disponibles"
                    } else {
                        "Sin lista cargada"
                    },
                    sysforceState.localitiesState is LoadState.Success
                )
                val packageRow = Triple(
                    "Clima de $selectedPlaceName",
                    when (val ps = sysforceState.packageState) {
                        is LoadState.Success -> {
                            val utc = ps.data.latestEstimate?.validAt?.let {
                                SysforceTimeUtils.formatCompactUtcFull(it)
                            } ?: "Sin timestamp"
                            if (ps.data.dataAvailable) "Actualizado · $utc" else "Sin datos publicados"
                        }
                        is LoadState.NoData -> ps.message
                        is LoadState.Error -> ps.message
                        is LoadState.Loading -> "Cargando…"
                        is LoadState.Idle -> "Sin consultar"
                    },
                    sysforceState.packageState is LoadState.Success && sysforceState.currentPackage?.dataAvailable == true
                )
                val gridBundle = sysforceState.currentMapGrids
                val mapRow = Triple(
                    "Capas y matrices de mapa",
                    if (gridBundle != null && gridBundle.hasAnyGrid) {
                        val parts = buildList {
                            gridBundle.gfsGrid?.let { add("GFS ${it.rows}×${it.cols}") }
                            gridBundle.demGrid?.let { add("Relieve ${it.rows}×${it.cols}") }
                            gridBundle.outputGrid?.let { add("IA ${it.rows}×${it.cols} (3 km)") }
                            gridBundle.validAt?.let { add(SysforceTimeUtils.formatCompactUtcShort(it)) }
                        }
                        parts.joinToString(" · ")
                    } else if (mapManifest != null) {
                        val validStr = mapManifest.validAt?.let { SysforceTimeUtils.formatCompactUtcShort(it) } ?: "—"
                        val loadedLabel = when (val gs = sysforceState.mapGridsState) {
                            is LoadState.Loading -> "Descargando matrices…"
                            is LoadState.NoData -> gs.message
                            is LoadState.Error -> gs.message
                            else -> "Manifiesto listo"
                        }
                        "$loadedLabel · $validStr"
                    } else {
                        when (val ms = sysforceState.mapManifestState) {
                            is LoadState.NoData -> ms.message
                            is LoadState.Error -> ms.message
                            else -> "No disponible"
                        }
                    },
                    (gridBundle?.hasAnyGrid == true) || mapManifest != null
                )

                val statusItems = listOf(healthRow, manifestRow, localitiesRow, packageRow, mapRow)
                statusItems.forEachIndexed { idx, (title, sub, ok) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = if (ok) "OK" else "Pendiente",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ok) ValleyGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (idx < statusItems.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadModeCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = modifier.heightIn(min = 60.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ConnectionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = modifier.heightIn(min = 44.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
