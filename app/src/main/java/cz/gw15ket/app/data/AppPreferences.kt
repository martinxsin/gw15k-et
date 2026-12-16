package cz.gw15ket.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.gw15ket.app.protocol.ModbusRtu
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "gw15ket_settings")

enum class ThemePreference(val labelCz: String) {
    SYSTEM("Podle systému"),
    DARK("Tmavý režim"),
    LIGHT("Světlý režim"),
}

data class AppSettings(
    val inverterIp: String = "",
    val inverterPort: Int = ModbusRtu.DEFAULT_UDP_PORT,
    val commAddr: Int = ModbusRtu.DEFAULT_COMM_ADDR,
    val pollIntervalSec: Int = 15,
    val demoMode: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val manualChargePowerPercent: Int = 50,
    val manualChargeTargetSoc: Int = 90,
    /** 0.0 = automatic from inverter reg 45350; >0 = user-specified nominal capacity in kWh */
    val batteryCapacityKwh: Double = 0.0,
    /** Solar forecast settings */
    val pvCapacityKwp: Double = 10.0,
    val roofTiltDeg: Int = 35,
    val locationName: String = "Praha",
    val latitude: Double = 50.0755,
    val longitude: Double = 14.4378,
)

class AppPreferencesRepository(private val context: Context) {
    private object Keys {
        val INVERTER_IP = stringPreferencesKey("inverter_ip")
        val INVERTER_PORT = intPreferencesKey("inverter_port")
        val COMM_ADDR = intPreferencesKey("comm_addr")
        val POLL_INTERVAL_SEC = intPreferencesKey("poll_interval_sec")
        val DEMO_MODE = booleanPreferencesKey("demo_mode")
        val THEME = stringPreferencesKey("theme_mode")
        val MANUAL_POWER = intPreferencesKey("manual_charge_power")
        val MANUAL_SOC = intPreferencesKey("manual_charge_soc")
        val BATTERY_CAPACITY_KWH = doublePreferencesKey("battery_capacity_kwh")
        val PV_CAPACITY_KWP = doublePreferencesKey("pv_capacity_kwp")
        val ROOF_TILT_DEG = intPreferencesKey("roof_tilt_deg")
        val LOCATION_NAME = stringPreferencesKey("location_name")
        val LATITUDE = doublePreferencesKey("latitude")
        val LONGITUDE = doublePreferencesKey("longitude")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            inverterIp = prefs[Keys.INVERTER_IP] ?: "",
            inverterPort = prefs[Keys.INVERTER_PORT] ?: ModbusRtu.DEFAULT_UDP_PORT,
            commAddr = prefs[Keys.COMM_ADDR] ?: ModbusRtu.DEFAULT_COMM_ADDR,
            pollIntervalSec = (prefs[Keys.POLL_INTERVAL_SEC] ?: 15).coerceIn(5, 120),
            demoMode = prefs[Keys.DEMO_MODE] ?: true,
            themePreference = runCatching {
                ThemePreference.valueOf(prefs[Keys.THEME] ?: ThemePreference.SYSTEM.name)
            }.getOrDefault(ThemePreference.SYSTEM),
            manualChargePowerPercent = (prefs[Keys.MANUAL_POWER] ?: 50).coerceIn(5, 100),
            manualChargeTargetSoc = (prefs[Keys.MANUAL_SOC] ?: 90).coerceIn(20, 100),
            batteryCapacityKwh = (prefs[Keys.BATTERY_CAPACITY_KWH] ?: 0.0).coerceIn(0.0, 200.0),
            pvCapacityKwp = (prefs[Keys.PV_CAPACITY_KWP] ?: 10.0).coerceIn(0.5, 50.0),
            roofTiltDeg = (prefs[Keys.ROOF_TILT_DEG] ?: 35).coerceIn(0, 90),
            locationName = prefs[Keys.LOCATION_NAME] ?: "Praha",
            latitude = prefs[Keys.LATITUDE] ?: 50.0755,
            longitude = prefs[Keys.LONGITUDE] ?: 14.4378,
        )
    }

    suspend fun saveConnection(ip: String, port: Int, commAddr: Int, pollIntervalSec: Int, demoMode: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.INVERTER_IP] = ip.trim()
            prefs[Keys.INVERTER_PORT] = port.coerceIn(1, 65535)
            prefs[Keys.COMM_ADDR] = commAddr.coerceIn(1, 255)
            prefs[Keys.POLL_INTERVAL_SEC] = pollIntervalSec.coerceIn(5, 120)
            prefs[Keys.DEMO_MODE] = demoMode
        }
    }

    suspend fun setDemoMode(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEMO_MODE] = enabled
        }
    }

    suspend fun setTheme(theme: ThemePreference) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME] = theme.name
        }
    }

    suspend fun saveManualChargeDefaults(powerPercent: Int, targetSoc: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.MANUAL_POWER] = powerPercent.coerceIn(5, 100)
            prefs[Keys.MANUAL_SOC] = targetSoc.coerceIn(20, 100)
        }
    }

    suspend fun setBatteryCapacityKwh(kwh: Double) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BATTERY_CAPACITY_KWH] = kwh.coerceIn(0.0, 200.0)
        }
    }

    suspend fun saveSolarSettings(
        pvCapacityKwp: Double,
        roofTiltDeg: Int,
        locationName: String,
        latitude: Double,
        longitude: Double,
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.PV_CAPACITY_KWP] = pvCapacityKwp.coerceIn(0.5, 50.0)
            prefs[Keys.ROOF_TILT_DEG] = roofTiltDeg.coerceIn(0, 90)
            prefs[Keys.LOCATION_NAME] = locationName.trim().ifBlank { "Praha" }
            prefs[Keys.LATITUDE] = latitude.coerceIn(-90.0, 90.0)
            prefs[Keys.LONGITUDE] = longitude.coerceIn(-180.0, 180.0)
        }
    }
}
