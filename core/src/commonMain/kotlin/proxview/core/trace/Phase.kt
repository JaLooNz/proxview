package proxview.core.trace

/** What reader and card are doing, for types A and B. */
enum class Phase(val label: String, val title: String) {
    /** From the poll that a card answers until it is selected and, if it can do that, the protocol is agreed on */
    ACTIVATION("Activation", "Activation: polling, anticollision, selection, protocol activation"),

    /** The block protocol of part 4, with the APDUs, until DESELECT */
    PROTOCOL("Part 4 active", "Protocol active: blocks of ISO/IEC 14443-4"),
}

/** Give it every frame in order, and the field when it goes. Null: neither, like memory card commands and FeliCa. */
class PhaseRules {
    private var active = false

    fun next(f: Frame): Phase? {
        if (f.type == CardType.F) {
            active = false
            return null
        }
        if (!f.response && (f.name in POLLS || f.name == "HLTA" || f.name == "HLTB")) active = false
        if (f.name in ACTIVATION) {
            if (f.crc == CrcState.OK && (f.name == "ATS" || f.name == "ATTRIB response")) active = true
            return Phase.ACTIVATION
        }
        if (!active) return null
        if (f.response && f.name == "S(DESELECT)") active = false
        return Phase.PROTOCOL
    }

    fun fieldOff() {
        active = false
    }

    companion object {
        /** Begins a new activation */
        val POLLS = setOf("REQA", "WUPA", "REQB", "WUPB", "VASUP-A", "VASUP-B")
        private val ACTIVATION = POLLS + setOf(
            "ATQA", "ANTICOLLISION command", "ANTICOLLISION response", "SELECT", "SAK", "RATS", "ATS", "PPS", "PPS response",
            "ATQB", "Slot-MARKER", "ATTRIB", "ATTRIB response",
        )
    }
}
