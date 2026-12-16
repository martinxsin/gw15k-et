package cz.gw15ket.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cz.gw15ket.app.protocol.EcoModeSlot
import cz.gw15ket.app.protocol.GoodWeDataParser
import cz.gw15ket.app.protocol.GoodWeDays
import cz.gw15ket.app.protocol.OperationMode
import cz.gw15ket.app.protocol.SlotMode
import cz.gw15ket.app.ui.InverterUiState
import cz.gw15ket.app.ui.components.formatKw
import cz.gw15ket.app.ui.theme.EnergyColors
import kotlin.math.roundToInt

@Composable
fun ScheduleScreen(
    uiState: InverterUiState,
    onSaveSlot: (EcoModeSlot, Boolean) -> Unit,
    onSaveSlots: (List<EcoModeSlot>, Boolean, String) -> Unit,
    onSetOperationMode: (OperationMode) -> Unit,
    onSyncTime: () -> Unit,
) {
    val snapshot = uiState.snapshot
    var editingSlot by remember { mutableStateOf<EcoModeSlot?>(null) }

    if (snapshot == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Připojte se ke střídači (nebo zapněte Demo režim), abyste mohli upravovat noční plány.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val isEcoModeActive = snapshot.isEcoScheduleEngineActive
    val hasAnyEnabledSlot = snapshot.ecoSlots.any { it.enabled && !it.isEmpty }
    val clockDriftMinutes = GoodWeDataParser.clockDriftMinutes(snapshot.timestamp)
    val hasClockDrift = clockDriftMinutes == null || clockDriftMinutes >= 3L

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Master Eco Mode Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isEcoModeActive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                ),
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bedtime,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Automatické plány (Eco režim)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when {
                                        isEcoModeActive -> buildString {
                                            append("Aktivní přímo v paměti GW15K-ET")
                                            if (snapshot.ecoModeEnableRawValue == 1) {
                                                append(" (reg. 47612 = ZAP)")
                                            }
                                        }
                                        snapshot.isEcoSwitchMissing ->
                                            "Hlavní Eco spínač (reg. 47612) je VYPNUTÝ"
                                        else ->
                                            "Pozastaveno – střídač je v režimu ${snapshot.operationMode.labelCz.substringBefore(" (")}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (snapshot.isEcoSwitchMissing) {
                                        EnergyColors.WarningOrange
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                        Switch(
                            checked = isEcoModeActive,
                            enabled = !uiState.isWriting,
                            onCheckedChange = { enable ->
                                val defaultNonEco = if (snapshot.deviceInfo.is745Platform) {
                                    OperationMode.SELF_USE
                                } else {
                                    OperationMode.GENERAL
                                }
                                onSetOperationMode(if (enable) OperationMode.ECO else defaultNonEco)
                            },
                        )
                    }

                    if (snapshot.isEcoSwitchMissing) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = EnergyColors.WarningOrange.copy(alpha = 0.16f),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = EnergyColors.WarningOrange,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Na platformě GW15K-ET je nutné mít zapnutý i globální spínač Eco (reg. 47612), jinak střídač uložený plán nespustí. Zapněte přepínač výše nebo uložte slot.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Časové rozvrhy jsou uložené přímo ve střídači. Nabíjení v noci začne a skončí samo, i když bude telefon vypnutý nebo mimo Wi-Fi.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    uiState.solarForecast?.let { forecast ->
                        val capKwh = if (uiState.settings.batteryCapacityKwh > 0.5) {
                            uiState.settings.batteryCapacityKwh
                        } else {
                            snapshot.autoBatteryCapacityKwh
                        }
                        val rec = cz.gw15ket.app.data.SolarForecastClient.recommendNightCharge(
                            tomorrowPvKwh = forecast.tomorrow.expectedPvKwh,
                            batteryCapacityKwh = capKwh,
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = EnergyColors.SolarAmber.copy(alpha = 0.14f),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = EnergyColors.SolarAmber,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Zítra (${forecast.locationName}): ${forecast.tomorrow.weatherLabelCz}, odhad ${cz.gw15ket.app.ui.components.formatKwh(forecast.tomorrow.expectedPvKwh)} → ${rec.headlineCz}.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Legacy 205-format slot warning on Platform 745 (GW15K-ET)
        if (snapshot.hasLegacyFormatSlotOn745) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = EnergyColors.WarningOrange.copy(alpha = 0.16f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = EnergyColors.WarningOrange,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Plán ve střídači je ve starém formátu",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "Uložený slot používá staré kódování (příznak FF a měsíce 0000), které GW15K-ET (platforma 745) nespustí. Jedním klepnutím jej přepíšete do správného formátu (F9, 10× výkon, měsíce 0FFF).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = {
                                val slotsToFix = snapshot.ecoSlots.filter {
                                    it.needsPlatform745FormatFix(snapshot.deviceInfo.is745Platform)
                                }
                                onSaveSlots(
                                    slotsToFix,
                                    true,
                                    "Plány přepsány do správného formátu GW15K-ET (745) a aktivovány.",
                                )
                            },
                            enabled = !uiState.isWriting,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Opravit a přepsat plány pro GW15K-ET")
                        }
                    }
                }
            }
        }

        // Clock Drift Warning Card (if inverter internal clock differs by >= 3 min)
        if (hasClockDrift) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = EnergyColors.WarningOrange.copy(alpha = 0.14f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = EnergyColors.WarningOrange,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Hodiny střídače se liší od telefonu",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "Střídač hlásí čas ${snapshot.timestamp}" +
                                (if (clockDriftMinutes != null) " (odchylka cca $clockDriftMinutes min)" else "") +
                                ". Noční plán se spouští podle hodin ve střídači.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = onSyncTime,
                            enabled = !uiState.isWriting,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Synchronizovat čas střídače s telefonem")
                        }
                    }
                }
            }
        }

        // Quick preset button if no active schedule exists
        if (!hasAnyEnabledSlot) {
            item {
                Button(
                    onClick = {
                        val quickSlot = EcoModeSlot.defaultNightCharge(
                            index = 0,
                            is745Platform = snapshot.deviceInfo.is745Platform,
                            enabled = true,
                        )
                        onSaveSlot(quickSlot, true)
                    },
                    enabled = !uiState.isWriting,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Rychle nastavit noční nabíjení (01:00–05:00, 90 %)")
                }
            }
        }

        // 4 Eco Mode Slot Cards
        items(snapshot.ecoSlots, key = { it.index }) { slot ->
            EcoSlotCard(
                slot = slot,
                ratedPowerW = snapshot.deviceInfo.ratedPowerW,
                hasEcoModeV2 = snapshot.deviceInfo.hasEcoModeV2,
                isWriting = uiState.isWriting,
                onClick = {
                    editingSlot = if (slot.isEmpty) {
                        EcoModeSlot.defaultNightCharge(
                            index = slot.index,
                            is745Platform = snapshot.deviceInfo.is745Platform,
                            enabled = true,
                        )
                    } else {
                        slot
                    }
                },
                onToggleEnabled = { enabled ->
                    val updated = if (slot.isEmpty && enabled) {
                        EcoModeSlot.defaultNightCharge(
                            index = slot.index,
                            is745Platform = snapshot.deviceInfo.is745Platform,
                            enabled = true,
                        )
                    } else {
                        slot.copy(enabled = enabled, isEmpty = false)
                    }
                    onSaveSlot(updated, enabled)
                },
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Čas střídače: ${snapshot.timestamp}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Protokol: ${if (snapshot.deviceInfo.hasEcoModeV2) "Eco Mode V2 (SoC)" else "Eco Mode V1"}" +
                            if (snapshot.deviceInfo.is745Platform) " • Platforma 745" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onSyncTime,
                    enabled = !uiState.isWriting,
                ) {
                    Text("Synchr. čas")
                }
            }
        }
    }

    editingSlot?.let { slotToEdit ->
        val spareEmptySlotIndex = snapshot.ecoSlots
            .firstOrNull { it.index != slotToEdit.index && (it.isEmpty || !it.enabled) }
            ?.index

        SlotEditorSheet(
            initialSlot = slotToEdit,
            ratedPowerW = snapshot.deviceInfo.ratedPowerW,
            hasEcoModeV2 = snapshot.deviceInfo.hasEcoModeV2,
            spareSlotIndex = spareEmptySlotIndex,
            isWriting = uiState.isWriting,
            onDismiss = { editingSlot = null },
            onSave = { updated ->
                editingSlot = null
                onSaveSlot(updated, updated.enabled)
            },
            onSplitOvernight = { slotBeforeMidnight, slotAfterMidnight ->
                editingSlot = null
                onSaveSlots(
                    listOf(slotBeforeMidnight, slotAfterMidnight),
                    true,
                    "Noční plán rozdělen přes půlnoc do slotů ${slotBeforeMidnight.slotNumber} a ${slotAfterMidnight.slotNumber}.",
                )
            },
            onDelete = {
                editingSlot = null
                onSaveSlot(
                    EcoModeSlot.empty(slotToEdit.index, snapshot.deviceInfo.is745Platform),
                    false,
                )
            },
        )
    }
}

@Composable
private fun EcoSlotCard(
    slot: EcoModeSlot,
    ratedPowerW: Int,
    hasEcoModeV2: Boolean,
    isWriting: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val accent = when {
        slot.isEmpty || !slot.enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        slot.mode == SlotMode.CHARGE -> EnergyColors.BatteryGreen
        else -> EnergyColors.WarningOrange
    }

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = if (slot.enabled && !slot.isEmpty) 2.dp else 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (slot.isEmpty) Icons.Rounded.Schedule else Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = if (slot.isEmpty) "Slot ${slot.slotNumber} (prázdný)" else slot.formatTimeRange(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (slot.isEmpty) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                        if (!slot.isEmpty) {
                            Text(
                                text = "Slot ${slot.slotNumber} • ${GoodWeDays.formatCzech(slot.daysMask)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (!slot.isEmpty) {
                    Switch(
                        checked = slot.enabled,
                        enabled = !isWriting,
                        onCheckedChange = onToggleEnabled,
                    )
                } else {
                    OutlinedButton(
                        onClick = onClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Nastavit")
                    }
                }
            }

            if (!slot.isEmpty) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = accent.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = slot.mode.labelCz,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }

                    val socText = if (hasEcoModeV2 && slot.mode == SlotMode.CHARGE) {
                        " • do ${slot.targetSoc} %"
                    } else {
                        ""
                    }
                    Text(
                        text = "${slot.powerPercent} % (${formatKw(slot.estimatedPowerKw(ratedPowerW))})$socText",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Klepnutím upravíte časy, dny a výkon",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SlotEditorSheet(
    initialSlot: EcoModeSlot,
    ratedPowerW: Int,
    hasEcoModeV2: Boolean,
    spareSlotIndex: Int?,
    isWriting: Boolean,
    onDismiss: () -> Unit,
    onSave: (EcoModeSlot) -> Unit,
    onSplitOvernight: (EcoModeSlot, EcoModeSlot) -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var enabled by remember { mutableStateOf(initialSlot.enabled) }
    var startHour by remember { mutableIntStateOf(initialSlot.startHour) }
    var startMinute by remember { mutableIntStateOf(initialSlot.startMinute) }
    var endHour by remember { mutableIntStateOf(initialSlot.endHour) }
    var endMinute by remember { mutableIntStateOf(initialSlot.endMinute) }
    var daysMask by remember { mutableIntStateOf(if (initialSlot.daysMask == 0) GoodWeDays.ALL_DAYS else initialSlot.daysMask) }
    var mode by remember { mutableStateOf(initialSlot.mode) }
    var powerPercent by remember { mutableFloatStateOf(initialSlot.powerPercent.toFloat()) }
    var targetSoc by remember { mutableFloatStateOf(initialSlot.targetSoc.toFloat()) }

    var pickingStartTime by remember { mutableStateOf(false) }
    var pickingEndTime by remember { mutableStateOf(false) }

    val draftSlot = initialSlot.copy(
        enabled = enabled,
        startHour = startHour,
        startMinute = startMinute,
        endHour = endHour,
        endMinute = endMinute,
        daysMask = daysMask,
        mode = mode,
        powerPercent = powerPercent.roundToInt(),
        targetSoc = targetSoc.roundToInt(),
        isEmpty = false,
    )
    val isOvernight = draftSlot.isOvernight()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Úprava plánu – Slot ${initialSlot.slotNumber}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            // Start & End Time Pickers
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = { pickingStartTime = true },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Začátek", style = MaterialTheme.typography.labelSmall)
                        Text(
                            text = "%02d:%02d".format(startHour, startMinute),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                OutlinedButton(
                    onClick = { pickingEndTime = true },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Konec", style = MaterialTheme.typography.labelSmall)
                        Text(
                            text = "%02d:%02d".format(endHour, endMinute),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            if (isOvernight) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = EnergyColors.WarningOrange.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = EnergyColors.WarningOrange,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Čas přechází přes půlnoc. Střídače GoodWe ET vyžadují, aby začátek byl dříve než konec v rámci jednoho dne.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (spareSlotIndex != null) {
                            Button(
                                onClick = {
                                    val part1 = draftSlot.copy(endHour = 23, endMinute = 59)
                                    val part2 = draftSlot.copy(
                                        index = spareSlotIndex,
                                        startHour = 0,
                                        startMinute = 0,
                                        endHour = endHour,
                                        endMinute = endMinute,
                                    )
                                    onSplitOvernight(part1, part2)
                                },
                                enabled = !isWriting,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "Rozdělit automaticky do slotů ${initialSlot.slotNumber} a ${spareSlotIndex + 1} " +
                                        "(%02d:%02d–23:59 + 00:00–%02d:%02d)".format(
                                            startHour,
                                            startMinute,
                                            endHour,
                                            endMinute,
                                        ),
                                )
                            }
                        }
                    }
                }
            }

            // Mode Selection
            Text("Akce v tomto čase", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilterChip(
                    selected = mode == SlotMode.CHARGE,
                    onClick = { mode = SlotMode.CHARGE },
                    label = { Text("Nabíjení ze sítě") },
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = mode == SlotMode.DISCHARGE,
                    onClick = { mode = SlotMode.DISCHARGE },
                    label = { Text("Vybíjení baterie") },
                    modifier = Modifier.weight(1f),
                )
            }

            // Day-of-week selector + quick presets
            Text("Dny v týdnu", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = daysMask == GoodWeDays.ALL_DAYS,
                    onClick = { daysMask = GoodWeDays.ALL_DAYS },
                    label = { Text("Každý den") },
                )
                FilterChip(
                    selected = daysMask == GoodWeDays.WEEKDAYS,
                    onClick = { daysMask = GoodWeDays.WEEKDAYS },
                    label = { Text("Po–Pá") },
                )
                FilterChip(
                    selected = daysMask == GoodWeDays.WEEKEND,
                    onClick = { daysMask = GoodWeDays.WEEKEND },
                    label = { Text("Víkend") },
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GoodWeDays.ORDERED_CZECH.forEach { (bit, label) ->
                    val selected = (daysMask and bit) != 0
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val next = if (selected) daysMask and bit.inv() else daysMask or bit
                            if (next != 0) daysMask = next
                        },
                        label = { Text(label) },
                    )
                }
            }

            // Power Slider
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Výkon", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "${powerPercent.roundToInt()} % (≈ ${formatKw(draftSlot.estimatedPowerKw(ratedPowerW))})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Slider(
                    value = powerPercent,
                    onValueChange = { powerPercent = it },
                    valueRange = 5f..100f,
                    steps = 18,
                )
            }

            // Target SoC Slider (EcoMode V2)
            if (mode == SlotMode.CHARGE) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Cílové nabití baterie (SoC)", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = if (hasEcoModeV2) "${targetSoc.roundToInt()} %" else "100 % (Eco V1)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = targetSoc,
                        onValueChange = { targetSoc = it },
                        enabled = hasEcoModeV2,
                        valueRange = 20f..100f,
                        steps = 15,
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDelete,
                    enabled = !isWriting,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Smazat")
                }

                Button(
                    onClick = { onSave(draftSlot) },
                    enabled = !isWriting && !isOvernight,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Uložit do střídače")
                }
            }
        }
    }

    if (pickingStartTime) {
        CzechTimePickerDialog(
            title = "Začátek nabíjení",
            initialHour = startHour,
            initialMinute = startMinute,
            onDismiss = { pickingStartTime = false },
            onConfirm = { h, m ->
                startHour = h
                startMinute = m
                pickingStartTime = false
            },
        )
    }

    if (pickingEndTime) {
        CzechTimePickerDialog(
            title = "Konec nabíjení",
            initialHour = endHour,
            initialMinute = endMinute,
            onDismiss = { pickingEndTime = false },
            onConfirm = { h, m ->
                endHour = h
                endMinute = m
                pickingEndTime = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CzechTimePickerDialog(
    title: String,
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(state.hour, state.minute) }) {
                Text("OK")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Zrušit")
            }
        },
    )
}
