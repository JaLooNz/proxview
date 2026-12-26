package proxview.core.apdu

/**
 * The data objects of EMV in short words. The contactless kernels gave some of the same tags other meanings, and so do
 * a few templates. Where the kernel is not known, a tag has the name that is most common for it.
 */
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
        // cardholder, issuer and account
        0x5F36 to "Transaction currency exponent", 0x5F50 to "Issuer web address", 0x5F53 to "Bank account number (IBAN)",
        0x5F54 to "Bank identifier code", 0x5F55 to "Issuer country, two letters", 0x5F56 to "Issuer country, three letters", 0x5F57 to "Account type",
        0x9F0B to "Cardholder name, extended", 0x9F0C to "Issuer identification number, extended", 0x9F24 to "Payment account reference",
        0x9F19 to "Token requestor", 0x9F25 to "Last four digits of the card number", 0x9F20 to "Track 2 discretionary data",
        0x99 to "PIN data of the transaction", 0x9F39 to "How the card was entered",
        // selection
        0x73 to "Directory discretionary data", 0x9D to "Directory file name", 0x9F0A to "Registered selection data",
        // amounts, limits, references
        0x89 to "Authorisation code", 0x9F04 to "Amount, other (binary)", 0x9F05 to "Application discretionary data",
        0x9F14 to "Lower consecutive offline limit", 0x9F23 to "Upper consecutive offline limit", 0x9F18 to "Issuer script identifier",
        0x9F1B to "Floor limit of the terminal", 0x9F3A to "Amount in the reference currency", 0x9F3B to "Application reference currencies",
        0x9F3C to "Transaction reference currency code", 0x9F3D to "Transaction reference currency exponent",
        0x9F43 to "Application reference currency exponents",
        // keys
        0x9F22 to "Certification authority key index, terminal", 0x9F2D to "Card key certificate for the PIN", 0x9F2E to "Card key exponent for the PIN",
        0x9F2F to "Card key remainder for the PIN",
        // biometry
        0x9F30 to "Biometric capabilities of the terminal", 0x9F31 to "Biometric templates of the card", 0x7F60 to "Biometric information template",
        0xBF4A to "Biometric templates, offline", 0xBF4B to "Biometric templates, online", 0xBF4C to "Biometric tries left",
        0xBF4D to "Preferred biometric tries", 0xBF4E to "Biometric verification data",
    )

    /** Inside of a template that gives tags a meaning of its own */
    private val scopes = mapOf(
        0xBF4A to mapOf(0x02 to "Number of templates"),
        0xBF4B to mapOf(0x02 to "Number of templates"),
        0x7F60 to mapOf(0xA1 to "Biometric header"),
        0xA1 to mapOf(
            0x80 to "Version", 0x81 to "Biometric type", 0x82 to "Biometric subtype", 0x83 to "Made at", 0x84 to "Made by", 0x85 to "Valid", 0x86 to "Product",
            0x87 to "Owner of the format", 0x88 to "Type of the format", 0x90 to "Biometric solution", 0x91 to "Parameters of the algorithm",
            0xB1 to "Parameters of the algorithm", 0xA1 to "Header, level 2", 0xA2 to "Header, level 2",
        ),
        0xBF4C to BIOMETRIC_TYPES,
        0xBF4D to BIOMETRIC_TYPES,
        0xBF4E to mapOf(0xDF50 to "Enciphered key seed", 0xDF51 to "Enciphered biometric data", 0xDF52 to "MAC of the biometric data"),
        0xBF60 to (1..15).flatMap { n ->
            listOf("attributes", "offset", "new data", "length of the operator's data", "data of the operator").mapIndexed { i, s -> (0xDF00 or (n shl 4) or i) to "Record $n, $s" }
        }.toMap(),
    )

    /** What a kernel calls a tag that others use as well, or that it alone has */
    private val kernels = mapOf(
        2 to mapOf(
            0x9F54 to "Data storage: operator data of the card", 0x9F5B to "DSDOL", 0x9F5C to "Data storage: operator asked for", 0x9F5D to "Application capabilities",
            0x9F5E to "Data storage: identifier", 0x9F5F to "Data storage: slot availability", 0x9F69 to "UDOL", 0x9F6E to "Third party data",
            0x9F6F to "Data storage: slot management", 0x9F7C to "Merchant custom data", 0x9F7D to "Data storage: summary 1",
            0x9F7F to "Data storage: unpredictable number", 0xDF4B to "Interaction with the cardholder", 0xDF60 to "Data storage: input of the card",
            0xDF61 to "Data storage: digest", 0xDF62 to "Data storage: what to write", 0xDF63 to "Data storage: operator data of the terminal",
            0xDF8101 to "Data storage: summary 2", 0xDF8102 to "Data storage: summary 3", 0xDF8104 to "Offline balance before the cryptogram",
            0xDF8105 to "Offline balance after the cryptogram", 0xDF8106 to "Data needed", 0xDF8107 to "CDOL1 data", 0xDF8108 to "Data storage: cryptogram type",
            0xDF8109 to "Data storage: input of the terminal", 0xDF810A to "Data storage: what to write, reader", 0xDF810B to "Data storage: summary status",
            0xDF810C to "Kernel", 0xDF810D to "Data storage: version of the terminal", 0xDF810E to "Writing after the cryptogram, status",
            0xDF810F to "Writing before the cryptogram, status", 0xDF8110 to "Go on to the first write", 0xDF8111 to "PDOL data", 0xDF8112 to "Tags to read",
            0xDF8114 to "Reference control parameter", 0xDF8115 to "Error indication", 0xDF8116 to "Request to the user interface",
            0xDF8117 to "Card data input capability", 0xDF8118 to "Verification methods over the limit", 0xDF8119 to "Verification methods under the limit",
            0xDF811B to "Kernel configuration", 0xDF811F to "Security capability", 0xDF8120 to "Terminal action code, default",
            0xDF8121 to "Terminal action code, denial", 0xDF8122 to "Terminal action code, online", 0xDF8123 to "Contactless floor limit",
            0xDF8124 to "Contactless limit, not verified on the device", 0xDF8125 to "Contactless limit, verified on the device",
            0xDF8126 to "Cardholder verification limit", 0xDF8127 to "Time-out", 0xDF8128 to "Data storage: status", 0xDF8129 to "Outcome parameters",
            0xDF812D to "Message hold time", 0xDF8130 to "Hold time", 0xDF8131 to "Phone messages", 0xDF8132 to "Relay resistance, shortest grace period",
            0xDF8133 to "Relay resistance, longest grace period", 0xDF8134 to "Relay resistance, time to send the command",
            0xDF8135 to "Relay resistance, time to send the answer", 0xDF8136 to "Relay resistance, accuracy threshold",
            0xDF8137 to "Relay resistance, mismatch threshold", 0xDF8301 to "Relay resistance, random number of the terminal",
            0xDF8302 to "Relay resistance, random number of the card", 0xDF8303 to "Relay resistance, shortest time of the card",
            0xDF8304 to "Relay resistance, longest time of the card", 0xDF8305 to "Relay resistance, time that the card needs to send",
            0xDF8306 to "Relay resistance, measured time", 0xDF8307 to "Relay resistance, count of tries", 0xFF8102 to "Tags to write before the cryptogram",
            0xFF8103 to "Tags to write after the cryptogram", 0xFF8104 to "Data to send", 0xFF8105 to "Data record", 0xFF8106 to "Discretionary data",
        ),
        3 to mapOf(
            0x9F5A to "Application program", 0x9F5B to "Issuer script results", 0x9F69 to "Card authentication data", 0x9F7C to "Customer exclusive data",
            0xD2 to "Directory of the data storage",
        ),
        4 to mapOf(
            0x9F50 to "Application currency, second", 0x9F5A to "Membership product", 0x9F5B to "Membership number", 0x9F67 to "Form factor",
            0x9F6D to "Contactless reader capabilities", 0x9F6E to "Contactless reader capabilities, enhanced", 0x9F70 to "Card interfaces and payments",
            0x9F71 to "Mobile verification results", 0x9F77 to "Application specification version",
        ),
        5 to mapOf(
            0x9F50 to "Cardholder verification status", 0x9F52 to "Terminal compatibility", 0x9F53 to "Terminal interchange profile", 0x9F5F to "Offline balance",
            0x9F60 to "Issuer update parameter", 0x9F6E to "Device information", 0x9F7C to "Partner data", 0xDF72 to "Transit agent", 0xDF73 to "Transit data",
        ),
        6 to mapOf(
            0x9F53 to "Contactless verification results of the card", 0x9F6E to "Form factor", 0x9F71 to "Card processing requirements", 0xD1 to "Offline balance",
            0xDF3A to "Card feature version", 0xDF3B to "Card features", 0xDF3C to "Extended log data", 0xDF3D to "Directory of the data storage",
            0xDF3E to "Card number of the data storage", 0xDF3F to "Data container", 0xDF62 to "Application selection flag", 0xDF70 to "Program",
            0xDF71 to "Value added tax 1", 0xDF72 to "Value added tax 2", 0xBF10 to "Update of the data storage", 0xBF11 to "Data storage to write",
        ),
        7 to mapOf(
            0x9F63 to "Product identification", 0x9F69 to "Card authentication data", 0x9F7C to "Partner data", 0xDF61 to "Features of the application",
        ),
        8 to mapOf(
            0x9E to "Kernel key data", 0xDA to "Encrypted record", 0x9F2B to "Kernel qualifier", 0x9F2C to "Card qualifier",
            0x9F8102 to "Verification decision of the card", 0x9F8103 to "Card key data", 0x9F8104 to "Terminal verification results of the card",
            0x9F8105 to "Enhanced data authentication MAC", 0x9F8106 to "Authenticated application data", 0x9F8107 to "Offset of the issuer data MAC",
            0x9F8108 to "Restart", 0x9F8109 to "Issuer data MAC", 0x9F810A to "Extended data authentication tags", 0x9F810B to "Card public key, elliptic curve",
            0x9F810C to "Relay resistance, time too long", 0x9F810D to "Card capabilities", 0x9F8201 to "Data needed", 0x9F8202 to "Go on to the first write",
            0x9F8203 to "Tags to read", 0x9F8204 to "Error indication", 0x9F8205 to "Request to the user interface 1", 0x9F8206 to "Card data input capability",
            0x9F8207 to "Verification methods over the limit", 0x9F8208 to "Verification methods under the limit", 0x9F8209 to "Kernel configuration",
            0x9F820A to "Security capability", 0x9F820B to "Terminal action code, denial", 0x9F820C to "Terminal action code, online",
            0x9F820D to "Contactless floor limit", 0x9F820E to "Cardholder verification limit", 0x9F820F to "Time-out", 0x9F8210 to "Outcome parameters",
            0x9F8211 to "Message hold time", 0x9F8212 to "Hold time", 0x9F8213 to "Relay resistance, shortest grace period",
            0x9F8214 to "Relay resistance, longest grace period", 0x9F8215 to "Relay resistance, time to send the command",
            0x9F8216 to "Relay resistance, time to send the answer", 0x9F8217 to "Relay resistance, accuracy threshold",
            0x9F8218 to "Relay resistance, mismatch threshold", 0x9F8219 to "Request to the user interface 2", 0x9F821A to "Verification results that the kernel keeps",
            0x9F821B to "Status of writing", 0x9F821C to "Status of reading", 0x9F821D to "Messages on restart", 0x9F821E to "Offset of the issuer data MAC, default",
            0x9F821F to "Discretionary data tags", 0x9F8220 to "CDOL1, default", 0x9F8221 to "Tag mapping", 0xBF8101 to "Data to send", 0xBF8102 to "Data record",
            0xBF8103 to "Discretionary data", 0xBF8104 to "Data envelopes to write",
        ) + (1..10).associate { 0x9F8110 + it to "Data envelope $it" },
    )

    /** Tags that only kernel 8 has: they tell it apart, any scheme can use it */
    val KERNEL_8 = setOf(0x9F2B, 0x9F2C) + (0x9F8102..0x9F810D) + (0x9F8111..0x9F811A)

    fun of(tag: Int, kernel: Int = 0, scope: Int = 0) = scopes[scope]?.get(tag) ?: kernels[kernel]?.get(tag) ?: names[tag] ?: ""
}

private val BIOMETRIC_TYPES = mapOf(0xDF50 to "Face", 0xDF51 to "Finger", 0xDF52 to "Iris", 0xDF53 to "Palm", 0xDF54 to "Voice")
