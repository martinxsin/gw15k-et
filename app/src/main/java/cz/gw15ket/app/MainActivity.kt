package cz.gw15ket.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.gw15ket.app.ui.ConnectionState
import cz.gw15ket.app.ui.InverterViewModel
import cz.gw15ket.app.ui.screens.ChartsScreen
import cz.gw15ket.app.ui.screens.DashboardScreen
import cz.gw15ket.app.ui.screens.ScheduleScreen
import cz.gw15ket.app.ui.screens.SettingsScreen
import cz.gw15ket.app.ui.theme.EnergyColors
import cz.gw15ket.app.ui.theme.GW15KETTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: InverterViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            GW15KETTheme(themePreference = uiState.settings.themePreference) {
                GW15KETApp(viewModel = viewModel)
            }
        }
    }
}

private enum class AppTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Přehled", Icons.Rounded.Dashboard),
    CHARTS("Grafy", Icons.Rounded.ShowChart),
    SCHEDULE("Noční plán", Icons.Rounded.Bedtime),
    SETTINGS("Nastavení", Icons.Rounded.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GW15KETApp(viewModel: InverterViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "GW15K-ET",
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(10.dp))
                        ConnectionPill(state = uiState.connectionState)
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshNow() },
                        enabled = !uiState.isRefreshing,
                    ) {
                        if (uiState.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Obnovit data")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                AppTab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (AppTab.entries[selectedTab]) {
                AppTab.DASHBOARD -> DashboardScreen(
                    uiState = uiState,
                    onStartManualCharge = viewModel::startManualCharging,
                    onStopManualCharge = viewModel::stopManualCharging,
                    onStopActivePlan = viewModel::stopActiveEcoPlan,
                    onRefreshForecast = { viewModel.refreshSolarForecast() },
                    onDownloadUpdate = viewModel::downloadAndInstallUpdate,
                    onInstallUpdate = viewModel::installDownloadedApk,
                    onOpenSchedule = { selectedTab = AppTab.SCHEDULE.ordinal },
                    onOpenSettings = { selectedTab = AppTab.SETTINGS.ordinal },
                    onRetry = viewModel::refreshNow,
                )
                AppTab.CHARTS -> ChartsScreen(
                    uiState = uiState,
                    onSelectDate = viewModel::selectHistoryDate,
                    onRefreshForecast = { viewModel.refreshSolarForecast() },
                )
                AppTab.SCHEDULE -> ScheduleScreen(
                    uiState = uiState,
                    onSaveSlot = viewModel::saveEcoSlot,
                    onSaveSlots = viewModel::saveEcoSlots,
                    onSetOperationMode = viewModel::setOperationMode,
                    onSyncTime = viewModel::syncInverterTime,
                )
                AppTab.SETTINGS -> SettingsScreen(
                    uiState = uiState,
                    onSaveConnection = viewModel::saveConnectionSettings,
                    onSetDemoMode = viewModel::setDemoMode,
                    onDiscoverInverters = viewModel::discoverInverters,
                    onSaveMinSoc = viewModel::setMinSocProtection,
                    onSetTheme = viewModel::setTheme,
                    onSyncTime = viewModel::syncInverterTime,
                    onSaveBatteryCapacity = viewModel::setBatteryCapacityKwh,
                    onSearchLocations = viewModel::searchLocations,
                    onSaveSolarSettings = viewModel::saveSolarSettings,
                    onCheckForUpdates = { viewModel.checkForUpdates(silent = false) },
                    onDownloadUpdate = viewModel::downloadAndInstallUpdate,
                    onInstallUpdate = viewModel::installDownloadedApk,
                )
            }
        }
    }
}

@Composable
private fun ConnectionPill(state: ConnectionState) {
    val color = when (state) {
        ConnectionState.CONNECTED -> EnergyColors.BatteryGreen
        ConnectionState.DEMO -> EnergyColors.GridBlue
        ConnectionState.CONNECTING -> EnergyColors.SolarAmber
        ConnectionState.ERROR, ConnectionState.NOT_CONFIGURED -> MaterialTheme.colorScheme.error
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
    ) {
        Text(
            text = state.labelCz,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}
