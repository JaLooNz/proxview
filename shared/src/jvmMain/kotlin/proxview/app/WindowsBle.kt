package proxview.app

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider
import proxview.core.transport.Transport

/**
 * Bluetooth of Windows through a small program, `native/windows-ble`, that comes with the app. The library of the other
 * systems does not tell on Windows why a connection failed, waits for ever when Windows holds one already, and drops data
 * when much comes at once.
 *
 * `command`: the program with what comes before its own arguments
 */
internal class WindowsBleProvider(private val command: List<String>) : LinkProvider {
    override val kind = LinkKind.BLE

    override fun devices(): Flow<List<DeviceRef>> = callbackFlow {
        trySend(emptyList())
        val process = start("scan")
        val found = LinkedHashMap<String, DeviceRef>()
        thread(name = "ble-scan", isDaemon = true) {
            var problem: String? = null
            runCatching {
                process.inputStream.bufferedReader().forEachLine { l ->
                    if (l.startsWith("PROBLEM ")) problem = l.removePrefix("PROBLEM ")
                    val p = l.split(' ', limit = 5)
                    if (p[0] != "DEVICE" || p.size < 5) return@forEachLine
                    val likely = p[3] == "1" || p[4].contains("proxmark", ignoreCase = true)
                    if (p[4].isBlank() && !likely) return@forEachLine
                    found[p[1]] = DeviceRef(LinkKind.BLE, p[1], p[4].ifBlank { "Proxmark" }, if (likely) "Proxmark 5" else "")
                    trySend(found.values.sortedByDescending { it.detail.isNotEmpty() })
                }
            }
            close(problem?.let { LinkException(it) })
        }
        awaitClose { end(process) }
    }

    override fun open(device: DeviceRef): Transport = HelperTransport(device) { start("connect", device.id) }

    private fun start(vararg args: String): Process = ProcessBuilder(command + args).redirectError(ProcessBuilder.Redirect.DISCARD).start()

    companion object {
        /** Null on other systems, and in a build without the program */
        fun find(): WindowsBleProvider? {
            if (!System.getProperty("os.name").startsWith("Windows")) return null
            val inside = WindowsBleProvider::class.java.getResourceAsStream("/windows/proxview-ble.exe") ?: return null
            val folder = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("java.io.tmpdir"), "ProxView").apply { mkdirs() }
            val data = inside.use(InputStream::readBytes)
            // by its contents: one that still runs cannot be written over
            val file = File(folder, "proxview-ble-%08x.exe".format(data.contentHashCode()))
            if (!file.exists() || file.length() != data.size.toLong()) {
                val part = Files.createTempFile(folder.toPath(), "ble", ".part")
                Files.write(part, data)
                Files.move(part, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return WindowsBleProvider(listOf(file.path))
        }
    }
}

/** The end of its input makes the program give the device free. */
private fun end(process: Process) {
    runCatching { process.outputStream.close() }
    thread(isDaemon = true) {
        if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
    }
}

private class HelperTransport(override val device: DeviceRef, private val start: () -> Process) : Transport {
    private val received = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = received.receiveAsFlow()
    private var process: Process? = null
    private var output: OutputStream? = null

    @Volatile
    private var step = ""

    override suspend fun open() {
        val opened = CompletableDeferred<Unit>()
        val p = withContext(Dispatchers.IO) { start() }
        process = p
        output = p.outputStream
        thread(name = "ble-read", isDaemon = true) {
            var why = "The Bluetooth program ended"
            try {
                val input = DataInputStream(p.inputStream.buffered())
                while (true) {
                    val kind = input.read()
                    if (kind < 0) break
                    val n = Integer.reverseBytes(input.readInt())
                    if (n !in 0..1_000_000) break
                    val data = ByteArray(n).also(input::readFully)
                    when (kind.toChar()) {
                        'I' -> step = data.decodeToString()
                        'O' -> opened.complete(Unit)
                        'D' -> received.trySend(data)
                        'E' -> why = data.decodeToString()
                    }
                }
            } catch (_: Exception) {
                // the end of it, `why` tells
            }
            opened.completeExceptionally(LinkException(why))
            received.close(LinkException(why))
        }
        try {
            withTimeoutOrNull(60_000) { opened.await() } ?: throw LinkException("Windows did not get through: $step")
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val out = output ?: throw LinkException("not open")
        out.write(ByteBuffer.allocate(4 + data.size).order(ByteOrder.LITTLE_ENDIAN).putInt(data.size).put(data).array())
        out.flush()
    }

    override suspend fun close() {
        received.close()
        process?.let(::end)
        process = null
    }
}
