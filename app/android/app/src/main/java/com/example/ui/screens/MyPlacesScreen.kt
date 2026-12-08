package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Agriculture
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.data.local.SavedPlaceEntity
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.ThemeToggleButton
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.EarthOchre
import com.example.ui.theme.ValleyGreen
import kotlin.math.roundToInt

private data class LivePlaceReading(
    val tempText: String,
    val humText: String,
    val windText: String,
    val statusText: String,
    val isLive: Boolean,
    val isDemo: Boolean
)

@Composable
fun MyPlacesScreen(
    places: List<SavedPlaceEntity>,
    sysforceState: SysforceUiState,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenPlaceOnMap: (String) -> Unit,
    onAddPlace: (shortName: String, locality: String) -> Unit,
    onDeletePlace: (Int) -> Unit
) {
    BackHandler(onBack = onBack)

    var showAddDialog by remember { mutableStateOf(false) }

    val availableLocalityNames = remember(sysforceState.localities) {
        if (sysforceState.localities.isNotEmpty()) {
            sysforceState.localities.map { it.name }.distinct()
        } else {
            listOf("Caraz", "Recuay", "Huaraz", "Yungay", "Chavín", "Carhuaz")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars)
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
                    size = 44.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mis lugares",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Marcadores guardados · Datos en tiempo real",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            ThemeToggleButton(onToggle = onToggleTheme, size = 44.dp)
        }

        if (sysforceState.isShowingDemoData) {
            SysforceDemoBanner(
                compact = true,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(places, key = { it.id }) { place ->
                val reading = resolveLiveReading(place.localityName, sysforceState)
                SavedPlaceCard(
                    place = place,
                    reading = reading,
                    onClick = { onOpenPlaceOnMap(place.localityName) },
                    onDelete = { onDeletePlace(place.id) }
                )
            }

            item {
                Button(
                    onClick = { showAddDialog = true },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 24.dp)
                        .heightIn(min = 52.dp)
                        .testTag("add_place_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AddLocationAlt,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Añadir un lugar",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddPlaceModal(
            localities = availableLocalityNames,
            onDismiss = { showAddDialog = false },
            onConfirm = { name, loc ->
                onAddPlace(name, loc)
                showAddDialog = false
            }
        )
    }
}

private fun resolveLiveReading(
    localityName: String,
    sysforceState: SysforceUiState
): LivePlaceReading {
    val pkg = sysforceState.currentPackage
    val manifestOk = sysforceState.manifest?.dataAvailable ?: true
    val targetClean = com.example.ui.state.SysforceLocalityMapper.cleanDisplayName(localityName)
    val pkgMatches = sysforceState.packageState is LoadState.Success &&
        pkg != null &&
        pkg.dataAvailable &&
        (manifestOk || sysforceState.isShowingDemoData) &&
        (com.example.ui.state.SysforceLocalityMapper.cleanDisplayName(pkg.locality?.name.orEmpty()).equals(targetClean, ignoreCase = true) ||
            com.example.ui.state.SysforceLocalityMapper.cleanDisplayName(sysforceState.selectedLocalityName).equals(targetClean, ignoreCase = true))

    if (pkgMatches && pkg?.latestEstimate != null) {
        val est = pkg.latestEstimate
        val utc = est.validAt?.let { SysforceTimeUtils.formatCompactUtcShort(it) } ?: est.sourceKind.label
        return LivePlaceReading(
            tempText = est.tempCelsius?.let { "${it.roundToInt()} °C" } ?: "—",
            humText = est.humidityPercent?.let { "$it %" } ?: "—",
            windText = est.windKmh?.let { "${it.roundToInt()} km/h" } ?: "—",
            statusText = if (pkg.hasDemoFlag || sysforceState.isShowingDemoData) "Datos de prueba · $utc" else utc,
            isLive = true,
            isDemo = pkg.hasDemoFlag || sysforceState.isShowingDemoData
        )
    }

    val locMatch = sysforceState.localities.firstOrNull {
        com.example.ui.state.SysforceLocalityMapper.cleanDisplayName(it.name).equals(targetClean, ignoreCase = true) ||
            it.name.equals(localityName, ignoreCase = true)
    }
    if (locMatch != null && locMatch.dataAvailable != false &&
        (locMatch.tempCelsius != null || locMatch.humidityPercent != null || locMatch.windKmh != null)
    ) {
        return LivePlaceReading(
            tempText = locMatch.tempCelsius?.let { "${it.roundToInt()} °C" } ?: "—",
            humText = locMatch.humidityPercent?.let { "$it %" } ?: "—",
            windText = locMatch.windKmh?.let { "${it.roundToInt()} km/h" } ?: "—",
            statusText = if (locMatch.hasDemoFlag) "Datos de prueba" else "Disponible",
            isLive = true,
            isDemo = locMatch.hasDemoFlag
        )
    }

    return LivePlaceReading(
        tempText = "—",
        humText = "—",
        windText = "—",
        statusText = "Toca para consultar",
        isLive = false,
        isDemo = false
    )
}

@Composable
private fun SavedPlaceCard(
    place: SavedPlaceEntity,
    reading: LivePlaceReading,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val (icon, iconBg, iconTint) = when (place.iconType) {
        "home" -> Triple(Icons.Filled.Home, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary)
        "groups" -> Triple(Icons.Filled.Groups, MaterialTheme.colorScheme.tertiaryContainer, ValleyGreen)
        "agriculture" -> Triple(Icons.Filled.Agriculture, MaterialTheme.colorScheme.tertiaryContainer, EarthOchre)
        "work" -> Triple(Icons.Filled.Work, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.secondary)
        else -> Triple(Icons.Filled.Place, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary)
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("saved_place_card_${place.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(iconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${place.shortName} · ${place.localityName}",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (reading.isDemo) {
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (reading.isLive) ValleyGreen else EarthOchre)
                            )
                            Text(
                                text = reading.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (reading.isLive) ValleyGreen else EarthOchre
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Quitar ${place.shortName}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                PlaceMetricCol("Temperatura", reading.tempText, Modifier.weight(1f))
                PlaceMetricCol("Humedad", reading.humText, Modifier.weight(1f))
                PlaceMetricCol("Viento", reading.windText, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PlaceMetricCol(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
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
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPlaceModal(
    localities: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (shortName: String, locality: String) -> Unit
) {
    var shortName by remember { mutableStateOf("") }
    var selectedLoc by remember(localities) { mutableStateOf(localities.firstOrNull() ?: "Huaraz") }
    var expanded by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Añadir un lugar",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    WayraCircleIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "Cerrar",
                        onClick = onDismiss,
                        size = 40.dp,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        outlined = false
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Nombre corto",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    OutlinedTextField(
                        value = shortName,
                        onValueChange = { shortName = it },
                        placeholder = { Text("Ej. Parcela Norte") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Localidad",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    ExposedDropdownMenuBox(
                        expanded = expanded,
                        onExpandedChange = { expanded = !expanded }
                    ) {
                        OutlinedTextField(
                            value = selectedLoc,
                            onValueChange = {},
                            readOnly = true,
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        )
                        ExposedDropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            localities.forEach { loc ->
                                DropdownMenuItem(
                                    text = { Text(loc) },
                                    onClick = {
                                        selectedLoc = loc
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = { onConfirm(shortName.trim(), selectedLoc) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Guardar lugar", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
