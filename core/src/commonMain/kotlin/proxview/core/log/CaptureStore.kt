package proxview.core.log

/** A file that grows. Every `append` is on the disk when it returns, so a crash costs nothing that was shown. */
interface CaptureFile {
    val name: String
    fun append(data: ByteArray)
    fun close()
}

/** Captures and sessions, other files of the folder are none of ours. */
fun isOurs(name: String) = name.endsWith(".trace") || name.endsWith(".${Session.EXTENSION}") || name.endsWith(".${FieldFile.EXTENSION}")

data class StoredCapture(val name: String, val size: Long, val modifiedMs: Long)

/** The captures of this computer or phone. The platforms provide the folder. */
interface CaptureStore {
    fun create(name: String): CaptureFile
    fun list(): List<StoredCapture>
    fun read(name: String): ByteArray
    fun delete(name: String)

    /** `20261224-071500`, local time */
    fun stamp(): String
}
