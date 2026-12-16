package cz.gw15ket.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.gw15ket.app.data.AppPreferencesRepository
import cz.gw15ket.app.data.AppSettings
import cz.gw15ket.app.data.ThemePreference
import cz.gw15ket.app.protocol.DemoGoodWeClient
import cz.gw15ket.app.protocol.DiscoveredInverter
import cz.gw15ket.app.protocol.EcoModeSlot
import cz.gw15ket.app.protocol.GoodWeDiscovery
import cz.gw15ket.app.protocol.GoodWeUdpClient
import cz.gw15ket.app.protocol.InverterClient
import cz.gw15ket.app.protocol.InverterSnapshot
import cz.gw15ket.app.protocol.OperationMode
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

enum class ConnectionState(val labelCz: String) {
    DEMO("Demo režim"),
    CONNECTING("Připojuji…"),
    CONNECTED("Připojeno"),
    ERROR("Chyba spojení"),
    NOT_CONFIGURED("Nenastaveno"),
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
)

class InverterViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = AppPreferencesRepository(application.applicationContext)

    private val _uiState = MutableStateFlow(InverterUiState())
    val uiState: StateFlow<InverterUiState> = _uiState.asStateFlow()

    private val demoClient = DemoGoodWeClient()
    private var activeClient: InverterClient? = null
    private var pollingJob: Job? = null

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
                }
        }
    }

    private fun reconnectAndStartPolling(settings: AppSettings) {
        pollingJob?.cancel()
        if (activeClient !== demoClient) {
            activeClient?.close()
        }

        if (settings.demoMode) {
            activeClient = demoClient
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.DEMO,
                    errorMessage = null,
                )
            }
            startPollingLoop(settings.pollIntervalSec, isDemo = true)
            return
        }

        if (settings.inverterIp.isBlank()) {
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
                        "Kapacita baterie uložena (${String.format(java.util.Locale("cs", "CZ"), "%.1f kWh", clean)})."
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
