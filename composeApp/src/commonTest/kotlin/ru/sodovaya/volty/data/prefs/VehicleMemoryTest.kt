package ru.sodovaya.volty.data.prefs

import kotlin.test.*
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import ru.sodovaya.volty.domain.model.*

class VehicleMemoryTest {
    private val pack = Pack(0, "Main", BmsType.JK_BMS, "A")
    private fun data(known: Boolean) = VehicleData(packs = listOf(PackState(pack, BmsData(
        voltage = 80f, soc = 84f, socKnown = known, isConnected = true, timestamp = Instant.fromEpochMilliseconds(42),
        cellVoltages = listOf(4.1f, 4.2f), temperatures = listOf(Float.NaN, 32f)), isOnline = true)))

    @Test fun stationaryReadKeepsTimeAndSkipsUnknownCharge() {
        val observation = captureBatteries(data(false)).single()
        assertNull(observation.soc)
        assertEquals(42L, observation.atMillis)
        assertEquals(32f, observation.temperature)
        assertEquals(80f, observation.voltage)
        assertEquals(84f, captureBatteries(data(true)).single().soc)
    }

    @Test fun offlineOrIncompletePacksCannotPublishOldNumbers() {
        val original = data(true)
        assertTrue(captureBatteries(original.copy(packs = original.packs.map { it.copy(isOnline = false) })).isEmpty())
        assertTrue(captureBatteries(original.copy(packs = original.packs.map {
            it.copy(data = it.data.copy(isConnected = false))
        })).isEmpty())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun lastStationaryPacketSurvivesReopeningAndGuestReadingsStayOut() = runTest {
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        val vehicle = Vehicle("A", "A", "generic", listOf(pack), chemistry = Chemistry.LI_ION_NMC,
            createdAt = Instant.fromEpochSeconds(0))
        val guest = vehicle.copy(id = "guest:A")
        val vehicles = MutableStateFlow(listOf(vehicle, guest))
        val first = VehicleMemoryStore(store)
        first.start(backgroundScope, vehicles)
        runCurrent()
        first.observe(guest, data(true))
        runCurrent()
        assertTrue(first.memory.value.batteries.isEmpty())
        first.observe(vehicle, data(false))
        runCurrent()
        first.observe(vehicle, data(true))
        first.record(StoredAlert(vehicle.id, 43, "Disconnect", "A"))
        runCurrent()
        val reopened = VehicleMemoryStore(store)
        reopened.start(backgroundScope, vehicles)
        runCurrent()
        assertEquals(84f, reopened.memory.value.batteries.getValue("A").single().soc)
        assertEquals(43L, reopened.memory.value.events.single().atMillis)
        vehicles.value = emptyList()
        runCurrent()
        assertEquals(VehicleMemory(), reopened.memory.value)
    }

    @Test fun partialReconnectKeepsTheOtherPackAtItsOriginalTimeUntilReconfigured() {
        val old = captureBatteries(data(true)).single()
        val second = pack.copy(index = 1, bmsAddress = "B")
        val v = Vehicle("v", "V", "generic", listOf(pack, second), chemistry = Chemistry.LI_ION_NMC,
            createdAt = Instant.fromEpochSeconds(0))
        val fresh = old.copy(index = 1, address = "B", atMillis = 250, soc = 17f)
        val memory = VehicleMemory(batteries = mapOf("v" to listOf(old))).recordPacks(v, listOf(fresh))
        assertEquals(listOf(42L, 250L), memory.batteries.getValue("v").map { it.atMillis })
        val changed = v.copy(packs = listOf(pack.copy(bmsAddress = "C"), second))
        assertEquals(listOf(fresh), memory.recordPacks(changed, listOf(fresh)).batteries.getValue("v"))
    }

    @Test fun eventsAreBoundedNewestFirstAndDeletedVehiclesArePruned() {
        var memory = VehicleMemory()
        repeat(201) { memory = memory.append(StoredAlert("A", it.toLong(), "title", "body")) }
        assertEquals(100, memory.events.size)
        assertEquals(200L, memory.events.first().atMillis)
        assertEquals(VehicleMemory(), memory.copy(batteries = mapOf("A" to captureBatteries(data(true)))).retain(setOf("B")))
    }
}
