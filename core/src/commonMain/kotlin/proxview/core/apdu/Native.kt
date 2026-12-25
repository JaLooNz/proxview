package proxview.core.apdu

import proxview.core.trace.hex
import proxview.core.trace.u8

/**
 * Commands of memory cards that go in blocks of ISO/IEC 14443-4 but are no APDUs: a code, then its data, and the answer
 * begins with the status instead of ending with it.
 */
internal object Native {
    private class Code(val name: String, val sector: Boolean, val fits: (Int) -> Boolean)

    private val CODES = HashMap<Int, Code>()

    init {
        fun add(code: Int, name: String, sector: Boolean, fits: (Int) -> Boolean) { CODES[code] = Code(name, sector, fits) }
        // cards with sectors and AES keys
        add(0x70, "FIRST AUTHENTICATION", true) { it in 4..10 }
        add(0x72, "AUTHENTICATION, part 2", true) { it == 33 }
        add(0x76, "NEXT AUTHENTICATION", true) { it == 3 }
        add(0x78, "RESET AUTHENTICATION", true) { it == 1 }
        for (c in 0x30..0x37) add(c, "READ", true) { it == 4 || it == 12 }
        for (c in 0xA0..0xA3) add(c, "WRITE", true) { it > 3 && ((it - 3) % 16 == 0 || (it - 3) % 16 == 8) }
        add(0xA8, "WRITE PERSONALISATION", true) { it == 19 }
        // cards with applications and files
        add(0x60, "GET VERSION", false) { it == 1 }
        add(0x5A, "SELECT APPLICATION", false) { it == 4 }
        add(0x6A, "GET APPLICATION IDS", false) { it == 1 }
        add(0x6D, "GET DF NAMES", false) { it == 1 }
        add(0x6E, "GET FREE MEMORY", false) { it == 1 }
        add(0x6F, "GET FILE IDS", false) { it == 1 }
        add(0x51, "GET CARD UID", false) { it == 1 }
        add(0x45, "GET KEY SETTINGS", false) { it == 1 }
        add(0x64, "GET KEY VERSION", false) { it == 2 }
        add(0xF5, "GET FILE SETTINGS", false) { it == 2 }
        add(0x0A, "AUTHENTICATE", false) { it == 2 }
        add(0x1A, "AUTHENTICATE", false) { it == 2 }
        add(0xAA, "AUTHENTICATE", false) { it == 2 }
        add(0x71, "AUTHENTICATE FIRST", false) { it == 3 || it == 9 }
        add(0x77, "AUTHENTICATE NEXT", false) { it == 2 }
        add(0xBD, "READ DATA", false) { it == 8 }
        add(0xBB, "READ RECORDS", false) { it == 8 }
        add(0x6C, "GET VALUE", false) { it == 2 }
        add(0xC7, "COMMIT TRANSACTION", false) { it == 1 || it == 2 }
        add(0xA7, "ABORT TRANSACTION", false) { it == 1 }
        add(0xAF, "MORE DATA", false) { true }
    }

    /** In an APDU with class 90 the code is the INS. */
    fun fileCommand(code: Int): String? = CODES[code]?.takeIf { !it.sector }?.name

    private fun iso(d: ByteArray) = d.size > 5 && d.u8(4).let { lc -> lc > 0 && (d.size == 5 + lc || d.size == 6 + lc) }

    /** A whole command that is none of ISO/IEC 7816-4 */
    fun isCommand(d: ByteArray): Boolean = d.isNotEmpty() && CODES[d.u8(0)]?.fits?.invoke(d.size) == true && !iso(d)

    fun command(d: ByteArray): ApduText {
        val c = CODES[d.u8(0)]
        val details = arrayListOf("Command of its own, no APDU: ${d.hex("", 0, 1)}")
        var title = c?.name ?: "Command ${d.hex("", 0, 1)}"
        if (c != null && c.sector && d.size >= 3 && d.u8(0) != 0x72) {
            // the lower byte comes first
            val block = d.u8(1) or (d.u8(2) shl 8)
            val what = if (d.u8(0) in setOf(0x70, 0x76)) "key" else "block"
            title += ", $what ${if (block >= 0x4000) d.hex("", 2, 3) + d.hex("", 1, 2) else block}"
            if (d.u8(0) in 0x30..0x37) details += "${d.u8(3)} blocks"
        }
        if (d.size > 1) details += "Data, ${d.size - 1} bytes: ${d.hex(from = 1)}"
        return ApduText(title, details)
    }

    /** `command`: the first byte of what it answers */
    fun response(command: Int, d: ByteArray): ApduText {
        val s = d.u8(0)
        val sector = CODES[command]?.sector == true
        val ok = s == 0x90 || s == 0x00 || s == 0xAF
        val text = when {
            s == 0xAF -> "OK, more to come"
            ok -> "OK"
            else -> (if (sector) SECTOR_STATUS else FILE_STATUS)[s] ?: "Unknown status"
        }
        val details = arrayListOf("Answer to ${CODES[command]?.name ?: "the command"}, begins with its status")
        if (d.size > 1) details += "Data, ${d.size - 1} bytes: ${d.hex(from = 1)}"
        return ApduText("${d.hex("", 0, 1)} $text" + if (d.size > 1) ", ${d.size - 1} bytes" else "", details, !ok)
    }

    private val SECTOR_STATUS = mapOf(
        0x06 to "Authentication failed", 0x07 to "Too many commands", 0x08 to "Wrong MAC", 0x09 to "Wrong block number",
        0x0A to "No such block", 0x0B to "Conditions of use not satisfied", 0x0C to "Wrong length", 0x0F to "General error",
    )
    val FILE_STATUS = mapOf(
        0x0B to "Not available", 0x0C to "No changes", 0x0E to "Out of memory", 0x1C to "Unknown command", 0x1E to "Integrity error", 0x40 to "No such key",
        0x7E to "Wrong length", 0x9D to "Permission denied", 0x9E to "Wrong parameter", 0xA0 to "No such application",
        0xAE to "Authentication failed", 0xBE to "Beyond the end", 0xCA to "Last command not finished", 0xDE to "Exists already",
        0xF0 to "No such file",
    )
}
