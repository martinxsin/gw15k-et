package cz.gw15ket.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.gw15ket.app.BuildConfig
import cz.gw15ket.app.data.AppPreferencesRepository
import cz.gw15ket.app.data.AppSettings
import cz.gw15ket.app.data.AppUpdater
import cz.gw15ket.app.data.BackgroundSamplerJobService
import cz.gw15ket.app.data.GeoLocationResult
import cz.gw15ket.app.data.HistorySample
import cz.gw15ket.app.data.InstallLaunchResult
import cz.gw15ket.app.data.ReleaseInfo
import cz.gw15ket.app.data.SolarForecastClient
import cz.gw15ket.app.data.SolarForecastResult
import cz.gw15ket.app.data.TelemetryHistoryStore
import cz.gw15ket.app.data.ThemePreference
import cz.gw15ket.app.data.UpdateCheckResult
import cz.gw15ket.app.protocol.DemoGoodWeClient
import cz.gw15ket.app.protocol.DiscoveredInverter
import cz.gw15ket.app.protocol.EcoModeSlot
import cz.gw15ket.app.protocol.GoodWeDiscovery
import cz.gw15ket.app.protocol.GoodWeUdpClient
import cz.gw15ket.app.protocol.InverterClient
import cz.gw15ket.app.protocol.InverterSnapshot
import cz.gw15ket.app.protocol.OperationMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.Locale

enum class ConnectionState(val labelCz: String) {
    DEMO("Demo režim"),
    CONNECTING("Připojuji…"),
    CONNECTED("Připojeno"),
    ERROR("Chyba spojení"),
    NOT_CONFIGURED("Nenastaveno"),
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val latestVersion: String) : UpdateUiState
    data class Available(val release: ReleaseInfo) : UpdateUiState
    data class Downloading(
        val release: ReleaseInfo,
        val progressFraction: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateUiState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apkFile: File,
        val needsPermissionHint: Boolean = false,
    ) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

data class InverterUiState(
    val settings: AppSettings = AppSettings(),
    val snapshot: InverterSnapshot? = null,
    val connectionState: ConnectionState = ConnectionState.CONNECTING,
    val isRefreshing: Boolean = false,
    val isWriting: Boolean = false,
    val isDiscovering: Boolean = false,
    val discoveredInverters: List<DiscoveredInverter> = emptyList(),
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
    val lastSuccessTimeMs: Long? = null,
    // Solar forecast state
    val solarForecast: SolarForecastResult? = null,
    val isLoadingForecast: Boolean = false,
    val forecastError: String? = null,
    val locationSearchResults: List<GeoLocationResult> = emptyList(),
    val isSearchingLocation: Boolean = false,
    // Daily telemetry history state
    val selectedHistoryDate: LocalDate = LocalDate.now(),
    val availableHistoryDates: List<LocalDate> = listOf(LocalDate.now()),
    val historySamples: List<HistorySample> = emptyList(),
    // In-app updater state
    val updateState: UpdateUiState = UpdateUiState.Idle,
)

class InverterViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = AppPreferencesRepository(application.applicationContext)
    private val historyStore = TelemetryHistoryStore(application.applicationContext)

    private val _uiState = MutableStateFlow(InverterUiState())
    val uiState: StateFlow<InverterUiState> = _uiState.asStateFlow()

    private val demoClient = DemoGoodWeClient()
    private var activeClient: InverterClient? = null
    private var pollingJob: Job? = null
    private var lastForecastConfigKey: String? = null

    init {
        viewModelScope.launch {
            preferences.settingsFlow
                .distinctUntilChanged()
                .collectLatest { settings ->
                    val prev = _uiState.value.settings
                    val connectionChanged = activeClient == null ||
                        prev.demoMode != settings.demoMode ||
                        prev.inverterIp != settings.inverterIp ||
                        prev.inverterPort != settings.inverterPort ||
                        prev.commAddr != settings.commAddr ||
                        prev.pollIntervalSec != settings.pollIntervalSec

                    _uiState.update { it.copy(settings = settings) }

                    if (connectionChanged) {
                        reconnectAndStartPolling(settings)
                    }

                    val forecastKey = "${settings.latitude}|${settings.longitude}|${settings.pvCapacityKwp}|${settings.roofTiltDeg}|${settings.locationName}"
                    if (lastForecastConfigKey != forecastKey) {
                        lastForecastConfigKey = forecastKey
                        refreshSolarForecast(settings)
                    }
                }
        }
        // Silently check GitHub Releases once on startup
        checkForUpdates(silent = true)
    }

    private fun reconnectAndStartPolling(settings: AppSettings) {
        pollingJob?.cancel()
        if (activeClient !== demoClient) {
            activeClient?.close()
        }

        if (settings.demoMode) {
            BackgroundSamplerJobService.cancel(getApplication())
            activeClient = demoClient
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.DEMO,
                    errorMessage = null,
                )
            }
            viewModelScope.launch(Dispatchers.IO) {
                historyStore.ensureDemoSeedForToday()
                reloadHistoryForSelectedDate(isDemo = true)
            }
            startPollingLoop(settings.pollIntervalSec, isDemo = true)
            return
        }

        if (settings.inverterIp.isBlank()) {
            BackgroundSamplerJobService.cancel(getApplication())
            activeClient = null
            _uiState.update {
                it.copy(
                    snapshot = null,
                    connectionState = ConnectionState.NOT_CONFIGURED,
                    errorMessage = "Zadejte IP adresu střídače nebo použijte vyhledávání v Nastavení.",
                )
            }
            return
        }

        BackgroundSamplerJobService.schedule(getApplication())
        activeClient = GoodWeUdpClient(
            host = settings.inverterIp,
            port = settings.inverterPort,
            commAddr = settings.commAddr,
        )
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.CONNECTING,
                errorMessage = null,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            reloadHistoryForSelectedDate(isDemo = false)
        }
        startPollingLoop(settings.pollIntervalSec, isDemo = false)
    }

    private fun startPollingLoop(pollIntervalSec: Int, isDemo: Boolean) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                fetchOnce(isDemo = isDemo, showSpinner = _uiState.value.snapshot == null)
                delay(pollIntervalSec * 1000L)
            }
        }
    }

    fun refreshNow() {
        val settings = _uiState.value.settings
        viewModelScope.launch {
            fetchOnce(isDemo = settings.demoMode, showSpinner = true)
            // Refresh forecast if older than 30 min or missing
            val lastForecast = _uiState.value.solarForecast?.fetchedAtMs ?: 0L
            if (System.currentTimeMillis() - lastForecast > 30L * 60L * 1000L) {
                refreshSolarForecast(settings)
            }
        }
    }

    private suspend fun fetchOnce(isDemo: Boolean, showSpinner: Boolean) {
        val client = activeClient ?: return
        if (showSpinner) {
            _uiState.update { it.copy(isRefreshing = true) }
        }
        try {
            val snap = client.readSnapshot()
            _uiState.update {
                it.copy(
                    snapshot = snap,
                    connectionState = if (isDemo) ConnectionState.DEMO else ConnectionState.CONNECTED,
                    isRefreshing = false,
                    errorMessage = null,
                    lastSuccessTimeMs = System.currentTimeMillis(),
                )
            }
            withContext(Dispatchers.IO) {
                val appended = historyStore.appendSample(
                    sample = TelemetryHistoryStore.fromSnapshot(snap),
                    isDemo = isDemo,
                )
                if (appended || _uiState.value.historySamples.isEmpty()) {
                    reloadHistoryForSelectedDate(isDemo = isDemo)
                }
            }
        } catch (ex: Exception) {
            _uiState.update {
                it.copy(
                    connectionState = if (isDemo) ConnectionState.DEMO else ConnectionState.ERROR,
                    isRefreshing = false,
                    errorMessage = ex.message ?: "Nepodařilo se načíst data ze střídače.",
                )
            }
        }
    }

    fun selectHistoryDate(date: LocalDate) {
        val isDemo = _uiState.value.settings.demoMode
        _uiState.update { it.copy(selectedHistoryDate = date) }
        viewModelScope.launch(Dispatchers.IO) {
            reloadHistoryForSelectedDate(isDemo = isDemo)
        }
    }

    private fun reloadHistoryForSelectedDate(isDemo: Boolean) {
        val dates = historyStore.availableDates(isDemo)
        val currentSelected = _uiState.value.selectedHistoryDate
        val effectiveDate = if (dates.contains(currentSelected)) currentSelected else dates.first()
        val samples = historyStore.loadDay(effectiveDate, isDemo)
        _uiState.update {
            it.copy(
                selectedHistoryDate = effectiveDate,
                availableHistoryDates = dates,
                historySamples = samples,
            )
        }
    }

    fun refreshSolarForecast(settingsOverride: AppSettings? = null) {
        val settings = settingsOverride ?: _uiState.value.settings
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingForecast = true, forecastError = null) }
            try {
                val result = SolarForecastClient.fetchForecast(
                    latitude = settings.latitude,
                    longitude = settings.longitude,
                    pvCapacityKwp = settings.pvCapacityKwp,
                    roofTiltDeg = settings.roofTiltDeg,
                    locationName = settings.locationName,
                )
                _uiState.update {
                    it.copy(
                        solarForecast = result,
                        isLoadingForecast = false,
                        forecastError = null,
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingForecast = false,
                        forecastError = ex.message ?: "Nepodařilo se načíst předpověď počasí.",
                    )
                }
            }
        }
    }

    fun searchLocations(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSearchingLocation = true) }
            try {
                val results = SolarForecastClient.searchLocations(query)
                _uiState.update {
                    it.copy(
                        isSearchingLocation = false,
                        locationSearchResults = results,
                        snackbarMessage = if (results.isEmpty()) "Město „$query“ nebylo nalezeno." else null,
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isSearchingLocation = false,
                        snackbarMessage = "Vyhledání lokality selhalo: ${ex.message}",
                    )
                }
            }
        }
    }

    fun saveSolarSettings(
        pvCapacityKwp: Double,
        roofTiltDeg: Int,
        locationName: String,
        latitude: Double,
        longitude: Double,
    ) {
        viewModelScope.launch {
            preferences.saveSolarSettings(
                pvCapacityKwp = pvCapacityKwp,
                roofTiltDeg = roofTiltDeg,
                locationName = locationName,
                latitude = latitude,
                longitude = longitude,
            )
            _uiState.update {
                it.copy(
                    locationSearchResults = emptyList(),
                    snackbarMessage = "Předpověď FVE uložena ($locationName, ${String.format(Locale("cs", "CZ"), "%.1f kWp", pvCapacityKwp)}).",
                )
            }
        }
    }

    fun startManualCharging(powerPercent: Int, targetSoc: Int) {
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true, errorMessage = null) }
            try {
                preferences.saveManualChargeDefaults(powerPercent, targetSoc)
                client.startManualCharging(powerPercent, targetSoc)
                val snap = client.readSnapshot()
                _uiState.update {
                    it.copy(
                        snapshot = snap,
                        isWriting = false,
                        snackbarMessage = "Ruční nabíjení spuštěno ($powerPercent %, cíl $targetSoc %).",
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Chyba spuštění nabíjení: ${ex.message}",
                    )
                }
            }
        }
    }

    fun stopManualCharging() {
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true, errorMessage = null) }
            try {
                client.stopManualCharging()
                val snap = client.readSnapshot()
                _uiState.update {
                    it.copy(
                        snapshot = snap,
                        isWriting = false,
                        snackbarMessage = "Ruční nabíjení bylo zastaveno.",
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Chyba zastavení nabíjení: ${ex.message}",
                    )
                }
            }
        }
    }

    /** Quickly pauses an active Eco schedule right from the Dashboard while preserving all saved slots. */
    fun stopActiveEcoPlan() {
        val snap = _uiState.value.snapshot ?: return
        val nonEcoMode = if (snap.deviceInfo.is745Platform) OperationMode.SELF_USE else OperationMode.GENERAL
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true) }
            try {
                client.setOperationMode(nonEcoMode)
                val updated = client.readSnapshot()
                _uiState.update {
                    it.copy(
                        snapshot = updated,
                        isWriting = false,
                        snackbarMessage = "Běžící plán zastaven (režim ${nonEcoMode.labelCz.substringBefore(" (")}). Uložené sloty zůstaly zachovány.",
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Zastavení plánu selhalo: ${ex.message}",
                    )
                }
            }
        }
    }

    fun saveEcoSlot(slot: EcoModeSlot, activateEcoMode: Boolean = true) {
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true) }
            try {
                client.saveEcoSlot(slot, activateEcoMode)
                val snap = client.readSnapshot()
                val msg = when {
                    slot.isEmpty -> "Slot ${slot.slotNumber} byl vymazán."
                    activateEcoMode && slot.enabled && snap.isEcoSwitchMissing ->
                        "Slot ${slot.slotNumber} uložen, ale reg. 47612 zůstal 0 – zkontrolujte Diagnostiku."
                    activateEcoMode && slot.enabled && snap.ecoModeEnableRawValue == 1 ->
                        "Slot ${slot.slotNumber} uložen a Eco plánovač aktivován (${slot.formatTimeRange()})."
                    else ->
                        "Slot ${slot.slotNumber} uložen do střídače (${slot.formatTimeRange()})."
                }
                _uiState.update {
                    it.copy(
                        snapshot = snap,
                        isWriting = false,
                        snackbarMessage = msg,
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Nepodařilo se uložit plán: ${ex.message}",
                    )
                }
            }
        }
    }

    fun saveEcoSlots(slots: List<EcoModeSlot>, activateEcoMode: Boolean = true, successMsg: String) {
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true) }
            try {
                client.saveEcoSlots(slots, activateEcoMode)
                val snap = client.readSnapshot()
                _uiState.update {
                    it.copy(
                        snapshot = snap,
                        isWriting = false,
                        snackbarMessage = successMsg,
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Nepodařilo se uložit plány: ${ex.message}",
                    )
                }
            }
        }
    }

    fun setOperationMode(mode: OperationMode) {
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true) }
            try {
                client.setOperationMode(mode)
                val snap = client.readSnapshot()
                val msg = if (mode == OperationMode.ECO && snap.ecoModeEnableRawValue == 1) {
                    "Eco režim a hlavní plánovač (47612) jsou zapnuté."
                } else {
                    "Režim střídače změněn na: ${mode.labelCz}."
                }
                _uiState.update {
                    it.copy(
                        snapshot = snap,
                        isWriting = false,
                        snackbarMessage = msg,
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Změna režimu selhala: ${ex.message}",
                    )
                }
            }
        }
    }

    fun syncInverterTime() {
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true) }
            try {
                client.syncInverterTime()
                val snap = client.readSnapshot()
                _uiState.update {
                    it.copy(
                        snapshot = snap,
                        isWriting = false,
                        snackbarMessage = "Čas střídače byl synchronizován (${snap.timestamp}).",
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Synchronizace času selhala: ${ex.message}",
                    )
                }
            }
        }
    }

    fun setMinSocProtection(minSocOnGrid: Int, minSocOffGrid: Int) {
        val client = activeClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isWriting = true) }
            try {
                client.setMinSocProtection(minSocOnGrid, minSocOffGrid)
                val snap = client.readSnapshot()
                _uiState.update {
                    it.copy(
                        snapshot = snap,
                        isWriting = false,
                        snackbarMessage = "Ochrana baterie uložena (On-Grid min. $minSocOnGrid %, Off-Grid min. $minSocOffGrid %).",
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isWriting = false,
                        snackbarMessage = "Uložení limitu vybití selhalo: ${ex.message}",
                    )
                }
            }
        }
    }

    fun saveConnectionSettings(
        ip: String,
        port: Int,
        commAddr: Int,
        pollIntervalSec: Int,
        demoMode: Boolean,
    ) {
        viewModelScope.launch {
            preferences.saveConnection(ip, port, commAddr, pollIntervalSec, demoMode)
            _uiState.update {
                it.copy(
                    snackbarMessage = if (demoMode) {
                        "Přepnuto do Demo režimu (simulace GW15K-ET)."
                    } else {
                        "Připojení uloženo ($ip:$port)."
                    },
                )
            }
        }
    }

    fun setDemoMode(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setDemoMode(enabled)
        }
    }

    fun setTheme(theme: ThemePreference) {
        viewModelScope.launch {
            preferences.setTheme(theme)
        }
    }

    fun setBatteryCapacityKwh(kwh: Double) {
        viewModelScope.launch {
            val clean = kwh.coerceIn(0.0, 200.0)
            preferences.setBatteryCapacityKwh(clean)
            _uiState.update {
                it.copy(
                    snackbarMessage = if (clean <= 0.5) {
                        "Kapacita baterie nastavena na automaticky ze střídače."
                    } else {
                        "Kapacita baterie uložena (${String.format(Locale("cs", "CZ"), "%.1f kWh", clean)})."
                    },
                )
            }
        }
    }

    fun discoverInverters() {
        viewModelScope.launch {
            _uiState.update { it.copy(isDiscovering = true, discoveredInverters = emptyList()) }
            try {
                val found = GoodWeDiscovery.discover()
                _uiState.update {
                    it.copy(
                        isDiscovering = false,
                        discoveredInverters = found,
                        snackbarMessage = if (found.isEmpty()) {
                            "V síti nebyl nalezen žádný GoodWe střídač. Zkontrolujte Wi-Fi nebo zadejte IP ručně."
                        } else {
                            "Nalezeno střídačů v síti: ${found.size}"
                        },
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        isDiscovering = false,
                        snackbarMessage = "Vyhledávání selhalo: ${ex.message}",
                    )
                }
            }
        }
    }

    fun checkForUpdates(silent: Boolean = false) {
        if (_uiState.value.updateState is UpdateUiState.Downloading) return
        viewModelScope.launch {
            if (!silent) {
                _uiState.update { it.copy(updateState = UpdateUiState.Checking) }
            }
            try {
                when (val result = AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        _uiState.update {
                            it.copy(
                                updateState = UpdateUiState.Available(result.release),
                                snackbarMessage = if (silent) {
                                    null
                                } else {
                                    "Je dostupná nová verze ${result.release.tagName}!"
                                },
                            )
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        _uiState.update {
                            it.copy(
                                updateState = UpdateUiState.UpToDate(result.latestVersion),
                                snackbarMessage = if (silent) {
                                    null
                                } else {
                                    "Máte nejnovější verzi (v${result.currentVersion})."
                                },
                            )
                        }
                    }
                    UpdateCheckResult.NoReleasesYet -> {
                        _uiState.update {
                            it.copy(
                                updateState = if (silent) UpdateUiState.Idle else UpdateUiState.UpToDate(BuildConfig.VERSION_NAME),
                                snackbarMessage = if (silent) null else "Na GitHubu zatím není publikována novější verze.",
                            )
                        }
                    }
                }
            } catch (ex: Exception) {
                if (!silent) {
                    val msg = ex.message ?: "Nepodařilo se zkontrolovat aktualizace."
                    _uiState.update {
                        it.copy(
                            updateState = UpdateUiState.Error(msg),
                            snackbarMessage = "Kontrola aktualizací selhala: $msg",
                        )
                    }
                }
            }
        }
    }

    fun downloadAndInstallUpdate(release: ReleaseInfo) {
        if (_uiState.value.updateState is UpdateUiState.Downloading) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = UpdateUiState.Downloading(
                        release = release,
                        progressFraction = 0f,
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes,
                    ),
                )
            }
            try {
                val apkFile = AppUpdater.downloadApk(
                    context = getApplication(),
                    release = release,
                    onProgress = { downloaded, total ->
                        val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        _uiState.update {
                            it.copy(
                                updateState = UpdateUiState.Downloading(
                                    release = release,
                                    progressFraction = frac,
                                    downloadedBytes = downloaded,
                                    totalBytes = total,
                                ),
                            )
                        }
                    },
                )
                val launchResult = AppUpdater.launchApkInstaller(getApplication(), apkFile)
                val needsPerm = launchResult == InstallLaunchResult.NEEDS_PERMISSION
                _uiState.update {
                    it.copy(
                        updateState = UpdateUiState.ReadyToInstall(
                            release = release,
                            apkFile = apkFile,
                            needsPermissionHint = needsPerm,
                        ),
                        snackbarMessage = if (needsPerm) {
                            "Povolte v nastavení Androidu instalaci neznámých aplikací pro GW15K-ET a pak klepněte na Instalovat."
                        } else {
                            "Instalátor aktualizace ${release.tagName} byl spuštěn."
                        },
                    )
                }
            } catch (ex: Exception) {
                val msg = ex.message ?: "Stažení aktualizace selhalo."
                _uiState.update {
                    it.copy(
                        updateState = UpdateUiState.Available(release),
                        snackbarMessage = "Chyba stahování: $msg",
                    )
                }
            }
        }
    }

    fun installDownloadedApk() {
        val ready = _uiState.value.updateState as? UpdateUiState.ReadyToInstall ?: return
        if (!ready.apkFile.exists()) {
            downloadAndInstallUpdate(ready.release)
            return
        }
        try {
            val result = AppUpdater.launchApkInstaller(getApplication(), ready.apkFile)
            val needsPerm = result == InstallLaunchResult.NEEDS_PERMISSION
            _uiState.update {
                it.copy(
                    updateState = ready.copy(needsPermissionHint = needsPerm),
                    snackbarMessage = if (needsPerm) {
                        "Povolte prosím instalaci z tohoto zdroje a vraťte se zpět."
                    } else {
                        "Spouštím instalátor verze ${ready.release.tagName}…"
                    },
                )
            }
        } catch (ex: Exception) {
            _uiState.update {
                it.copy(snackbarMessage = "Nepodařilo se otevřít instalátor: ${ex.message}")
            }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        pollingJob?.cancel()
        if (activeClient !== demoClient) {
            activeClient?.close()
        }
    }
}
