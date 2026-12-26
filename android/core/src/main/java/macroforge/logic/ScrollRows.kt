package macroforge.logic

import macroforge.Ocr
import kotlin.math.abs

/**
 * Reads a scrolled list of evenly spaced rows in which rows may repeat word for word, so that each
 * copy is counted once. Every row gets a place in the list: its height on screen plus how far the
 * list has been scrolled. That distance comes from the names when they can only fit one way, and
 * from scrolls shorter than one row when the rows at the bottom look alike.
 *
 * With a scroll bar ([View.position]) a long scroll is taken to have moved as far as asked, which
 * needs a list that moves exactly as dragged: the names must agree at that distance, and the bar says
 * the list did not stop at its end. It scrolls short first, to see how far the bar goes, and near the end.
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
        /**
         * Where the list's scroll bar stood at the last [read]: 0 at the list's top, 1 at its end;
         * null when the list has none that can be read.
         */
        fun position(): Double? = null
        /**
         * The farthest [position] that can still be read: under 1 when something is drawn over the
         * bar's foot. Long scrolls stop short of it.
         */
        fun reach(): Double = 1.0
    }

    /** A long scroll, in rows. */
    const val LONG = 4.0
    /** A scroll that can't move a whole row, in rows. */
    const val SHORT = 0.6
    private const val MAX_STEPS = 4000

    /**
     * Every row of [view]'s list, in order, or null when the screens could not be joined safely.
     * [pitch] is the height of one row (the unit of [Seen.y]), the smallest one where rows differ in
     * height; [tallest] is the biggest row in pitches. [long] is a long scroll in rows (less than a
     * screen's rows, with two to spare), or 0 to only scroll short. [merge] combines two reads of one row.
     * A read with long scrolls that doesn't join is done again from the top with short scrolls only.
     */
    fun <T> read(
        view: View<T>, pitch: Double, merge: (T, T) -> T,
        same: (String, String) -> Boolean = ::alike, log: (String) -> Unit = {},
        long: Double = LONG, tallest: Double = 1.0,
    ): List<Seen<T>>? {
        if (long > 0) {
            pass(view, pitch, merge, same, log, long, tallest)?.let { return it }
            log("reading the list again from the top with short scrolls")
            view.top()
        }
        return pass(view, pitch, merge, same, log, 0.0, tallest)
    }

    /** The same row read twice: nearly the same text, with the very same digits ("Chip 1" is not "Chip 3"). */
    fun alike(a: String, b: String): Boolean =
        Ocr.similarity(a, b) >= 0.85 && a.filter { it.isDigit() } == b.filter { it.isDigit() }

    private fun <T> pass(
        view: View<T>, pitch: Double, merge: (T, T) -> T,
        same: (String, String) -> Boolean, log: (String) -> Unit, long: Double, tallest: Double,
    ): List<Seen<T>>? {
        var screen = view.read()
        // place in the list -> row; a row's y there is its place
        val rows = screen.toMutableList()
        var offset = 0.0
        var still = 0
        var bar = if (long > 0) view.position() else null
        // how much of the bar one long scroll covers; unknown until a scroll moved, so the first is short
        var stride = 1.0
        // a bar that can no longer be read (something is drawn over it): short scrolls from there on
        var lost = false
        for (step in 1..MAX_STEPS) {
            if (screen.isEmpty()) return finish(rows, pitch, tallest, log)
            val at = bar
            // by the bar: long while two more long scrolls stay clear of the end. Without one: long
            // while the names at the bottom differ
            val far = long > 0 && !lost && if (at != null) at + 2 * stride < minOf(END, view.reach())
                else rows.size >= 2 && !same(rows[rows.size - 1].key, rows[rows.size - 2].key)
            view.scroll(if (far) long else SHORT)
            val next = view.read()
            if (next.isEmpty()) { log("no row was read after a scroll"); return null }
            val now = if (at != null) view.position() else null
            if (at != null && now == null) {
                if (far) { log("the scroll bar was lost after a long scroll"); return null }
                lost = true
            }
            bar = now
            val move = if (far && at != null && now != null) {
                if (abs(now - at) < BAR_STILL && now < END) 0.0 // the drag was ignored
                else {
                    if (now >= END) { log("a long scroll may have stopped at the list's end"); return null }
                    movedAsAsked(screen, next, pitch, long, same)
                }
            } else if (far) longMove(screen, next, pitch, long, same) else shortMove(screen, next, pitch)
            if (move == null) { log("the screens don't join: ${screen.joinToString("|") { it.key }} then ${next.joinToString("|") { it.key }}"); return null }
            if (abs(move) < pitch * STILL) {
                // a drag the game ignored looks like the end: only a second one in a row is the end
                if (++still == 2) return finish(rows, pitch, tallest, log)
            } else {
                still = 0
                if (at != null && now != null) stride = (now - at) / (move / pitch) * long
            }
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
    /** A row found again weighs this much more than how alike the names are. */
    private const val SHARE = 10.0
    private const val MARGIN = 0.02
    private const val STILL = 0.08
    /** The bar this far down or farther: the list may be at its end. */
    private const val END = 0.95
    /** A bar that moved less than this did not move. */
    private const val BAR_STILL = 0.0005
    /** How far off the asked distance a row may be found, in rows. */
    private const val EXACT = 0.15

    /** The distance of a long scroll that moved as asked, when the rows of both screens agree with it. */
    private fun <T> movedAsAsked(a: List<Seen<T>>, b: List<Seen<T>>, pitch: Double, long: Double, same: (String, String) -> Boolean): Double? {
        val asked = long * pitch
        val still = a.filter { it.y - asked > b.first().y - pitch * NEAR }
        val found = still.mapNotNull { old ->
            b.firstOrNull { abs(it.y - (old.y - asked)) < pitch * EXACT && same(it.key, old.key) }?.let { old.y - it.y }
        }
        // one row may be read wrong: the bar already says the list moved and did not stop at its end
        if (found.isEmpty() || found.size < still.size - 1) return null
        return found.sorted()[found.size / 2]
    }

    /**
     * How far the list moved in a long scroll, when the names fit one way, or one way clearly better
     * than the others and that way is the one nearest the distance asked for. Names that differ in a
     * few letters count as the same row, so a wrong distance can fit too, but never as well.
     */
    private fun <T> longMove(a: List<Seen<T>>, b: List<Seen<T>>, pitch: Double, long: Double, same: (String, String) -> Boolean): Double? {
        val tried = ArrayList<Double>()
        // distance to how well it fits: the share of rows found again, then how alike their names are
        val fits = ArrayList<Pair<Double, Double>>()
        for (x in a) for (y in b) {
            val d = x.y - y.y
            if (d < -pitch * STILL || d > pitch * (long + 2) || !same(x.key, y.key)) continue
            if (tried.any { abs(it - d) < pitch * NEAR }) continue
            tried += d
            // every row of the first screen that should still show, and what shows at its new height
            val still = a.filter { it.y - d > b.first().y - pitch * NEAR }
            val found = still.mapNotNull { old ->
                b.firstOrNull { abs(it.y - (old.y - d)) < pitch * NEAR && same(it.key, old.key) }?.let { Ocr.similarity(it.key, old.key) }
            }
            // one of three rows or more may be missed
            if (still.size >= 2 && found.size >= if (still.size >= 3) still.size - 1 else still.size) {
                fits += d to found.size.toDouble() / still.size * SHARE + found.average()
            }
        }
        if (fits.size < 2) return fits.singleOrNull()?.first
        val best = fits.maxByOrNull { it.second }!!
        val asked = fits.minByOrNull { abs(it.first - long * pitch) }!!
        return best.first.takeIf { best == asked && fits.all { it == best || best.second - it.second > MARGIN } }
    }

    /**
     * How far the list moved in a short scroll: less than one row, so the rows' heights alone tell.
     * It is the distance under one row at which the most rows of [b] were already on screen in [a].
     */
    private fun <T> shortMove(a: List<Seen<T>>, b: List<Seen<T>>, pitch: Double): Double? {
        var best: List<Double> = emptyList()
        for (x in a) for (y in b) {
            val d = x.y - y.y
            if (d < -pitch * 0.15 || d > pitch * 0.85) continue
            // for every row of the new screen, the distance to a row of the old one that agrees with d
            val found = b.mapNotNull { row -> a.map { it.y - row.y }.firstOrNull { abs(it - d) < pitch * 0.2 } }
            if (found.size > best.size) best = found
        }
        // rows come in at the bottom, and a row can be missed on one of the two screens
        if (best.isEmpty() || best.size * 2 < minOf(a.size, b.size)) return null
        return best.sorted()[best.size / 2]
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
    private fun <T> finish(rows: List<Seen<T>>, pitch: Double, tallest: Double, log: (String) -> Unit): List<Seen<T>>? {
        for ((a, b) in rows.zipWithNext()) {
            val apart = (b.y - a.y) / pitch
            if (apart < 0.5 || apart >= tallest + 0.5) {
                log("rows are missing or doubled between '${a.key}' and '${b.key}'")
                return null
            }
        }
        return rows
    }
}
