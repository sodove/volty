package ru.sodovaya.volty.presentation.dashboard

import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.presentation.common.displayedCellSpreadMv
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DashboardBatteryPresentationTest {
    @Test
    fun `unknown soc has no fraction while a measured zero is empty`() {
        assertNull(dashboardSocFraction(BmsData(isConnected = true, soc = 80f, socKnown = false)))
        assertNull(dashboardSocFraction(BmsData(isConnected = false, soc = 80f, socKnown = true)))
        assertEquals(0f, dashboardSocFraction(BmsData(isConnected = true, soc = 0f, socKnown = true)))
        assertEquals(0.806f, dashboardSocFraction(BmsData(isConnected = true, soc = 80.6f, socKnown = true)))
        assertEquals("80.6", dashboardSocValue(BmsData(isConnected = true, soc = 80.6f)))
    }

    @Test
    fun `power uses discharge positive and prefers pack measurement`() {
        val pack = BmsData(isConnected = true, power = 250f, hasPower = true)
        val motion = ControllerData(isConnected = true, powerW = 900f, hasPower = true)
        assertEquals(DashboardPowerReading(-250f, false), dashboardPower(pack, motion))
        assertEquals(DashboardPowerReading(900f, true), dashboardPower(pack.copy(hasPower = false), motion))
        assertNull(dashboardPower(pack.copy(hasPower = false), motion.copy(hasPower = false)))
    }

    @Test
    fun `current magnitude has no sign and unknown is not a measured zero`() {
        val pack = BmsData(isConnected = true, current = 4f, hasCurrent = true)
        assertEquals("4.0", dashboardCurrent(pack)?.magnitude)
        assertEquals("4.0", dashboardCurrent(pack.copy(current = -4f))?.magnitude)
        assertEquals("0.0", dashboardCurrent(pack.copy(current = 0f))?.magnitude)
        assertNull(dashboardCurrent(pack.copy(hasCurrent = false)))
        assertNull(dashboardCurrent(pack.copy(isConnected = false)))
    }

    @Test
    fun `direction is the instantaneous reading and disappears below display precision`() {
        val charging = BmsData(isConnected = true, current = 6.5f, hasCurrent = true)
        assertEquals(BatteryDirection.CHARGE, dashboardCurrent(charging)?.direction)
        assertEquals(BatteryDirection.DISCHARGE, dashboardCurrent(charging.copy(current = -6.5f))?.direction)
        assertEquals(BatteryDirection.IDLE, dashboardCurrent(charging.copy(current = -0.02f))?.direction)
        assertNull(dashboardCurrent(charging.copy(current = Float.NaN)))
        assertEquals(BatteryDirection.IDLE, DashboardPowerReading(-0.2f, false).reading.direction)
        assertEquals(BatteryDirection.CHARGE, DashboardPowerReading(-315f, false).reading.direction)
        assertEquals("315", DashboardPowerReading(-315f, false).reading.magnitude)
        assertEquals(BatteryDirection.DISCHARGE, DashboardPowerReading(315f, true).reading.direction)
    }

    @Test
    fun `one 40S pack keeps physical extremes while pooled packs do not invent cell labels`() {
        val cells = MutableList(40) { 3.97f }.apply { this[37] = 3.914f; this[18] = 3.99f }
        val single = cellSummary(cells, numbered = true)!!
        assertEquals(38, single.lowNumber)
        assertEquals(19, single.highNumber)
        assertEquals(3.914f, single.low)
        assertEquals(3.99f, single.high)
        val pair = cellSummary(cells + List(40) { 3.88f }, numbered = false)!!
        assertNull(pair.lowNumber)
        assertNull(pair.highNumber)
        assertEquals(3.88f, pair.low)
        assertEquals(3.99f, pair.high)
        assertEquals(cells.plus(List(40) { 3.88f }).average().toFloat(), pair.mean)
    }

    @Test
    fun `missing cells cannot claim zero spread and ties cannot single out a cell`() {
        assertNull(cellSummary(emptyList(), numbered = true))
        assertNull(cellSummary(listOf(4f, Float.NaN, 4.1f), numbered = true))
        assertNull(cellSummary(listOf(4f, 0f, 4.1f), numbered = true))
        val balanced = cellSummary(List(40) { 3.95f }, numbered = true)!!
        assertNull(balanced.lowNumber)
        assertNull(balanced.highNumber)
        assertEquals(3.95f, balanced.mean)
    }

    @Test
    fun `range labels describe charging magnitudes and distinguish a mixed window`() {
        assertEquals(PowerRange(100f, 300f, 220f, false), dashboardRange(-300f, -100f, -220f))
        assertEquals(PowerRange(100f, 300f, 220f, false), dashboardRange(100f, 300f, 220f))
        assertEquals(PowerRange(-300f, 1200f, -40f, true), dashboardRange(-300f, 1200f, -40f))
        assertNull(dashboardRange(0f, null, 0f))
        assertNull(dashboardRange(Float.NaN, 30f, 0f))
    }

    @Test
    fun `visible spread is the difference of the displayed millivolts`() {
        assertEquals(10, displayedCellSpreadMv(3.990f, 4.000f))
        assertEquals(55, displayedCellSpreadMv(3.9283f, 3.9827f))
        assertEquals(0, displayedCellSpreadMv(3.9401f, 3.9403f))
    }

    @Test
    fun `only a complete single string supports physical cell numbers`() {
        val full = BmsData(voltage = 160f, cellVoltages = List(40) { 4f })
        assertEquals(true, canNumberCells(full, null, branches = false))
        assertEquals(false, canNumberCells(full, 40, branches = true))
        assertEquals(false, canNumberCells(full.copy(cellVoltages = List(20) { 4f }), 40, branches = false))
        assertEquals(false, canNumberCells(full.copy(cellVoltages = List(20) { 4f }), null, branches = false))
    }

    @Test
    fun `eta reports missing inputs and computes minutes in either direction`() {
        val pack = BmsData(isConnected = true, charge = 10f, capacity = 40f)
        assertEquals(BatteryEta.Unavailable(BatteryEtaReason.POWER), dashboardEta(pack, false, null, 50f))
        assertEquals(BatteryEta.Unavailable(BatteryEtaReason.CAPACITY), dashboardEta(pack.copy(capacity = 0f), true, 250f, 50f))
        assertEquals(BatteryEta.Unavailable(BatteryEtaReason.VOLTAGE), dashboardEta(pack, false, -250f, 0f))
        assertEquals(BatteryEta.Available(120, 250), dashboardEta(pack, false, -250f, 50f))
        assertEquals(BatteryEta.Available(360, 250), dashboardEta(pack, true, 250f, 50f))
    }

    @Test
    fun `invalid soc and unknown charge cannot produce a value or estimate`() {
        val pack = BmsData(isConnected = true, soc = 50f, socKnown = true, charge = 10f, capacity = 40f)
        for (soc in listOf(-0.1f, 100.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val invalid = pack.copy(soc = soc)
            assertNull(dashboardSocFraction(invalid))
            assertEquals("—", dashboardSocValue(invalid))
            assertNull(dashboardRemainingAh(invalid))
            assertEquals(BatteryEta.Unavailable(BatteryEtaReason.SOC), dashboardEta(invalid, true, 250f, 50f))
        }
        val unknown = pack.copy(socKnown = false)
        assertNull(dashboardRemainingAh(unknown))
        assertEquals(BatteryEta.Unavailable(BatteryEtaReason.SOC), dashboardEta(unknown, false, -250f, 50f))
        assertEquals(10f, dashboardRemainingAh(pack))
    }

    @Test
    fun `eta rejects average power in the opposite direction`() {
        val pack = BmsData(isConnected = true, soc = 50f, charge = 10f, capacity = 40f)
        assertEquals(BatteryEta.Unavailable(BatteryEtaReason.POWER), dashboardEta(pack, true, -250f, 50f))
        assertEquals(BatteryEta.Unavailable(BatteryEtaReason.POWER), dashboardEta(pack, false, 250f, 50f))
    }

    @Test
    fun `partial aggregate cannot estimate whole vehicle time`() {
        val pack = BmsData(isConnected = true, soc = 50f, charge = 10f, capacity = 40f)
        assertEquals(BatteryEta.Unavailable(BatteryEtaReason.PARTIAL), dashboardEta(pack, true, 250f, 50f, isPartial = true))
    }
}
