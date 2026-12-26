package ru.sodovaya.volty.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.sodovaya.volty.domain.model.*

@Serializable
data class StoredAlert(val vehicleId: String, val atMillis: Long, val title: String, val text: String)

@Serializable
data class StoredBattery(
    val index: Int, val address: String, val kind: BmsType, val canId: Int?,
    val label: String, val atMillis: Long, val soc: Float?, val voltage: Float?,
    val temperature: Float?, val cells: List<Float>,
)

internal fun captureBatteries(snapshot: VehicleData): List<StoredBattery> = snapshot.packs.mapNotNull { state ->
    val data = state.data
    if (!state.isOnline || !data.isConnected) return@mapNotNull null
    val soc = data.soc.takeIf { data.socKnown && it in 0f..100f }
    val volts = data.voltage.takeIf { it.isFinite() && it > 0f }
    val temp = data.temperatures.filter { it.isFinite() }.maxOrNull()
    // Never renumber cells by removing a bad entry in the middle.
    val cells = data.cellVoltages.takeIf { values -> values.all { it.isFinite() && it > 0f } }.orEmpty()
    if (soc == null && volts == null && temp == null && cells.isEmpty()) return@mapNotNull null
    StoredBattery(state.pack.index, state.pack.bmsAddress, state.pack.bmsType, state.pack.canId,
        state.pack.label, data.timestamp.toEpochMilliseconds(), soc, volts, temp, cells)
}

@Serializable
data class VehicleMemory(
    val batteries: Map<String, List<StoredBattery>> = emptyMap(),
    val events: List<StoredAlert> = emptyList(),
) {
    /** A sibling dropping out cannot re-date or erase another pack. Retire measurements
     * when the saved source has actually changed, including a reused pack index. */
    internal fun recordPacks(vehicle: Vehicle, incoming: List<StoredBattery>): VehicleMemory {
        val combined = (batteries[vehicle.id].orEmpty() + incoming).filter { row ->
            val configured = vehicle.packs.find { it.index == row.index }
            when {
                configured != null -> configured.bmsAddress == row.address &&
                    configured.bmsType == row.kind && configured.canId == row.canId
                row.kind == BmsType.BEGODE -> vehicle.packs.any {
                    it.bmsAddress == row.address && it.bmsType == BmsType.BEGODE
                } || vehicle.controllers.any { it.address == row.address }
                else -> vehicle.controllers.any { it.address == row.address && it.canId == row.canId }
            }
        }.associateBy { it.index }.values.sortedBy { it.index }
        return copy(batteries = if (combined.isEmpty()) batteries - vehicle.id else batteries + (vehicle.id to combined))
    }

    internal fun append(event: StoredAlert) = copy(events = (listOf(event) + events).take(100))
    internal fun retain(ids: Set<String>) = copy(
        batteries = batteries.filterKeys { it in ids }, events = events.filter { it.vehicleId in ids })
}

/** Independent of ride retention. No disk work or suspension on a BLE or notification callback. */
class VehicleMemoryStore(private val store: DataStore<Preferences>) {
    private val key = stringPreferencesKey("vehicle_memory_v1")
    private val alerts = Channel<StoredAlert>(Channel.UNLIMITED)
    private val incoming = Channel<Pair<String, VehicleData>>(capacity = 32, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private val current = MutableStateFlow(VehicleMemory())
    val memory = current.asStateFlow()

    fun record(event: StoredAlert) { alerts.trySend(event) }

    fun observe(vehicle: Vehicle, data: VehicleData) {
        if (!vehicle.isGuest && !vehicle.isDemo && data.packs.any { it.isOnline && it.data.isConnected })
            incoming.trySend(vehicle.id to data)
    }

    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope, vehicles: Flow<List<Vehicle>>) {
        scope.launch {
            val saved = store.data.first()[key]
            val restored = saved?.let { runCatching { Json.decodeFromString<VehicleMemory>(it) }.getOrNull() }
            current.value = restored ?: VehicleMemory()
            val profiles = vehicles.map { list -> list.associateBy { it.id } }.stateIn(this)
            launch {
                profiles.collect { known ->
                    current.update { previous ->
                        val kept = previous.retain(known.keys)
                        kept.batteries.keys.fold(kept) { result, id ->
                            result.recordPacks(known.getValue(id), emptyList())
                        }
                    }
                }
            }
            launch {
                for (event in alerts) if (event.vehicleId in profiles.value) current.update { it.append(event) }
            }
            launch {
                var lastSamples: Pair<String, List<BmsData>>? = null
                for ((id, snapshot) in incoming) {
                    val vehicle = profiles.value[id] ?: continue
                    val samples = id to snapshot.packs.filter { it.isOnline }.map { it.data }
                    if (samples == lastSamples) continue
                    lastSamples = samples
                    val packs = captureBatteries(snapshot)
                    if (packs.isNotEmpty()) current.update { it.recordPacks(vehicle, packs) }
                }
            }
            // Persist first readings, each alert and deletions promptly. While riding checkpoint
            // periodically, then flush the last measurement even after a very short connection.
            merge(current.map { it.batteries.keys to it.events }.distinctUntilChanged().map { Unit },
                current.sample(15_000).map { Unit }, current.debounce(750).map { Unit })
                .map { current.value }.distinctUntilChanged().collect { value ->
                    try { store.edit { it[key] = Json.encodeToString(value) } }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (error: Exception) { println("[Volty] Vehicle memory write failed: ${error.message}") }
                }
        }
    }
}
