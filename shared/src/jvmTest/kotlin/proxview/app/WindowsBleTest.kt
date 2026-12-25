package proxview.app

import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind

/** Takes the place of the Windows program: the same lines and frames. It sends back what it gets. */
object FakeHelper {
    @JvmStatic
    fun main(args: Array<String>) {
        fun frame(kind: Char, data: ByteArray) {
            val b = ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN).put(kind.code.toByte()).putInt(data.size).put(data)
            System.out.write(b.array(), 0, b.capacity())
            System.out.flush()
        }
        if (args[0] == "scan") {
            println("DEVICE 112233445566 -60 0 Head phones")
            println("DEVICE 0A0B0C0D0E0F -50 0 ")
            println("DEVICE AABBCCDDEEFF -50 1 My PM5")
            System.`in`.read()
            return
        }
        frame('I', "Connecting, try 1 of 4".encodeToByteArray())
        if (args[1] == "1") return frame('E', "The device does not answer".encodeToByteArray())
        if (args[1] == "2") return
        frame('O', ByteArray(0))
        val input = DataInputStream(System.`in`)
        while (true) {
            val n = runCatching { Integer.reverseBytes(input.readInt()) }.getOrElse { return }
            val d = ByteArray(n).also(input::readFully)
            if (n == 1) return frame('E', "out of range".encodeToByteArray())
            frame('D', d)
        }
    }
}

class WindowsBleTest {
    private val provider = WindowsBleProvider(
        listOf(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "proxview.app.FakeHelper"),
    )

    private fun ref(id: String) = DeviceRef(LinkKind.BLE, id, "x")
    private fun <T> run(block: suspend () -> T): T = runBlocking { withTimeout(30_000) { block() } }

    @Test
    fun search() = run {
        val list = provider.devices().first { it.size == 2 }
        assertEquals(listOf("My PM5", "Head phones"), list.map { it.name })
        assertEquals("AABBCCDDEEFF", list[0].id)
    }

    @Test
    fun dataAndTheEnd() = run {
        val t = provider.open(ref("3"))
        t.open()
        val big = ByteArray(40_000) { it.toByte() }
        t.write(big)
        assertContentEquals(big, t.incoming.first())
        t.write(ByteArray(1))
        assertEquals("out of range", assertFailsWith<LinkException> { t.incoming.toList() }.message)
        t.close()
    }

    @Test
    fun reasonsAreTold() = run {
        assertEquals("The device does not answer", assertFailsWith<LinkException> { provider.open(ref("1")).open() }.message)
        assertEquals("The Bluetooth program ended", assertFailsWith<LinkException> { provider.open(ref("2")).open() }.message)
    }
}
