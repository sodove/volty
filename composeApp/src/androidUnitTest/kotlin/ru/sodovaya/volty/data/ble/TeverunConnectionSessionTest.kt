package ru.sodovaya.volty.data.ble

import com.juul.kable.Characteristic
import com.juul.kable.DiscoveredCharacteristic
import com.juul.kable.DiscoveredService
import com.juul.kable.Peripheral
import com.juul.kable.State
import com.juul.kable.WriteType
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import ru.sodovaya.volty.data.bms.TeverunProtocol
import ru.sodovaya.volty.domain.model.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalUuidApi::class)
class TeverunConnectionSessionTest {
    @Test
    fun waitsForSubscriptionThenRepeatsTheRequestOnTheDiscoveredWriteEndpoint() = runTest {
        val protocol = TeverunProtocol(deriveBattery = true)
        val ready = CompletableDeferred<Unit>()
        // The ISSC service ID can vary. The two characteristic IDs identify the data lane.
        val serviceId = Uuid.parse("49535343-1111-2222-3333-444444444444")
        val notify = characteristic(serviceId, protocol.uuids.notifyCharUuid, properties = 0x10)
        val write = characteristic(serviceId, protocol.uuids.writeCharUuid, properties = 0x08)
        val service = gattStub<DiscoveredService> { method, _ ->
            when (method) {
                "getServiceUuid" -> serviceId
                "getCharacteristics" -> listOf(notify, write)
                else -> error("Unexpected service call: $method")
            }
        }
        val opcodes = mutableListOf<Int>()
        val peripheral = gattStub<Peripheral> { method, args ->
            when (method) {
                "connect", "getScope" -> backgroundScope
                "disconnect" -> Unit
                "getServices" -> MutableStateFlow(listOf(service))
                "getState" -> MutableStateFlow(State.Connected(backgroundScope))
                "read" -> "T200000".encodeToByteArray()
                "observe" -> {
                    assertSame(notify, args[0])
                    @Suppress("UNCHECKED_CAST")
                    val subscribed = args[1] as suspend () -> Unit
                    flow<ByteArray> {
                        ready.await()
                        subscribed()
                        awaitCancellation()
                    }
                }
                "write" -> {
                    assertSame(write, args[0] as Characteristic)
                    assertEquals(WriteType.WithResponse, args[2])
                    opcodes += (args[1] as ByteArray)[1].toInt()
                    Unit
                }
                else -> error("Unexpected peripheral call: $method")
            }
        }
        val session = ConnectionSession(
            parentScope = backgroundScope,
            peripheral = peripheral,
            protocol = protocol,
            vehicle = null,
            connectionState = MutableStateFlow(ConnectionState.Idle),
            onSample = { _, _, _ -> },
            onDropDetected = { error("Unexpected disconnect: $it") },
        )
        try {
            session.connect().getOrThrow()
            advanceTimeBy(1_000)
            assertTrue(opcodes.isEmpty())
            assertTrue(protocol.hasDeviceIdentity)

            ready.complete(Unit)
            advanceTimeBy(1_000)
            assertEquals(listOf(0x01), opcodes)
            advanceTimeBy(6_500)
            assertEquals(listOf(0x01, 0x01), opcodes)
        } finally {
            session.tearDown()
        }
        advanceTimeBy(6_500)
        assertEquals(listOf(0x01, 0x01), opcodes)
    }

    private fun characteristic(service: Uuid, uuid: String, properties: Int) =
        gattStub<DiscoveredCharacteristic> { method, _ ->
            when {
                method == "getServiceUuid" -> service
                method == "getCharacteristicUuid" -> Uuid.parse(uuid)
                method.startsWith("getProperties") -> properties
                else -> error("Unexpected characteristic call: $method")
            }
        }

    private inline fun <reified T : Any> gattStub(
        crossinline action: (String, Array<out Any?>) -> Any?,
    ): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        action(method.name, args ?: emptyArray())
    } as T
}
