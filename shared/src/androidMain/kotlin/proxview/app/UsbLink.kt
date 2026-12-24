package proxview.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider
import proxview.core.transport.Transport

private const val VENDOR = 0x9AC4
private const val PRODUCT = 0x4B8F

/** USB host mode with the CDC serial port of the device. */
internal class UsbProvider(private val app: Context) : LinkProvider {
    override val kind = LinkKind.USB
    private val manager get() = app.getSystemService(Context.USB_SERVICE) as? UsbManager
    override val unavailable
        get() = if (manager == null || !app.packageManager.hasSystemFeature("android.hardware.usb.host")) "This device has no USB host mode" else null

    private fun find() = manager?.deviceList?.values.orEmpty().filter { it.vendorId == VENDOR && it.productId == PRODUCT }

    override fun devices(): Flow<List<DeviceRef>> = flow {
        while (true) {
            emit(find().map { DeviceRef(LinkKind.USB, it.deviceName, it.productName ?: "Proxmark", "USB") })
            delay(1000)
        }
    }.distinctUntilChanged()

    override fun open(device: DeviceRef): Transport {
        val usb = find().firstOrNull { it.deviceName == device.id } ?: throw LinkException("The device was unplugged")
        return UsbTransport(app, manager!!, usb, device)
    }
}

private class UsbTransport(private val app: Context, private val manager: UsbManager, private val usb: UsbDevice, override val device: DeviceRef) : Transport {
    private val received = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = received.receiveAsFlow()
    private var connection: UsbDeviceConnection? = null
    private var output: UsbEndpoint? = null
    private val claimed = ArrayList<UsbInterface>()

    @Volatile
    private var closed = false

    override suspend fun open() {
        if (!permitted()) throw LinkException("USB needs your permission")
        withContext(Dispatchers.IO) { connect() }
    }

    private suspend fun permitted(): Boolean {
        if (manager.hasPermission(usb)) return true
        val action = "${app.packageName}.USB_PERMISSION"
        val answer = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                answer.complete(manager.hasPermission(usb))
            }
        }
        val filter = IntentFilter(action)
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            app.registerReceiver(receiver, filter)
        }
        try {
            // the system adds the answer to it
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            manager.requestPermission(usb, PendingIntent.getBroadcast(app, 0, Intent(action).setPackage(app.packageName), flags))
            return answer.await()
        } finally {
            app.unregisterReceiver(receiver)
        }
    }

    private fun connect() {
        val c = manager.openDevice(usb) ?: throw LinkException("The USB device cannot be opened")
        connection = c
        var input: UsbEndpoint? = null
        var control = 0
        for (i in 0 until usb.interfaceCount) {
            val face = usb.getInterface(i)
            if (face.interfaceClass != UsbConstants.USB_CLASS_COMM && face.interfaceClass != UsbConstants.USB_CLASS_CDC_DATA) continue
            if (!c.claimInterface(face, true)) throw LinkException("Another app uses the USB device")
            claimed += face
            if (face.interfaceClass == UsbConstants.USB_CLASS_COMM) control = face.id
            for (e in 0 until face.endpointCount) {
                val point = face.getEndpoint(e)
                if (point.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (point.direction == UsbConstants.USB_DIR_IN) input = point else output = point
            }
        }
        val from = input
        if (from == null || output == null) throw LinkException("This USB device has no serial port")
        // DTR and RTS
        c.controlTransfer(0x21, 0x22, 0x03, control, null, 0, 1000)
        thread(name = "usb-read", isDaemon = true) { read(c, from) }
    }

    private fun read(c: UsbDeviceConnection, from: UsbEndpoint) {
        val request = UsbRequest()
        try {
            if (!request.initialize(c, from)) throw LinkException("USB cannot be read")
            val buffer = ByteBuffer.allocate(16384)
            while (!closed) {
                buffer.clear()
                if (!request.queue(buffer)) throw LinkException("The device was unplugged")
                if (c.requestWait() == null) throw LinkException("The device was unplugged")
                if (closed) break
                val n = buffer.position()
                if (n > 0) {
                    received.trySend(buffer.array().copyOf(n))
                } else if (usb !in manager.deviceList.values) {
                    throw LinkException("The device was unplugged")
                }
            }
            received.close()
        } catch (e: Exception) {
            received.close(if (closed) null else e)
        } finally {
            request.close()
        }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val c = connection
        val to = output
        if (c == null || to == null || c.bulkTransfer(to, data, data.size, 2000) != data.size) throw LinkException("USB write failed")
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        closed = true
        connection?.let { c ->
            for (f in claimed) c.releaseInterface(f)
            c.close()
        }
        connection = null
        received.close()
        Unit
    }
}
