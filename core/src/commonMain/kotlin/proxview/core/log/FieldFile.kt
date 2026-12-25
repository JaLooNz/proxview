package proxview.core.log

import proxview.core.live.FieldChange

/** The changes of the reader's field, a file next to the trace that has no place for them. `time:on:level`, a line each. */
object FieldFile {
    const val EXTENSION = "field"

    fun nameFor(capture: String) = "${capture.substringBeforeLast('.')}.$EXTENSION"

    fun write(changes: List<FieldChange>) = changes.joinToString("") { line(it) + "\n" }.encodeToByteArray()

    /** Lines that are damaged, like the last one after a crash, are left out. */
    fun read(d: ByteArray): List<FieldChange> = d.decodeToString().split('\n').mapNotNull(::change)

    internal fun line(c: FieldChange) = "${c.at}:${if (c.on) 1 else 0}:${c.level}"

    internal fun change(s: String): FieldChange? {
        val p = s.split(':').map { it.toLongOrNull() ?: return null }
        return if (p.size == 3) FieldChange(p[0], p[1] != 0L, p[2].toInt()) else null
    }
}
