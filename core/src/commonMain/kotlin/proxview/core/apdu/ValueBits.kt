package proxview.core.apdu

/** For each byte what its bits mean. A key over FF is a field of several bits: the mask, then the value */
private typealias Bytes = List<List<Pair<Int, String>>>

/** The bits of the values: those of all EMV, and of the contactless kernels where they have others. */
internal object ValueBits {
    fun of(tag: Int, kernel: Int): Bytes? {
        val t = if (tag in ACTION_CODES || kernel == 2 && tag in ACTION_CODES_2 || kernel == 8 && tag in ACTION_CODES_8) 0x95 else tag
        return OF_KERNEL[kernel]?.get(t) ?: ALL[t]
    }

    private val NONE = emptyList<Pair<Int, String>>()

    /** They have the bits of the terminal verification results */
    private val ACTION_CODES = setOf(0x9F0D, 0x9F0E, 0x9F0F)
    private val ACTION_CODES_2 = setOf(0xDF8120, 0xDF8121, 0xDF8122)
    private val ACTION_CODES_8 = setOf(0x9F8104, 0x9F820B, 0x9F820C, 0x9F821A)

    // ---------------------------------------------------------------- terminal verification results

    private val RESULTS: Bytes = listOf(
        listOf(
            0x80 to "No offline data authentication", 0x40 to "Static data authentication failed", 0x20 to "Card data missing",
            0x10 to "Card is on the exception list", 0x08 to "Dynamic data authentication failed", 0x04 to "Combined data authentication failed",
            0x02 to "Static data authentication chosen", 0x01 to "Extended data authentication chosen",
        ),
        listOf(
            0x80 to "Card and terminal have other versions", 0x40 to "Application expired", 0x20 to "Application not yet effective",
            0x10 to "Service not allowed", 0x08 to "New card",
            0x02 to "Biometric verification successful", 0x01 to "Biometric template not supported",
        ),
        listOf(
            0x80 to "Cardholder verification not successful", 0x40 to "Unknown verification method", 0x20 to "Too many PIN tries",
            0x10 to "PIN pad missing or broken", 0x08 to "PIN not entered", 0x04 to "Online PIN entered",
            0x02 to "Biometric device not working", 0x01 to "Biometric verification skipped",
        ),
        listOf(
            0x80 to "Over the floor limit", 0x40 to "Over the lower offline limit", 0x20 to "Over the upper offline limit",
            0x10 to "Taken at random for online", 0x08 to "Merchant wants it online",
            0x04 to "Too many biometric tries", 0x02 to "Biometric type not supported", 0x01 to "Extended data authentication failed",
        ),
    )
    private val SCRIPTS = listOf(
        0x80 to "Default TDOL used", 0x40 to "Issuer authentication failed", 0x20 to "Script failed before the last cryptogram",
        0x10 to "Script failed after the last cryptogram",
    )
    private val RELAY = listOf(
        0x08 to "Relay resistance threshold exceeded", 0x04 to "Relay resistance time exceeded",
        0x0301 to "Relay resistance not performed", 0x0302 to "Relay resistance performed",
    )
    private val CONTACT_RESULTS: Bytes = RESULTS + listOf(SCRIPTS + listOf(0x04 to "Key for elliptic curves missing", 0x02 to "Recovering a key failed"))

    // ---------------------------------------------------------------- application interchange profile

    private val PROFILE = listOf(
        0x40 to "Static data authentication", 0x20 to "Dynamic data authentication", 0x10 to "Cardholder verification",
        0x08 to "Terminal risk management", 0x04 to "Issuer authentication", 0x01 to "Combined data authentication",
    )
    private val EXTENDED_PROFILE = listOf(0x80 to "Extended data authentication") + PROFILE

    // ---------------------------------------------------------------- how a terminal can verify the cardholder, kernels 2 and 8

    private fun methods(contacts: Boolean) = listOf(
        0x40 to "Online PIN", 0x20 to "Signature", 0x10 to "Enciphered PIN to the card", 0x08 to "No verification", 0x04 to "Verification on the cardholder's device",
        0x02 to "Plaintext PIN to the card",
    ).map { (bit, name) -> bit to if (contacts) "Contacts: $name" else name }
    private val EXEMPTIONS = listOf(0x80 to "Wants no verification on the cardholder's device", 0x40 to "Exempt from strong authentication", 0x20 to "Authorisation later", 0x10 to "Transit gate")

    // ---------------------------------------------------------------- terminal transaction qualifiers, card transaction qualifiers

    private val QUALIFIERS: Bytes = listOf(
        listOf(
            0x80 to "Magnetic stripe mode", 0x20 to "EMV mode", 0x10 to "EMV with contacts", 0x08 to "Offline only", 0x04 to "Online PIN",
            0x02 to "Signature", 0x01 to "Offline data authentication for online",
        ),
        listOf(0x80 to "Online cryptogram required", 0x40 to "Cardholder verification required", 0x20 to "Offline PIN with contacts"),
        listOf(0x80 to "Issuer updates", 0x40 to "Verification on the cardholder's device"),
        emptyList(),
    )

    private val BIOMETRY = listOf(0x80 to "Face", 0x40 to "Finger", 0x20 to "Iris", 0x10 to "Palm", 0x08 to "Voice")

    /** Card verification results of the common core definitions */
    val COMMON: Bytes = listOf(
        listOf(
            0xC000 to "Second cryptogram: AAC", 0xC040 to "Second cryptogram: TC", 0xC080 to "Second cryptogram not asked for",
            0x3000 to "First cryptogram: AAC", 0x3010 to "First cryptogram: TC", 0x3020 to "First cryptogram: ARQC",
            0x08 to "Combined data authentication done", 0x04 to "Dynamic data authentication done", 0x02 to "Issuer authentication not done", 0x01 to "Issuer authentication failed",
        ),
        listOf(0x08 to "PIN checked by the card", 0x04 to "PIN wrong", 0x02 to "Too many PIN tries", 0x01 to "Last online transaction not completed"),
        listOf(
            0x80 to "Over the lower offline count", 0x40 to "Over the upper offline count", 0x20 to "Over the lower offline amount", 0x10 to "Over the upper offline amount",
        ),
        listOf(0x08 to "Script failed", 0x04 to "Offline data authentication failed last time", 0x02 to "Was to go online", 0x01 to "Unable to go online"),
        NONE,
    )

    private val ALL: Map<Int, Bytes> = mapOf(
        // application interchange profile
        0x82 to listOf(EXTENDED_PROFILE, listOf(0x80 to "EMV mode, kernel 2", 0x01 to "Relay resistance, kernel 2")),
        // terminal verification results: the last byte has other meanings with contacts than for kernels 2 and 8
        0x95 to RESULTS + listOf(
            SCRIPTS + listOf(0x08 to "Relay resistance threshold exceeded", 0x04 to "Relay resistance time exceeded, or key for elliptic curves missing", 0x02 to "Recovering a key failed"),
        ),
        // transaction status information
        0x9B to listOf(
            listOf(
                0x80 to "Offline data authentication done", 0x40 to "Cardholder verification done", 0x20 to "Card risk management done",
                0x10 to "Issuer authentication done", 0x08 to "Terminal risk management done", 0x04 to "Script done",
            ),
            NONE,
        ),
        // application usage control
        0x9F07 to listOf(
            listOf(
                0x80 to "Cash in its country", 0x40 to "Cash abroad", 0x20 to "Goods in its country", 0x10 to "Goods abroad", 0x08 to "Services in its country",
                0x04 to "Services abroad", 0x02 to "At cash machines", 0x01 to "Elsewhere than at cash machines",
            ),
            listOf(0x80 to "Cashback in its country", 0x40 to "Cashback abroad"),
        ),
        // terminal capabilities
        0x9F33 to listOf(
            listOf(0x80 to "Manual entry", 0x40 to "Magnetic stripe", 0x20 to "Contacts"),
            listOf(
                0x80 to "Plaintext PIN to the card", 0x40 to "Online PIN", 0x20 to "Signature", 0x10 to "Enciphered PIN to the card", 0x08 to "No verification",
                0x04 to "Biometry, online", 0x02 to "Biometry, by the card", 0x01 to "Enciphered PIN to the card, elliptic curves",
            ),
            listOf(
                0x80 to "Static data authentication", 0x40 to "Dynamic data authentication", 0x20 to "Keeps cards", 0x08 to "Combined data authentication",
                0x04 to "Extended data authentication",
            ),
        ),
        // additional terminal capabilities
        0x9F40 to listOf(
            listOf(
                0x80 to "Cash", 0x40 to "Goods", 0x20 to "Services", 0x10 to "Cashback", 0x08 to "Inquiry", 0x04 to "Transfer", 0x02 to "Payment", 0x01 to "Administration",
            ),
            listOf(0x80 to "Cash deposit"),
            listOf(0x80 to "Number keys", 0x40 to "Letter keys", 0x20 to "Command keys", 0x10 to "Function keys"),
            listOf(
                0x80 to "Prints for the attendant", 0x40 to "Prints for the cardholder", 0x20 to "Display for the attendant", 0x10 to "Display for the cardholder",
                0x02 to "ISO/IEC 8859-10", 0x01 to "ISO/IEC 8859-9",
            ),
            (8 downTo 1).map { (1 shl (it - 1)) to "ISO/IEC 8859-$it" },
        ),
        0x9F30 to listOf(BIOMETRY.map { it.first to it.second + ", by the card" }, BIOMETRY.map { it.first to it.second + ", online" }, NONE),
        0x9F66 to QUALIFIERS,
        0x9F6C to listOf(
            listOf(
                0x80 to "Online PIN required", 0x40 to "Signature required", 0x20 to "Online if data authentication fails",
                0x10 to "Contacts if data authentication fails", 0x08 to "Online if expired", 0x04 to "Contacts for cash", 0x02 to "Contacts for cashback",
            ),
            listOf(0x80 to "Verified on the cardholder's device", 0x40 to "Issuer updates"),
        ),
    )

    private val OF_KERNEL: Map<Int, Map<Int, Bytes>> = mapOf(
        2 to mapOf(
            0x82 to listOf(
                PROFILE + (0x02 to "Verification on the cardholder's device"),
                listOf(0x80 to "EMV mode", 0x01 to "Relay resistance"),
            ),
            0x95 to RESULTS + listOf(SCRIPTS + RELAY),
            // application capabilities
            0x9F5D to listOf(
                listOf(0x0F00 to "No data storage", 0x0F01 to "Data storage version 1", 0x0F02 to "Data storage version 2"),
                listOf(0x04 to "Notices when the field is off", 0x01 to "Combined data authentication for every cryptogram"),
                listOf(0xFF00 to "Envelopes of unknown size") +
                    listOf(32, 48, 64, 96, 128, 160, 192).mapIndexed { i, n -> (0xFF00 or i + 1) to "Envelopes of $n bytes" } + (0xFF08 to "Envelopes of 32 bytes, 9F78 of 64"),
            ),
            // terminal risk management data
            0x9F1D to listOf(
                listOf(0x80 to "Can begin again") + methods(false) + (0x01 to "Present and hold"),
                listOf(0x80 to "Over the verification limit") + methods(true),
                listOf(0x80 to "No magnetic stripe mode", 0x40 to "No EMV mode", 0x20 to "Verification on the device without combined data authentication"),
                EXEMPTIONS, NONE, NONE, NONE, NONE,
            ),
            // interaction with the cardholder
            0xDF4B to listOf(
                NONE,
                listOf(
                    0x10 to "Verified on the cardholder's device", 0x08 to "Conflict of the context", 0x04 to "PIN changed offline", 0x02 to "Confirmation required",
                    0x01 to "Verification on the cardholder's device required",
                ),
                listOf(0x01 to "Second tap"),
            ),
            0x9F5F to listOf(SLOTS.take(2)),
            0x9F6F to listOf(SLOTS + listOf(0x10 to "Locked", 0x01 to "Deactivated")),
            0xDF62 to listOf(SLOTS + (0x08 to "Decline if the storage fails")),
        ),
        3 to mapOf(
            0x82 to listOf(PROFILE.filter { it.first == 0x20 }, listOf(0x80 to "Magnetic stripe mode", 0x40 to "Mobile phone", 0x20 to "Contactless transaction")),
            0x95 to CONTACT_RESULTS,
        ),
        4 to mapOf(
            0x82 to listOf(PROFILE, listOf(0x80 to "EMV and magnetic stripe mode", 0x40 to "Mobile device", 0x20 to "Emulated by the host of the device")),
            0x95 to CONTACT_RESULTS.mapIndexed { i, b -> if (i == 2) listOf(0x20 to "Too many tries on the cardholder's device") + b.filter { it.first != 0x20 } else b },
            0x9F6D to listOf(
                listOf(0xC0C0 to "Contactless EMV", 0x08 to "Verification required"),
            ),
            0x9F6E to listOf(
                listOf(
                    0x80 to "Contacts", 0x40 to "Contactless, magnetic stripe mode", 0x20 to "Contactless EMV, full online", 0x10 to "Contactless EMV, partial online",
                    0x08 to "Contactless mobile", 0x04 to "Another interface after a decline",
                ),
                listOf(0x80 to "Verification on the cardholder's device", 0x40 to "Online PIN", 0x20 to "Signature", 0x10 to "Plaintext PIN to the card"),
                listOf(0x80 to "Unable to go online", 0x40 to "Verification required"),
                listOf(
                    0x80 to "Exempt from the checks without verification", 0x40 to "Authorisation later", 0x20 to "Transit",
                    0x0701 to "Kernel 2.2 to 2.3", 0x0702 to "Kernel 2.4 to 2.6", 0x0703 to "Kernel 2.7 or later",
                ),
            ),
            0x9F70 to listOf(
                listOf(
                    0x80 to "Entered by hand", 0x40 to "Magnetic stripe", 0x20 to "EMV with contacts", 0x10 to "Contactless EMV", 0x08 to "Mobile device",
                    0x04 to "No contactless magnetic stripe mode",
                ),
                listOf(0x80 to "Says if authorisation can come later", 0x40 to "Authorisation later in its country", 0x20 to "Authorisation later abroad"),
            ),
            0x9F71 to listOf(
                listOf(0xFF01 to "Verified on the cardholder's device", 0xFF3F to "Not verified on the cardholder's device"),
                NONE,
                listOf(0xFF00 to "Result unknown", 0xFF01 to "Failed", 0xFF02 to "Successful", 0xFF03 to "Blocked"),
            ),
        ),
        5 to mapOf(
            0x82 to listOf(PROFILE, listOf(0x80 to "EMV mode")),
            0x95 to RESULTS + listOf(SCRIPTS + (0x04 to "Key of the certification authority missing")),
            0x9F50 to listOf(
                listOf(
                    0x7000 to "No verification", 0x7010 to "Signature", 0x7020 to "Online PIN", 0x7030 to "Verified on the cardholder's device", 0x0F01 to "By a code on the device",
                ),
            ),
            0x9F52 to listOf(listOf(0x02 to "EMV mode", 0x01 to "Magnetic stripe mode")),
            0x9F53 to listOf(
                listOf(
                    0x80 to "Verification required", 0x40 to "Signature", 0x20 to "Online PIN", 0x10 to "Verification on the cardholder's device", 0x04 to "Transit",
                    0x02 to "Contacts", 0x01 to "PIN to the card, with contacts",
                ),
                listOf(0x80 to "Issuer updates"), NONE,
            ),
            0x9F6E to listOf(
                listOf("Card", "Smartphone", "Key fob", "Watch", "Mobile tag", "Wristband", "Case or sleeve of a phone", "Glasses", "Tablet").mapIndexed { i, s -> (0x1F00 or i) to s },
                listOf("Chip", "SIM card", "Built-in SIM card", "microSD card", "Tag", "Emulated by the host of the device").mapIndexed { i, s -> (0x1F01 + i) to s },
                NONE, NONE,
            ),
        ),
        6 to mapOf(
            0x82 to listOf(PROFILE, NONE),
            0x95 to CONTACT_RESULTS,
            0x9F66 to listOf(
                QUALIFIERS[0], QUALIFIERS[1] + listOf(0x08 to "Fast mode", 0x04 to "Transit"),
                QUALIFIERS[2] + (0x20 to "Verification on the cardholder's device for transit"), NONE,
            ),
            // card processing requirements
            0x9F71 to listOf(
                listOf(0x80 to "Online PIN required", 0x40 to "Signature required", 0x20 to "Limit of the program reached", 0x10 to "Verified on the cardholder's device"),
                listOf(
                    0x80 to "Another interface if unable to go online", 0x40 to "Online if data authentication fails", 0x20 to "Another interface or decline if data authentication fails",
                    0x10 to "Issuer updates", 0x08 to "Online if expired", 0x04 to "Decline if expired", 0x02 to "Signature if nothing else", 0x01 to "No verification if nothing else",
                ),
            ),
            // contactless verification results of the card
            0x9F53 to listOf(
                listOf(
                    0x80 to "Online PIN required", 0x40 to "Signature required", 0x3000 to "AAC, declined", 0x3010 to "TC, approved offline",
                    0x3020 to "ARQC, online approval asked for", 0x08 to "Limit of the program reached",
                ),
                listOf(
                    0x80 to "Online cryptogram required", 0x40 to "To be online with PIN for its type", 0x20 to "To be offline without verification for its type", 0x10 to "In its country",
                    0x08 to "Abroad", 0x04 to "Too many PIN tries", 0x02 to "Code on the device checked", 0x01 to "Code on the device wrong",
                ),
                listOf(
                    0x80 to "Verification required", 0x40 to "Verified on the cardholder's device", 0x20 to "Over verification count 1", 0x10 to "Over verification count 2",
                    0x08 to "Over verification sum 1", 0x04 to "Over verification sum 2", 0x02 to "Over verification amount 1", 0x01 to "Over verification amount 2",
                ),
                listOf(
                    0x80 to "Combined data authentication failed last time", 0x40 to "Last transaction not completed", 0x20 to "Was to go online", 0x10 to "Issuer authentication failed last time",
                    0x08 to "Script failed last time", 0x04 to "PDOL check not valid", 0x02 to "PDOL made it go online", 0x01 to "PDOL made it decline",
                ),
                listOf(
                    0x80 to "Over the contactless count", 0x40 to "Over the contactless sum", 0x20 to "Over the contactless amount", 0x10 to "Over the lower offline count",
                    0x08 to "Over the upper offline count", 0x04 to "Over the lower offline amount", 0x02 to "Over the upper offline amount", 0x01 to "Over the amount of one transaction",
                ),
                NONE,
                listOf(
                    0x80 to "Reader with contacts", 0x40 to "Reader offline only", 0x20 to "Reader with online PIN", 0x10 to "Reader with signature", 0x08 to "Reader with issuer updates",
                    0x02 to "Data storage failed too often", 0x01 to "Directory of the data storage was read",
                ),
                NONE,
            ),
        ),
        7 to mapOf(
            0x82 to listOf(PROFILE, NONE),
            0x95 to CONTACT_RESULTS,
            0x9F66 to listOf(
                listOf(
                    0x40 to "Full transaction without contacts", 0x20 to "EMV mode", 0x10 to "Full transaction with contacts", 0x08 to "Offline only", 0x04 to "Online PIN",
                    0x02 to "Signature", 0x01 to "Offline data authentication for online",
                ),
                listOf(0x80 to "Online cryptogram required", 0x40 to "Cardholder verification required"),
                listOf(0x40 to "Verification on the cardholder's device"),
                listOf(0x80 to "Fast data authentication version 1"),
            ),
            0x9F6C to listOf(
                listOf(
                    0x80 to "Online PIN required", 0x40 to "Signature required", 0x20 to "Online if data authentication fails",
                    0x10 to "Stop if data authentication fails and there are contacts", 0x08 to "Online if expired",
                ),
                listOf(0x80 to "Verified on the cardholder's device"),
            ),
            0xDF61 to listOf(listOf(0x40 to "Offline data authentication for online")),
        ),
        8 to mapOf(
            0x82 to listOf(
                listOf(0x01 to "Local authentication"),
                listOf(0x08 to "Can work offline", 0x0602 to "MAC goes into the issuer data, usual place", 0x0604 to "MAC goes into the issuer data, place told by the card", 0x01 to "Relay resistance"),
            ),
            0x95 to listOf(
                listOf(0x80 to "No local authentication", 0x04 to "Local authentication failed"),
                RESULTS[1].filter { it.first >= 0x10 },
                listOf(0x80 to "Cardholder verification not successful", 0x04 to "Online PIN or signature taken"),
                listOf(0x80 to "Over the floor limit"),
                listOf(0x80 to "Results of kernel 8", 0x40 to "Another application than selected") + RELAY,
            ),
            0x9F33 to listOf(
                listOf(0x80 to "Manual entry", 0x40 to "Magnetic stripe", 0x20 to "Contacts"),
                listOf(0x40 to "Online PIN", 0x20 to "Signature", 0x08 to "No verification", 0x04 to "Verification on the cardholder's device"),
                listOf(0x20 to "Keeps cards", 0x10 to "Local authentication"),
            ),
            0x9F1D to listOf(methods(false), listOf(0x80 to "Over the verification limit") + methods(true), NONE, EXEMPTIONS, NONE, NONE, NONE, NONE),
            0x9F2C to listOf(NONE, NONE, NONE, NONE, listOf(0x80 to "Notices when the field is off"), NONE, NONE),
            0x9F2B to listOf(NONE, listOf(0x80 to "Local authentication"), NONE, NONE, NONE, NONE, NONE, NONE),
            0x9F8102 to listOf(
                listOf(
                    0xFF00 to "No verification", 0xFF01 to "Signature", 0xFF02 to "Online PIN", 0xFF03 to "Verified on the cardholder's device", 0xFF0F to "Not applicable", 0xFFFF to "Failed",
                ),
            ),
            0x9F8108 to listOf(
                listOf(
                    0xF010 to "Do not begin again", 0xF020 to "Begin again", 0xF030 to "Try another interface", 0x0F01 to "With contacts", 0x0F02 to "Magnetic stripe",
                ),
                listOf(0xFF21 to "Message: try again", 0xFF18 to "Message: try another interface", 0xFF20 to "Message: look at the phone"),
            ),
            0x9F810D to listOf(
                listOf(0x40 to "Magnetic stripe", 0x20 to "Contacts", 0x10 to "Contactless"),
                listOf(
                    0x80 to "Plaintext PIN to the card", 0x40 to "Online PIN", 0x20 to "Signature", 0x10 to "Enciphered PIN to the card", 0x08 to "No verification",
                    0x04 to "Verification on the cardholder's device",
                ),
            ),
        ),
    )
}

/** Slots of the data storage of kernel 2 */
private val SLOTS = listOf(0x80 to "Permanent slot", 0x40 to "Volatile slot", 0x20 to "Slot of low volatility")
