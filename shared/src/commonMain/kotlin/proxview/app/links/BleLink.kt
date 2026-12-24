package proxview.app.links

import com.juul.kable.Advertisement
import com.juul.kable.Peripheral
import com.juul.kable.PlatformAdvertisement
import com.juul.kable.Scanner
import com.juul.kable.State
import com.juul.kable.WriteType
import com.juul.kable.characteristicOf
import kotlin.uuid.Uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import proxview.app.tuneBle
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider
import proxview.core.transport.Transport

private val SERVICE = Uuid.parse("0000ae86-0000-1000-8000-00805f9b34fb")
private val DATA = Uuid.parse("0000ae88-0000-1000-8000-00805f9b34fb")

/** The serial service of the wireless module. */
class BleProvider : LinkProvider {
    override val kind = LinkKind.BLE
    private val found = LinkedHashMap<String, PlatformAdvertisement>()

    override fun devices(): Flow<List<DeviceRef>> = flow {
        found.clear()
        var last = emptyList<DeviceRef>()
        emit(last)
        Scanner().advertisements.collect { ad ->
            val name = ad.name ?: ad.peripheralName
            if (name == null && SERVICE !in ad.uuids) return@collect
            found[ad.identifier.toString()] = ad
            // those that look like one first, the name can be changed
            val list = found.values.sortedByDescending(::likely).map {
                DeviceRef(LinkKind.BLE, it.identifier.toString(), it.name ?: it.peripheralName ?: "?", if (likely(it)) "Proxmark 5" else "")
            }
            if (list != last) {
                last = list
                emit(list)
            }
        }
    }

    private fun likely(ad: Advertisement) = SERVICE in ad.uuids || (ad.name ?: ad.peripheralName ?: "").contains("proxmark", ignoreCase = true)

    override fun open(device: DeviceRef): Transport =
        BleTransport(device, found[device.id] ?: throw LinkException("Search for the device again"))
}

private class BleTransport(override val device: DeviceRef, advertisement: PlatformAdvertisement) : Transport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val peripheral: Peripheral = Peripheral(advertisement) { tuneBle() }
    private val data = characteristicOf(SERVICE, DATA)
    private val received = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = received.receiveAsFlow()
    private var chunk = 20

    override suspend fun open() {
        withTimeoutOrNull(20_000) { peripheral.connect() } ?: throw LinkException("No connection to ${device.name}")
        val subscribed = CompletableDeferred<Unit>()
        scope.launch {
            try {
                peripheral.observe(data) { subscribed.complete(Unit) }.collect { received.trySend(it) }
            } catch (e: Exception) {
                subscribed.completeExceptionally(e)
                received.close(e)
            }
        }
        // pairing with a passkey takes the user a moment
        withTimeoutOrNull(60_000) { subscribed.await() } ?: throw LinkException("${device.name} does not send data")
        chunk = maxOf(20, peripheral.maximumWriteValueLengthForType(WriteType.WithoutResponse))
        scope.launch {
            peripheral.state.first { it is State.Disconnected }
            received.close(LinkException("${device.name} is out of range or was switched off"))
        }
    }

    override suspend fun write(data: ByteArray) {
        var at = 0
        while (at < data.size) {
            val n = minOf(chunk, data.size - at)
            peripheral.write(this.data, data.copyOfRange(at, at + n), WriteType.WithoutResponse)
            at += n
        }
    }

    override suspend fun close() {
        received.close()
        runCatching { peripheral.disconnect() }
        runCatching { peripheral.close() }
        scope.cancel()
    }
}
