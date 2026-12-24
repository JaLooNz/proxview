package proxview.app

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import proxview.core.share.OpenShare
import proxview.core.share.SharePage
import proxview.core.share.SharedFile
import proxview.core.share.Sharer
import proxview.core.transport.LinkException

/** Addresses of this device in the local network, the likely one first. */
internal expect fun localAddresses(): List<String>

/** Letters and digits from a secure source. */
internal expect fun secret(): String

/** For phones that AirDrop or Quick Share do not reach: a page in the local network, with a QR code to open it. */
class LanSharer : Sharer {
    override val label = "QR code, same Wi-Fi"
    override val hint = "Works with every iPhone, Android phone and computer in the same network. They scan the code and download the files. The page is there until you close the code."

    override suspend fun share(files: List<SharedFile>): OpenShare {
        val host = localAddresses().firstOrNull() ?: throw LinkException("This device is in no network")
        val page = SharePage(files, secret())
        val selector = SelectorManager(Dispatchers.Default)
        val server = aSocket(selector).tcp().bind(InetSocketAddress("0.0.0.0", 0))
        val port = (server.localAddress as InetSocketAddress).port
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                launch {
                    runCatching {
                        withTimeoutOrNull(30_000) {
                            val input = socket.openReadChannel()
                            val request = StringBuilder()
                            val buffer = ByteArray(1024)
                            while ("\r\n\r\n" !in request && request.length < 16384) {
                                val n = input.readAvailable(buffer, 0, buffer.size)
                                if (n < 0) break
                                request.append(buffer.decodeToString(0, n))
                            }
                            val output = socket.openWriteChannel(autoFlush = true)
                            val answer = page.respond(request.lineSequence().firstOrNull() ?: "")
                            output.writeFully(answer, 0, answer.size)
                            output.flushAndClose()
                        }
                    }
                    runCatching { socket.close() }
                }
            }
        }
        return OpenShare("http://$host:$port${page.path}") {
            scope.cancel()
            runCatching { server.close() }
            runCatching { selector.close() }
        }
    }
}
