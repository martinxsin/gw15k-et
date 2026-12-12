package cz.gw15ket.app.ui.components

import java.util.Locale
import kotlin.math.abs

private val CZ_LOCALE = Locale("cs", "CZ")

fun formatPowerW(watts: Int, showSign: Boolean = false): String {
    val absW = abs(watts)
    val prefix = when {
        !showSign -> ""
        watts > 0 -> "+"
        watts < 0 -> "−"
        else -> ""
    }
    return if (absW >= 1000) {
        String.format(CZ_LOCALE, "%s%.2f kW", prefix, absW / 1000.0)
    } else {
        "$prefix$absW W"
    }
}

fun formatKwh(kwh: Double): String = String.format(CZ_LOCALE, "%.1f kWh", kwh)

fun formatKw(kw: Double): String = String.format(CZ_LOCALE, "%.1f kW", kw)

fun formatVoltage(volts: Double): String = String.format(CZ_LOCALE, "%.1f V", volts)

fun formatCurrent(amps: Double): String = String.format(CZ_LOCALE, "%.1f A", amps)

fun formatTemp(tempC: Double?): String =
    if (tempC == null) "–" else String.format(CZ_LOCALE, "%.1f °C", tempC)
