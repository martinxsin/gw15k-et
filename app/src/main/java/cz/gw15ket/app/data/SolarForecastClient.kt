package cz.gw15ket.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class GeoLocationResult(
    val name: String,
    val region: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
) {
    val displayLabel: String
        get() = listOf(name, region).filter { it.isNotBlank() }.joinToString(", ")
}

data class SolarDayForecast(
    val dateIso: String,
    val weatherCode: Int,
    val weatherLabelCz: String,
    val tempMinC: Double,
    val tempMaxC: Double,
    val sunshineHours: Double,
    val expectedPvKwh: Double,
    /** 24 hourly expected PV outputs in kW (index = hour 0..23). */
    val hourlyPvKw: List<Double>,
)

data class SolarForecastResult(
    val locationName: String,
    val pvCapacityKwp: Double,
    val roofTiltDeg: Int,
    val today: SolarDayForecast,
    val tomorrow: SolarDayForecast,
    val fetchedAtMs: Long = System.currentTimeMillis(),
)

enum class NightChargeLevel {
    HIGH,
    MEDIUM,
    LOW,
    NONE,
}

data class NightChargeRecommendation(
    val recommendedSoc: Int,
    val headlineCz: String,
    val detailCz: String,
    val level: NightChargeLevel,
)

/**
 * Fetches free solar irradiance & weather forecasts from Open-Meteo (no API key required)
 * and computes expected PV production (kWh) + nighttime battery charge recommendations.
 */
object SolarForecastClient {
    /** Standard PV system performance ratio (inverter + temperature + cabling + shading losses). */
    const val PERFORMANCE_RATIO = 0.80

    val CZECH_CITY_PRESETS: List<GeoLocationResult> = listOf(
        GeoLocationResult("Praha", "Hlavní město Praha", "Česko", 50.0755, 14.4378),
        GeoLocationResult("Brno", "Jihomoravský", "Česko", 49.1952, 16.6080),
        GeoLocationResult("Ostrava", "Moravskoslezský", "Česko", 49.8209, 18.2625),
        GeoLocationResult("Plzeň", "Plzeňský", "Česko", 49.7384, 13.3736),
        GeoLocationResult("Olomouc", "Olomoucký", "Česko", 49.5938, 17.2509),
        GeoLocationResult("České Budějovice", "Jihočeský", "Česko", 48.9745, 14.4743),
        GeoLocationResult("Hradec Králové", "Královéhradecký", "Česko", 50.2104, 15.8252),
        GeoLocationResult("Liberec", "Liberecký", "Česko", 50.7663, 15.0543),
    )

    suspend fun fetchForecast(
        latitude: Double,
        longitude: Double,
        pvCapacityKwp: Double,
        roofTiltDeg: Int,
        locationName: String,
    ): SolarForecastResult = withContext(Dispatchers.IO) {
        val latStr = String.format(Locale.US, "%.4f", latitude)
        val lonStr = String.format(Locale.US, "%.4f", longitude)
        val urlStr = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$latStr&longitude=$lonStr" +
            "&hourly=global_tilted_irradiance,shortwave_radiation" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunshine_duration" +
            "&tilt=${roofTiltDeg.coerceIn(0, 90)}&azimuth=0&forecast_days=2&timezone=auto"

        val body = httpGet(urlStr)
        parseForecastJson(
            jsonBody = body,
            pvCapacityKwp = pvCapacityKwp,
            roofTiltDeg = roofTiltDeg,
            locationName = locationName,
        )
    }

    suspend fun searchLocations(query: String): List<GeoLocationResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val urlStr = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=6&language=cs&format=json"
        val body = httpGet(urlStr)
        val root = JSONObject(body)
        val results = root.optJSONArray("results") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                add(
                    GeoLocationResult(
                        name = obj.optString("name", ""),
                        region = obj.optString("admin1", ""),
                        country = obj.optString("country", ""),
                        latitude = obj.optDouble("latitude", 50.0755),
                        longitude = obj.optDouble("longitude", 14.4378),
                    ),
                )
            }
        }
    }

    internal fun parseForecastJson(
        jsonBody: String,
        pvCapacityKwp: Double,
        roofTiltDeg: Int,
        locationName: String,
    ): SolarForecastResult {
        val root = JSONObject(jsonBody)
        val hourly = root.getJSONObject("hourly")
        val gtiArr = hourly.optJSONArray("global_tilted_irradiance")
        val swArr = hourly.optJSONArray("shortwave_radiation")
        val irradiance = MutableList(48) { idx ->
            val gti = gtiArr?.optDouble(idx, Double.NaN) ?: Double.NaN
            val sw = swArr?.optDouble(idx, 0.0) ?: 0.0
            when {
                !gti.isNaN() && gti >= 0.0 -> gti
                !sw.isNaN() && sw >= 0.0 -> sw
                else -> 0.0
            }
        }

        val daily = root.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val weatherCodes = daily.getJSONArray("weather_code")
        val tempMax = daily.getJSONArray("temperature_2m_max")
        val tempMin = daily.getJSONArray("temperature_2m_min")
        val sunshineSec = daily.getJSONArray("sunshine_duration")

        fun buildDay(dayIndex: Int): SolarDayForecast {
            val start = dayIndex * 24
            val dayIrradiance = irradiance.subList(start, (start + 24).coerceAtMost(irradiance.size))
            return buildDayForecast(
                dateIso = dates.optString(dayIndex, ""),
                weatherCode = weatherCodes.optInt(dayIndex, 3),
                tempMinC = tempMin.optDouble(dayIndex, 0.0),
                tempMaxC = tempMax.optDouble(dayIndex, 0.0),
                sunshineSeconds = sunshineSec.optDouble(dayIndex, 0.0),
                hourlyIrradianceWm2 = dayIrradiance,
                pvCapacityKwp = pvCapacityKwp,
            )
        }

        return SolarForecastResult(
            locationName = locationName,
            pvCapacityKwp = pvCapacityKwp,
            roofTiltDeg = roofTiltDeg,
            today = buildDay(0),
            tomorrow = buildDay(1),
        )
    }

    /** Pure-Kotlin builder (unit-testable on JVM without Android org.json stubs). */
    fun buildDayForecast(
        dateIso: String,
        weatherCode: Int,
        tempMinC: Double,
        tempMaxC: Double,
        sunshineSeconds: Double,
        hourlyIrradianceWm2: List<Double>,
        pvCapacityKwp: Double,
    ): SolarDayForecast {
        val safeKwp = pvCapacityKwp.coerceIn(0.5, 50.0)
        val hourlyKw = List(24) { h ->
            val wm2 = hourlyIrradianceWm2.getOrElse(h) { 0.0 }.coerceAtLeast(0.0)
            ((wm2 / 1000.0) * safeKwp * PERFORMANCE_RATIO).coerceAtMost(safeKwp)
        }
        val totalKwh = hourlyKw.sum()
        return SolarDayForecast(
            dateIso = dateIso,
            weatherCode = weatherCode,
            weatherLabelCz = wmoWeatherLabelCz(weatherCode),
            tempMinC = tempMinC,
            tempMaxC = tempMaxC,
            sunshineHours = (sunshineSeconds / 3600.0).coerceAtLeast(0.0),
            expectedPvKwh = totalKwh,
            hourlyPvKw = hourlyKw,
        )
    }

    /**
     * Recommends nighttime target battery SoC based on tomorrow's expected PV yield vs battery capacity.
     */
    fun recommendNightCharge(
        tomorrowPvKwh: Double,
        batteryCapacityKwh: Double?,
    ): NightChargeRecommendation {
        val refCap = (batteryCapacityKwh ?: 14.0).coerceIn(5.0, 100.0)
        val ratio = tomorrowPvKwh / refCap
        val kwhStr = String.format(Locale("cs", "CZ"), "%.1f kWh", tomorrowPvKwh)

        return when {
            ratio < 0.6 -> NightChargeRecommendation(
                recommendedSoc = 95,
                headlineCz = "Doporučeno nabít v noci na 90–100 %",
                detailCz = "Zítra se čeká malá výroba ($kwhStr) – vyplatí se baterii v noci nabít téměř doplna.",
                level = NightChargeLevel.HIGH,
            )
            ratio < 1.3 -> NightChargeRecommendation(
                recommendedSoc = 75,
                headlineCz = "Stačí noční nabití cca na 70–80 %",
                detailCz = "Zítra střídavý svit (odhad $kwhStr) – nechte v baterii místo pro denní FVE.",
                level = NightChargeLevel.MEDIUM,
            )
            ratio < 2.2 -> NightChargeRecommendation(
                recommendedSoc = 50,
                headlineCz = "Stačí lehké noční dobití (40–55 %)",
                detailCz = "Zítra slunečněji (odhad $kwhStr) – FVE baterii přes den pohodlně doplní.",
                level = NightChargeLevel.LOW,
            )
            else -> NightChargeRecommendation(
                recommendedSoc = 30,
                headlineCz = "Zítra hodně slunce – noční nabíjení není nutné",
                detailCz = "Očekávaná výroba $kwhStr bohatě pokryje dům i dobití baterie z FVE.",
                level = NightChargeLevel.NONE,
            )
        }
    }

    fun wmoWeatherLabelCz(code: Int): String = when (code) {
        0 -> "Jasno"
        1 -> "Skoro jasno"
        2 -> "Polojasno"
        3 -> "Zataženo"
        45, 48 -> "Mlha"
        51, 53, 55, 56, 57 -> "Mrholení"
        61, 63, 65, 66, 67 -> "Déšť"
        71, 73, 75, 77, 85, 86 -> "Sněžení"
        80, 81, 82 -> "Přeháňky"
        95, 96, 99 -> "Bouřka"
        else -> "Oblačno"
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "GW15K-ET-Android/1.1")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code při načítání předpovědi.")
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
