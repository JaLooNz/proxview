package proxview.core.device

/** The signal while a capture runs, for the user to move the antenna. */
data class SignalState(val tooStrong: Boolean = false, val weakA: Boolean = false, val weakB: Boolean = false, val levelA: Int = 0, val levelB: Int = 0) {
    val good get() = !tooStrong && !weakA && !weakB
}

/** Same limits as the desktop client: 1 of 5 places for an answer at the limit of the ADC, a card of less than 5 ADC steps. */
internal class SignalMonitor {
    private var waits = 0L
    private var pinned = 0L
    private var state = SignalState()

    fun reset() {
        waits = 0
        pinned = 0
        state = SignalState()
    }

    /** The new state if something changed. */
    fun update(p: LivePacket): SignalState? {
        val before = state
        val dw = p.waits - waits
        val dp = p.pinned - pinned
        if (dw >= PLACES) {
            waits = p.waits
            pinned = p.pinned
            state = state.copy(tooStrong = if (state.tooStrong) dp > 0 else dp * 5 >= dw)
        }
        if (p.levelA > 0) state = state.copy(levelA = p.levelA, weakA = p.levelA < WEAK + if (state.weakA) 2 else 0)
        if (p.levelB > 0) state = state.copy(levelB = p.levelB, weakB = p.levelB < WEAK + if (state.weakB) 2 else 0)
        return state.takeIf { it != before }
    }

    private companion object {
        const val PLACES = 5
        const val WEAK = 5
    }
}
