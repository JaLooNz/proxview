package proxview.core.apdu

import proxview.core.trace.hex
import proxview.core.trace.u8

/** The contactless kernels of EMV: which one reads an application. */
internal object Kernels {
    private val PROVIDERS = mapOf(
        "A000000004" to 2, "A000000003" to 3, "A000000025" to 4, "A000000065" to 5, "A000000152" to 6, "A000000324" to 6, "A000000333" to 7,
    )

    /** By the one who registered the application, 0 if there is none for it. A card can ask for another one */
    fun of(aid: ByteArray) = if (aid.size < 5) 0 else PROVIDERS[aid.hex("", 0, 5)] ?: 0

    /** By the kernel identifier (9F2A) of the directory. The domestic ones have no book here */
    fun asked(id: ByteArray) = if (id.isNotEmpty() && id.u8(0) in 1..8) id.u8(0) else 0

    /** Has these bits instead of a cryptogram information data object: kernels 3 and 7. -1 if they are not there */
    fun decision(kernel: Int, issuerData: ByteArray) =
        if ((kernel == 3 || kernel == 7) && issuerData.size >= 5) issuerData.u8(4) ushr 4 and 3 else -1

    /** What a kernel makes of a refusal to begin a transaction */
    fun refusal(kernel: Int, sw: Int): String = when (kernel) {
        3 -> mapOf(0x6984 to "the reader is to use another interface", 0x6985 to "the reader is to take the next application", 0x6986 to "the cardholder is to look at the device, then again")[sw]
        4 -> mapOf(0x6984 to "verification on the cardholder's device is needed, then again")[sw]
        5 -> mapOf(0x6984 to "the reader is to use the contacts", 0x6986 to "verification on the cardholder's device is needed, then again")[sw]
        6 -> mapOf(0x6984 to "the reader is to use another interface", 0x6986 to "the passcode of the device is needed, then again", 0x6987 to "biometry on the device is needed, then again")[sw]
        7 -> mapOf(0x6986 to "the cardholder is to look at the device, then again")[sw]
        else -> null
    } ?: ""
}
