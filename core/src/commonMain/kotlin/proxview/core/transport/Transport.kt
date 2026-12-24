package proxview.core.transport

import kotlinx.coroutines.flow.Flow

enum class LinkKind(val label: String) { USB("USB"), BLE("Bluetooth"), WIFI("Wi-Fi") }

/** A device to connect to. `id` means something to the finder that made it: port, address, `host:port`. */
data class DeviceRef(val kind: LinkKind, val id: String, val name: String, val detail: String = "")

/** A byte stream to a device. Everything above does not know what is below. */
interface Transport {
    val device: DeviceRef

    suspend fun open()

    /** Pieces of any size as they come. Ends when the link is closed, fails when it is lost */
    val incoming: Flow<ByteArray>

    suspend fun write(data: ByteArray)

    suspend fun close()
}

/** Finds devices of one kind and opens them. */
interface LinkProvider {
    val kind: LinkKind

    /** Null if it works here, otherwise what is in the way, for the user to read */
    val unavailable: String? get() = null

    /** The devices known so far, whenever that changes. Looks for them while it is collected */
    fun devices(): Flow<List<DeviceRef>>

    fun open(device: DeviceRef): Transport
}

class LinkException(message: String, cause: Throwable? = null) : Exception(message, cause)
