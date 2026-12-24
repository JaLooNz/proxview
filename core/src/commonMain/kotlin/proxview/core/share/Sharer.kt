package proxview.core.share

class SharedFile(val name: String, val mime: String, val data: ByteArray)

/**
 * A way to get files to somebody else. AirDrop is Apple's own, no other system has an interface for it: iOS offers it in
 * its share sheet, Android has it in Quick Share on the phones where Google supports it. Where there is nothing of
 * the kind, a page in the local network does it, any phone has a browser.
 */
interface Sharer {
    val label: String
    val hint: String

    /** False: not on this device */
    val available: Boolean get() = true

    /** Null when the system took over, otherwise an address that the other side has to open while it is there */
    suspend fun share(files: List<SharedFile>): OpenShare?
}

class OpenShare(val address: String, val close: () -> Unit)
