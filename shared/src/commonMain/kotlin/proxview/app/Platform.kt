package proxview.app

import com.juul.kable.PeripheralBuilder
import proxview.core.log.CaptureStore
import proxview.core.share.Sharer
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider

/** Where captures and sessions go. */
class StorageChoice(
    /** The user's own folder, null if there is none yet */
    val deviceFolder: String?,
    /** False: the folder of the app is in use */
    val onDevice: Boolean,
    val appFolder: String,
)

class PickedFile(val name: String, val data: ByteArray)

/** What the four systems do in their own way. Everything else is common code. */
interface Platform {
    val links: List<LinkProvider>
    /** The folder in use, app or device */
    val store: CaptureStore
    val sharers: List<Sharer>

    val storage: StorageChoice

    /** Lets the user choose a folder of the device and uses it. False: none was chosen */
    suspend fun chooseFolder(): Boolean

    /** Back to the folder of the app, or to the device folder that was chosen before */
    fun useDeviceFolder(on: Boolean)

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
