package proxview.core.live

/** A command with its response. One of the two can be missing: the card stayed silent, or the capture began between them. */
class Exchange(val command: ApduRow?, val response: ApduRow?) {
    /** Of the command, or of the response if there is none */
    val key get() = (command ?: response)!!.key
}

/** The APDUs of a card. `visit` is null for those from before the first card that is known. */
class ApduGroup(val visit: Visit?, val exchanges: List<Exchange>)

/** The APDUs by card, and each command with its response. */
class ApduTree private constructor(val groups: List<ApduGroup>) {
    private class Place(val group: ApduGroup, val exchange: Exchange)

    private val places = HashMap<Int, Place>().apply {
        for (g in groups) for (e in g.exchanges) {
            val p = Place(g, e)
            e.command?.let { put(it.key, p) }
            e.response?.let { put(it.key, p) }
        }
    }

    fun groupOf(key: Int): ApduGroup? = places[key]?.group
    fun exchangeOf(key: Int): Exchange? = places[key]?.exchange

    /** The response of a command, the command of a response. */
    fun partner(key: Int): ApduRow? = places[key]?.exchange?.let { if (it.command?.key == key) it.response else it.command }

    companion object {
        /** Both in the order of their time. */
        fun of(apdus: List<ApduRow>, visits: List<Visit>): ApduTree {
            val groups = ArrayList<ApduGroup>()
            var exchanges = ArrayList<Exchange>()
            var visit: Visit? = null
            var next = 0
            var asked: ApduRow? = null      // a command that has no response yet

            fun silent() {
                asked?.let { exchanges += Exchange(it, null) }
                asked = null
            }

            for (row in apdus) {
                val a = row.apdu
                val before = visit
                while (next < visits.size && visits[next].start <= a.start) visit = visits[next++]
                if (visit?.key != before?.key) {
                    silent()
                    if (exchanges.isNotEmpty()) groups += ApduGroup(before, exchanges)
                    exchanges = ArrayList()
                }
                val command = asked
                if (!a.response) {
                    silent()
                    asked = row
                } else if (command != null && !a.activation && a.type == command.apdu.type) {
                    exchanges += Exchange(command, row)
                    asked = null
                } else {
                    silent()
                    exchanges += Exchange(null, row)
                }
            }
            silent()
            if (exchanges.isNotEmpty()) groups += ApduGroup(visit, exchanges)
            return ApduTree(groups)
        }
    }
}
