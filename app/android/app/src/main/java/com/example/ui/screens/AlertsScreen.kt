package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.WeatherAlarmEntity
import com.example.data.remote.LoadState
import com.example.data.remote.SysforceTimeUtils
import com.example.ui.components.BottomTab
import com.example.ui.components.SysforceDemoBanner
import com.example.ui.components.SysforceLoadStateCard
import com.example.ui.components.SysforceStatusNoticeCard
import com.example.ui.components.ThemeToggleButton
import com.example.ui.components.WariMascot
import com.example.ui.components.WariMood
import com.example.ui.components.WayraBottomNavBar
import com.example.ui.components.WayraCircleIconButton
import com.example.ui.state.SysforceUiState
import com.example.ui.theme.LagoonTurquoise
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.MountainBlue
import com.example.ui.theme.TempCold
import com.example.ui.theme.TempVeryCold
import com.example.ui.theme.ValleyGreen
import kotlin.math.roundToInt

private enum class AlertsTab(val label: String) {
    ACTUALES("Actuales"),
    ALARMAS("Mis alarmas"),
    ANTERIORES("Anteriores")
}

@Composable
fun AlertsScreen(
    alarms: List<WeatherAlarmEntity>,
    showWari: Boolean,
    reduceAnimations: Boolean,
    sysforceState: SysforceUiState,
    onRetrySysforce: () -> Unit,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onSpeakAlert: (String) -> Unit,
    onOpenAlertDetail: (String) -> Unit,
    onOpenMap: () -> Unit,
    onSaveAlarm: (Int) -> Unit,
    onToggleAlarm: (Int, Boolean) -> Unit,
    onBottomTabNavigate: (BottomTab) -> Unit
) {
    BackHandler(onBack = onBack)

    var currentTab by remember { mutableIntStateOf(0) }
    var alarmThreshold by remember { mutableIntStateOf(2) }
    val isDark = LocalIsDarkTheme.current

    val pkg = sysforceState.currentPackage
    val manifestOk = sysforceState.manifest?.dataAvailable ?: true
    val hasPublishedPackage = sysforceState.packageState is LoadState.Success &&
        pkg != null &&
        pkg.dataAvailable &&
        (manifestOk || sysforceState.isShowingDemoData)

    val allAlerts = if (hasPublishedPackage) pkg?.alerts.orEmpty() else emptyList()
    val activeAlerts = remember(allAlerts) { allAlerts.filter { it.isActive } }
    val pastAlerts = remember(allAlerts) { allAlerts.filter { !it.isActive } }
    val primaryAlert = activeAlerts.firstOrNull()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            WayraBottomNavBar(
                currentTab = BottomTab.ALERTS,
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
                .padding(bottom = 20.dp),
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
                    Text(
                        text = "Avisos",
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
                            if (primaryAlert != null) {
                                onSpeakAlert(
                                    "Aviso en ${primaryAlert.placeName.ifBlank { sysforceState.selectedLocalityName }}: ${primaryAlert.title}, ${primaryAlert.valueText}. ${primaryAlert.summary}"
                                )
                            } else {
                                onSpeakAlert("No hay avisos meteorológicos activos en este momento.")
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .testTag("alerts_speak_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "Escuchar avisos",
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

            if (sysforceState.isShowingDemoData) {
                SysforceDemoBanner(
                    compact = true,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            // 3 Segmented Tabs
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AlertsTab.entries.forEachIndexed { idx, tab ->
                        val selected = idx == currentTab
                        Surface(
                            onClick = { currentTab = idx },
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .testTag("alerts_tab_${tab.name.lowercase()}")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            when (AlertsTab.entries[currentTab]) {
                AlertsTab.ACTUALES -> {
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (!hasPublishedPackage) {
                            SysforceLoadStateCard(
                                state = sysforceState.packageState,
                                emptyTitle = "Sin avisos activos",
                                emptyMessage = "No hay alertas meteorológicas activas para ${sysforceState.selectedLocalityName}.",
                                onRetry = onRetrySysforce
                            )
                        } else if (primaryAlert == null) {
                            SysforceStatusNoticeCard(
                                title = "Sin avisos activos",
                                message = "No hay alertas meteorológicas activas para ${sysforceState.selectedLocalityName} en este momento.",
                                isError = false,
                                onRetry = onRetrySysforce
                            )
                        } else {
                            val timeFormatted = if (!primaryAlert.validAt.isNullOrBlank()) {
                                SysforceTimeUtils.formatCompactUtcShort(primaryAlert.validAt)
                            } else {
                                primaryAlert.timeText.ifBlank { "UTC" }
                            }
                            val placeLabel = primaryAlert.placeName.ifBlank { sysforceState.selectedLocalityName }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(TempVeryCold, MountainBlue)
                                        )
                                    )
                                    .padding(20.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Surface(
                                                shape = CircleShape,
                                                color = Color.White.copy(alpha = 0.16f)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (primaryAlert.isFrost) Icons.Filled.AcUnit else Icons.Filled.Air,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                    Text(
                                                        text = "$placeLabel · $timeFormatted",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.size(8.dp))
                                            Text(
                                                text = primaryAlert.title,
                                                style = MaterialTheme.typography.headlineLarge,
                                                color = Color.White
                                            )
                                            if (primaryAlert.valueText.isNotBlank()) {
                                                Text(
                                                    text = primaryAlert.valueText,
                                                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 36.sp, lineHeight = 42.sp),
                                                    color = Color.White
                                                )
                                            }
                                        }

                                        if (showWari) {
                                            Box(
                                                modifier = Modifier
                                                    .size(64.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.16f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                WariMascot(
                                                    mood = WariMood.SHIVERING,
                                                    size = 48.dp,
                                                    reduceAnimations = reduceAnimations,
                                                    contentDesc = "Wari con aviso meteorológico"
                                                )
                                            }
                                        }
                                    }

                                    if (primaryAlert.summary.isNotBlank()) {
                                        Text(
                                            text = primaryAlert.summary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color.White.copy(alpha = 0.92f)
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { onOpenAlertDetail(primaryAlert.id) },
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color.White,
                                                contentColor = MountainBlue
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("alert_detail_button")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Ver detalle",
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }

                                        Surface(
                                            onClick = onOpenMap,
                                            shape = CircleShape,
                                            color = Color.White.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("alert_open_map_button")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Map,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = "Mapa",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Secondary active alerts
                            activeAlerts.drop(1).forEach { sec ->
                                val secTime = if (!sec.validAt.isNullOrBlank()) {
                                    SysforceTimeUtils.formatCompactUtcShort(sec.validAt)
                                } else {
                                    sec.timeText
                                }
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = if (sec.isFrost) Icons.Filled.AcUnit else Icons.Filled.Air,
                                                contentDescription = null,
                                                tint = if (sec.isFrost) TempVeryCold else ValleyGreen,
                                                modifier = Modifier.size(24.dp)
                                            )
                                            Column {
                                                Text(
                                                    text = sec.title,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "${sec.placeName.ifBlank { sysforceState.selectedLocalityName }} · $secTime",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        Surface(
                                            onClick = { onOpenAlertDetail(sec.id) },
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            modifier = Modifier.heightIn(min = 40.dp)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                            ) {
                                                Text(
                                                    text = "Ver",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }

                AlertsTab.ALARMAS -> {
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Column {
                                    Text(
                                        text = "Nueva alarma automática",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Avísame cuando haga menos de $alarmThreshold °C",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        onClick = { alarmThreshold = (alarmThreshold - 1).coerceAtLeast(-5) },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("−", style = MaterialTheme.typography.headlineMedium)
                                        }
                                    }

                                    Slider(
                                        value = alarmThreshold.toFloat(),
                                        onValueChange = { alarmThreshold = it.roundToInt() },
                                        valueRange = -5f..15f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = LagoonTurquoise,
                                            activeTrackColor = LagoonTurquoise
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )

                                    Surface(
                                        onClick = { alarmThreshold = (alarmThreshold + 1).coerceAtMost(15) },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("+", style = MaterialTheme.typography.headlineMedium)
                                        }
                                    }
                                }

                                Button(
                                    onClick = { onSaveAlarm(alarmThreshold) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("save_alarm_button")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.AddAlert,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Guardar alarma",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }
                        }

                        Column {
                            alarms.forEachIndexed { idx, alarm ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = alarm.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (alarm.isEnabled) alarm.subtitle else "Pausada",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = alarm.isEnabled,
                                        onCheckedChange = { onToggleAlarm(alarm.id, it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = LagoonTurquoise
                                        )
                                    )
                                }
                                if (idx < alarms.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }

                AlertsTab.ANTERIORES -> {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (pastAlerts.isEmpty()) {
                            SysforceStatusNoticeCard(
                                title = "Sin avisos anteriores",
                                message = "No se registran avisos pasados para ${sysforceState.selectedLocalityName}.",
                                isError = false,
                                onRetry = onRetrySysforce
                            )
                        } else {
                            pastAlerts.forEachIndexed { idx, past ->
                                val pastTime = if (!past.validAt.isNullOrBlank()) {
                                    SysforceTimeUtils.formatCompactUtcFull(past.validAt)
                                } else {
                                    past.timeText
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = if (past.isFrost) Icons.Filled.AcUnit else Icons.Filled.Air,
                                        contentDescription = null,
                                        tint = if (past.isFrost) {
                                            if (isDark) TempCold else TempVeryCold
                                        } else {
                                            ValleyGreen
                                        },
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(22.dp)
                                    )
                                    Column {
                                        if (pastTime.isNotBlank()) {
                                            Text(
                                                text = pastTime,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = past.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (past.summary.isNotBlank()) {
                                            Text(
                                                text = past.summary,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                if (idx < pastAlerts.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
