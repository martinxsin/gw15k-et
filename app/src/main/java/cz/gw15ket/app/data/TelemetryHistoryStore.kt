package cz.gw15ket.app.data

import android.content.Context
import cz.gw15ket.app.protocol.InverterSnapshot
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

data class HistorySample(
    val epochSec: Long,
    val socPercent: Int,
    val pvW: Int,
    /** GoodWe convention: negative = charging, positive = discharging. */
    val batteryW: Int,
    /** GoodWe convention: positive = export, negative = import. */
    val gridW: Int,
    val loadW: Int,
) {
    fun localTime(zone: ZoneId = ZoneId.systemDefault()): LocalDateTime =
        Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDateTime()

    fun minuteOfDay(zone: ZoneId = ZoneId.systemDefault()): Int {
        val dt = localTime(zone)
        return dt.hour * 60 + dt.minute
    }
}

/**
 * Lightweight per-day CSV telemetry history store (keeps last 7 days, separates real & demo data).
 */
class TelemetryHistoryStore(private val baseDir: File) {
    constructor(context: Context) : this(File(context.filesDir, "telemetry_history"))

    private val lock = Any()

    companion object {
        private const val MAX_DAYS_KEPT = 7L

        fun formatCsvLine(s: HistorySample): String =
            "${s.epochSec},${s.socPercent},${s.pvW},${s.batteryW},${s.gridW},${s.loadW}"

        fun parseCsvLine(line: String): HistorySample? {
            val parts = line.trim().split(',')
            if (parts.size < 6) return null
            val epoch = parts[0].toLongOrNull() ?: return null
            val soc = parts[1].toIntOrNull() ?: return null
            val pv = parts[2].toIntOrNull() ?: return null
            val bat = parts[3].toIntOrNull() ?: return null
            val grid = parts[4].toIntOrNull() ?: return null
            val load = parts[5].toIntOrNull() ?: return null
            return HistorySample(epoch, soc.coerceIn(0, 100), pv, bat, grid, load)
        }

        fun fromSnapshot(snapshot: InverterSnapshot, epochSec: Long = System.currentTimeMillis() / 1000L): HistorySample =
            HistorySample(
                epochSec = epochSec,
                socPercent = snapshot.batterySocPercent,
                pvW = snapshot.pvTotalW,
                batteryW = snapshot.batteryPowerW,
                gridW = snapshot.gridPowerW,
                loadW = snapshot.houseConsumptionW,
            )
    }

    private fun modeDir(isDemo: Boolean): File = File(baseDir, if (isDemo) "demo" else "real")

    private fun dayFile(date: LocalDate, isDemo: Boolean): File =
        File(modeDir(isDemo), "$date.csv")

    fun appendSample(
        sample: HistorySample,
        isDemo: Boolean,
        minIntervalSec: Long = if (isDemo) 15L else 60L,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = synchronized(lock) {
        val dir = modeDir(isDemo)
        if (!dir.exists()) dir.mkdirs()

        val date = Instant.ofEpochSecond(sample.epochSec).atZone(zone).toLocalDate()
        val file = File(dir, "$date.csv")

        val lastEpoch = readLastEpochLocked(file)
        if (lastEpoch != null && abs(sample.epochSec - lastEpoch) < minIntervalSec) {
            return false
        }

        file.appendText(formatCsvLine(sample) + "\n")
        pruneOldDaysLocked(dir, date)
        true
    }

    fun loadDay(date: LocalDate, isDemo: Boolean): List<HistorySample> = synchronized(lock) {
        val file = dayFile(date, isDemo)
        if (!file.exists()) return emptyList()
        file.readLines()
            .mapNotNull { parseCsvLine(it) }
            .sortedBy { it.epochSec }
    }

    fun availableDates(isDemo: Boolean): List<LocalDate> = synchronized(lock) {
        val dir = modeDir(isDemo)
        val today = LocalDate.now()
        val existing = if (dir.exists()) {
            dir.listFiles()
                ?.mapNotNull { f ->
                    if (f.extension == "csv") runCatching { LocalDate.parse(f.nameWithoutExtension) }.getOrNull() else null
                }
                ?.toSet()
                ?: emptySet()
        } else {
            emptySet()
        }
        (existing + today).sortedDescending()
    }

    /** Seeds a realistic morning-to-now demo history so Demo users can inspect charts immediately. */
    fun ensureDemoSeedForToday(zone: ZoneId = ZoneId.systemDefault()) = synchronized(lock) {
        val today = LocalDate.now(zone)
        val file = dayFile(today, isDemo = true)
        if (file.exists() && file.length() > 80) return
        val dir = modeDir(isDemo = true)
        if (!dir.exists()) dir.mkdirs()

        val now = LocalDateTime.now(zone)
        val endMinute = (now.hour * 60 + now.minute).coerceAtLeast(30)
        val sb = StringBuilder()
        var soc = 34.0

        var minute = 0
        while (minute <= endMinute) {
            val h = minute / 60
            val m = minute % 60
            val dt = today.atTime(h, m)
            val epoch = dt.atZone(zone).toEpochSecond()

            // Night charge 01:00 - 04:00, daytime solar 08:00 - 16:30
            val pvW = if (h in 8..16) {
                val progress = (minute - 8 * 60) / (8.5 * 60.0)
                (sin(progress * Math.PI).coerceAtLeast(0.0) * 6800.0).roundToInt()
            } else {
                0
            }
            val loadW = when (h) {
                in 0..5 -> 650
                in 6..8 -> 1900
                in 9..15 -> 1450
                in 16..21 -> 2400
                else -> 950
            }
            val batW = when {
                h in 1..3 && soc < 85.0 -> -6500 // overnight grid charge
                pvW > loadW && soc < 98.0 -> -(pvW - loadW).coerceAtMost(6000)
                soc > 20.0 -> (loadW - pvW).coerceAtLeast(0)
                else -> 0
            }
            // Approximate SoC step for 15-min interval on 14.2 kWh battery
            val deltaKwh = (-batW / 1000.0) * 0.25
            soc = (soc + (deltaKwh / 14.2) * 100.0).coerceIn(20.0, 99.0)
            val gridW = pvW + batW - loadW

            sb.append(
                formatCsvLine(
                    HistorySample(
                        epochSec = epoch,
                        socPercent = soc.roundToInt(),
                        pvW = pvW,
                        batteryW = batW,
                        gridW = gridW,
                        loadW = loadW,
                    ),
                ),
            ).append('\n')
            minute += 15
        }
        file.writeText(sb.toString())
    }

    private fun readLastEpochLocked(file: File): Long? {
        if (!file.exists() || file.length() == 0L) return null
        val lastLine = file.readLines().lastOrNull { it.isNotBlank() } ?: return null
        return parseCsvLine(lastLine)?.epochSec
    }

    private fun pruneOldDaysLocked(dir: File, referenceDate: LocalDate) {
        val cutoff = referenceDate.minusDays(MAX_DAYS_KEPT)
        dir.listFiles()?.forEach { f ->
            if (f.extension == "csv") {
                val parsed = runCatching { LocalDate.parse(f.nameWithoutExtension) }.getOrNull()
                if (parsed != null && parsed.isBefore(cutoff)) {
                    f.delete()
                }
            }
        }
    }
}
