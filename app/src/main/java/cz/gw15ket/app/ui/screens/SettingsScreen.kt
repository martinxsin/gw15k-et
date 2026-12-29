package cz.gw15ket.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cz.gw15ket.app.data.ReleaseInfo
import cz.gw15ket.app.data.SolarForecastClient
import cz.gw15ket.app.data.ThemePreference
import cz.gw15ket.app.protocol.ModbusRtu
import cz.gw15ket.app.ui.InverterUiState
import cz.gw15ket.app.ui.UpdateUiState
import cz.gw15ket.app.ui.components.formatKwh
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: InverterUiState,
    onSaveConnection: (ip: String, port: Int, commAddr: Int, pollIntervalSec: Int, demoMode: Boolean) -> Unit,
    onSetDemoMode: (Boolean) -> Unit,
    onDiscoverInverters: () -> Unit,
    onSaveMinSoc: (onGrid: Int, offGrid: Int) -> Unit,
    onSetTheme: (ThemePreference) -> Unit,
    onSyncTime: () -> Unit,
    onSaveBatteryCapacity: (Double) -> Unit,
    onSearchLocations: (String) -> Unit,
    onSaveSolarSettings: (pvCapacityKwp: Double, roofTiltDeg: Int, locationName: String, latitude: Double, longitude: Double) -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (ReleaseInfo) -> Unit,
    onInstallUpdate: () -> Unit,
) {
    var ipText by remember { mutableStateOf(uiState.settings.inverterIp) }
    var portText by remember { mutableStateOf(uiState.settings.inverterPort.toString()) }
    var commAddrText by remember { mutableStateOf(uiState.settings.commAddr.toString()) }
    var pollIntervalSec by remember { mutableIntStateOf(uiState.settings.pollIntervalSec) }
    var capacityText by remember {
        mutableStateOf(
            if (uiState.settings.batteryCapacityKwh > 0.5) {
                "%.1f".format(uiState.settings.batteryCapacityKwh).replace('.', ',')
            } else {
                ""
            },
        )
    }
    var pvKwpText by remember {
        mutableStateOf("%.1f".format(uiState.settings.pvCapacityKwp).replace('.', ','))
    }
    var roofTiltDeg by remember { mutableIntStateOf(uiState.settings.roofTiltDeg) }
    var selectedLocationName by remember { mutableStateOf(uiState.settings.locationName) }
    var selectedLat by remember { mutableDoubleStateOf(uiState.settings.latitude) }
    var selectedLon by remember { mutableDoubleStateOf(uiState.settings.longitude) }
    var citySearchQuery by remember { mutableStateOf("") }

    LaunchedEffect(uiState.settings) {
        if (ipText.isEmpty() && uiState.settings.inverterIp.isNotEmpty()) {
            ipText = uiState.settings.inverterIp
        }
        portText = uiState.settings.inverterPort.toString()
        commAddrText = uiState.settings.commAddr.toString()
        pollIntervalSec = uiState.settings.pollIntervalSec
        capacityText = if (uiState.settings.batteryCapacityKwh > 0.5) {
            "%.1f".format(uiState.settings.batteryCapacityKwh).replace('.', ',')
        } else {
            ""
        }
        pvKwpText = "%.1f".format(uiState.settings.pvCapacityKwp).replace('.', ',')
        roofTiltDeg = uiState.settings.roofTiltDeg
        selectedLocationName = uiState.settings.locationName
        selectedLat = uiState.settings.latitude
        selectedLon = uiState.settings.longitude
    }

    val snapshot = uiState.snapshot
    var minSocOnGrid by remember(snapshot?.minSocOnGridPercent) {
        mutableFloatStateOf((snapshot?.minSocOnGridPercent ?: 20).toFloat())
    }
    var minSocOffGrid by remember(snapshot?.minSocOffGridPercent) {
        mutableFloatStateOf((snapshot?.minSocOffGridPercent ?: 10).toFloat())
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Demo Mode Toggle
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                        Icon(
                            imageVector = Icons.Rounded.Science,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Demo režim (simulace GW15K-ET)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Umožní vyzkoušet aplikaci i bez připojeného střídače",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Switch(
                        checked = uiState.settings.demoMode,
                        onCheckedChange = onSetDemoMode,
                    )
                }
            }
        }

        // 2. Network Connection + UDP Discovery
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Připojení k GW15K-ET (UDP)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    OutlinedButton(
                        onClick = onDiscoverInverters,
                        enabled = !uiState.isDiscovering,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (uiState.isDiscovering) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Hledám střídač v domácí Wi-Fi síti…")
                        } else {
                            Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Vyhledat střídač v Wi-Fi síti")
                        }
                    }

                    if (uiState.discoveredInverters.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Nalezená zařízení (klepnutím vyberete):",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            uiState.discoveredInverters.forEach { dev ->
                                Surface(
                                    onClick = {
                                        ipText = dev.ip
                                        onSaveConnection(
                                            dev.ip,
                                            portText.toIntOrNull() ?: ModbusRtu.DEFAULT_UDP_PORT,
                                            commAddrText.toIntOrNull() ?: ModbusRtu.DEFAULT_COMM_ADDR,
                                            pollIntervalSec,
                                            false,
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text(dev.ip, fontWeight = FontWeight.Bold)
                                            Text(
                                                "${dev.name}${if (dev.mac.isNotBlank()) " • ${dev.mac}" else ""}",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                        Text(
                                            "Použít",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = ipText,
                        onValueChange = { ipText = it },
                        label = { Text("IP adresa střídače (např. 192.168.1.50)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { portText = it.filter(Char::isDigit) },
                            label = { Text("UDP Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = commAddrText,
                            onValueChange = { commAddrText = it.filter(Char::isDigit) },
                            label = { Text("Adresa (247)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text("Interval obnovování dat", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 15, 30, 60).forEach { sec ->
                            FilterChip(
                                selected = pollIntervalSec == sec,
                                onClick = { pollIntervalSec = sec },
                                label = { Text("${sec} s") },
                            )
                        }
                    }

                    Button(
                        onClick = {
                            onSaveConnection(
                                ipText.trim(),
                                portText.toIntOrNull() ?: ModbusRtu.DEFAULT_UDP_PORT,
                                commAddrText.toIntOrNull() ?: ModbusRtu.DEFAULT_COMM_ADDR,
                                pollIntervalSec,
                                false,
                            )
                        },
                        enabled = ipText.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Uložit a připojit ke střídači")
                    }
                }
            }
        }

        // 3. Battery Discharge Protection (Min. SoC / DoD)
        if (snapshot != null) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.BatteryAlert,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Ochrana baterie proti vybití",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "Minimální úroveň nabití (DoD = 100 % − min. SoC)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Min. nabití On-Grid (se sítí)", style = MaterialTheme.typography.bodyMedium)
                                Text("${minSocOnGrid.roundToInt()} %", fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = minSocOnGrid,
                                onValueChange = { minSocOnGrid = it },
                                valueRange = 10f..90f,
                                steps = 15,
                            )
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Min. nabití Off-Grid (záloha)", style = MaterialTheme.typography.bodyMedium)
                                Text("${minSocOffGrid.roundToInt()} %", fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = minSocOffGrid,
                                onValueChange = { minSocOffGrid = it },
                                valueRange = 10f..80f,
                                steps = 13,
                            )
                        }

                        Button(
                            onClick = {
                                onSaveMinSoc(minSocOnGrid.roundToInt(), minSocOffGrid.roundToInt())
                            },
                            enabled = !uiState.isWriting,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Uložit ochranu baterie do střídače")
                        }
                    }
                }
            }
        }

        // 3b. Battery Capacity (for charging ETA estimation)
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.BatteryChargingFull,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Kapacita baterie (odhad doby nabití)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val autoKwh = snapshot?.autoBatteryCapacityKwh
                            val autoLabel = when {
                                autoKwh != null ->
                                    "Ze střídače (reg. 45350): ${snapshot.batteryCapacityAh} Ah ≈ ${formatKwh(autoKwh)}"
                                snapshot != null ->
                                    "Střídač kapacitu nehlásí – zadejte prosím ručně v kWh"
                                else ->
                                    "Slouží k výpočtu zbývajícího času nabíjení do cílové úrovně"
                            }
                            Text(
                                text = autoLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    val currentKwh = uiState.settings.batteryCapacityKwh
                    val presets = listOf(
                        0.0 to "Auto",
                        10.0 to "10 kWh",
                        14.2 to "14,2 kWh",
                        15.0 to "15 kWh",
                        20.0 to "20 kWh",
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        presets.forEach { (kwhVal, label) ->
                            val isSelected = if (kwhVal == 0.0) {
                                currentKwh <= 0.5
                            } else {
                                abs(currentKwh - kwhVal) < 0.05
                            }
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    capacityText = if (kwhVal == 0.0) {
                                        ""
                                    } else {
                                        "%.1f".format(kwhVal).replace('.', ',')
                                    }
                                    onSaveBatteryCapacity(kwhVal)
                                },
                                label = { Text(label) },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = capacityText,
                            onValueChange = { input ->
                                capacityText = input.filter { it.isDigit() || it == '.' || it == ',' }
                            },
                            label = { Text("Vlastní kapacita (kWh)") },
                            placeholder = { Text("např. 14,2") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val parsed = capacityText.trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                                onSaveBatteryCapacity(parsed)
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Uložit")
                        }
                    }
                }
            }
        }

        // 3c. Solar PV Forecast Settings (Location + kWp + Roof Tilt)
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.WbSunny,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Předpověď výroby FVE (Open-Meteo)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Vybraná lokalita: $selectedLocationName (${"%.2f".format(selectedLat)}°N, ${"%.2f".format(selectedLon)}°E)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // Czech city quick presets
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SolarForecastClient.CZECH_CITY_PRESETS.forEach { city ->
                            FilterChip(
                                selected = selectedLocationName.equals(city.name, ignoreCase = true),
                                onClick = {
                                    selectedLocationName = city.name
                                    selectedLat = city.latitude
                                    selectedLon = city.longitude
                                },
                                label = { Text(city.name, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }

                    // Search any Czech town / village
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = citySearchQuery,
                            onValueChange = { citySearchQuery = it },
                            label = { Text("Vyhledat obec / město") },
                            placeholder = { Text("např. Tábor, Zlín…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { onSearchLocations(citySearchQuery) },
                            enabled = !uiState.isSearchingLocation && citySearchQuery.trim().length >= 2,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            if (uiState.isSearchingLocation) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Search, contentDescription = "Hledat", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    if (uiState.locationSearchResults.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            uiState.locationSearchResults.forEach { loc ->
                                Surface(
                                    onClick = {
                                        selectedLocationName = loc.name
                                        selectedLat = loc.latitude
                                        selectedLon = loc.longitude
                                        citySearchQuery = loc.name
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(loc.displayLabel, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                        Text("Vybrat", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }

                    // PV kWp presets + input
                    Text("Výkon FVE panelů (kWp)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        listOf(6.0, 10.0, 12.0, 15.0).forEach { kwp ->
                            val parsed = pvKwpText.replace(',', '.').toDoubleOrNull() ?: 0.0
                            FilterChip(
                                selected = abs(parsed - kwp) < 0.05,
                                onClick = { pvKwpText = "%.1f".format(kwp).replace('.', ',') },
                                label = { Text("${kwp.toInt()} kWp") },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = pvKwpText,
                            onValueChange = { input ->
                                pvKwpText = input.filter { it.isDigit() || it == '.' || it == ',' }
                            },
                            label = { Text("Výkon FVE (kWp)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Roof tilt presets
                    Text("Sklon střechy", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 30, 35, 45).forEach { tilt ->
                            FilterChip(
                                selected = roofTiltDeg == tilt,
                                onClick = { roofTiltDeg = tilt },
                                label = { Text("$tilt°") },
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val kwp = (pvKwpText.trim().replace(',', '.').toDoubleOrNull() ?: 10.0).coerceIn(0.5, 50.0)
                            onSaveSolarSettings(kwp, roofTiltDeg, selectedLocationName, selectedLat, selectedLon)
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Uložit předpověď FVE")
                    }
                }
            }
        }

        // 4. Theme Appearance
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Vzhled aplikace",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemePreference.entries.forEach { pref ->
                            FilterChip(
                                selected = uiState.settings.themePreference == pref,
                                onClick = { onSetTheme(pref) },
                                label = { Text(pref.labelCz) },
                            )
                        }
                    }
                }
            }
        }

        // 5. Inverter Diagnostics Info
        if (snapshot != null) {
            item {
                val dev = snapshot.deviceInfo
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.DeveloperBoard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Diagnostika střídače",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        DiagRow("Model", dev.displayModel)
                        DiagRow("Sériové číslo", dev.serialNumber.ifBlank { "–" })
                        DiagRow("Jmenovitý výkon", "${dev.ratedPowerW} W")
                        DiagRow("Platforma", if (dev.is745Platform) "745 (ET 15–30 kW / G2)" else "205 (ET)")
                        DiagRow("Eco Mode", if (dev.hasEcoModeV2) "V2 (podpora cílového SoC)" else "V1")
                        DiagRow("Rychlé nabíjení", if (dev.hasFastCharging) "Podporováno (47545)" else "Fallback přes Eco")
                        DiagRow("DSP Firmware", dev.firmware.ifBlank { "v${dev.dsp1Version}.${dev.dsp2Version}" })
                        DiagRow("ARM Firmware", dev.armFirmware.ifBlank { "v${dev.armVersion}" })
                        DiagRow("Reg 47000 (Režim)", "${snapshot.workModeRawValue} (${snapshot.operationMode.labelCz.substringBefore(" (")})")
                        DiagRow(
                            "Reg 47612 (Eco spínač)",
                            when (snapshot.ecoModeEnableRawValue) {
                                1 -> "1 (ZAP)"
                                0 -> "0 (VYP)"
                                null -> "Nepodporováno"
                                else -> snapshot.ecoModeEnableRawValue.toString()
                            },
                        )
                        DiagRow("Reg 47547 (Slot 1)", snapshot.slot1RawHex.ifBlank { "–" })
                        DiagRow("Reg 47545 (FastChg)", "${snapshot.fastChargingRawValue} (SoC ${snapshot.fastChargingSoc} %, výkon ${snapshot.fastChargingPowerPercent} %)")
                        DiagRow("Reg 45356 (Min. SoC)", "${snapshot.minSocOnGridRaw} % (Off-Grid ${snapshot.minSocOffGridPercent} %)")
                        DiagRow(
                            "Reg 45350 (Kapacita)",
                            if (snapshot.batteryCapacityAh > 0) {
                                val autoStr = snapshot.autoBatteryCapacityKwh?.let { " (≈ ${formatKwh(it)})" } ?: ""
                                "${snapshot.batteryCapacityAh} Ah$autoStr"
                            } else {
                                "0 (nehlásí)"
                            },
                        )
                        if (snapshot.batteryMinCellVoltageV != null && snapshot.batteryMaxCellVoltageV != null) {
                            DiagRow(
                                "Články BMS (37022–23)",
                                "%.3f – %.3f V (Δ %d mV)".format(
                                    java.util.Locale("cs", "CZ"),
                                    snapshot.batteryMinCellVoltageV,
                                    snapshot.batteryMaxCellVoltageV,
                                    snapshot.batteryCellDeltaMv ?: 0,
                                ),
                            )
                        }
                        DiagRow("Čas střídače (35100)", snapshot.timestamp)
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(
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

        // 6. App Updates (GitHub Releases)
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Aktualizace aplikace",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Aktuální verze: v${cz.gw15ket.app.BuildConfig.VERSION_NAME} (build ${cz.gw15ket.app.BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    when (val upd = uiState.updateState) {
                        UpdateUiState.Idle -> {
                            Text(
                                text = "Nové verze se automaticky kontrolují z GitHub Releases (martinxsin/gw15k-et).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        UpdateUiState.Checking -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Kontroluji nové verze na GitHubu…", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        is UpdateUiState.UpToDate -> {
                            Text(
                                text = "Máte nejnovější dostupnou verzi (v${upd.latestVersion}).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        is UpdateUiState.Error -> {
                            Text(
                                text = "Kontrola se nezdařila: ${upd.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        is UpdateUiState.Available -> {
                            val sizeMb = upd.release.apkSizeBytes / (1024.0 * 1024.0)
                            Text(
                                text = "Dostupná nová verze ${upd.release.tagName}" +
                                    if (sizeMb > 0.1) " (%.1f MB)".format(java.util.Locale("cs", "CZ"), sizeMb) else "",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (upd.release.releaseNotes.isNotBlank()) {
                                Text(
                                    text = upd.release.releaseNotes.take(360),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Button(
                                onClick = { onDownloadUpdate(upd.release) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Stáhnout a nainstalovat ${upd.release.tagName}")
                            }
                        }
                        is UpdateUiState.Downloading -> {
                            val pct = (upd.progressFraction * 100).roundToInt()
                            val dlMb = upd.downloadedBytes / (1024.0 * 1024.0)
                            val totMb = upd.totalBytes / (1024.0 * 1024.0)
                            Text(
                                text = "Stahuji ${upd.release.tagName}… $pct % (%.1f / %.1f MB)".format(
                                    java.util.Locale("cs", "CZ"),
                                    dlMb,
                                    totMb,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            LinearProgressIndicator(
                                progress = { upd.progressFraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        is UpdateUiState.ReadyToInstall -> {
                            Text(
                                text = if (upd.needsPermissionHint) {
                                    "Povolte v nastavení Androidu „Instalovat neznámé aplikace“ pro GW15K-ET a pak klepněte níže."
                                } else {
                                    "Aktualizace ${upd.release.tagName} je stažená a připravená k instalaci."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Button(
                                onClick = onInstallUpdate,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Instalovat ${upd.release.tagName}")
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onCheckForUpdates,
                        enabled = uiState.updateState !is UpdateUiState.Checking &&
                            uiState.updateState !is UpdateUiState.Downloading,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Zkontrolovat aktualizace")
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
    }
}
