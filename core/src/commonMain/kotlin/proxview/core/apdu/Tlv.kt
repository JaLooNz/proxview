package proxview.core.apdu

import proxview.core.trace.u8

// BER-TLV of ISO/IEC 7816-4.
/** `offset`: of the value in the data that was read */
class Tlv(val tag: Int, val value: ByteArray, val children: List<Tlv>, val offset: Int) {
    val name get() = TagNames.of(tag)
    val tagHex get() = tag.toString(16).uppercase().let { if (it.length % 2 == 1) "0$it" else it }

    companion object {
        /** Null if `d` is not TLV from the first to the last byte. */
        fun parse(d: ByteArray, depth: Int = 0, base: Int = 0): List<Tlv>? {
            if (d.isEmpty() || depth > 8) return null
            val out = ArrayList<Tlv>()
            var p = 0
            while (p < d.size) {
                if (d.u8(p) == 0) {         // filler between objects
                    p++
                    continue
                }
                var tag = d.u8(p++)
                val constructed = tag and 0x20 != 0
                if (tag and 0x1F == 0x1F) {
                    var n = 0
                    do {
                        if (p >= d.size || n++ == 2) return null
                        tag = tag shl 8 or d.u8(p)
                    } while (d.u8(p++) and 0x80 != 0)
                }
                if (p >= d.size) return null
                var len = d.u8(p++)
                if (len and 0x80 != 0) {
                    val n = len and 0x7F
                    if (n !in 1..2 || p + n > d.size) return null
                    len = 0
                    repeat(n) { len = len shl 8 or d.u8(p++) }
                }
                if (p + len > d.size) return null
                val v = d.copyOfRange(p, p + len)
                p += len
                val children = if (constructed) parse(v, depth + 1, base + p - len) ?: (if (v.isEmpty()) emptyList() else return null) else emptyList()
                out += Tlv(tag, v, children, base + p - len)
            }
            return out.takeIf { it.isNotEmpty() }
        }
    }
}

internal object TagNames {
    private val names = mapOf(
        0x42 to "Issuer identification number", 0x4F to "Application identifier", 0x50 to "Application label",
        0x56 to "Track 1 data", 0x57 to "Track 2 equivalent data", 0x5A to "Card number",
        0x61 to "Application template", 0x62 to "File control parameters", 0x64 to "File management data",
        0x6F to "File control information", 0x70 to "Record", 0x71 to "Issuer script template 1",
        0x72 to "Issuer script template 2", 0x77 to "Response template 2", 0x80 to "Response template 1",
        0x81 to "Amount, authorised (binary)", 0x82 to "Application interchange profile", 0x83 to "Command template",
        0x84 to "Dedicated file name", 0x86 to "Issuer script command", 0x87 to "Application priority",
        0x88 to "Short file identifier", 0x8A to "Authorisation response code", 0x8C to "CDOL1", 0x8D to "CDOL2",
        0x8E to "Cardholder verification methods", 0x8F to "Certification authority key index",
        0x90 to "Issuer public key certificate", 0x92 to "Issuer public key remainder",
        0x93 to "Signed static application data", 0x94 to "Application file locator", 0x95 to "Terminal verification results",
        0x9A to "Transaction date", 0x9B to "Transaction status information", 0x9C to "Transaction type",
        0xA5 to "Proprietary template", 0x5F20 to "Cardholder name", 0x5F24 to "Expiration date",
        0x5F25 to "Effective date", 0x5F28 to "Issuer country code", 0x5F2A to "Transaction currency code",
        0x5F2D to "Language preference", 0x5F30 to "Service code", 0x5F34 to "Card sequence number",
        0x9F02 to "Amount, authorised", 0x9F03 to "Amount, other", 0x9F06 to "Application identifier, terminal",
        0x9F07 to "Application usage control", 0x9F08 to "Application version", 0x9F09 to "Application version, terminal",
        0x9F0D to "Issuer action code, default", 0x9F0E to "Issuer action code, denial",
        0x9F0F to "Issuer action code, online", 0x9F10 to "Issuer application data", 0x9F11 to "Issuer code table index",
        0x9F12 to "Application preferred name", 0x9F17 to "PIN tries left", 0x9F1A to "Terminal country code",
        0x9F1F to "Track 1 discretionary data", 0x9F26 to "Application cryptogram", 0x9F27 to "Cryptogram information data",
        0x9F32 to "Issuer public key exponent", 0x9F33 to "Terminal capabilities", 0x9F34 to "Verification method results",
        0x9F35 to "Terminal type", 0x9F36 to "Transaction counter", 0x9F37 to "Unpredictable number", 0x9F38 to "PDOL",
        0x9F42 to "Application currency code", 0x9F44 to "Application currency exponent",
        0x9F46 to "Card public key certificate", 0x9F47 to "Card public key exponent", 0x9F48 to "Card public key remainder",
        0x9F49 to "DDOL", 0x9F4A to "Static data authentication tags", 0x9F4B to "Signed dynamic application data",
        0x9F4C to "Card dynamic number", 0x9F4D to "Log entry", 0x9F4E to "Merchant name and location",
        0x9F5D to "Available offline spending amount", 0x9F66 to "Terminal transaction qualifiers",
        0x9F6B to "Track 2 data", 0x9F6C to "Card transaction qualifiers", 0x9F6E to "Form factor indicator",
        0xBF0C to "Issuer discretionary data",
        0x54 to "Offset", 0x53 to "Data", 0x5C to "Tag list", 0x7C to "Dynamic authentication data", 0x7F21 to "Certificate",
        0x7F49 to "Public key", 0x5F37 to "Signature of the certificate", 0x5F49 to "Public key for the key agreement", 0xA6 to "Key agreement template",
        0x91 to "Issuer authentication data", 0x98 to "Transaction certificate hash",
        0x97 to "TDOL", 0x9F01 to "Acquirer identifier", 0x9F13 to "Last online transaction counter", 0x9F15 to "Merchant category code",
        0x9F16 to "Merchant identifier", 0x9F1C to "Terminal identification", 0x9F1D to "Terminal risk management data",
        0x9F1E to "Serial number of the terminal", 0x9F21 to "Transaction time", 0x9F29 to "Extended selection", 0x9F2A to "Kernel identifier",
        0x9F40 to "Additional terminal capabilities", 0x9F41 to "Transaction sequence counter",
        0x9F45 to "Data authentication code", 0x9F4F to "Log format", 0x9F50 to "Offline accumulator balance", 0x9F51 to "DRDOL",
        0x9F53 to "Transaction category code", 0x9F60 to "CVC3, track 1", 0x9F61 to "CVC3, track 2", 0x9F69 to "UDOL, or card authentication data",
        0x9F6A to "Unpredictable number, numeric", 0x9F70 to "Protected data envelope 1", 0x9F71 to "Protected data envelope 2",
        0x9F72 to "Protected data envelope 3", 0x9F73 to "Protected data envelope 4", 0x9F74 to "Protected data envelope 5",
        0x9F75 to "Unprotected data envelope 1", 0x9F76 to "Unprotected data envelope 2", 0x9F77 to "Unprotected data envelope 3",
        0x9F78 to "Unprotected data envelope 4", 0x9F79 to "Unprotected data envelope 5", 0xBF60 to "Update of the data storage",
    )

    fun of(tag: Int) = names[tag] ?: ""
}
