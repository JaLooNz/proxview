package proxview.app

import com.fazecast.jSerialComm.SerialPort
import com.juul.kable.PeripheralBuilder
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.FileOutputStream
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.swing.JFileChooser
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import proxview.app.links.BleProvider
import proxview.app.links.WifiProvider
import proxview.core.log.CaptureFile
import proxview.core.log.CaptureStore
import proxview.core.log.StoredCapture
import proxview.core.log.isOurs
import proxview.core.share.OpenShare
import proxview.core.share.SharedFile
import proxview.core.share.Sharer
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider
import proxview.core.transport.Transport

internal actual fun PeripheralBuilder.tuneBle() {}

class DesktopPlatform : Platform {
    private val home = File(System.getProperty("user.home"), "ProxView").apply { mkdirs() }
    private val settingsFile = File(home, "settings.properties")
    private val settings = Properties().apply { if (settingsFile.exists()) settingsFile.inputStream().use(::load) }

    /** For the dialogs. */
    var window: Frame? = null

    override val links: List<LinkProvider> = listOf(SerialProvider(), WindowsBleProvider.find() ?: BleProvider(), WifiProvider())
    private val appStore = FolderStore(home)
    private var chosen: File? = settings.getProperty("folder")?.let(::File)?.takeIf { it.isDirectory }
    private var onDevice = chosen != null && settings.getProperty("onDevice") == "true"
    override val store: CaptureStore get() = chosen?.takeIf { onDevice }?.let(::FolderStore) ?: appStore
    override val storage get() = StorageChoice(chosen?.path, onDevice, home.path)
    override val sharers: List<Sharer> = listOf(LanSharer(), SaveSharer())
    override val canPick = true

    override suspend fun chooseFolder(): Boolean {
        val d = JFileChooser(chosen ?: home).apply {
            dialogTitle = "Folder for captures and sessions"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        }
        if (d.showDialog(window, "Use this folder") != JFileChooser.APPROVE_OPTION) return false
        val f = d.selectedFile ?: return false
        if (!f.isDirectory || !f.canWrite()) throw LinkException("${f.path} cannot be written")
        chosen = f
        putSetting("folder", f.path)
        useDeviceFolder(true)
        return true
    }

    override fun useDeviceFolder(on: Boolean) {
        onDevice = on && chosen != null
        putSetting("onDevice", onDevice.toString())
    }

    override suspend fun pick(): PickedFile? {
        val d = FileDialog(window, "Open a trace or a session", FileDialog.LOAD)
        d.isVisible = true
        val name = d.file ?: return null
        return PickedFile(name, File(d.directory, name).readBytes())
    }

    override fun setting(key: String): String? = settings.getProperty(key)
    override fun putSetting(key: String, value: String) {
        settings.setProperty(key, value)
        settingsFile.outputStream().use { settings.store(it, null) }
    }

    private inner class SaveSharer : Sharer {
        override val label = "Save as"
        override val hint = "To a folder of this computer"

        override suspend fun share(files: List<SharedFile>): OpenShare? {
            for (f in files) {
                val d = FileDialog(window, "Save ${f.name}", FileDialog.SAVE)
                d.file = f.name
                d.isVisible = true
                val name = d.file ?: return null
                File(d.directory, name).writeBytes(f.data)
            }
            return null
        }
    }
}

private class FolderStore(private val folder: File) : CaptureStore {
    override fun create(name: String): CaptureFile {
        val out = FileOutputStream(File(folder, File(name).name))
        return object : CaptureFile {
            override val name = name
            override fun append(data: ByteArray) = out.write(data)
            override fun close() = out.close()
        }
    }

    override fun list() = folder.listFiles { f -> isOurs(f.name) }.orEmpty().map { StoredCapture(it.name, it.length(), it.lastModified()) }
    override fun read(name: String) = File(folder, File(name).name).readBytes()
    override fun delete(name: String) {
        File(folder, File(name).name).delete()
    }

    override fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
}

/** The serial port that the system makes of the USB device. */
private class SerialProvider : LinkProvider {
    override val kind = LinkKind.USB

    private fun find() = SerialPort.getCommPorts().filter { it.vendorID == 0x9AC4 && it.productID == 0x4B8F }

    override fun devices(): Flow<List<DeviceRef>> = flow {
        while (true) {
            emit(find().map { DeviceRef(LinkKind.USB, it.systemPortName, "Proxmark", it.systemPortName) })
            delay(1000)
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override fun open(device: DeviceRef): Transport =
        SerialTransport(device, find().firstOrNull { it.systemPortName == device.id } ?: throw LinkException("The device was unplugged"))
}

private class SerialTransport(override val device: DeviceRef, private val port: SerialPort) : Transport {
    private val received = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = received.receiveAsFlow()

    @Volatile
    private var closed = false

    override suspend fun open() = withContext(Dispatchers.IO) {
        port.setComPortParameters(115200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 200, 0)
        if (!port.openPort()) {
            val linux = System.getProperty("os.name").startsWith("Linux")
            throw LinkException("${device.id} cannot be opened. Another program uses it" + if (linux) ", or your user is not in the group dialout" else "")
        }
        thread(name = "serial-read", isDaemon = true) {
            val buffer = ByteArray(16384)
            while (!closed) {
                val n = port.readBytes(buffer, buffer.size)
                if (n < 0 || !port.isOpen) break
                if (n > 0) received.trySend(buffer.copyOf(n))
            }
            received.close(if (closed) null else LinkException("The device was unplugged"))
        }
        Unit
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        if (port.writeBytes(data, data.size) != data.size) throw LinkException("${device.id} cannot be written")
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        closed = true
        port.closePort()
        Unit
    }
}

internal actual fun localAddresses(): List<String> {
    // the one that leads out of the house comes first, no packet is sent for this
    val main = runCatching {
        DatagramSocket().use {
            it.connect(InetAddress.getByName("192.0.2.1"), 9)
            it.localAddress.hostAddress
        }
    }.getOrNull()?.takeIf { it != "0.0.0.0" && ':' !in it }
    val all = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
    return (listOfNotNull(main) + all).distinct()
}

internal actual fun secret(): String {
    val letters = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val random = SecureRandom()
    return String(CharArray(10) { letters[random.nextInt(letters.length)] })
}
