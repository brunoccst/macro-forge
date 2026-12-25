package macroforge.logic

import macroforge.Ocr
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Reads a scrolled list of evenly spaced rows in which rows may repeat word for word, so that each
 * copy is counted once. Every row gets a place in the list: its height on screen plus how far the
 * list has been scrolled. That distance comes from the names when they can only fit one way, and
 * from scrolls shorter than one row when the rows at the bottom look alike.
 */
object ScrollRows {
    /** One whole row on screen: the text it is told apart by, its centre's height and what was read of it. */
    data class Seen<T>(val key: String, val y: Double, val value: T)

    interface View<T> {
        /** The whole rows on screen, top to bottom. */
        fun read(): List<Seen<T>>
        /** Drag the list on by about [rows] rows. It must never move more than asked plus a third of a row when [rows] is under 1. */
        fun scroll(rows: Double)
        /** Return to the list's first screen. */
        fun top()
    }

    /** A long scroll, in rows. */
    const val LONG = 4.0
    /** A scroll that can't move a whole row, in rows. */
    const val SHORT = 0.6
    private const val MAX_STEPS = 4000

    /**
     * Every row of [view]'s list, in order, or null when the screens could not be joined safely.
     * [pitch] is the height of one row (the unit of [Seen.y]). [merge] combines two reads of one row.
     * A read with long scrolls that doesn't join is done again from the top with short scrolls only.
     */
    fun <T> read(
        view: View<T>, pitch: Double, merge: (T, T) -> T,
        same: (String, String) -> Boolean = ::alike, log: (String) -> Unit = {},
    ): List<Seen<T>>? {
        pass(view, pitch, merge, same, log, long = true)?.let { return it }
        log("reading the list again from the top with short scrolls")
        view.top()
        return pass(view, pitch, merge, same, log, long = false)
    }

    /** The same row read twice: nearly the same text, with the very same digits ("Chip 1" is not "Chip 3"). */
    fun alike(a: String, b: String): Boolean =
        Ocr.similarity(a, b) >= 0.85 && a.filter { it.isDigit() } == b.filter { it.isDigit() }

    private fun <T> pass(
        view: View<T>, pitch: Double, merge: (T, T) -> T,
        same: (String, String) -> Boolean, log: (String) -> Unit, long: Boolean,
    ): List<Seen<T>>? {
        var screen = view.read()
        // place in the list -> row; a row's y there is its place
        val rows = screen.toMutableList()
        var offset = 0.0
        var still = 0
        for (step in 1..MAX_STEPS) {
            if (screen.isEmpty()) return finish(rows, pitch, log)
            val far = long && rows.size >= 2 && !same(rows[rows.size - 1].key, rows[rows.size - 2].key)
            view.scroll(if (far) LONG else SHORT)
            val next = view.read()
            if (next.isEmpty()) { log("no row was read after a scroll"); return null }
            val move = (if (far) longMove(screen, next, pitch, same) else shortMove(screen, next, pitch))
                ?: run { log("the screens don't join: ${screen.joinToString("|") { it.key }} then ${next.joinToString("|") { it.key }}"); return null }
            if (abs(move) < pitch * STILL) {
                // a drag the game ignored looks like the end: only a second one in a row is the end
                if (++still == 2) return finish(rows, pitch, log)
            } else still = 0
            offset += move
            if (!add(rows, next, offset, pitch, merge, same, log)) return null
            // the matched rows say where the screen really is, so small measuring errors don't add up
            offset = next.mapNotNull { row ->
                rows.firstOrNull { abs(it.y - (row.y + offset)) < pitch * NEAR }?.let { it.y - row.y }
            }.let { if (it.isEmpty()) offset else it.sorted()[it.size / 2] }
            screen = next
        }
        log("the list did not end")
        return null
    }

    private const val NEAR = 0.4
    private const val STILL = 0.08

    /** How far the list moved in a long scroll, when the names fit exactly one way. */
    private fun <T> longMove(a: List<Seen<T>>, b: List<Seen<T>>, pitch: Double, same: (String, String) -> Boolean): Double? {
        val tried = ArrayList<Double>()
        val fits = ArrayList<Double>()
        for (x in a) for (y in b) {
            val d = x.y - y.y
            if (d < -pitch * STILL || d > pitch * (LONG + 2) || !same(x.key, y.key)) continue
            if (tried.any { abs(it - d) < pitch * NEAR }) continue
            tried += d
            // every row of the first screen that should still show, and what shows at its new height
            val still = a.filter { it.y - d > b.first().y - pitch * NEAR }
            val found = still.count { old -> b.any { abs(it.y - (old.y - d)) < pitch * NEAR && same(it.key, old.key) } }
            if (still.size >= 2 && found >= if (still.size >= 4) still.size - 1 else still.size) fits += d
        }
        return fits.singleOrNull()
    }

    /** How far the list moved in a short scroll: less than one row, so the rows' heights alone tell. */
    private fun <T> shortMove(a: List<Seen<T>>, b: List<Seen<T>>, pitch: Double): Double? {
        val moves = b.map { row ->
            val d = (a.first().y - row.y) / pitch
            // the part of a row, between just under zero and just under one
            (d - floor(d + 0.15)) * pitch
        }.sorted()
        val move = moves[moves.size / 2]
        return if (moves.count { abs(it - move) < pitch * 0.2 } * 2 > moves.size) move else null
    }

    /** Put [screen]'s rows at their places. False when what is there does not fit what was read before. */
    private fun <T> add(
        rows: MutableList<Seen<T>>, screen: List<Seen<T>>, offset: Double, pitch: Double,
        merge: (T, T) -> T, same: (String, String) -> Boolean, log: (String) -> Unit,
    ): Boolean {
        var wrong = 0
        for (row in screen) {
            val place = row.y + offset
            val at = rows.indexOfFirst { abs(it.y - place) < pitch * NEAR }
            if (at >= 0) {
                if (same(rows[at].key, row.key)) rows[at] = rows[at].copy(value = merge(rows[at].value, row.value)) else wrong++
            } else {
                val before = rows.indexOfLast { it.y < place }
                rows.add(before + 1, row.copy(y = place))
            }
        }
        // one row read wrong is a misread; more means the screen is not where it was taken to be
        if (wrong > 1) log("$wrong rows differ from what was read at their place")
        return wrong <= 1
    }

    /** The rows, when their places leave no gap and no two share one. */
    private fun <T> finish(rows: List<Seen<T>>, pitch: Double, log: (String) -> Unit): List<Seen<T>>? {
        for ((a, b) in rows.zipWithNext()) {
            if (((b.y - a.y) / pitch).roundToInt() != 1) {
                log("rows are missing or doubled between '${a.key}' and '${b.key}'")
                return null
            }
        }
        return rows
    }
}
