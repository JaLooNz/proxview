package proxview.app

import com.juul.kable.PeripheralBuilder
import proxview.core.log.CaptureStore
import proxview.core.share.Sharer
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider

class PickedFile(val name: String, val data: ByteArray)

/** What the four systems do in their own way. Everything else is common code. */
interface Platform {
    val links: List<LinkProvider>
    val store: CaptureStore
    val sharers: List<Sharer>

    /** Where the captures are, for the user to read */
    val captureFolder: String

    /** Asks for the permissions that a link needs. False: the user said no */
    suspend fun permit(kind: LinkKind): Boolean = true

    /** Keeps the app going while a capture runs */
    fun captureRunning(running: Boolean) {}

    val canPick: Boolean get() = false

    /** Lets the user choose a trace file. Null if none was */
    suspend fun pick(): PickedFile? = null

    fun setting(key: String): String?
    fun putSetting(key: String, value: String)
}

/** Android: a larger MTU. The other systems do that themselves. */
internal expect fun PeripheralBuilder.tuneBle()
