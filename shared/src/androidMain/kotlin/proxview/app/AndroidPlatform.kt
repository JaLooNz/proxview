package proxview.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.juul.kable.PeripheralBuilder
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import proxview.app.links.BleProvider
import proxview.app.links.WifiProvider
import proxview.core.log.CaptureFile
import proxview.core.log.CaptureStore
import proxview.core.log.StoredCapture
import proxview.core.log.isOurs
import proxview.core.share.OpenShare
import proxview.core.share.SharedFile
import proxview.core.share.Sharer
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider

internal actual fun PeripheralBuilder.tuneBle() {
    onServicesDiscovered { requestMtu(517) }
}

/** `service`: starts and stops the foreground service that keeps a capture going with the screen off. */
class AndroidPlatform(private val app: Context, private val service: (Boolean) -> Unit) : Platform {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var activity: ComponentActivity? = null
    private var permissions: ActivityResultLauncher<Array<String>>? = null
    private var document: ActivityResultLauncher<Array<String>>? = null
    private var permitted: CompletableDeferred<Boolean>? = null
    private var picked: CompletableDeferred<Uri?>? = null
    private var tree: ActivityResultLauncher<Uri?>? = null
    private var folder: CompletableDeferred<Uri?>? = null

    override val links: List<LinkProvider> = listOf(BleProvider(), UsbProvider(app), WifiProvider())
    private val appStore = FolderStore(File(app.filesDir, "captures"))
    private var chosen: Uri? = prefs.getString("folder", null)?.let(Uri::parse)?.takeIf(::usable)
    private var onDevice = chosen != null && prefs.getBoolean("onDevice", false)
    override val store: CaptureStore get() = chosen?.takeIf { onDevice }?.let { TreeStore(app, it) } ?: appStore
    override val storage get() = StorageChoice(chosen?.let(::folderName), onDevice, "Only this app sees it. Uninstalling the app deletes it")
    override val sharers: List<Sharer> = listOf(AndroidSharer(true), AndroidSharer(false), LanSharer())
    override val canPick = true

    /** In `onCreate`. */
    fun attach(a: ComponentActivity) {
        activity = a
        permissions = a.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            permitted?.complete(r.filterKeys { it != Manifest.permission.POST_NOTIFICATIONS }.values.all { it })
        }
        tree = a.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder?.complete(it) }
        document = a.registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked?.complete(it) }
    }

    fun detach(a: ComponentActivity) {
        if (activity === a) activity = null
        permitted?.complete(false)
        picked?.complete(null)
        folder?.complete(null)
    }

    override suspend fun permit(kind: LinkKind): Boolean {
        val need = ArrayList<String>()
        if (kind == LinkKind.BLE) {
            if (Build.VERSION.SDK_INT >= 31) {
                need += Manifest.permission.BLUETOOTH_SCAN
                need += Manifest.permission.BLUETOOTH_CONNECT
            } else {
                need += Manifest.permission.ACCESS_FINE_LOCATION
            }
        }
        val missing = need.filter { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return true
        // for the line in the status bar while a capture runs, it works without as well
        val ask = if (Build.VERSION.SDK_INT >= 33) missing + Manifest.permission.POST_NOTIFICATIONS else missing
        val answer = CompletableDeferred<Boolean>().also { permitted = it }
        (permissions ?: return false).launch(ask.toTypedArray())
        return answer.await()
    }

    private fun usable(uri: Uri) = app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

    // "primary:Documents/Captures"
    private fun folderName(uri: Uri) = DocumentsContract.getTreeDocumentId(uri).substringAfter(':').ifEmpty { "The whole storage" }

    override suspend fun chooseFolder(): Boolean {
        val answer = CompletableDeferred<Uri?>().also { folder = it }
        (tree ?: return false).launch(chosen)
        val uri = answer.await() ?: return false
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        app.contentResolver.takePersistableUriPermission(uri, access)
        chosen?.takeIf { it != uri }?.let { old -> runCatching { app.contentResolver.releasePersistableUriPermission(old, access) } }
        chosen = uri
        prefs.edit().putString("folder", uri.toString()).apply()
        useDeviceFolder(true)
        return true
    }

    override fun useDeviceFolder(on: Boolean) {
        onDevice = on && chosen != null
        prefs.edit().putBoolean("onDevice", onDevice).apply()
    }

    override fun captureRunning(running: Boolean) = service(running)

    override suspend fun pick(): PickedFile? {
        val answer = CompletableDeferred<Uri?>().also { picked = it }
        (document ?: return null).launch(arrayOf("*/*"))
        return answer.await()?.let(::read)
    }

    fun read(uri: Uri): PickedFile? {
        val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: "received.trace"
        val data = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        return PickedFile(name, data)
    }

    override fun setting(key: String): String? = prefs.getString(key, null)
    override fun putSetting(key: String, value: String) = prefs.edit().putString(key, value).apply()

    /**
     * Quick Share reaches AirDrop on the phones where Google supports that. Others offer a QR code there, or do not
     * have the entry at all; then the share sheet comes up with whatever there is.
     */
    private inner class AndroidSharer(private val quick: Boolean) : Sharer {
        override val label = if (quick) "AirDrop, Quick Share" else "Another app"
        override val hint = if (quick) {
            "iPhone, iPad and Mac: set AirDrop to Everyone for 10 minutes first. Needs an Android phone whose Quick Share supports AirDrop."
        } else {
            "Mail, a messenger, a cloud, a folder"
        }

        override suspend fun share(files: List<SharedFile>): OpenShare? {
            val from = activity ?: throw LinkException("Open the app first")
            val folder = File(app.cacheDir, "share").apply {
                deleteRecursively()
                mkdirs()
            }
            val uris = ArrayList<Uri>()
            for (f in files) {
                val file = File(folder, f.name)
                file.writeBytes(f.data)
                uris += FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            }
            val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (files.size == 1) files[0].mime else "*/*"
                if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = ClipData.newRawUri("", uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (quick) {
                val target = app.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo }.firstOrNull {
                    it.packageName == "com.samsung.android.app.sharelive" ||
                        (it.packageName == "com.google.android.gms" && "nearby.sharing" in it.name)
                }
                if (target != null) {
                    try {
                        from.startActivity(Intent(intent).setClassName(target.packageName, target.name))
                        return null
                    } catch (_: ActivityNotFoundException) {
                    } catch (_: SecurityException) {
                    }
                }
            }
            from.startActivity(Intent.createChooser(intent, null))
            return null
        }
    }
}

private fun stampNow(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())

/** A folder that the user chose, on the phone, an SD card or of another app. */
private class TreeStore(app: Context, private val tree: Uri) : CaptureStore {
    private class Entry(val uri: Uri, val file: StoredCapture)

    private val resolver = app.contentResolver
    private val root = DocumentsContract.getTreeDocumentId(tree)

    private fun entries(): List<Entry> {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        val out = ArrayList<Entry>()
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, root), columns, null, null, null)?.use {
            while (it.moveToNext()) {
                val name = it.getString(1) ?: continue
                if (isOurs(name)) out += Entry(DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)), StoredCapture(name, it.getLong(2), it.getLong(3)))
            }
        }
        return out
    }

    private fun find(name: String) = entries().firstOrNull { it.file.name == name }?.uri

    override fun create(name: String): CaptureFile {
        // a second one of the same name would get another name
        val uri = find(name) ?: DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, root), "application/octet-stream", name)
            ?: throw LinkException("$name cannot be written")
        val out = resolver.openOutputStream(uri, "wt") ?: throw LinkException("$name cannot be written")
        return object : CaptureFile {
            override val name = name
            override fun append(data: ByteArray) {
                out.write(data)
                out.flush()
            }
            override fun close() = out.close()
        }
    }

    override fun list() = entries().map { it.file }
    override fun read(name: String) = find(name)?.let { resolver.openInputStream(it) }?.use { it.readBytes() } ?: throw LinkException("$name is gone")
    override fun delete(name: String) {
        find(name)?.let { DocumentsContract.deleteDocument(resolver, it) }
    }

    override fun stamp() = stampNow()
}

private class FolderStore(private val folder: File) : CaptureStore {
    init {
        folder.mkdirs()
    }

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

    override fun stamp() = stampNow()
}

internal actual fun localAddresses(): List<String> = NetworkInterface.getNetworkInterfaces().toList()
    .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
    .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") }
    .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }

internal actual fun secret(): String {
    val letters = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val random = SecureRandom()
    return String(CharArray(10) { letters[random.nextInt(letters.length)] })
}
