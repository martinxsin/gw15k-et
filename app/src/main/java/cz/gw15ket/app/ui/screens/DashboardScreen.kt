package cz.gw15ket.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.gw15ket.app.protocol.ChargingEta
import cz.gw15ket.app.protocol.InverterSnapshot
import cz.gw15ket.app.ui.ConnectionState
import cz.gw15ket.app.ui.InverterUiState
import cz.gw15ket.app.ui.components.formatCurrent
import cz.gw15ket.app.ui.components.formatDurationCz
import cz.gw15ket.app.ui.components.formatKw
import cz.gw15ket.app.ui.components.formatKwh
import cz.gw15ket.app.ui.components.formatPowerW
import cz.gw15ket.app.ui.components.formatTemp
import cz.gw15ket.app.ui.components.formatVoltage
import cz.gw15ket.app.ui.theme.EnergyColors
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    uiState: InverterUiState,
    onStartManualCharge: (powerPercent: Int, targetSoc: Int) -> Unit,
    onStopManualCharge: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
) {
    val snapshot = uiState.snapshot

    if (snapshot == null) {
        EmptyOrErrorDashboard(
            uiState = uiState,
            onOpenSettings = onOpenSettings,
            onRetry = onRetry,
        )
        return
    }

    var manualPower by remember { mutableFloatStateOf(uiState.settings.manualChargePowerPercent.toFloat()) }
    var manualSoc by remember { mutableFloatStateOf(uiState.settings.manualChargeTargetSoc.toFloat()) }

    LaunchedEffect(uiState.settings.manualChargePowerPercent, uiState.settings.manualChargeTargetSoc) {
        manualPower = uiState.settings.manualChargePowerPercent.toFloat()
        manualSoc = uiState.settings.manualChargeTargetSoc.toFloat()
    }

    val chargingEta = snapshot.estimateChargingEta(uiState.settings.batteryCapacityKwh)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (uiState.errorMessage != null) {
            item {
                ErrorBanner(message = uiState.errorMessage, onRetry = onRetry)
            }
        }

        if (uiState.connectionState == ConnectionState.DEMO) {
            item {
                DemoHintBanner(onOpenSettings = onOpenSettings)
            }
        }

        // 1. Hero Battery Card
        item {
            BatteryHeroCard(
                snapshot = snapshot,
                chargingEta = chargingEta,
                onOpenSettings = onOpenSettings,
            )
        }

        // 2. Manual Charge Control Card
        item {
            ManualChargeCard(
                snapshot = snapshot,
                chargingEta = chargingEta,
                powerPercent = manualPower,
                targetSoc = manualSoc,
                isWriting = uiState.isWriting,
                onPowerChange = { manualPower = it },
                onSocChange = { manualSoc = it },
                onStartCharge = {
                    onStartManualCharge(manualPower.roundToInt(), manualSoc.roundToInt())
                },
                onStopCharge = onStopManualCharge,
            )
        }

        // 3. Active Night Schedule Summary Pill
        item {
            NightScheduleSummaryCard(
                snapshot = snapshot,
                onOpenSchedule = onOpenSchedule,
            )
        }

        // 4. Live Energy Flows (2x2 Grid)
        item {
            EnergyFlowGrid(snapshot = snapshot)
        }

        // 5. Daily Statistics (kWh)
        item {
            DailyStatsCard(snapshot = snapshot)
        }

        item {
            val updatedAt = uiState.lastSuccessTimeMs?.let { ms ->
                java.time.Instant.ofEpochMilli(ms)
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
            }
            Text(
                text = buildString {
                    append("Čas střídače: ${snapshot.timestamp} • ${snapshot.deviceInfo.displayModel}")
                    if (updatedAt != null) append(" • Aktualizováno $updatedAt")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun EmptyOrErrorDashboard(
    uiState: InverterUiState,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (uiState.isRefreshing || uiState.connectionState == ConnectionState.CONNECTING) {
                    CircularProgressIndicator()
                    Text(
                        text = "Připojuji se ke střídači GW15K-ET…",
                        style = MaterialTheme.typography.titleMedium,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(44.dp),
                    )
                    Text(
                        text = uiState.connectionState.labelCz,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = uiState.errorMessage ?: "Zkontrolujte připojení k domácí Wi-Fi a IP adresu střídače.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onRetry) {
                            Text("Zkusit znovu")
                        }
                        Button(onClick = onOpenSettings) {
                            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Nastavení")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onRetry: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            OutlinedButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text("Obnovit", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun DemoHintBanner(onOpenSettings: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Běží Demo simulace GW15K-ET. Pro reálný střídač zadejte IP v Nastavení.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = onOpenSettings,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text("Připojit", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun BatteryHeroCard(
    snapshot: InverterSnapshot,
    chargingEta: ChargingEta?,
    onOpenSettings: () -> Unit,
) {
    val socProgress by animateFloatAsState(
        targetValue = (snapshot.batterySocPercent / 100f).coerceIn(0f, 1f),
        label = "soc_progress",
    )
    val accentColor = when {
        snapshot.isBatteryCharging -> EnergyColors.BatteryGreen
        snapshot.batterySocPercent <= snapshot.minSocOnGridPercent + 5 -> EnergyColors.WarningOrange
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Circular SoC Gauge
                Box(
                    modifier = Modifier.size(112.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val trackColor = MaterialTheme.colorScheme.surfaceVariant
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = 11.dp.toPx()
                        drawArc(
                            color = trackColor,
                            startAngle = 135f,
                            sweepAngle = 270f,
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                        drawArc(
                            color = accentColor,
                            startAngle = 135f,
                            sweepAngle = 270f * socProgress,
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${snapshot.batterySocPercent} %",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Baterie",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Battery Power & Status details
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = accentColor.copy(alpha = 0.16f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BatteryChargingFull,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = snapshot.batteryMode.labelCz,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor,
                            )
                        }
                    }

                    val powerText = when {
                        snapshot.isBatteryCharging -> "+${formatPowerW(snapshot.batteryPowerAbsW)}"
                        snapshot.isBatteryDischarging -> "−${formatPowerW(snapshot.batteryPowerAbsW)}"
                        else -> "0 W"
                    }
                    Text(
                        text = powerText,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (snapshot.isBatteryCharging) EnergyColors.BatteryGreen else MaterialTheme.colorScheme.onSurface,
                    )

                    Text(
                        text = "Ochrana vybití: min. ${snapshot.minSocOnGridPercent} % (SOH ${snapshot.batterySohPercent} %)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (chargingEta != null) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(14.dp),
                    color = EnergyColors.BatteryGreen.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = EnergyColors.BatteryGreen,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            val title = when {
                                chargingEta.isReached ->
                                    "Cílové nabití ${chargingEta.targetSoc} % dosaženo"
                                chargingEta.remainingMinutes != null -> buildString {
                                    append("Do ${chargingEta.targetSoc} % za cca ${formatDurationCz(chargingEta.remainingMinutes)}")
                                    if (chargingEta.estimatedFinishTime != null) {
                                        append(" (kolem ${chargingEta.estimatedFinishTime})")
                                    }
                                }
                                chargingEta.capacityKwh == null ->
                                    "Zadejte kapacitu baterie (kWh) pro výpočet doby nabití"
                                else ->
                                    "Nabíjecí výkon je příliš malý pro odhad času"
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )

                            val subtitle = when {
                                chargingEta.capacityKwh == null ->
                                    "Klepnutím otevřete Nastavení a zadáte kapacitu v kWh"
                                else -> buildString {
                                    append(chargingEta.sourceLabel.replaceFirstChar { it.uppercase() })
                                    if (chargingEta.remainingKwh != null && !chargingEta.isReached) {
                                        append(" • zbývá ${formatKwh(chargingEta.remainingKwh)}")
                                    }
                                    append(" • baterie ${formatKwh(chargingEta.capacityKwh)}")
                                    if (chargingEta.isAutoCapacity) append(" (auto)")
                                    if (chargingEta.slotEndTime != null) {
                                        append(" • plán do ${chargingEta.slotEndTime}")
                                    }
                                }
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MiniMetric("Napětí", formatVoltage(snapshot.batteryVoltageV))
                MiniMetric("Proud", formatCurrent(snapshot.batteryCurrentA))
                MiniMetric("Teplota bat.", formatTemp(snapshot.batteryTempC))
                MiniMetric("Střídač", formatTemp(snapshot.inverterTempC))
            }
        }
    }
}

@Composable
private fun MiniMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ManualChargeCard(
    snapshot: InverterSnapshot,
    chargingEta: ChargingEta?,
    powerPercent: Float,
    targetSoc: Float,
    isWriting: Boolean,
    onPowerChange: (Float) -> Unit,
    onSocChange: (Float) -> Unit,
    onStartCharge: () -> Unit,
    onStopCharge: () -> Unit,
) {
    val isChargingManual = snapshot.isManualChargingActive
    val ratedKw = snapshot.deviceInfo.ratedPowerKw
    val estKw = ratedKw * (powerPercent / 100.0)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isChargingManual) {
                EnergyColors.BatteryGreen.copy(alpha = 0.14f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.ElectricBolt,
                        contentDescription = null,
                        tint = if (isChargingManual) EnergyColors.BatteryGreen else MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Ruční nabíjení ze sítě",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (isChargingManual) {
                                buildString {
                                    append("Aktivní • cíl ${snapshot.fastChargingSoc} % • výkon ${snapshot.fastChargingPowerPercent} %")
                                    if (chargingEta?.remainingMinutes != null && !chargingEta.isReached) {
                                        append(" • cca ${formatDurationCz(chargingEta.remainingMinutes)}")
                                    }
                                }
                            } else {
                                "Okamžité dobití bez změny nočních plánů"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!isChargingManual) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Nabíjecí výkon", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "${powerPercent.roundToInt()} % (≈ ${formatKw(estKw)})",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = powerPercent,
                        onValueChange = onPowerChange,
                        valueRange = 10f..100f,
                        steps = 17,
                        colors = SliderDefaults.colors(thumbColor = EnergyColors.BatteryGreen),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Nabít baterii do", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "${targetSoc.roundToInt()} %",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = targetSoc,
                        onValueChange = onSocChange,
                        valueRange = 50f..100f,
                        steps = 9,
                    )
                }

                Button(
                    onClick = onStartCharge,
                    enabled = !isWriting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EnergyColors.BatteryGreen,
                        contentColor = Color.White,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    if (isWriting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    } else {
                        Icon(Icons.Rounded.Bolt, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Zapnout nabíjení teď",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                Button(
                    onClick = onStopCharge,
                    enabled = !isWriting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    if (isWriting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onError,
                        )
                    } else {
                        Icon(Icons.Rounded.StopCircle, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Vypnout ruční nabíjení",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NightScheduleSummaryCard(
    snapshot: InverterSnapshot,
    onOpenSchedule: () -> Unit,
) {
    val activeSlots = snapshot.ecoSlots.filter { it.enabled && !it.isEmpty }
    val ecoActive = snapshot.isEcoScheduleEngineActive
    val needsWarning = snapshot.isEcoSwitchMissing || snapshot.hasLegacyFormatSlotOn745

    Card(
        onClick = onOpenSchedule,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                needsWarning -> EnergyColors.WarningOrange.copy(alpha = 0.16f)
                                ecoActive && activeSlots.isNotEmpty() -> EnergyColors.GridBlue.copy(alpha = 0.16f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = when {
                            needsWarning -> EnergyColors.WarningOrange
                            ecoActive && activeSlots.isNotEmpty() -> EnergyColors.GridBlue
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "Noční dobíjení (Eco plán)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val subtitle = when {
                        snapshot.hasLegacyFormatSlotOn745 ->
                            "Plán má starý formát (FF/0000) • Klepnutím opravíte pro GW15K-ET"
                        snapshot.isEcoSwitchMissing ->
                            "Eco spínač (reg. 47612) je vypnutý • Klepnutím zapnete"
                        activeSlots.isEmpty() ->
                            "Žádný časový plán není aktivní • Klepnutím nastavíte"
                        !ecoActive ->
                            "Uloženo ${activeSlots.size} plánů, ale Eco režim je pozastaven"
                        else ->
                            activeSlots.joinToString(" • ") { "${it.formatTimeRange()} (${it.targetSoc} %)" }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (needsWarning) EnergyColors.WarningOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun EnergyFlowGrid(snapshot: InverterSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // PV Card
            FlowTileCard(
                modifier = Modifier.weight(1f),
                title = "FVE (Panely)",
                value = formatPowerW(snapshot.pvTotalW),
                subtitle = "PV1 ${formatPowerW(snapshot.pv1W)} • PV2 ${formatPowerW(snapshot.pv2W)}" +
                    if (snapshot.pv3W > 0) " • PV3 ${formatPowerW(snapshot.pv3W)}" else "",
                icon = Icons.Rounded.WbSunny,
                accent = EnergyColors.SolarAmber,
            )

            // Grid Card
            val gridLabel = when {
                snapshot.isGridImporting -> "Odběr ze sítě"
                snapshot.isGridExporting -> "Dodávka do sítě"
                else -> "Síť (klid)"
            }
            val gridAccent = when {
                snapshot.isGridImporting -> EnergyColors.GridImportRed
                snapshot.isGridExporting -> EnergyColors.BatteryGreen
                else -> EnergyColors.GridBlue
            }
            FlowTileCard(
                modifier = Modifier.weight(1f),
                title = gridLabel,
                value = formatPowerW(snapshot.gridPowerAbsW),
                subtitle = "L1 ${formatVoltage(snapshot.gridL1V)} • L2 ${formatVoltage(snapshot.gridL2V)}",
                icon = Icons.Rounded.Power,
                accent = gridAccent,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // House Load Card
            FlowTileCard(
                modifier = Modifier.weight(1f),
                title = "Spotřeba domu",
                value = formatPowerW(snapshot.houseConsumptionW),
                subtitle = "Záloha (EPS): ${formatPowerW(snapshot.backupLoadW)}",
                icon = Icons.Rounded.Home,
                accent = EnergyColors.HousePurple,
            )

            // Inverter Mode Card
            FlowTileCard(
                modifier = Modifier.weight(1f),
                title = "Režim střídače",
                value = snapshot.operationMode.labelCz.substringBefore(" ("),
                subtitle = snapshot.workMode.labelCz,
                icon = Icons.Rounded.Bolt,
                accent = EnergyColors.GridBlue,
            )
        }
    }
}

@Composable
private fun FlowTileCard(
    modifier: Modifier,
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DailyStatsCard(snapshot: InverterSnapshot) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Dnešní energie",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MiniMetric("Výroba FVE", formatKwh(snapshot.todayPvKwh))
                MiniMetric("Nabito bat.", formatKwh(snapshot.todayBatteryChargeKwh))
                MiniMetric("Vybito bat.", formatKwh(snapshot.todayBatteryDischargeKwh))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MiniMetric("Odběr ze sítě", formatKwh(snapshot.todayGridImportKwh))
                MiniMetric("Dodávka do sítě", formatKwh(snapshot.todayGridExportKwh))
                MiniMetric("Spotřeba", formatKwh(snapshot.todayLoadKwh))
            }
        }
    }
}
