package proxview.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.longClick
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.swipe
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import proxview.app.ui.App
import proxview.core.device.DeviceState
import proxview.core.live.Row
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.log.Session
import proxview.core.live.TimeSpan
import proxview.core.log.CaptureFile
import proxview.core.log.CaptureStore
import proxview.core.log.ExportFormat
import proxview.core.log.StoredCapture
import proxview.core.share.OpenShare
import proxview.core.trace.CardType
import proxview.core.share.SharedFile
import proxview.core.share.Sharer
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider
import proxview.core.transport.Transport

/** A place or an action of the menu, not the tab of the same name: behind the menu button in a narrow window, beside the content in a wide one */
@OptIn(ExperimentalTestApi::class)
private fun DesktopComposeUiTest.menu(label: String) {
    if (onAllNodesWithContentDescription("Menu").fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithContentDescription("Menu").performClick()
        waitForIdle()
    }
    onNode(hasText(label) and hasClickAction() and hasAnyAncestor(hasTestTag("menu"))).performClick()
    waitForIdle()
}

private fun sample(name: String) = File("../core/src/jvmTest/resources/$name").readBytes()

/** Answers like a PM5 and plays a capture. */
/**
 * At once in the test, and in the thread of the user interface after a delay, as in the app: nothing changes the lists
 * while they are drawn.
 */
private class OneAtATime : CoroutineDispatcher() {
    private val test = Thread.currentThread()
    override fun isDispatchNeeded(context: CoroutineContext) = Thread.currentThread() !== test && !SwingUtilities.isEventDispatchThread()
    override fun dispatch(context: CoroutineContext, block: Runnable) = SwingUtilities.invokeLater(block)
}

private class PlayedDevice : Transport, LinkProvider {
    override val kind = LinkKind.USB
    override val device = DeviceRef(LinkKind.USB, "test", "Test device", "USB")
    private var out = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> get() = out.receiveAsFlow()
    var wire = sample("session.wire")

    /** A Proxmark 3 with this in its memory */
    var old: ByteArray? = null

    fun breakDown() {
        out.close(LinkException("out of range"))
    }

    override fun devices() = flowOf(listOf(device))
    override fun open(device: DeviceRef): Transport = this
    override suspend fun open() {
        out = Channel(Channel.UNLIMITED)
    }
    override suspend fun close() {
        out.close()
    }

    private fun reply(cmd: Int, data: ByteArray = ByteArray(0)) {
        val n = data.size or 0x8000
        out.trySend("PM3b".encodeToByteArray() + byteArrayOf(n.toByte(), (n shr 8).toByte(), 0, 0, cmd.toByte(), (cmd shr 8).toByte()) + data + "b3".encodeToByteArray())
    }

    override suspend fun write(data: ByteArray) {
        when (val cmd = data[6].toInt() and 0xFF or (data[7].toInt() and 0xFF shl 8)) {
            0x0112 -> reply(cmd, sample("capabilities.bin").also { if (old != null) it[12] = 0 })
            // 82 %, charging
            0x0184 -> reply(cmd, byteArrayOf(1, 1, 82, 0) + ByteArray(13) + byteArrayOf(2, 100))
            0x1424 -> out.trySend(wire)
            0x0118 -> reply(if (old != null) 0x0383 else 0x1424)
            0x0207 -> {
                fun le(v: Int) = ByteArray(4) { (v shr 8 * it).toByte() }
                val n = (0..3).sumOf { (data[12 + it].toInt() and 0xFF) shl 8 * it }
                val trace = old!!
                for (at in 0 until n step 620) reply(0x0208, le(at) + trace.copyOfRange(at, minOf(at + 620, n)))
                reply(cmd, le(n) + le(trace.size))
            }
        }
    }
}

/** A live packet with these records. */
private fun live(records: ByteArray): ByteArray {
    val head = ByteArray(20)
    head[18] = records.size.toByte()
    head[19] = (records.size shr 8).toByte()
    val n = (head.size + records.size) or 0x8000
    return "PM3b".encodeToByteArray() + byteArrayOf(n.toByte(), (n shr 8).toByte(), 0, 0, 0x25, 0x14) + head + records + "b3".encodeToByteArray()
}

private class MemoryStore : CaptureStore {
    val files = LinkedHashMap<String, ByteArray>()
    override fun create(name: String): CaptureFile {
        files[name] = ByteArray(0)
        return object : CaptureFile {
            override val name = name
            override fun append(data: ByteArray) {
                files[name] = files[name]!! + data
            }
            override fun close() {}
        }
    }
    override fun list() = files.map { StoredCapture(it.key, it.value.size.toLong(), 0) }
    override fun read(name: String) = files[name]!!
    override fun delete(name: String) {
        files.remove(name)
    }
    override fun stamp() = "20260101-120000"
}

private open class TestPlatform : Platform {
    override val links: List<LinkProvider> = listOf(PlayedDevice())
    private val memory = MemoryStore()
    private val device = MemoryStore()
    override val store get() = if (onDevice) device else memory
    override val sharers: List<Sharer> = listOf(LanSharer())
    override val canPick = true
    var folder = "memory"
    private var onDevice = false
    override val storage get() = StorageChoice("Documents", onDevice, folder)
    override suspend fun chooseFolder() = true
    override fun useDeviceFolder(on: Boolean) {
        onDevice = on
    }
    private val settings = HashMap<String, String>()
    override fun setting(key: String) = settings[key]
    override fun putSetting(key: String, value: String) {
        settings[key] = value
    }
}

@OptIn(ExperimentalTestApi::class)
class AppTest {
    /** The pictures are for the documentation, `build/screenshots`. */
    private fun DesktopComposeUiTest.picture(name: String) {
        waitForIdle()
        val image = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** File, New capture: to the links without a device, a recording at once with one; File, Save keeps it as a session */
    @Test
    fun fileMenu() = runDesktopComposeUiTest(width = 420, height = 860) {
        val platform = TestPlatform()
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        setContent { App(state) }
        menu("New capture")
        assertEquals(Tab.CONNECTION, state.tab)
        onNodeWithText("Test device").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY }
        menu("New capture")
        waitUntil(timeoutMillis = 5000) { state.model.frames > 20 }
        assertEquals(Tab.FRAMES, state.tab)
        assertTrue(state.sniffing)
        onNodeWithText("Stop").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY }
        val capture = state.title
        menu("Save")
        waitForIdle()
        assertEquals(capture.substringBeforeLast('.') + ".pvsession", state.title)
        assertEquals(null, state.error)
    }

    @Test
    fun captureFromConnectToShare() = runDesktopComposeUiTest(width = 420, height = 860) {
        val platform = TestPlatform()
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        setContent { App(state) }
        onNodeWithText("Test device").assertExists()
        picture("1-connect")

        onNodeWithText("Test device").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY }
        waitForIdle()
        waitUntil(timeoutMillis = 5000) { state.battery != null }
        waitForIdle()
        onNodeWithText("Battery 82%, charging").assertExists()
        picture("battery")
        onNodeWithText("Start").performClick()
        waitUntil(timeoutMillis = 5000) { state.model.frames > 20 }
        picture("2-capture")
        waitForIdle()
        onNodeWithText("Stop").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY }
        assertEquals(null, state.error)
        assertEquals(sample("session.trace").toList(), platform.store.files.values.single().toList())

        state.saveSession("door reader", "Test note")
        assertEquals("door reader.pvsession", state.title)

        // a frame with limits
        val row = assertNotNull(state.rows.filterIsInstance<Row.FrameRow>().firstOrNull { it.late })
        state.goToFrame(row.key)
        picture("3-frame")

        for (tab in Tab.entries) {
            state.tab = tab
            waitForIdle()
        }
        state.tab = Tab.TIMELINE
        picture("4-timeline")
        state.showInTimeline(row.frame.start - 20000, row.frame.end)
        picture("5-timeline-limits")
        for (label in listOf("+", "All")) onNodeWithText(label).performClick()

        state.tab = Tab.FILES
        picture("6-files")
        state.share(state.files[0].name, setOf(ExportFormat.CSV), platform.sharers[0])
        waitUntil(timeoutMillis = 5000) { state.openShare != null || state.error != null }
        // a build machine without a network has no address
        val share = state.openShare
        if (share != null) {
            val page = java.net.URI(share.address).toURL().readText()
            assertTrue("session" in page || ".csv" in page, page)
            picture("7-share")
            state.closeShare()
        }
        waitForIdle()
    }

    /** Documentation pictures of a transaction capture and of multi-card anticollision. */
    @Test
    fun docShotsTransactionsAnticollision() = runDesktopComposeUiTest(width = 420, height = 860) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        setContent { App(state) }

        // an EMV transaction capture: card detection, activation, then PPSE / AID / GPO
        state.importFile("emv.trace", sample("emv.trace"))  // importFile opens it
        waitUntil(timeoutMillis = 5000) { state.model.frames > 8 }
        waitForIdle()
        state.tab = Tab.FRAMES
        waitForIdle()
        picture("capture-detection")          // detection and activation in the frame list
        state.tab = Tab.APDUS
        waitForIdle()
        picture("emv-transaction")            // the EMV command exchange (PPSE, AID, GPO)

        // a multi-card capture: anticollision with several cards, collisions resolved
        state.importFile("collide.trace", sample("collide.trace"))  // importFile opens it
        waitUntil(timeoutMillis = 5000) { state.model.frames > 8 }
        waitForIdle()
        state.tab = Tab.FRAMES
        waitForIdle()
        picture("anticollision")              // anticollision of one or more cards in the frame list
    }

    /** Records without a button, cuts, and connects again after the link broke. */
    /** One type at a time, the frames at the end. */
    @Test
    fun fieldIsKeptNextToTheTrace() = runDesktopComposeUiTest(width = 420, height = 860) {
        val platform = TestPlatform()
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        setContent { App(state) }
        onNodeWithText("Test device").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY }
        waitForIdle()
        onNodeWithText("Start").performClick()
        waitUntil(timeoutMillis = 5000) { state.model.frames > 20 }
        state.field(listOf(FieldChange(100, true, 500), FieldChange(90_000, false, 7)))
        onNodeWithText("Stop").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY }
        waitForIdle()
        val name = state.title
        val field = state.model.field.toList()
        assertEquals(2, field.size)
        // not a capture of its own
        assertEquals(1, state.files.size)
        state.closeCapture()
        state.open(name)
        waitForIdle()
        assertEquals(field, state.model.field)
        state.delete(name)
        waitForIdle()
        assertTrue(platform.store.list().isEmpty())
    }

    /** A line for each card, a tap shows its part of the timeline. */
    @Test
    fun cards() = runDesktopComposeUiTest(width = 420, height = 860) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("a day at the door.trace", ApduSample.visits())
        setContent { App(state) }
        waitForIdle()
        menu("Cards")
        waitForIdle()
        assertEquals(3, state.visits.size)
        onNodeWithText("UID 08A1B2C3").assertExists()
        onNodeWithText("random number").assertExists()
        onNodeWithText("TESTPAY, A0000009990001").assertExists()
        onNodeWithText("Online approval asked for").assertExists()
        onNodeWithText("activated 3 times").assertExists()
        onNodeWithText("1 refused").assertExists()
        picture("cards")
        onNodeWithText("activated 3 times").performClick()
        waitForIdle()
        assertEquals(Tab.TIMELINE, state.tab)
        val v = state.visits[1]
        assertTrue(state.span!!.from <= v.start && state.span!!.to >= v.end)
        state.goToApdusOf(state.visits[2])
        waitForIdle()
        assertEquals("READ BINARY offset 0", state.apdus.first { it.key == state.selectedApdu }.text.title)
        state.goToFramesOf(state.visits[1])
        waitForIdle()
        assertEquals("WUPA", (state.rows.first { it.key == state.selectedFrame } as Row.FrameRow).frame.name)
    }

    /** Nothing to check by itself, the pictures are for eyes: dark, with the largest text of a phone, and with the phone on its side. */
    @Test
    fun darkAndLarge() {
        for ((name, dark, text) in listOf(Triple("dark", true, 1f), Triple("large", false, 1.6f), Triple("side", false, 1f))) runDesktopComposeUiTest(width = if (name == "side") 860 else 420, height = if (name == "side") 400 else 860) {
            val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
            state.importFile("a day at the door.trace", ApduSample.visits())
            setContent { CompositionLocalProvider(LocalDensity provides Density(1f, text)) { App(state, dark) } }
            waitForIdle()
            state.goToFrame(state.rows.filterIsInstance<Row.FrameRow>().first { it.frame.name == "I-block" }.key)
            picture("$name-frames")
            state.tab = Tab.CARDS
            picture("$name-cards")
            state.goToApdu(state.apdus[5].key)
            picture("$name-apdus")
            state.showInTimeline(state.visits[0].start, state.visits[0].end)
            assertTrue(onNodeWithTag("chart").fetchSemanticsNode().size.height >= 150)
            picture("$name-timeline")
            state.tab = Tab.FILES
            picture("$name-files")
        }
    }

    /** Eleven or more APDUs have a search. */
    @Test
    fun apduSearch() = runDesktopComposeUiTest(width = 420, height = 860) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("many.trace", ApduSample.visits(payments = 3))
        setContent { App(state) }
        state.tab = Tab.APDUS
        waitForIdle()
        onNodeWithText("Find: a command, a tag, bytes, a value").performTextInput("generate")
        waitForIdle()
        assertTrue(onAllNodesWithText("SELECT", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("GENERATE AC ARQC").fetchSemanticsNodes().isNotEmpty())
        picture("apdu-search")
    }

    @Test
    fun olderHardware() = runDesktopComposeUiTest(width = 420, height = 860) {
        val platform = TestPlatform()
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        (platform.links[0] as PlayedDevice).old = ApduSample.trace()
        setContent { App(state) }
        onNodeWithText("Test device").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY }
        waitForIdle()
        // one type at a time, chosen in Settings
        menu("Settings")
        onNodeWithText("Type B").performClick()
        waitForIdle()
        assertEquals(CardType.B, state.type)
        onNodeWithText("Type A").performClick()
        waitForIdle()
        onNodeWithText("Test device is ready, Type A").assertExists()
        picture("older-ready")
        onNodeWithText("Start").performClick()
        waitForIdle()
        onNodeWithText("Capturing Type A").assertExists()
        assertEquals(0, state.model.frames)
        picture("older-capture")
        onNodeWithText("Stop").performClick()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.READY && state.model.frames > 0 }
        waitForIdle()
        assertEquals(10, state.model.frames)
        assertTrue(state.title.startsWith("pm3-a-"))
        picture("older-frames")
    }

    @Test
    fun automaticRecording() = runDesktopComposeUiTest(width = 420, height = 860) {
        val platform = TestPlatform()
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        setContent { App(state) }
        state.chooseAutomatic(true)
        state.chooseCut(true, 1000)
        picture("11-automatic")
        val link = platform.links[0] as PlayedDevice
        link.wire = live(ApduSample.trace())
        onNodeWithText("Test device").performClick()
        waitUntil(timeoutMillis = 5000) { state.transactions == 1 }
        val files = platform.store.files
        val part = files.keys.single { "-001-" in it }
        assertEquals(ApduSample.trace().toList(), files[part]!!.toList())

        link.breakDown()
        waitUntil(timeoutMillis = 5000) { state.reconnecting }
        assertEquals(null, state.error)
        waitUntil(timeoutMillis = 15000) { state.deviceState == DeviceState.SNIFFING }
        state.disconnect()
        waitUntil(timeoutMillis = 5000) { state.deviceState == DeviceState.CLOSED }
        waitForIdle()
        assertEquals(false, state.reconnecting)
    }

    @Test
    fun sessionComesBack() = runDesktopComposeUiTest(width = 420, height = 860) {
        val platform = TestPlatform()
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        setContent { App(state) }
        state.importFile("apdus.trace", ApduSample.trace())
        state.goToApdu(state.apdus[3].key)
        state.saveSession("card 1", "Payment card at the test reader")
        assertEquals(null, state.error)
        val file = platform.store.read("card 1.pvsession")
        state.closeCapture()

        // another folder has other files, and takes the session as a file from elsewhere
        state.useDeviceFolder(true)
        assertEquals(0, state.files.size)
        state.importFile("card 1.pvsession", file)
        assertEquals("card 1.pvsession", state.title)
        assertEquals("Payment card at the test reader", state.sessionNote)
        assertEquals(state.apdus[3].key, state.selectedApdu)
        assertEquals(Tab.APDUS, state.tab)
        picture("10-session")
        state.importFile("x", "ProxView session 1\nbroken".encodeToByteArray())
        assertNotNull(state.error)
        state.error = null
        state.useDeviceFolder(false)
        assertEquals(2, state.files.size)
        waitForIdle()
    }

    /** Drag, pinch, wheel and the strip of the whole capture. What lies under the finger stays under it. */
    @Test
    fun timelineMovesAndZooms() = runDesktopComposeUiTest(width = 800, height = 700) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("session.trace", sample("session.trace"))
        setContent { App(state) }
        state.span = TimeSpan(400_000.0, 800_000.0)
        state.tab = Tab.TIMELINE
        waitForIdle()
        val chart = onNodeWithTag("chart")
        val perPixel = 400_000.0 / 800

        // many small steps between two pictures, and still all of the way
        mainClock.autoAdvance = false
        chart.performTouchInput {
            down(Offset(600f, 200f))
            repeat(40) { moveBy(Offset(-5f, 0f), delayMillis = 1) }
            advanceEventTime(500)
            up()
        }
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(400_000.0 + 200 * perPixel, state.span!!.from, 1.0)
        assertEquals(400_000.0, state.span!!.length, 1.0)
        assertEquals(Tab.TIMELINE, state.tab)

        // the same with a mouse, back again
        chart.performMouseInput {
            moveTo(Offset(300f, 200f))
            press()
            repeat(20) { moveBy(Offset(10f, 0f)) }
            advanceEventTime(500)
            release()
        }
        waitForIdle()
        assertEquals(400_000.0, state.span!!.from, 1.0)

        chart.performMouseInput {
            moveTo(Offset(200f, 200f))
            scroll(-3f)
        }
        waitForIdle()
        var s = state.span!!
        assertTrue(s.length < 300_000, "${s.length}")
        assertEquals(500_000.0, s.from + s.length / 4, 1.0)

        chart.performTouchInput {
            down(0, Offset(350f, 200f))
            down(1, Offset(450f, 200f))
            repeat(10) {
                updatePointerBy(0, Offset(10f, 0f))
                updatePointerBy(1, Offset(-1f, 0f))
                move()
            }
            up(0)
            up(1)
        }
        waitForIdle()
        assertTrue(state.span!!.length > s.length * 2, "${s.length} ${state.span!!.length}")

        // a flick goes on for a while
        s = state.span!!
        chart.performTouchInput { swipe(Offset(600f, 200f), Offset(500f, 200f), durationMillis = 60) }
        waitForIdle()
        assertTrue(state.span!!.from - s.from > 120 * s.length / 800, "no flick")

        onNodeWithTag("overview").performTouchInput { click(Offset(1f, 10f)) }
        waitForIdle()
        assertTrue(state.span!!.from <= state.model.start)
        state.showInTimeline(400_000, 600_000)
        picture("12-timeline-overview")
    }

    /** Held first, it moves a tenth as far, and lifting the finger is no tap. */
    @Test
    fun holdingMovesSlowly() = runDesktopComposeUiTest(width = 800, height = 700) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("session.trace", sample("session.trace"))
        setContent { App(state) }
        state.span = TimeSpan(400_000.0, 800_000.0)
        state.tab = Tab.TIMELINE
        waitForIdle()
        val chart = onNodeWithTag("chart")
        for (y in listOf(60f, 130f, 230f)) {
            state.span = TimeSpan(400_000.0, 800_000.0)
            waitForIdle()
            chart.performTouchInput { longClick(Offset(300f, y)) }
            waitForIdle()
            assertEquals(Tab.TIMELINE, state.tab)
            assertEquals(400_000.0, state.span!!.from, 1.0)
        }
        chart.performTouchInput { down(Offset(600f, 200f)) }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        chart.performTouchInput { repeat(20) { moveBy(Offset(-10f, 0f)) } }
        picture("tap-hold")
        chart.performTouchInput { up() }
        waitForIdle()
        assertEquals(400_000.0 + 20 * 500, state.span!!.from, 1.0)

        // the strip: held it moves by less than without
        val strip = onNodeWithTag("overview")
        fun drag(hold: Boolean): Double {
            state.span = TimeSpan(400_000.0, 800_000.0)
            waitForIdle()
            strip.performTouchInput { down(Offset(300f, 10f)) }
            if (hold) mainClock.advanceTimeBy(1000)
            waitForIdle()
            val before = state.span!!.from
            strip.performTouchInput {
                repeat(10) { moveBy(Offset(10f, 0f)) }
                up()
            }
            waitForIdle()
            return state.span!!.from - before
        }
        val fast = drag(false)
        val slow = drag(true)
        assertEquals(fast / 10, slow, fast / 50)
    }

    private class Shown(override val kind: LinkKind, override val unavailable: String? = null, private val found: DeviceRef? = null) : LinkProvider {
        override fun devices() = flowOf(listOfNotNull(found))
        override fun open(device: DeviceRef): Transport = throw LinkException("not here")
    }

    private class Way(override val label: String, override val hint: String) : Sharer {
        override suspend fun share(files: List<SharedFile>): OpenShare? = null
    }

    /** Stands in for one of the systems, with its links and its ways to share. */
    private class System(phone: Boolean, usb: String?, device: DeviceRef?, override val sharers: List<Sharer>, appFolder: String) : TestPlatform() {
        private val cable = Shown(LinkKind.USB, usb, device)
        private val air = listOf(Shown(LinkKind.BLE), Shown(LinkKind.WIFI))
        override val links: List<LinkProvider> = if (usb != null) air + cable else if (phone) listOf(air[0], cable, air[1]) else listOf(cable) + air

        init {
            folder = appFolder
            putSetting("wifi", "192.168.1.77:18888")
        }
    }

    private val lan = Way("QR code, same Wi-Fi", LanSharer().hint)

    @Test
    fun guideAndroid() = guide(
        "android", 420, 900,
        System(true, null, null, listOf(Way(Texts.QUICK_SHARE, Texts.QUICK_SHARE_HINT), Way(Texts.OTHER_APP, Texts.OTHER_APP_HINT), lan), Texts.ANDROID_FOLDER),
    )

    @Test
    fun guideIos() = guide("ios", 420, 900, System(true, Texts.IOS_USB, null, listOf(Way(Texts.SHARE_SHEET, Texts.SHARE_SHEET_HINT)), Texts.IOS_FOLDER))

    @Test
    fun guideWindows() = guide("windows", 1000, 760, System(false, null, DeviceRef(LinkKind.USB, "COM5", "Proxmark", "COM5"), listOf(lan, Way(Texts.SAVE, Texts.SAVE_HINT)), "C:\\Users\\you\\ProxView"))

    @Test
    fun guideLinux() = guide("linux", 1000, 760, System(false, null, DeviceRef(LinkKind.USB, "ttyACM0", "Proxmark", "ttyACM0"), listOf(lan, Way(Texts.SAVE, Texts.SAVE_HINT)), "/home/you/ProxView"))

    @Test
    fun readerField() = runDesktopComposeUiTest(width = 420, height = 900) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        val trace = ApduSample.trace()
        val end = CaptureModel().also { it.add(trace) }.end
        val ms = 13_560L
        // it goes twice: long enough, and too short
        val field = listOf(
            FieldChange(0, true, 380), FieldChange(60_000, true, 560), FieldChange(end + ms, false, 6), FieldChange(end + 7 * ms, true, 550),
            FieldChange(end + 11 * ms, false, 5), FieldChange(end + 14 * ms, true, 540),
        )
        state.importFile("field.pvsession", Session(trace, field = field).write())
        setContent { App(state) }
        waitForIdle()
        onNodeWithText("RF field on", substring = true).assertExists()
        picture("phases-frames")
        onNodeWithText("RF field").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("EMV reset: 5.1 ms to 10.0 ms \u2713").assertExists()
        onNodeWithText("EMV reset: 5.1 ms to 10.0 ms \u2717").assertExists()
        picture("field-frames")
        state.span = TimeSpan.around(state.model.start, state.model.end)
        state.tab = Tab.TIMELINE
        picture("field-timeline")
        state.span = TimeSpan((end - 2 * ms).toDouble(), (end + 16 * ms).toDouble())
        picture("field-limits")
        // no bars in this lane, a tap on it does nothing
        onNodeWithTag("chart").performTouchInput { click(Offset(centerX, bottom - 8f)) }
        waitForIdle()
        assertEquals(Tab.TIMELINE, state.tab)
        // the same capture again keeps it
        val place = state.span
        state.toggleApdu(state.apdus[1].key)
        state.span = place
        state.chooseCardNumbers(true)
        waitForIdle()
        assertEquals(field, state.model.field)
        assertEquals(place, state.span)
        assertEquals(state.apdus[1].key, state.selectedApdu)
    }

    @Test
    fun allTypes() = runDesktopComposeUiTest(width = 420, height = 900) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("session.trace", sample("session.trace"))
        setContent { App(state) }
        waitForIdle()
        val frames = state.rows.filterIsInstance<Row.FrameRow>()
        for (t in CardType.entries) {
            val row = frames.first { it.frame.type == t && it.frame.response }
            state.goToFrame(row.key)
            waitForIdle()
            onNodeWithText(row.modulation.long).assertExists()
            picture("type-${t.letter}")
        }
        state.tab = Tab.TIMELINE
        state.span = TimeSpan.around(state.model.start, state.model.end)
        picture("types-timeline")
        // where the bit rate changes
        val row = frames.first { it.modulation.change != null }
        state.goToFrame(row.key)
        waitForIdle()
        onNodeWithText(row.modulation.longChange!!).assertExists()
        picture("rate-frames")
        state.showInTimeline(row.frame.start, frames[frames.indexOf(row) + 1].frame.end)
        picture("rate-timeline")
    }

    /** Every tab, and what a tap does in it, for docs/guide. */
    private fun guide(system: String, width: Int, height: Int, platform: Platform) = runDesktopComposeUiTest(width = width, height = height) {
        fun shot(name: String) = picture("$system-$name")
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        setContent { App(state) }
        shot("connect")
        state.importFile("card at the door.trace", ApduSample.trace())
        waitForIdle()
        menu("Frames")
        shot("frames")
        state.goToFrame(state.rows.filterIsInstance<Row.FrameRow>().first { it.frame.name == "ATS" }.key)
        shot("tap-frame")
        state.goToFrame(state.rows.filterIsInstance<Row.FrameRow>().first { it.frame.name == "I-block" }.key)
        shot("tap-block")
        menu("APDUs")
        shot("apdus")
        onNode(hasText(state.apdus[0].text.title) and hasAnyAncestor(hasTestTag("apdu-list"))).performClick()
        waitForIdle()
        assertEquals(state.apdus[0].key, state.selectedApdu)
        shot("tap-command")
        if (width < 700) {
            onNodeWithText("Tree").performClick()
            shot("tree")
            onNodeWithText("Tree").performClick()
        }
        state.goToApdu(state.apdus[3].key)
        shot("tap-response")
        menu("Recent captures")
        waitForIdle()
        state.span = TimeSpan.around(state.model.start, state.model.end)
        menu("Timeline")
        shot("timeline")
        val a = state.apdus[2]
        state.showInTimeline(state.apdus[1].apdu.start, state.apdus[3].apdu.end)
        waitForIdle()
        shot("timeline-near")
        onNodeWithTag("chart").performTouchInput {
            val s = state.span!!
            click(Offset((((a.apdu.start + a.apdu.end) / 2 - s.from) / s.length * this.width).toFloat(), 28f + 40f))
        }
        waitForIdle()
        assertEquals(a.key, state.selectedApdu)
        assertEquals(Tab.APDUS, state.tab)
        shot("tap-bar")
        onNodeWithText("Show frames").performClick()
        waitForIdle()
        assertEquals(Tab.FRAMES, state.tab)
        shot("tap-show-frames")
        menu("Recent captures")
        shot("files")
        onNodeWithText("Share").performClick()
        shot("tap-share")
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        menu("Save as…")
        shot("tap-save-session")
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        menu("Log")
        shot("log")
    }

    private fun inTree(text: String) = hasText(text) and hasAnyAncestor(hasTestTag("apdu-tree"))
    private fun inList(text: String) = hasText(text) and hasAnyAncestor(hasTestTag("apdu-list"))

    /** Next to the list: a tap in the tree goes to the APDU, and the tree goes where the list is. */
    @Test
    fun apduTreeBesideTheList() = runDesktopComposeUiTest(width = 1000, height = 760) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("many.trace", ApduSample.visits(payments = 12))
        setContent { App(state) }
        state.tab = Tab.APDUS
        waitForIdle()
        onAllNodes(inTree("UID 08A1B2C3"))[0].assertIsDisplayed()

        onAllNodes(inTree("SELECT \"2PAY.SYS.DDF01\""))[0].assertIsDisplayed()

        // the list is filtered, and still a tap in the tree finds its way
        onNodeWithText("Find: a command, a tag, bytes, a value").performTextInput("generate")
        waitForIdle()
        val answer = state.apdus[3]
        onAllNodes(inTree(answer.text.title))[0].performClick()
        waitForIdle()
        assertEquals(answer.key, state.selectedApdu)
        assertEquals((answer.apdu.start + answer.apdu.end) / 2.0, state.span!!.let { (it.from + it.to) / 2 }, 1.0)
        onNodeWithText("Go to command").assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(state.apdus[2].key, state.selectedApdu)
        onNodeWithText("Go to response").assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(answer.key, state.selectedApdu)
        picture("apdu-tree")

        // without the responses, one that is chosen elsewhere still shows
        onNodeWithText("Hide responses").performClick()
        waitForIdle()
        assertTrue(onAllNodes(inTree(answer.text.title)).fetchSemanticsNodes().isEmpty())
        val last = state.apdus.last()
        assertTrue(last.apdu.response)
        state.goToApdu(last.key)
        waitForIdle()
        onNode(inTree(last.text.title)).assertIsDisplayed().assertIsSelected()
        onNode(inList(last.text.title)).assertIsDisplayed()

        // a card folds
        val command = state.apdus[state.apdus.size - 2].text.title
        onNode(inTree(command)).assertExists()
        onNode(inTree("UID 55667788")).performClick()
        waitForIdle()
        onNode(inTree(command)).assertDoesNotExist()

        onNodeWithText("Tree").performClick()
        waitForIdle()
        onNodeWithTag("apdu-tree").assertDoesNotExist()
        assertEquals("false", state.platform.setting("apduTree"))
    }

    /** On a phone it takes the place of the list until something is chosen. */
    @Test
    fun apduTreeOnAPhone() = runDesktopComposeUiTest(width = 420, height = 860) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("many.trace", ApduSample.visits(payments = 3))
        setContent { App(state) }
        state.tab = Tab.APDUS
        waitForIdle()
        onNodeWithTag("apdu-tree").assertDoesNotExist()
        onNodeWithText("Tree").performClick()
        waitForIdle()
        onNodeWithTag("apdu-list").assertDoesNotExist()
        picture("apdu-tree-phone")
        val last = state.apdus.last()
        onNodeWithTag("apdu-tree").performScrollToNode(hasText(last.text.title))
        onNode(inTree(last.text.title)).performClick()
        waitForIdle()
        onNodeWithTag("apdu-tree").assertDoesNotExist()
        assertEquals(last.key, state.selectedApdu)
        onNode(inList(last.text.title)).assertIsDisplayed()
        // it opens again where one is
        onNodeWithText("Tree").performClick()
        waitForIdle()
        onNode(inTree(last.text.title)).assertIsDisplayed().assertIsSelected()
    }

    /** The list moves the timeline above it, the timeline moves the list. */
    @Test
    fun apduListAndTimelineGoTogether() = runDesktopComposeUiTest(width = 420, height = 1200) {
        val state = AppState(TestPlatform(), CoroutineScope(OneAtATime()))
        state.importFile("apdus.trace", ApduSample.trace())
        state.tab = Tab.APDUS
        setContent { App(state) }
        for (i in listOf(2, 5)) {
            val a = state.apdus[i]
            onNodeWithText(a.text.title).performClick()
            waitForIdle()
            assertEquals(a.key, state.selectedApdu)
            assertEquals((a.apdu.start + a.apdu.end) / 2.0, state.span!!.let { (it.from + it.to) / 2 }, 1.0)
        }
        assertEquals(Tab.APDUS, state.tab)
        picture("13-apdu-list-timeline")

        // the zoom stays when the next one is tapped
        val length = 100_000.0
        state.span = TimeSpan(0.0, length)
        onNodeWithText(state.apdus[1].text.title).performClick()
        waitForIdle()
        assertEquals(length, state.span!!.length, 1.0)

        // a tap on the bar in the middle of the reader's lane
        val first = state.apdus[0].apdu
        state.showInTimeline(first.start, first.end)
        state.tab = Tab.APDUS
        waitForIdle()
        onNodeWithTag("apdu-timeline").performTouchInput { click(Offset(centerX, 28f + 22f)) }
        waitForIdle()
        assertEquals(state.apdus[0].key, state.selectedApdu)
    }

    /** Taps the bar of an APDU, that has to lead to it in the list. */
    @Test
    fun barLeadsToTheApdu() = runDesktopComposeUiTest(width = 900, height = 700) {
        val platform = TestPlatform()
        val state = AppState(platform, CoroutineScope(OneAtATime()))
        state.importFile("apdus.trace", ApduSample.trace())
        assertTrue(state.apdus.size >= 4, "${state.error}")
        assertEquals(null, state.error)
        setContent { App(state) }
        val apdu = state.apdus[0]
        state.showInTimeline(apdu.apdu.start, apdu.apdu.end)
        picture("8-apdu-timeline")
        // the reader's APDUs are a lane near the top of the chart; tap down it, on the
        // chart node itself so the tab bar above is out of the way, until it leads to the APDU
        val chart = onNodeWithTag("chart")
        for (y in 10..240 step 10) {
            chart.performTouchInput { click(Offset(centerX, y.toFloat())) }
            waitForIdle()
            if (state.tab == Tab.APDUS && state.selectedApdu == apdu.key) break
        }
        assertEquals(Tab.APDUS, state.tab)
        assertEquals(apdu.key, state.selectedApdu)
        picture("9-apdu")
    }
}
