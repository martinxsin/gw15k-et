package cz.gw15ket.app.protocol

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoodWeParserAndDemoTest {

    @Test
    fun platform745DetectionRecognizesGw15kEtSerialNumbers() {
        assertTrue(GoodWeDataParser.is745Platform("9015KETT241W0042", 15000))
        assertTrue(GoodWeDataParser.is745Platform("9015KEUB251W1234", 15000))
        assertFalse(GoodWeDataParser.is745Platform("9010KETU000W0000", 10000))
    }

    @Test
    fun discoveryReplyParsesIpMacAndModel() {
        val parsed = GoodWeDiscovery.parseDiscoveryReply("192.168.1.50,D8B04C112233,GW15K-ET", "192.168.1.99")
        assertNotNull(parsed)
        assertEquals("192.168.1.50", parsed?.ip)
        assertEquals("D8B04C112233", parsed?.mac)
        assertEquals("GW15K-ET", parsed?.name)
    }

    @Test
    fun demoClientSupportsManualChargingAndScheduleSaving() = runTest {
        val client = DemoGoodWeClient()

        val initial = client.readSnapshot()
        assertEquals("GW15K-ET", initial.deviceInfo.displayModel)
        assertTrue(initial.deviceInfo.is745Platform)
        assertFalse(initial.isManualChargingActive)

        // Start manual charging
        client.startManualCharging(powerPercent = 60, targetSoc = 95)
        val charging = client.readSnapshot()
        assertTrue(charging.isManualChargingActive)
        assertEquals(60, charging.fastChargingPowerPercent)
        assertEquals(95, charging.fastChargingSoc)
        assertTrue(charging.isBatteryCharging)

        // Stop manual charging
        client.stopManualCharging()
        val stopped = client.readSnapshot()
        assertFalse(stopped.isManualChargingActive)

        // Save night schedule in Slot 3
        val newSlot = EcoModeSlot(
            index = 2,
            enabled = true,
            startHour = 1,
            startMinute = 0,
            endHour = 4,
            endMinute = 30,
            daysMask = GoodWeDays.ALL_DAYS,
            mode = SlotMode.CHARGE,
            powerPercent = 45,
            targetSoc = 88,
            scheduleType = ScheduleType.ECO_MODE_745,
            isEmpty = false,
        )
        client.saveEcoSlot(newSlot, activateEcoMode = true)
        client.setMinSocProtection(minSocOnGrid = 25, minSocOffGrid = 15)

        val updated = client.readSnapshot()
        assertEquals(OperationMode.ECO, updated.operationMode)
        assertEquals(newSlot, updated.ecoSlots[2])
        assertEquals(25, updated.minSocOnGridPercent)
        assertEquals(15, updated.minSocOffGridPercent)
    }

    @Test
    fun manualChargingNotReportedActiveWhileBatteryIsDischarging() = runTest {
        val client = DemoGoodWeClient()
        val base = client.readSnapshot()

        // Mirrors real GW15K-ET state when battery is discharging (-359 W) in SELF_USE mode
        val dischargingSnap = base.copy(
            batterySocPercent = 78,
            batteryPowerW = 359, // positive = discharging in GoodWe ET
            batteryMode = BatteryMode.DISCHARGE,
            operationMode = OperationMode.SELF_USE,
            fastChargingEnabled = true,
            fastChargingSoc = 100,
            fastChargingPowerPercent = 100,
        )
        assertFalse(dischargingSnap.isManualChargingActive)

        val chargingSnap = dischargingSnap.copy(
            batteryPowerW = -4500, // negative = charging
            batteryMode = BatteryMode.CHARGE,
        )
        assertTrue(chargingSnap.isManualChargingActive)
    }

    @Test
    fun ecoScheduleEngineRequiresRegister47612OnPlatform745() = runTest {
        val client = DemoGoodWeClient()
        val base = client.readSnapshot()

        // work_mode = ECO (3), but reg 47612 = 0 -> schedule engine is OFF (the exact GW15K-ET bug!)
        val missingSwitch = base.copy(
            operationMode = OperationMode.ECO,
            ecoModeEnableRawValue = 0,
        )
        assertFalse(missingSwitch.isEcoScheduleEngineActive)
        assertTrue(missingSwitch.isEcoSwitchMissing)

        // work_mode = ECO (3) AND reg 47612 = 1 -> schedule engine is ACTIVE
        val active745 = base.copy(
            operationMode = OperationMode.ECO,
            ecoModeEnableRawValue = 1,
        )
        assertTrue(active745.isEcoScheduleEngineActive)
        assertFalse(active745.isEcoSwitchMissing)

        // Legacy platform 205 inverter (reg 47612 unsupported / null) -> work_mode = ECO alone suffices
        val legacy205 = base.copy(
            operationMode = OperationMode.ECO,
            ecoModeEnableRawValue = null,
        )
        assertTrue(legacy205.isEcoScheduleEngineActive)
        assertFalse(legacy205.isEcoSwitchMissing)

        // SELF_USE with 47612 = 0 -> not active and not flagged as missing switch
        val selfUse = base.copy(
            operationMode = OperationMode.SELF_USE,
            ecoModeEnableRawValue = 0,
        )
        assertFalse(selfUse.isEcoScheduleEngineActive)
        assertFalse(selfUse.isEcoSwitchMissing)
    }

    @Test
    fun inverterTimeEncodingAndClockDriftWorkCorrectly() {
        val dt = java.time.LocalDateTime.of(2026, 12, 14, 1, 30, 45)
        val encoded = GoodWeDataParser.encodeInverterTime(dt)
        assertEquals(6, encoded.size)
        assertEquals(26, encoded[0].toInt() and 0xFF)
        assertEquals(12, encoded[1].toInt() and 0xFF)
        assertEquals(14, encoded[2].toInt() and 0xFF)
        assertEquals(1, encoded[3].toInt() and 0xFF)
        assertEquals(30, encoded[4].toInt() and 0xFF)
        assertEquals(45, encoded[5].toInt() and 0xFF)

        assertEquals(0L, GoodWeDataParser.clockDriftMinutes("14.12.2026 01:30:45", dt))
        assertEquals(60L, GoodWeDataParser.clockDriftMinutes("14.12.2026 00:30:45", dt))
        assertEquals(null, GoodWeDataParser.clockDriftMinutes("00.00.2000 00:00:00", dt))

        val hex = GoodWeDataParser.formatHexWords(byteArrayOf(0x01, 0x00, 0x05, 0x00, 0xF9.toByte(), 0x7F))
        assertEquals("0100 0500 F97F", hex)
    }

    @Test
    fun chargingEtaEstimatesTimeForManualEcoAndPvCharging() = runTest {
        val client = DemoGoodWeClient()
        val base = client.readSnapshot()
        val now = java.time.LocalDateTime.of(2026, 12, 16, 3, 0, 0) // Wednesday 03:00

        // 1. Nighttime Eco schedule charging: 40% -> 90% on 15.0 kWh battery at 7.5 kW = 7.5 kWh / 7.5 kW = 60 min (04:00)
        val nightSlot = EcoModeSlot(
            index = 0,
            enabled = true,
            startHour = 2,
            startMinute = 0,
            endHour = 5,
            endMinute = 0,
            daysMask = GoodWeDays.ALL_DAYS,
            mode = SlotMode.CHARGE,
            powerPercent = 50,
            targetSoc = 90,
            scheduleType = ScheduleType.ECO_MODE_745,
            isEmpty = false,
        )
        val ecoCharging = base.copy(
            batterySocPercent = 40,
            batteryPowerW = -7500,
            batteryMode = BatteryMode.CHARGE,
            operationMode = OperationMode.ECO,
            ecoModeEnableRawValue = 1,
            fastChargingEnabled = false,
            ecoSlots = listOf(nightSlot),
        )
        val ecoEta = ecoCharging.estimateChargingEta(configuredCapacityKwh = 15.0, referenceNow = now)
        assertNotNull(ecoEta)
        assertEquals(90, ecoEta?.targetSoc)
        assertEquals(60L, ecoEta?.remainingMinutes)
        assertEquals("04:00", ecoEta?.estimatedFinishTime)
        assertEquals("noční plán", ecoEta?.sourceLabel)
        assertEquals("05:00", ecoEta?.slotEndTime)

        // 2. Manual Fast Charging overrides target SoC to fastChargingSoc (80%): 40% -> 80% on 10 kWh at 4 kW = 60 min
        val manualCharging = ecoCharging.copy(
            fastChargingEnabled = true,
            fastChargingSoc = 80,
            batteryPowerW = -4000,
        )
        val manualEta = manualCharging.estimateChargingEta(configuredCapacityKwh = 10.0, referenceNow = now)
        assertNotNull(manualEta)
        assertEquals(80, manualEta?.targetSoc)
        assertEquals(60L, manualEta?.remainingMinutes)
        assertEquals("ruční nabíjení", manualEta?.sourceLabel)

        // 3. Auto capacity from reg 45350 (50 Ah * 400 V = 20.0 kWh), PV charging to 100%: 50% -> 100% at 5 kW = 120 min
        val pvCharging = base.copy(
            batterySocPercent = 50,
            batteryPowerW = -5000,
            batteryVoltageV = 400.0,
            batteryCapacityAh = 50,
            batteryMode = BatteryMode.CHARGE,
            operationMode = OperationMode.SELF_USE,
            ecoModeEnableRawValue = 0,
            fastChargingEnabled = false,
        )
        val pvEta = pvCharging.estimateChargingEta(configuredCapacityKwh = 0.0, referenceNow = now)
        assertNotNull(pvEta)
        assertTrue(pvEta!!.isAutoCapacity)
        assertEquals(100, pvEta.targetSoc)
        assertEquals(120L, pvEta.remainingMinutes)
        assertEquals("05:00", pvEta.estimatedFinishTime)

        // 4. Not charging -> null
        val discharging = pvCharging.copy(batteryPowerW = 1200, batteryMode = BatteryMode.DISCHARGE)
        assertEquals(null, discharging.estimateChargingEta(15.0, now))

        // 5. Czech duration formatting
        assertEquals("45 min", cz.gw15ket.app.ui.components.formatDurationCz(45))
        assertEquals("1 h", cz.gw15ket.app.ui.components.formatDurationCz(60))
        assertEquals("1 h 25 min", cz.gw15ket.app.ui.components.formatDurationCz(85))
    }

    @Test
    fun dischargingEtaAndBmsCellParsingWorkCorrectly() = runTest {
        val client = DemoGoodWeClient()
        val base = client.readSnapshot()
        val now = java.time.LocalDateTime.of(2026, 12, 16, 18, 0, 0)

        // Discharging from 70% down to min 20% on 15.0 kWh battery = 7.5 kWh usable; at 1.5 kW -> 5 h = 300 min (23:00)
        val discharging = base.copy(
            batterySocPercent = 70,
            minSocOnGridPercent = 20,
            batteryPowerW = 1500, // positive = discharging
            batteryMode = BatteryMode.DISCHARGE,
        )
        val eta = discharging.estimateDischargingEta(configuredCapacityKwh = 15.0, referenceNow = now)
        assertNotNull(eta)
        assertEquals(300L, eta?.remainingMinutes)
        assertEquals("23:00", eta?.estimatedEmptyTime)
        assertEquals(20, eta?.minSoc)

        // BMS cell voltages (regs 37020..37023 in 48-byte block)
        val bmsBlock = ByteArray(48)
        // 37007 (offset 14): SoC = 80
        bmsBlock[15] = 80
        // 37008 (offset 16): SOH = 99
        bmsBlock[17] = 99
        // 37022 (offset 44): max cell = 3315 mV (0x0CF3)
        bmsBlock[44] = 0x0C
        bmsBlock[45] = 0xF3.toByte()
        // 37023 (offset 46): min cell = 3290 mV (0x0CDA)
        bmsBlock[46] = 0x0C
        bmsBlock[47] = 0xDA.toByte()

        val parsed = GoodWeDataParser.parseBatteryInfo(bmsBlock)
        assertEquals(3.315, parsed.maxCellVoltageV!!, 0.001)
        assertEquals(3.290, parsed.minCellVoltageV!!, 0.001)
    }

    @Test
    fun solarForecastMathAndHistoryCsvRoundTripWork() {
        // 5 hours of 500 W/m2 on 10 kWp with PR 0.80 -> 5 * (0.5 * 10 * 0.8) = 20.0 kWh
        val irradiance = List(24) { h -> if (h in 10..14) 500.0 else 0.0 }
        val day = cz.gw15ket.app.data.SolarForecastClient.buildDayForecast(
            dateIso = "2026-12-17",
            weatherCode = 2,
            tempMinC = 1.0,
            tempMaxC = 7.0,
            sunshineSeconds = 18000.0,
            hourlyIrradianceWm2 = irradiance,
            pvCapacityKwp = 10.0,
        )
        assertEquals(20.0, day.expectedPvKwh, 0.01)
        assertEquals("Polojasno", day.weatherLabelCz)
        assertEquals(5.0, day.sunshineHours, 0.01)

        // Recommendations
        val cloudyRec = cz.gw15ket.app.data.SolarForecastClient.recommendNightCharge(4.0, 14.2)
        assertEquals(cz.gw15ket.app.data.NightChargeLevel.HIGH, cloudyRec.level)
        val sunnyRec = cz.gw15ket.app.data.SolarForecastClient.recommendNightCharge(38.0, 14.2)
        assertEquals(cz.gw15ket.app.data.NightChargeLevel.NONE, sunnyRec.level)

        // History CSV round-trip
        val sample = cz.gw15ket.app.data.HistorySample(
            epochSec = 1765861200L,
            socPercent = 64,
            pvW = 4200,
            batteryW = -2800,
            gridW = -500,
            loadW = 1900,
        )
        val csv = cz.gw15ket.app.data.TelemetryHistoryStore.formatCsvLine(sample)
        assertEquals(sample, cz.gw15ket.app.data.TelemetryHistoryStore.parseCsvLine(csv))
    }

    @Test
    fun appUpdaterVersionComparisonWorksCorrectly() {
        assertTrue(cz.gw15ket.app.data.AppUpdater.isNewerVersion("v1.2.0", "1.1.0"))
        assertTrue(cz.gw15ket.app.data.AppUpdater.isNewerVersion("1.10.0", "1.2.0"))
        assertTrue(cz.gw15ket.app.data.AppUpdater.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(cz.gw15ket.app.data.AppUpdater.isNewerVersion("v1.2.0", "1.2.0"))
        assertFalse(cz.gw15ket.app.data.AppUpdater.isNewerVersion("1.1.9", "1.2.0"))
        assertEquals("1.2.0", cz.gw15ket.app.data.AppUpdater.normalizeVersion("v1.2.0"))
    }
}
