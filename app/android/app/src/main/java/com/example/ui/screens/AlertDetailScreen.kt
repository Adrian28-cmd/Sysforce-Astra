package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.SysforceLoadStateCard
import com.example.ui.components.SysforceStatusNoticeCard
import com.example.ui.components.ThemeToggleButton
import com.example.ui.components.WariMascot
import com.example.ui.components.WariMood
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.TempCold
import com.example.ui.theme.TempVeryCold

@Composable
fun AlertDetailScreen(
    alertId: String?,
    showWari: Boolean,
    reduceAnimations: Boolean,
    sysforceState: SysforceUiState,
    onRetrySysforce: () -> Unit,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onSpeakDetail: (String) -> Unit,
    onViewOnMap: () -> Unit
) {
    BackHandler(onBack = onBack)

    val pkg = sysforceState.currentPackage
    val manifestOk = sysforceState.manifest?.dataAvailable ?: true
    val hasPublishedPackage = sysforceState.packageState is LoadState.Success &&
        pkg != null &&
        pkg.dataAvailable &&
        (manifestOk || sysforceState.isShowingDemoData)

    val alert = if (hasPublishedPackage) {
        val list = pkg?.alerts.orEmpty()
        list.firstOrNull { alertId != null && it.id == alertId }
            ?: list.firstOrNull { it.isActive }
            ?: list.firstOrNull()
    } else {
        null
    }

    val isDark = LocalIsDarkTheme.current
    val accentBorder = if (isDark) TempCold else TempVeryCold

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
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
                    contentDescription = "Volver a avisos",
                    onClick = onBack,
                    size = 44.dp
                )
                Text(
                    text = "Detalle del aviso",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    onClick = {
                        if (alert != null) {
                            val place = alert.placeName.ifBlank { sysforceState.selectedLocalityName }
                            onSpeakDetail(
                                "Detalle del aviso: ${alert.title}, ${alert.valueText} en $place. ${alert.recommendation.ifBlank { alert.summary }}"
                            )
                        } else {
                            onSpeakDetail("No hay detalle de aviso disponible.")
                        }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("alert_detail_speak_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Escuchar detalle completo",
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Escuchar",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                ThemeToggleButton(onToggle = onToggleTheme, size = 44.dp)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (sysforceState.isShowingDemoData || alert?.hasDemoFlag == true) {
                SysforceDemoBanner(compact = true)
            }

            if (alert == null) {
                if (!hasPublishedPackage) {
                    SysforceLoadStateCard(
                        state = sysforceState.packageState,
                        emptyTitle = "Sin detalle de aviso disponible",
                        emptyMessage = "No hay avisos activos para ${sysforceState.selectedLocalityName}.",
                        onRetry = onRetrySysforce
                    )
                } else {
                    SysforceStatusNoticeCard(
                        title = "Aviso no disponible",
                        message = "No se encontró ningún aviso meteorológico activo.",
                        isError = false,
                        onRetry = onRetrySysforce
                    )
                }
            } else {
                val placeLabel = alert.placeName.ifBlank { sysforceState.selectedLocalityName }
                val timeLabel = if (!alert.validAt.isNullOrBlank()) {
                    SysforceTimeUtils.formatCompactUtcShort(alert.validAt)
                } else {
                    alert.timeText.ifBlank { "—" }
                }

                // Main Alert Card with Wari
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(2.dp, accentBorder),
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = TempVeryCold
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AcUnit,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (alert.isActive) "Aviso activo" else "Aviso anterior",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White
                                )
                            }
                        }

                        if (showWari) {
                            Box(
                                modifier = Modifier
                                    .padding(vertical = 4.dp)
                                    .size(96.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                WariMascot(
                                    mood = WariMood.SHIVERING,
                                    size = 64.dp,
                                    reduceAnimations = reduceAnimations,
                                    contentDesc = "Wari indicando aviso meteorológico"
                                )
                            }
                        }

                        Text(
                            text = alert.title,
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        if (alert.summary.isNotBlank()) {
                            Text(
                                text = alert.summary,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                // 3 Metric Tiles
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DetailMetricBox(
                        label = "Valor",
                        value = alert.valueText.ifBlank { "—" },
                        valueColor = accentBorder,
                        modifier = Modifier.weight(1f)
                    )
                    DetailMetricBox(
                        label = "Hora UTC",
                        value = timeLabel,
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    DetailMetricBox(
                        label = "Lugar",
                        value = placeLabel,
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (alert.recommendation.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (isDark) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                        else MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Eco,
                                    contentDescription = null,
                                    tint = if (isDark) MaterialTheme.colorScheme.onSecondaryContainer
                                    else MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Recomendación",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (isDark) MaterialTheme.colorScheme.onSecondaryContainer
                                    else MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                            Text(
                                text = alert.recommendation,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.size(8.dp))

                Button(
                    onClick = onViewOnMap,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("alert_detail_view_map_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Map,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Ver en el mapa",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetricBox(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
