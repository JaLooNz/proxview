@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package proxview.app

import com.juul.kable.PeripheralBuilder
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSLocale
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeData
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.darwin.NSObject
import platform.posix.memcpy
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal actual fun PeripheralBuilder.tuneBle() {}

// not used, AirDrop does that here
internal actual fun localAddresses(): List<String> = emptyList()
internal actual fun secret(): String = ""

internal fun ByteArray.toData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun NSData.toBytes(): ByteArray {
    val out = ByteArray(length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

class IosPlatform : Platform {
    override val links: List<LinkProvider> = listOf(BleProvider(), WifiProvider(), NoUsb())
    private val defaults = NSUserDefaults.standardUserDefaults
    private val appStore = DocumentStore(NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String)
    private var chosen: NSURL? = defaults.dataForKey("folder")?.let(::fromBookmark)
    private var onDevice = chosen != null && defaults.boolForKey("onDevice")
    override val store: CaptureStore get() = chosen?.path?.takeIf { onDevice }?.let(::DocumentStore) ?: appStore
    override val storage get() = StorageChoice(chosen?.lastPathComponent, onDevice, "In the Files app: On My iPhone, ProxView")
    private var picker: FolderPicker? = null        // the system holds it only weakly

    // the access lasts until the app ends
    private fun fromBookmark(data: NSData): NSURL? =
        NSURL.URLByResolvingBookmarkData(data, 0uL, null, null, null)?.takeIf { it.startAccessingSecurityScopedResource() }

    override suspend fun chooseFolder(): Boolean {
        val top = topController() ?: return false
        val answer = CompletableDeferred<NSURL?>()
        val delegate = FolderPicker(answer).also { picker = it }
        val view = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeFolder))
        view.delegate = delegate
        top.presentViewController(view, animated = true, completion = null)
        val url = answer.await()
        picker = null
        if (url == null || !url.startAccessingSecurityScopedResource()) return false
        val bookmark = url.bookmarkDataWithOptions(0uL, null, null, null) ?: throw LinkException("This folder cannot be used")
        chosen?.stopAccessingSecurityScopedResource()
        chosen = url
        defaults.setObject(bookmark, forKey = "folder")
        useDeviceFolder(true)
        return true
    }

    override fun useDeviceFolder(on: Boolean) {
        onDevice = on && chosen != null
        defaults.setBool(onDevice, forKey = "onDevice")
    }
    override val sharers: List<Sharer> = listOf(ShareSheet())

    override fun captureRunning(running: Boolean) {
        UIApplication.sharedApplication.idleTimerDisabled = running
    }

    override fun setting(key: String): String? = NSUserDefaults.standardUserDefaults.stringForKey(key)
    override fun putSetting(key: String, value: String) = NSUserDefaults.standardUserDefaults.setObject(value, forKey = key)
}

private class NoUsb : LinkProvider {
    override val kind = LinkKind.USB
    override val unavailable = "Apps on iPhone and iPad cannot use USB serial devices. Take Bluetooth or Wi-Fi."
    override fun devices(): Flow<List<DeviceRef>> = flowOf(emptyList())
    override fun open(device: DeviceRef): Transport = throw LinkException(unavailable)
}

private class FolderPicker(private val answer: CompletableDeferred<NSURL?>) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        answer.complete(didPickDocumentsAtURLs.firstOrNull() as? NSURL)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        answer.complete(null)
    }
}

private class DocumentStore(private val folder: String) : CaptureStore {
    private val manager = NSFileManager.defaultManager
    private val format = NSDateFormatter().apply {
        dateFormat = "yyyyMMdd-HHmmss"
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
    }

    private fun path(name: String) = "$folder/${name.substringAfterLast('/')}"

    override fun create(name: String): CaptureFile {
        manager.createFileAtPath(path(name), NSData(), null)
        val handle = NSFileHandle.fileHandleForWritingAtPath(path(name)) ?: throw LinkException("$name cannot be written")
        return object : CaptureFile {
            override val name = name
            override fun append(data: ByteArray) = handle.writeData(data.toData())
            override fun close() = handle.closeFile()
        }
    }

    override fun list(): List<StoredCapture> =
        manager.contentsOfDirectoryAtPath(folder, null).orEmpty().map { it as String }.filter(::isOurs).map {
            val a = manager.attributesOfItemAtPath(path(it), null).orEmpty()
            StoredCapture(it, (a[NSFileSize] as? NSNumber)?.longLongValue ?: 0, (((a[NSFileModificationDate] as? NSDate)?.timeIntervalSince1970 ?: 0.0) * 1000).toLong())
        }

    override fun read(name: String) = NSData.dataWithContentsOfFile(path(name))?.toBytes() ?: throw LinkException("$name cannot be read")
    override fun delete(name: String) {
        manager.removeItemAtPath(path(name), null)
    }

    override fun stamp(): String = format.stringFromDate(NSDate())
}

/** AirDrop is the first entry of the system's share sheet. */
private class ShareSheet : Sharer {
    override val label = "AirDrop and more"
    override val hint = "AirDrop, Files, mail, messengers"

    override suspend fun share(files: List<SharedFile>): OpenShare? {
        val urls = files.map {
            val path = NSTemporaryDirectory() + it.name
            it.data.toData().writeToFile(path, true)
            NSURL.fileURLWithPath(path)
        }
        val top = topController() ?: throw LinkException("Open the app first")
        val sheet = UIActivityViewController(activityItems = urls, applicationActivities = null)
        // an iPad wants to know where the bubble points to
        sheet.popoverPresentationController?.sourceView = top.view
        top.presentViewController(sheet, animated = true, completion = null)
        return null
    }
}

private fun topController(): UIViewController? {
    val windows = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().flatMap { it.windows.filterIsInstance<UIWindow>() }
    var c = (windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull())?.rootViewController
    while (true) c = c?.presentedViewController ?: return c
}
