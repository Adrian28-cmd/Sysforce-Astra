package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.remote.DataSourceKind
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.ui.state.SYSFORCE_DEMO_BADGE_TEXT
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.EarthOchre
import com.example.ui.theme.ValleyGreen

@Composable
fun SysforceDemoBanner(
    demoLabel: String? = null,
    expiresAt: String? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = Color(0xFFFFF6DC),
        border = BorderStroke(1.dp, Color(0xFFD97706).copy(alpha = 0.65f)),
        modifier = modifier.testTag("sysforce_demo_banner")
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 10.dp else 12.dp,
                vertical = if (compact) 4.dp else 5.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Science,
                contentDescription = SYSFORCE_DEMO_BADGE_TEXT,
                tint = Color(0xFF92400E),
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = SYSFORCE_DEMO_BADGE_TEXT,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFF78350F),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SysforceSourceBadge(
    sourceKind: DataSourceKind?,
    validAt: String?,
    modelVersion: String? = null,
    gridVersion: String? = null,
    modifier: Modifier = Modifier
) {
    val label = sourceKind?.label ?: "Sin datos"
    val validText = if (!validAt.isNullOrBlank()) SysforceTimeUtils.formatCompactUtcShort(validAt) else null
    val metaParts = buildList {
        add(label)
        if (validText != null) add(validText)
        if (!modelVersion.isNullOrBlank()) add(modelVersion)
    }
    val isDemo = sourceKind == DataSourceKind.DEMO
    val isObserved = sourceKind == DataSourceKind.OBSERVED

    Surface(
        shape = CircleShape,
        color = when {
            isDemo -> Color(0xFFFFF6DC)
            isObserved -> ValleyGreen.copy(alpha = 0.14f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            1.dp,
            when {
                isDemo -> Color(0xFFD97706).copy(alpha = 0.65f)
                isObserved -> ValleyGreen
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = when {
                    isDemo -> Icons.Filled.Science
                    isObserved -> Icons.Filled.Verified
                    else -> Icons.Filled.Info
                },
                contentDescription = null,
                tint = when {
                    isDemo -> Color(0xFF92400E)
                    isObserved -> ValleyGreen
                    else -> MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = metaParts.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = if (isDemo) Color(0xFF78350F) else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SysforceConnectionBadge(
    sysforceState: SysforceUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (bg, fg, label) = when {
        sysforceState.isCheckingHealth -> Triple(
            MaterialTheme.colorScheme.surfaceContainerLow,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "Conectando…"
        )
        sysforceState.isBackendHealthy == true && sysforceState.isShowingDemoData -> Triple(
            ValleyGreen.copy(alpha = 0.14f),
            ValleyGreen,
            "En línea"
        )
        sysforceState.isBackendHealthy == true && sysforceState.manifest?.dataAvailable == false -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "En línea · Sin datos"
        )
        sysforceState.isBackendHealthy == true -> Triple(
            ValleyGreen.copy(alpha = 0.14f),
            ValleyGreen,
            "En línea"
        )
        sysforceState.isBackendHealthy == false -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "Sin conexión"
        )
        else -> Triple(
            MaterialTheme.colorScheme.surfaceContainerLow,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "Conectando…"
        )
    }

    Surface(
        onClick = onRetry,
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.35f)),
        modifier = modifier.testTag("sysforce_connection_badge")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "Actualizar conexión",
                tint = fg,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
fun SysforceStatusNoticeCard(
    title: String,
    message: String,
    isLoading: Boolean = false,
    isError: Boolean = false,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        isError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = when {
        isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag("sysforce_status_notice")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = if (isError) Icons.Filled.CloudOff else Icons.Filled.Info,
                        contentDescription = null,
                        tint = if (isError) MaterialTheme.colorScheme.error else EarthOchre,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (onRetry != null && !isLoading) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onRetry,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .testTag("sysforce_retry_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Reintentar",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun <T> SysforceLoadStateCard(
    state: LoadState<T>,
    emptyTitle: String,
    emptyMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        is LoadState.Idle, is LoadState.Loading -> SysforceStatusNoticeCard(
            title = "Cargando datos…",
            message = "Obteniendo información meteorológica actualizada.",
            isLoading = true,
            modifier = modifier
        )
        is LoadState.NoData -> SysforceStatusNoticeCard(
            title = if (state.code == "DEMO_EXPIRED") "Datos de prueba finalizados" else emptyTitle,
            message = state.message.ifBlank { emptyMessage },
            isError = false,
            onRetry = onRetry,
            modifier = modifier
        )
        is LoadState.Error -> {
            val isNetworkIssue = state.message.contains("conexión", ignoreCase = true) ||
                state.message.contains("HTTP", ignoreCase = true) ||
                state.message.contains("timeout", ignoreCase = true)
            SysforceStatusNoticeCard(
                title = if (isNetworkIssue) "Sin conexión al servidor" else "Error al procesar los datos",
                message = state.message,
                isError = true,
                onRetry = onRetry,
                modifier = modifier
            )
        }
        is LoadState.Success -> Unit
    }
}
