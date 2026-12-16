package cz.gw15ket.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cz.gw15ket.app.data.HistorySample
import cz.gw15ket.app.data.SolarForecastResult
import cz.gw15ket.app.ui.InverterUiState
import cz.gw15ket.app.ui.components.formatKw
import cz.gw15ket.app.ui.components.formatKwh
import cz.gw15ket.app.ui.theme.EnergyColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartsScreen(
    uiState: InverterUiState,
    onSelectDate: (LocalDate) -> Unit,
    onRefreshForecast: () -> Unit,
) {
    val today = LocalDate.now()
    val yesterday = today.minusDays(1)
    val dayFmt = remember { DateTimeFormatter.ofPattern("d. M.") }

    var showPv by remember { mutableStateOf(true) }
    var showLoad by remember { mutableStateOf(true) }
    var showBattery by remember { mutableStateOf(true) }
    var showGrid by remember { mutableStateOf(false) }

    val samples = uiState.historySamples
    val minSocLine = uiState.snapshot?.minSocOnGridPercent ?: 20

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Day Selector Chips
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(uiState.availableHistoryDates) { date ->
                    val label = when (date) {
                        today -> "Dnes"
                        yesterday -> "Včera"
                        else -> date.format(dayFmt)
                    }
                    FilterChip(
                        selected = date == uiState.selectedHistoryDate,
                        onClick = { onSelectDate(date) },
                        label = { Text(label) },
                    )
                }
            }
        }

        // Chart 1: Battery SoC % throughout the day
        item {
            SocHistoryCard(
                samples = samples,
                minSocThreshold = minSocLine,
            )
        }

        // Chart 2: Power curves (PV, Load, Battery, Grid)
        item {
            PowerHistoryCard(
                samples = samples,
                showPv = showPv,
                showLoad = showLoad,
                showBattery = showBattery,
                showGrid = showGrid,
                onTogglePv = { showPv = !showPv },
                onToggleLoad = { showLoad = !showLoad },
                onToggleBattery = { showBattery = !showBattery },
                onToggleGrid = { showGrid = !showGrid },
            )
        }

        // Chart 3: Hourly PV Forecast (Today & Tomorrow)
        item {
            HourlyForecastChartCard(
                forecast = uiState.solarForecast,
                isLoading = uiState.isLoadingForecast,
                error = uiState.forecastError,
                onRefresh = onRefreshForecast,
            )
        }

        item {
            Text(
                text = "Historie se ukládá automaticky při otevřené aplikaci a na domácí Wi-Fi každých cca 15 min i na pozadí (uchovává posledních 7 dní).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun SocHistoryCard(
    samples: List<HistorySample>,
    minSocThreshold: Int,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = EnergyColors.BatteryGreen,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Průběh nabití baterie (SoC)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (samples.isEmpty()) {
                EmptyChartHint("Zatím nejsou uložena data pro tento den. Data se začnou průběžně zaznamenávat při připojení ke střídači.")
            } else {
                val minVal = samples.minOf { it.socPercent }
                val maxVal = samples.maxOf { it.socPercent }
                val lastVal = samples.last().socPercent
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ChartStatPill("Min", "$minVal %")
                    ChartStatPill("Max", "$maxVal %")
                    ChartStatPill("Poslední", "$lastVal %")
                    ChartStatPill("Vzorků", "${samples.size}")
                }

                val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                val lineColor = EnergyColors.BatteryGreen
                val minLineColor = EnergyColors.WarningOrange

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(175.dp),
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 32.dp, end = 6.dp, top = 8.dp, bottom = 18.dp),
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 0f || h <= 0f) return@Canvas

                        // Horizontal grid lines at 0, 25, 50, 75, 100%
                        listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { frac ->
                            val y = h * (1f - frac)
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }

                        // Dashed Min SoC threshold line
                        val minY = h * (1f - (minSocThreshold / 100f).coerceIn(0f, 1f))
                        drawLine(
                            color = minLineColor.copy(alpha = 0.75f),
                            start = Offset(0f, minY),
                            end = Offset(w, minY),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                        )

                        val points = samples.map { s ->
                            val x = (s.minuteOfDay() / 1440f).coerceIn(0f, 1f) * w
                            val y = h * (1f - (s.socPercent / 100f).coerceIn(0f, 1f))
                            Offset(x, y)
                        }

                        if (points.size == 1) {
                            drawCircle(color = lineColor, radius = 5.dp.toPx(), center = points.first())
                        } else {
                            val linePath = Path().apply {
                                moveTo(points.first().x, points.first().y)
                                for (i in 1 until points.size) {
                                    lineTo(points[i].x, points[i].y)
                                }
                            }
                            val fillPath = Path().apply {
                                addPath(linePath)
                                lineTo(points.last().x, h)
                                lineTo(points.first().x, h)
                                close()
                            }
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(lineColor.copy(alpha = 0.28f), Color.Transparent),
                                    startY = 0f,
                                    endY = h,
                                ),
                            )
                            drawPath(
                                path = linePath,
                                color = lineColor,
                                style = Stroke(
                                    width = 2.5.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                            drawCircle(color = lineColor, radius = 4.dp.toPx(), center = points.last())
                        }
                    }

                    // Y-axis labels
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .height(175.dp)
                            .padding(top = 2.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("100%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("50%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("0%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    // X-axis hour labels
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 32.dp, end = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        listOf("00", "06", "12", "18", "24").forEach { hr ->
                            Text(hr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerHistoryCard(
    samples: List<HistorySample>,
    showPv: Boolean,
    showLoad: Boolean,
    showBattery: Boolean,
    showGrid: Boolean,
    onTogglePv: () -> Unit,
    onToggleLoad: () -> Unit,
    onToggleBattery: () -> Unit,
    onToggleGrid: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = EnergyColors.SolarAmber,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Výkony FVE, domu a baterie (kW)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SeriesChip("FVE", EnergyColors.SolarAmber, showPv, onTogglePv)
                SeriesChip("Dům", EnergyColors.HousePurple, showLoad, onToggleLoad)
                SeriesChip("Baterie (+nab.)", EnergyColors.BatteryGreen, showBattery, onToggleBattery)
                SeriesChip("Síť (+odběr)", EnergyColors.GridBlue, showGrid, onToggleGrid)
            }

            if (samples.isEmpty()) {
                EmptyChartHint("Zatím nejsou uložena žádná měření pro tento den.")
            } else {
                val maxPvKw = samples.maxOf { it.pvW } / 1000.0
                val maxLoadKw = samples.maxOf { it.loadW } / 1000.0
                val maxBatChargeKw = samples.maxOf { (-it.batteryW).coerceAtLeast(0) } / 1000.0

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ChartStatPill("Špička FVE", formatKw(maxPvKw))
                    ChartStatPill("Špička dům", formatKw(maxLoadKw))
                    ChartStatPill("Max nabíjení", formatKw(maxBatChargeKw))
                }

                // Compute Y bounds in kW (positive battery = charging for intuitive reading; positive grid = import)
                var maxKw = 1.0
                var minKw = 0.0
                samples.forEach { s ->
                    if (showPv) maxKw = max(maxKw, s.pvW / 1000.0)
                    if (showLoad) maxKw = max(maxKw, s.loadW / 1000.0)
                    if (showBattery) {
                        val batChargeKw = -s.batteryW / 1000.0
                        maxKw = max(maxKw, batChargeKw)
                        if (batChargeKw < minKw) minKw = batChargeKw
                    }
                    if (showGrid) {
                        val gridImportKw = -s.gridW / 1000.0
                        maxKw = max(maxKw, gridImportKw)
                        if (gridImportKw < minKw) minKw = gridImportKw
                    }
                }
                val topKw = (kotlin.math.ceil(maxKw * 1.15)).coerceAtLeast(2.0)
                val bottomKw = if (minKw < -0.1) -kotlin.math.ceil(abs(minKw) * 1.15) else 0.0
                val spanKw = (topKw - bottomKw).coerceAtLeast(1.0)
                val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp),
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 38.dp, end = 6.dp, top = 8.dp, bottom = 18.dp),
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 0f || h <= 0f) return@Canvas

                        fun yForKw(kw: Double): Float =
                            (h * (1.0 - ((kw - bottomKw) / spanKw))).toFloat().coerceIn(0f, h)

                        // Grid lines
                        listOf(topKw, (topKw + bottomKw) / 2.0, bottomKw).forEach { kw ->
                            val y = yForKw(kw)
                            drawLine(gridColor, Offset(0f, y), Offset(w, y), 1.dp.toPx())
                        }
                        if (bottomKw < 0.0) {
                            val zeroY = yForKw(0.0)
                            drawLine(
                                color = gridColor.copy(alpha = 0.65f),
                                start = Offset(0f, zeroY),
                                end = Offset(w, zeroY),
                                strokeWidth = 1.2.dp.toPx(),
                            )
                        }

                        fun drawSeries(color: Color, extractor: (HistorySample) -> Double) {
                            val pts = samples.map { s ->
                                Offset(
                                    x = (s.minuteOfDay() / 1440f).coerceIn(0f, 1f) * w,
                                    y = yForKw(extractor(s)),
                                )
                            }
                            if (pts.size == 1) {
                                drawCircle(color, 4.dp.toPx(), pts.first())
                            } else {
                                val path = Path().apply {
                                    moveTo(pts.first().x, pts.first().y)
                                    for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                                }
                                drawPath(
                                    path = path,
                                    color = color,
                                    style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                                )
                            }
                        }

                        if (showGrid) drawSeries(EnergyColors.GridBlue) { -it.gridW / 1000.0 }
                        if (showBattery) drawSeries(EnergyColors.BatteryGreen) { -it.batteryW / 1000.0 }
                        if (showLoad) drawSeries(EnergyColors.HousePurple) { it.loadW / 1000.0 }
                        if (showPv) drawSeries(EnergyColors.SolarAmber) { it.pvW / 1000.0 }
                    }

                    // Y labels
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .height(190.dp)
                            .padding(top = 2.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${topKw.toInt()} kW", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${((topKw + bottomKw) / 2.0).toInt()} kW",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("${bottomKw.toInt()} kW", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 38.dp, end = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        listOf("00", "06", "12", "18", "24").forEach { hr ->
                            Text(hr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HourlyForecastChartCard(
    forecast: SolarForecastResult?,
    isLoading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
) {
    var showTomorrow by remember { mutableStateOf(true) }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.WbSunny, contentDescription = null, tint = EnergyColors.SolarAmber)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Hodinová předpověď FVE",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Obnovit předpověď")
                }
            }

            if (forecast == null) {
                EmptyChartHint(
                    when {
                        isLoading -> "Načítám solární předpověď…"
                        error != null -> "Nepodařilo se načíst předpověď: $error"
                        else -> "Klepněte na obnovit pro načtení solární předpovědi."
                    },
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showTomorrow,
                        onClick = { showTomorrow = false },
                        label = { Text("Dnes (${formatKwh(forecast.today.expectedPvKwh)})") },
                    )
                    FilterChip(
                        selected = showTomorrow,
                        onClick = { showTomorrow = true },
                        label = { Text("Zítra (${formatKwh(forecast.tomorrow.expectedPvKwh)})") },
                    )
                }

                val day = if (showTomorrow) forecast.tomorrow else forecast.today
                // Show daylight hours 06..20 (15 bars)
                val hours = (6..20).toList()
                val peakKw = (day.hourlyPvKw.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
                val barColor = EnergyColors.SolarAmber
                val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)

                Text(
                    text = "${forecast.locationName} • ${day.weatherLabelCz} • špička cca ${formatKw(day.hourlyPvKw.maxOrNull() ?: 0.0)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(145.dp),
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 18.dp),
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 0f || h <= 0f) return@Canvas

                        drawLine(gridColor, Offset(0f, h), Offset(w, h), 1.dp.toPx())
                        drawLine(gridColor, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1.dp.toPx())

                        val slotW = w / hours.size
                        val barW = (slotW * 0.65f).coerceAtLeast(4f)
                        hours.forEachIndexed { idx, hour ->
                            val kw = day.hourlyPvKw.getOrElse(hour) { 0.0 }
                            val barH = ((kw / peakKw) * h).toFloat().coerceIn(0f, h)
                            if (barH > 1f) {
                                val left = idx * slotW + (slotW - barW) / 2f
                                drawRoundRect(
                                    color = barColor,
                                    topLeft = Offset(left, h - barH),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        listOf("06", "09", "12", "15", "18", "20").forEach { hr ->
                            Text(hr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesChip(
    label: String,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (selected) color else color.copy(alpha = 0.35f)),
            )
        },
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
    )
}

@Composable
private fun ChartStatPill(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun EmptyChartHint(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
