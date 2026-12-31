package proxview.app.links

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider
import proxview.core.transport.Transport

/** The TCP server of the wireless module, `pm5 bwm wifi on`. The user types the address. */
class WifiProvider : LinkProvider {
    override val kind = LinkKind.WIFI

    override fun devices(): Flow<List<DeviceRef>> = flowOf(emptyList())

    override fun open(device: DeviceRef): Transport = WifiTransport(device)

    companion object {
        const val DEFAULT_PORT = 18888

        /** `host` or `host:port`. Null if that is no address */
        fun device(text: String): DeviceRef? {
            val s = text.trim().removePrefix("tcp:")
            val host = s.substringBeforeLast(':', s).trim()
            val port = if (':' in s) s.substringAfterLast(':').toIntOrNull() ?: return null else DEFAULT_PORT
            if (host.isEmpty() || host.any { it.isWhitespace() || it == '/' } || port !in 1..65535) return null
            return DeviceRef(LinkKind.WIFI, "$host:$port", host)
        }
    }
}

private class WifiTransport(override val device: DeviceRef) : Transport {
    private val selector = SelectorManager(Dispatchers.Default)
    private var socket: Socket? = null
    private var output: ByteWriteChannel? = null

    override suspend fun open() {
        val host = device.id.substringBeforeLast(':')
        val port = device.id.substringAfterLast(':').toInt()
        // not on the main thread: the name of the host is looked up while connecting, Android forbids that there
        val s = withContext(Dispatchers.Default) { withTimeoutOrNull(8000) { aSocket(selector).tcp().connect(host, port) { noDelay = true } } }
            ?: throw LinkException("No answer from ${device.id}")
        socket = s
        output = s.openWriteChannel(autoFlush = true)
    }

    override val incoming: Flow<ByteArray> = flow {
        val input = (socket ?: throw LinkException("not open")).openReadChannel()
        val buffer = ByteArray(16384)
        while (true) {
            val n = input.readAvailable(buffer, 0, buffer.size)
            if (n < 0) break
            if (n > 0) emit(buffer.copyOf(n))
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun write(data: ByteArray) {
        (output ?: throw LinkException("not open")).writeFully(data, 0, data.size)
    }

    override suspend fun close() {
        runCatching { socket?.close() }
        runCatching { selector.close() }
    }
}
