package proxview.core.live

/**
 * The rows of a list that grows at its end and match a filter. Only new rows are looked at, unless the list lost some at its
 * beginning or is another one.
 */
class Sieve<T>(private val key: (T) -> Int, private val match: (T) -> Boolean) {
    private val found = ArrayList<T>()
    private var done = 0
    private var first: Int? = null
    private var last: Int? = null

    /** How many rows were looked at so far */
    var looked = 0
        private set

    fun of(rows: List<T>): List<T> {
        if (rows.size < done || rows.firstOrNull()?.let(key) != first || done > 0 && key(rows[done - 1]) != last) {
            found.clear()
            done = 0
        }
        while (done < rows.size) {
            val r = rows[done++]
            looked++
            if (match(r)) found += r
        }
        first = rows.firstOrNull()?.let(key)
        last = rows.lastOrNull()?.let(key)
        return found.toList()
    }
}
