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
}
