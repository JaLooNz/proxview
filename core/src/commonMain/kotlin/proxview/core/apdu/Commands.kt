package proxview.core.apdu

import proxview.core.trace.hex
import proxview.core.trace.u8

/**
 * The header of a command in words: ISO/IEC 7816-4, -8 and -9, the commands and secure channels of GlobalPlatform, and
 * EMV with the ones of its contactless kernels. Commands of the same INS are told apart by the class, P1 and P2, and the
 * data. `body`: the data field. `kernel`: the contactless kernel of EMV that sends it, 0 if it is not known.
 */
internal class Command(val d: ByteArray, val body: ByteArray, private val kernel: Int = 0) {
    private val cla = d.u8(0)
    private val ins = d.u8(1)
    private val p1 = if (d.size > 2) d.u8(2) else 0
    private val p2 = if (d.size > 3) d.u8(3) else 0
    private val p12 = p1 shl 8 or p2

    /** Not of ISO/IEC 7816-4: EMV, GlobalPlatform */
    private val own = cla and 0x80 != 0 && cla != 0xFF
    private val native = cla == 0x90

    /** Secure messaging with the data objects of ISO/IEC 7816-4 */
    val objects = when {
        cla and 0xE0 == 0 -> cla and 0x08 != 0
        cla and 0xC0 == 0x40 -> cla and 0x20 != 0
        cla and 0xE0 == 0x80 -> cla and 0x08 != 0 && !emvScript()
        else -> false
    }

    /** The data field is encrypted or has a MAC at its end */
    val secure = objects || own && !native && (if (cla and 0x40 == 0) cla and 0x0C != 0 else cla and 0x20 != 0)

    private fun emvScript() = ins in setOf(0x16, 0x18, 0x1E, 0x24)

    /** What the parts of the data are, where it has no tags. Null for none */
    var name = ""
        private set
    private var more = ""
    private val lines = ArrayList<String>()

    /** Of READ RECORD, 0 for others and for the current ones */
    val file get() = if (name == "READ RECORD" && p2 and 7 == 4) p2 ushr 3 else 0
    val record get() = if (file == 0) 0 else p1

    val title get() = name + more
    val details: List<String> get() = lines

    init {
        read()
    }

    private fun is1(bit: Int) = p1 and bit != 0
    private fun hx(v: Int) = byteArrayOf(v.toByte()).hex()
    private fun one(text: String) { lines += "P1 ${hx(p1)}: $text" }
    private fun two(text: String) { lines += "P2 ${hx(p2)}: $text" }
    private fun both(text: String) { lines += "P1 P2 ${hx(p1)} ${hx(p2)}: $text" }
    private fun none() { if (p12 != 0) both("not of the standard, 00 00 is expected") }
    private fun none1() { if (p1 != 0) one("not of the standard, 00 is expected") }
    private fun none2() { if (p2 != 0) two("not of the standard, 00 is expected") }

    private fun read() {
        if (native) {
            name = Native.fileCommand(ins)?.let { "$it (native ${hx(ins)})" } ?: "Native command ${hx(ins)}"
            return
        }
        cla()
        if (own && proprietary()) return
        name = NAMES[ins] ?: "Command ${hx(ins)}"
        if (d.size >= 4) standard()
    }

    private fun cla() {
        val what = ArrayList<String>()
        var channel = 0
        when {
            cla == 0xFF -> what += "for the reader, not the card"
            cla and 0xE0 == 0x20 -> what += "reserved"
            cla and 0x40 == 0 -> {
                channel = cla and 3
                when (cla ushr 2 and 3) {
                    1 -> what += if (own) "secure messaging, MAC at the end of the data" else "secure messaging, not of the standard"
                    2 -> what += "secure messaging, header without a MAC"
                    3 -> what += "secure messaging, header in the MAC"
                }
                if (cla and 0x10 != 0) what += "chained, more follows"
            }
            else -> {
                channel = 4 + (cla and 15)
                if (cla and 0x20 != 0) what += "secure messaging"
                if (!own && cla and 0x10 != 0) what += "chained, more follows"
            }
        }
        if (channel != 0) what.add(0, "logical channel $channel")
        if (what.isNotEmpty()) lines += "Class ${hx(cla)}: ${what.joinToString(", ")}"
    }

    // ---------------------------------------------------------------- EMV and GlobalPlatform

    /** False if it is a command of ISO/IEC 7816-4 in another class. */
    private fun proprietary(): Boolean {
        val whole = d.size >= 4
        when (ins) {
            0xA8, 0xE0 -> {
                // kernel 3 has another INS for it
                val extended = Tlv.parse(body)?.any { it.tag == 0xBF60 } == true
                if (ins == 0xE0 && !extended && !(kernel == 3 && begins83())) return false
                name = if (extended || ins == 0xE0) "EXTENDED GET PROCESSING OPTIONS" else "GET PROCESSING OPTIONS"
                if (extended) lines += "With an update of the data storage"
                none()
            }
            0xAE -> {
                name = "GENERATE AC"
                if (whole) {
                    val type = listOf("AAC", "TC", "ARQC", "reserved")[p1 ushr 6]
                    val sign = when (p1 and 0x18) {
                        0x10 -> "CDA"
                        0x08 -> "XDA"
                        0x18 -> "reserved signature"
                        else -> ""
                    }
                    more = " $type" + if (sign.isEmpty()) "" else ", $sign"
                    one(listOf("AAC, declined", "TC, approved offline", "ARQC, to be approved online", "reserved")[p1 ushr 6] + if (sign.isEmpty()) ", no signature" else ", with a $sign signature".replace("a reserved signature signature", "a reserved signature"))
                    // kernel 8 writes its data storage afterwards
                    if (kernel == 8 && p2 == 0x80) two("more commands follow") else none2()
                }
            }
            0x2A -> if (p12 == 0x8E80) {
                name = "COMPUTE CRYPTOGRAPHIC CHECKSUM"
                both("dynamic CVC3 of the magnetic stripe mode, EMV kernel 2")
            } else {
                // the certificate of the other side, SCP11
                name = "PERFORM SECURITY OPERATION"
                more = " certificate, SCP11"
                one("key version ${p1 and 0x7F}" + if (is1(0x80)) ", more commands follow" else ", last command")
                two("key ${p2 and 0x7F}" + if (p2 and 0x80 != 0) ", more certificates follow" else ", last certificate")
            }
            0xEA -> {
                name = "EXCHANGE RELAY RESISTANCE DATA"
                if (body.size == 4 && !secure) lines += "Random number of the terminal: ${body.hex()}"
                none()
            }
            0xD0 -> if (kernel == 6 || kernel != 2 && begins83() && Tlv.parse(body)?.any { it.tag == 0xBF10 } == true) {
                name = "DATA GET PROCESSING OPTIONS"
                lines += "With an update of the data storage, EMV kernel 6"
                if (whole) one("the update stays after " + commits())
                none2()
            } else {
                name = "RECOVER AC"
                lines += "Of a transaction that was torn, EMV kernel 2"
                none()
            }
            0xD1 -> {
                if (kernel != 6) return false
                name = "RESUME GET PROCESSING OPTIONS"
                lines += "Of a transaction that was torn, EMV kernel 6"
                if (whole) one((if (is1(0x80)) "after DATA GET PROCESSING OPTIONS, the update stays after " + commits() else "after GET PROCESSING OPTIONS"))
                none2()
            }
            0x32, 0x34 -> {
                name = if (ins == 0x32) "READ DATA" else "WRITE DATA"
                lines += "Data storage of EMV kernel 8" + if (ins == 0x32) "" else ", encrypted"
                if (ins == 0x32) {
                    // the tag alone, in plain
                    tagList(body)?.singleOrNull()?.let { t ->
                        more = " " + body.hex("") + TagNames.of(t, 8).let { if (it.isEmpty()) "" else " ($it)" }
                    }
                    none()
                } else {
                    none1()
                    if (whole) two(if (p2 and 0x80 != 0) "more commands follow" else "last command")
                }
            }
            0x16 -> script("CARD BLOCK")
            0x18 -> script("APPLICATION UNBLOCK")
            0x1E -> script("APPLICATION BLOCK")
            0x24 -> {
                name = "PIN CHANGE/UNBLOCK"
                none1()
                more = if (p2 == 0) " unblock" else if (p2 == 3) " unblock biometry" else " change"
                two(
                    when (p2) {
                        0 -> "unblock the PIN"
                        1 -> "change the PIN, enciphered with the present one"
                        2 -> "change the PIN, enciphered without the present one"
                        3 -> "unblock a biometric type"
                        else -> "of the payment system"
                    },
                )
            }
            0x50 -> {
                name = "INITIALIZE UPDATE"
                one(if (p1 == 0) "any key version" else "key version $p1")
                two(if (p2 == 0) "first key of the set" else "key $p2, or the protocol for SCP04")
                if (body.size == 8 && !secure) lines += "Random number of the host: ${body.hex()}"
            }
            0x82 -> if (body.isNotEmpty() && body.u8(0) == 0xA6) {
                name = "MUTUAL AUTHENTICATE"
                more = " SCP11"
                one("key version ${p1 and 0x7F}")
                two("key ${p2 and 0x7F}")
            } else {
                name = "EXTERNAL AUTHENTICATE"
                val level = level(p1)
                if (whole) {
                    more = " $level"
                    one("security from here on: $level")
                    none2()
                }
            }
            0x88 -> {
                name = "INTERNAL AUTHENTICATE"
                more = " SCP11"
                one("key version ${p1 and 0x7F}")
                two("key ${p2 and 0x7F}")
            }
            0x7A -> {
                name = "BEGIN R-MAC SESSION"
                one(if (p1 and 0x30 == 0x30) "answers with R-MAC and encryption" else if (is1(0x10)) "answers with R-MAC" else "no change of the answers")
            }
            0x78 -> {
                name = "END R-MAC SESSION"
                two(if (p2 == 3) "end it and return the R-MAC" else if (p2 == 1) "return the R-MAC, it goes on" else "reserved")
            }
            0xD8 -> {
                name = "PUT KEY"
                val kvn = p1 and 0x7F
                if (whole) more = if (kvn == 0) " new" else " version $kvn"
                one((if (kvn == 0) "new keys" else "instead of key version $kvn") + if (is1(0x80)) ", more commands follow" else "")
                two((if (p2 and 0x80 != 0) "several keys from number " else "key ") + (p2 and 0x7F))
                if (body.isNotEmpty() && !secure) lines += "New key version ${body.u8(0)}"
            }
            0xE2 -> {
                name = "STORE DATA"
                if (whole) more = " block $p2" + if (is1(0x80)) ", last" else ""
                one(
                    listOf(
                        if (is1(0x80)) "last block" else "more blocks follow",
                        listOf("no word on encryption", "encrypted by the application's rules", "reserved encryption", "encrypted")[p1 ushr 5 and 3],
                        listOf("no word on the format", "data groupings (DGI)", "BER-TLV", "reserved format")[p1 ushr 3 and 3],
                    ).joinToString(", ") + if (is1(1)) ", may answer with data" else "",
                )
                two("block $p2")
                if (p1 and 0x18 == 8 && !secure) groupings()
            }
            0xE4 -> {
                name = "DELETE"
                Tlv.parse(body)?.firstOrNull { it.tag == 0x4F }?.let { more = " ${it.value.hex("")}" }
                one(if (is1(0x80)) "more commands follow" else "last or only command")
                two(if (p2 and 0x80 != 0) "with all that belongs to it" else "the object alone")
            }
            0xE6 -> install()
            0xE8 -> {
                name = "LOAD"
                if (whole) more = " block $p2" + if (is1(0x80)) ", last" else ""
                one(if (is1(0x80)) "last block" else "more blocks follow")
                two("block $p2")
            }
            0xF0 -> {
                name = "SET STATUS"
                val (who, states) = when (p1 ushr 5) {
                    4 -> "card or issuer security domain" to CARD_STATES
                    2 -> "application or security domain" to APP_STATES
                    3 -> "security domain with its applications" to APP_STATES
                    else -> "reserved" to emptyMap()
                }
                val state = states[p2] ?: if (p1 ushr 5 != 4 && p2 and 0x80 != 0) "LOCKED" else hx(p2)
                if (whole) more = " $state"
                one(who)
                two(state)
                if (body.isNotEmpty() && !secure) lines += "Application identifier: ${body.hex("")}"
            }
            0xF2 -> {
                name = "GET STATUS"
                val who = listOf(0x80 to "issuer security domain", 0x40 to "applications", 0x20 to "load files", 0x10 to "load files with modules")
                    .filter { is1(it.first) }.joinToString(", ") { it.second }.ifEmpty { "reserved" }
                if (whole) more = " $who"
                one(who)
                two((if (p2 and 1 != 0) "next" else "first or all") + if (p2 and 2 != 0) ", as TLV" else ", old format")
            }
            0xCA, 0xCB -> {
                name = "GET DATA"
                if (whole) tag(card = true)
            }
            0xDA -> {
                name = "PUT DATA"
                if (whole) tag(card = true)
            }
            else -> return false
        }
        return true
    }

    /** The template of the values for a PDOL */
    private fun begins83() = Tlv.parse(body)?.first()?.tag == 0x83

    /** Kernel 6: what the card may decide for the data storage to be written */
    private fun commits() = listOf(0x08 to "the loyalty program", 0x04 to "a TC", 0x02 to "an ARQC", 0x01 to "an AAC")
        .filter { is1(it.first) }.joinToString(", ") { it.second }.ifEmpty { "nothing" }

    private fun script(n: String) {
        name = n
        none()
    }

    private fun level(p: Int) = listOf(1 to "C-MAC", 2 to "C-DECRYPTION", 0x10 to "R-MAC", 0x20 to "R-ENCRYPTION")
        .filter { p and it.first != 0 }.joinToString(", ") { it.second }.ifEmpty { "no secure messaging" }

    private fun install() {
        name = "INSTALL"
        val what = listOf(
            0x02 to "for load", 0x04 to "for install", 0x08 to "for make selectable", 0x10 to "for extradition",
            0x20 to "for personalization", 0x40 to "for registry update",
        ).filter { is1(it.first) }.joinToString(" and ") { it.second }.ifEmpty { "reserved" }
        more = " $what"
        one(what + if (is1(0x80)) ", more commands follow" else "")
        two(if (p2 == 0) "no word on a combined process" else if (p2 == 1) "a combined load, install and make selectable begins" else if (p2 == 3) "it ends" else "reserved")
        if (secure) return
        val fields = when (p1 and 0x7E) {
            0x02 -> listOf("Load file", "Security domain", "Hash of the load file", "Parameters", "Token")
            0x04, 0x08, 0x0C -> listOf("Load file", "Module", "Application", "Privileges", "Parameters", "Token")
            0x10 -> listOf("Security domain", "", "Application or load file", "", "Parameters", "Token")
            0x20 -> listOf("", "", "Application", "", "", "")
            0x40 -> listOf("Security domain", "", "Application", "Privileges", "Parameters", "Token")
            else -> return
        }
        // each with its length in front
        val out = ArrayList<String>()
        var p = 0
        for (f in fields) {
            if (p >= body.size) return
            val n = body.u8(p++)
            if (p + n > body.size) return
            if (n > 0) out += "${f.ifEmpty { "Reserved" }}: ${body.hex("", p, p + n)}"
            p += n
        }
        if (p == body.size) lines += out
    }

    /** DGI, length, data */
    private fun groupings() {
        val out = ArrayList<String>()
        var p = 0
        while (p + 3 <= body.size) {
            val id = body.hex("", p, p + 2)
            var n = body.u8(p + 2)
            p += 3
            if (n == 0xFF) {
                if (p + 2 > body.size) return
                n = body.u8(p) shl 8 or body.u8(p + 1)
                p += 2
            }
            if (p + n > body.size) return
            out += "Data grouping $id, $n bytes"
            p += n
        }
        if (p == body.size) lines += out
    }

    // ---------------------------------------------------------------- ISO/IEC 7816

    private fun standard() {
        when (ins) {
            0xA4 -> {
                one(selection())
                two(occurrence())
                if (body.isEmpty() || secure) return
                // the application is added by the decoder, it knows names
                if (p1 != 4) more = " " + body.hex("")
            }
            0x04, 0x44, 0xE4, 0xE6, 0xE8 -> if (p12 != 0) {
                one(selection())
                two(occurrence())
            }
            0xE0 -> {
                one(if (p1 == 0) "the kind of file is in the data" else "file descriptor ${hx(p1)}")
                two(if (p2 ushr 3 == 0) "no short identifier" else "short identifier ${p2 ushr 3}")
            }
            0xB0, 0xD0, 0xD6, 0x0E, 0xA0 -> {
                if (is1(0x80)) {
                    more = " file ${p1 and 0x1F}, offset $p2"
                    one("short file identifier ${p1 and 0x1F}")
                    two("offset $p2")
                } else {
                    more = " offset $p12"
                    both("offset $p12 in the current file")
                }
            }
            0xB1, 0xD1, 0xD7, 0x0F, 0xA1 -> {
                file()
                // 54: offset data object
                Tlv.parse(body)?.firstOrNull { it.tag == 0x54 }?.let { t ->
                    val at = t.value.fold(0L) { a, b -> a shl 8 or (b.toLong() and 0xFF) }
                    more += ", offset $at"
                    lines += "Offset $at"
                }
            }
            0xB2, 0xB3, 0xD2, 0xDC, 0xDD, 0xE2, 0x0C, 0x0D, 0xA2, 0x06, 0x08 -> record()
            0xCA, 0xDA, 0xCC, 0xD8, 0xDE -> tag(card = false)
            0xCB, 0xDB, 0xCD, 0xD9, 0xDF, 0xEE, 0xA5 -> file()
            0x20, 0x21, 0x24, 0x25, 0x26, 0x28, 0x2C, 0x2D -> password()
            0x22, 0x23 -> environment()
            0x2A, 0x2B -> operation()
            0x82, 0x84, 0x86, 0x87, 0x88 -> {
                // the data say more, a chip of a passport and EMV have 00 00 here
                if (ins == 0x82 && d.size > 5 + body.size) name = "MUTUAL AUTHENTICATE"
                if (p1 != 0) one("algorithm ${hx(p1)}")
                if (ins == 0x84) none2() else if (p2 != 0) two(reference())
            }
            0x46, 0x47 -> {
                val old = is1(1)
                more = if (old) " read the public key" else " new pair"
                one(if (old) "return the public key that is there" else "make a new pair")
                if (p2 != 0) two(reference())
            }
            0x70 -> channel()
            0xC0, 0xC2, 0xC3, 0xFE -> none()
            else -> if (p12 != 0) both("not decoded")
        }
    }

    private fun selection() = when (p1) {
        0 -> if (body.isEmpty()) "main file" else "file by its identifier"
        1 -> "directory below the current one"
        2 -> "file in the current directory"
        3 -> "directory above the current one"
        4 -> "application by its name (AID)"
        8 -> "path from the main file"
        9 -> "path from the current directory"
        else -> "reserved"
    }

    private fun occurrence() = if (p2 and 0xF0 != 0) "reserved" else
        listOf("first or only one", "last one", "next one", "previous one")[p2 and 3] + ", " +
            listOf("return control information (FCI)", "return control parameters (FCP)", "return management data (FMD)", "return nothing")[p2 ushr 2 and 3]

    /** Odd INS: a file */
    private fun file() {
        val what = when {
            p12 == 0 -> "current file"
            p12 == 0x3FFF -> "current directory"
            p12 < 31 -> "file $p12"
            else -> "file ${d.hex("", 2, 4)}"
        }
        more = " $what"
        both(if (p12 in 1..30) "short file identifier $p12" else what)
        // 5C: the wanted objects
        Tlv.parse(body)?.firstOrNull { it.tag == 0x5C && it.value.isNotEmpty() }?.let { more += ", ${it.value.hex("")}" }
    }

    private fun record() {
        val sfi = p2 ushr 3
        val file = if (sfi == 0) "" else if (sfi == 31) ", several files" else ", file $sfi"
        val op = p2 and 7
        if (ins == 0xE2) {
            more = file.removePrefix(",")
            none1()
            two(if (sfi == 0) "current file" else "short file identifier $sfi")
            return
        }
        val byId = listOf("first", "last", "next", "previous")
        val current = if (p1 == 0) "current record" else "record $p1"
        val byIdName = if (p1 == 0) "record" else "record with identifier ${hx(p1)}"
        val what: String
        when (ins) {
            0x0C, 0x0D -> what = if (op == 4) current else if (op == 5) "from $current to the last" else "reserved"
            0xDD -> what = current + ", " + when (op) {
                4 -> "replace"
                5 -> "logical AND"
                6 -> "logical OR"
                7 -> "logical XOR"
                else -> "reserved"
            }
            0xA2 -> what = when (op) {
                in 0..3 -> "${byId[op]} $byIdName"
                4 -> "forward from $current"
                5 -> "backward from $current"
                6 -> "enhanced search from $current"
                else -> "proprietary search"
            }
            else -> what = when (op) {
                in 0..3 -> "${byId[op]} $byIdName"
                4 -> current
                5 -> "from $current to the last"
                6 -> "from the last to $current"
                else -> "reserved"
            }
        }
        more = (if (op == 4 && ins != 0xDD && ins != 0xA2 && p1 != 0) " $p1" else " $what") + file
        one(if (op < 4) (if (p1 == 0) "any identifier" else "record identifier ${hx(p1)}") else current)
        two((if (sfi == 0) "current file" else "short file identifier $sfi") + ", " + if (op == 4 && ins != 0xDD && ins != 0xA2) "P1 is the record number" else what)
    }

    /** Even INS: the tag of the object */
    private fun tag(card: Boolean) {
        val label = (if (card || p12 in setOf(0x9F7F)) OBJECTS[p12] else null) ?: TagNames.of(p12, kernel)
        more = " " + d.hex("", 2, 4) + if (label.isEmpty()) "" else " ($label)"
        both(
            when {
                label.isNotEmpty() -> label
                p12 in 0x0040..0x00FF -> "data object ${hx(p2)}"
                p12 in 0x0100..0x01FF -> "proprietary"
                p12 in 0x0200..0x02FF -> "SIMPLE-TLV object ${hx(p2)}"
                p12 >= 0x4000 -> "data object ${d.hex("", 2, 4)}"
                p12 == 0 -> "whole file, or what the card has to say"
                else -> "reserved"
            },
        )
    }

    private fun reference(): String = when {
        p2 == 0 -> "no word on the key or password"
        p2 and 0x60 != 0 -> "reserved"
        else -> (if (p2 and 0x80 != 0) "of the application" else "of the card") + ", number ${p2 and 0x1F}"
    }

    private fun password() {
        val emv = if (ins != 0x20) null else when (p2) {
            0x80 -> "plaintext PIN"
            0x88 -> "enciphered PIN, RSA"
            0x89 -> "enciphered biometry, RSA"
            0x8A -> "enciphered PIN, ECC"
            0x8B -> "enciphered biometry, ECC"
            else -> null
        }
        val text = when (ins) {
            0x20, 0x21 -> if (p1 == 0xFF) "log out" else if (p1 == 0) "" else "reserved"
            0x24, 0x25 -> if (p1 == 0) "the present one, then the new one" else if (p1 == 1) "the new one alone" else "reserved"
            0x26 -> if (p1 == 0) "with the password" else if (p1 == 1) "without data" else if (p1 and 0xE0 == 0x80) "password ${p1 and 0x1F} instead" else "reserved"
            0x28 -> if (p1 == 0) "with the password" else if (p1 == 1) "without data" else "reserved"
            else -> listOf("resetting code, then the new one", "resetting code alone", "the new one alone", "without data").getOrNull(p1) ?: "reserved"
        }
        if (text.isNotEmpty()) one(text)
        more = if (p2 == 0) "" else " " + (emv ?: "number ${p2 and 0x1F}")
        if (body.isEmpty() && ins == 0x20 && p1 == 0) lines += "Without data: asks how many tries are left"
        two(reference() + if (emv == null) "" else ". In EMV: $emv")
    }

    private fun environment() {
        when (p1) {
            0xF2, 0xF3, 0xF4 -> {
                val what = listOf("store", "restore", "erase")[p1 - 0xF2]
                more = " $what $p2"
                one(what)
                two("environment $p2")
            }
            else -> {
                val template = mapOf(
                    0xA4 to "authentication", 0xA6 to "key agreement", 0xAA to "hash code", 0xB4 to "cryptographic checksum",
                    0xB6 to "digital signature", 0xB8 to "confidentiality",
                )[p2] ?: "reserved"
                if (p1 and 15 != 1) {
                    one("reserved")
                } else {
                    more = " set $template"
                    val use = listOf(
                        0x10 to "secure messaging in commands", 0x20 to "secure messaging in answers",
                        0x40 to "signing, deciphering, internal authentication, key agreement", 0x80 to "verifying, enciphering, external authentication, key agreement",
                    ).filter { is1(it.first) }.joinToString("; ") { it.second }
                    one("set" + if (use.isEmpty()) "" else " for $use")
                }
                two("template for $template")
            }
        }
    }

    private fun operation() {
        val what = when {
            p1 == 0x9E && p2 in setOf(0x9A, 0xAC, 0xBC) -> "compute digital signature"
            p1 == 0x8E && p2 == 0x80 -> "compute cryptographic checksum"
            p1 == 0x90 && p2 in setOf(0x80, 0xA0) -> "hash"
            p1 == 0x00 && p2 == 0xA2 -> "verify cryptographic checksum"
            p1 == 0x00 && p2 == 0xA8 -> "verify digital signature"
            p1 == 0x00 && p2 in setOf(0x92, 0xAE, 0xBE) -> "verify certificate"
            p1 == 0x80 && p2 in CIPHERS -> "decipher"
            p1 in CIPHERS && p2 == 0x80 -> "encipher"
            else -> ""
        }
        if (what.isNotEmpty()) more = " $what"
        one("answer: " + (OPERANDS[p1] ?: "object ${hx(p1)}"))
        two("data: " + (OPERANDS[p2] ?: "object ${hx(p2)}"))
    }

    private fun channel() {
        when (p1) {
            0 -> {
                more = if (p2 == 0) " open" else " open $p2"
                both(if (p2 == 0) "open the next free one" else "open channel $p2")
            }
            0x80 -> {
                more = if (p2 == 0) " close" else " close $p2"
                both(if (p2 == 0) "close the one of the class" else "close channel $p2")
            }
            else -> both("reserved")
        }
    }

    companion object {
        private val CIPHERS = setOf(0x82, 0x84, 0x86)
        private val OPERANDS = mapOf(
            0x00 to "none", 0x80 to "plain value", 0x82 to "cryptogram of BER-TLV", 0x84 to "cryptogram", 0x86 to "padding indicator and cryptogram",
            0x8E to "cryptographic checksum", 0x90 to "hash code", 0x92 to "certificate", 0x9A to "data to be signed", 0x9E to "digital signature",
            0xA0 to "template for a hash code", 0xA2 to "template to verify a checksum", 0xA8 to "template to verify a signature",
            0xAC to "template to be signed", 0xAE to "certificate, signature with recovery", 0xBC to "template to be signed", 0xBE to "certificate, plain parts",
        )
        private val CARD_STATES = mapOf(0x01 to "OP_READY", 0x07 to "INITIALIZED", 0x0F to "SECURED", 0x7F to "CARD_LOCKED", 0xFF to "TERMINATED")
        private val APP_STATES = mapOf(0x03 to "INSTALLED", 0x07 to "SELECTABLE", 0x0F to "PERSONALIZED")

        /** GET DATA and PUT DATA of EMV and GlobalPlatform, where a tag has another meaning elsewhere or is not in records */
        private val OBJECTS = mapOf(
            0x0045 to "Card image number", 0x0066 to "Card data", 0x0067 to "Card capabilities", 0x00C1 to "Sequence counter of a key version",
            0x00C2 to "Confirmation counter", 0x00CF to "Key diversification data", 0x00E0 to "Key information", 0x2F00 to "List of applications",
            0x9F7F to "Production life cycle data", 0xBF21 to "Certificate store", 0xFF21 to "Card resources",
            0xFF33 to "Supported CA identifiers for the card", 0xFF34 to "Supported CA identifiers for the host",
        )

        /** ISO/IEC 7816-4, -7, -8, -9 and -13 */
        private val NAMES = mapOf(
            0x04 to "DEACTIVATE FILE", 0x06 to "DEACTIVATE RECORD", 0x08 to "ACTIVATE RECORD", 0x0C to "ERASE RECORD", 0x0D to "ERASE RECORD",
            0x0E to "ERASE BINARY", 0x0F to "ERASE BINARY", 0x10 to "PERFORM SCQL OPERATION", 0x12 to "PERFORM TRANSACTION OPERATION",
            0x14 to "PERFORM USER OPERATION", 0x20 to "VERIFY", 0x21 to "VERIFY", 0x22 to "MANAGE SECURITY ENVIRONMENT",
            0x24 to "CHANGE REFERENCE DATA", 0x25 to "CHANGE REFERENCE DATA", 0x26 to "DISABLE VERIFICATION REQUIREMENT",
            0x28 to "ENABLE VERIFICATION REQUIREMENT", 0x2A to "PERFORM SECURITY OPERATION", 0x2B to "PERFORM SECURITY OPERATION",
            0x2C to "RESET RETRY COUNTER", 0x2D to "RESET RETRY COUNTER", 0x2E to "PERFORM BIOMETRIC OPERATION",
            0x2F to "PERFORM BIOMETRIC OPERATION", 0x33 to "COMPARE", 0x34 to "GET ATTRIBUTE", 0x35 to "GET ATTRIBUTE",
            0x40 to "APPLICATION MANAGEMENT REQUEST", 0x41 to "APPLICATION MANAGEMENT REQUEST", 0x44 to "ACTIVATE FILE",
            0x46 to "GENERATE ASYMMETRIC KEY PAIR", 0x47 to "GENERATE ASYMMETRIC KEY PAIR", 0x70 to "MANAGE CHANNEL",
            0x82 to "EXTERNAL AUTHENTICATE", 0x84 to "GET CHALLENGE", 0x86 to "GENERAL AUTHENTICATE", 0x87 to "GENERAL AUTHENTICATE",
            0x88 to "INTERNAL AUTHENTICATE", 0xA0 to "SEARCH BINARY", 0xA1 to "SEARCH BINARY", 0xA2 to "SEARCH RECORD", 0xA4 to "SELECT",
            0xA5 to "SELECT DATA", 0xB0 to "READ BINARY", 0xB1 to "READ BINARY", 0xB2 to "READ RECORD", 0xB3 to "READ RECORD",
            0xC0 to "GET RESPONSE", 0xC2 to "ENVELOPE", 0xC3 to "ENVELOPE", 0xCA to "GET DATA", 0xCB to "GET DATA", 0xCC to "GET NEXT DATA",
            0xCD to "GET NEXT DATA", 0xD0 to "WRITE BINARY", 0xD1 to "WRITE BINARY", 0xD2 to "WRITE RECORD", 0xD6 to "UPDATE BINARY",
            0xD7 to "UPDATE BINARY", 0xD8 to "PUT NEXT DATA", 0xD9 to "PUT NEXT DATA", 0xDA to "PUT DATA", 0xDB to "PUT DATA",
            0xDC to "UPDATE RECORD", 0xDD to "UPDATE RECORD", 0xDE to "UPDATE DATA", 0xDF to "UPDATE DATA", 0xE0 to "CREATE FILE",
            0xE2 to "APPEND RECORD", 0xE4 to "DELETE FILE", 0xE6 to "TERMINATE DF", 0xE8 to "TERMINATE EF", 0xEA to "LOAD APPLICATION",
            0xEB to "LOAD APPLICATION", 0xEC to "REMOVE APPLICATION", 0xED to "REMOVE APPLICATION", 0xEE to "DELETE DATA",
            0xFE to "TERMINATE CARD USAGE",
        )
    }
}
