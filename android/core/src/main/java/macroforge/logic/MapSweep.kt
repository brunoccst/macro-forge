package macroforge.logic

import macroforge.Ocr
import macroforge.Point
import macroforge.RunTrail

/**
 * A reusable sweep over a pannable map, so a macro can read every label of a map of any size.
 *
 * Two ways to read it. [sweep] reads every part: it goes to the top-left corner (pan until the view
 * stops moving), then row by row until stepping down no longer moves the view. [explore] looks for one
 * thing: the part nearest to where it started that was not seen yet comes next, so a label close by
 * takes few drags. Nothing in either depends on how large the map is.
 *
 * - Drags start and end only inside a [Safe] area, so they stay clear of bars, buttons and other
 *   controls where a drag doesn't pan.
 * - A label can take a drag, and the reader can miss a label. A drag that did not move the view is
 *   tried again from another start: it counts as the edge once two starts clear of every label did
 *   not move it, or after [STARTS_PER_PAN] distinct starts.
 *
 * Plain Kotlin over a [View], so it is tested on the JVM with a simulated map.
 */
object MapSweep {
    /** Where drags may start and end (fractions of the screen). */
    data class Safe(val xMin: Double = 0.04, val xMax: Double = 0.96, val yMin: Double = 0.22, val yMax: Double = 0.9) {
        fun contains(p: Point) = p.x in xMin..xMax && p.y in yMin..yMax
        val width get() = xMax - xMin
        val height get() = yMax - yMin
    }

    /** The screen side of a sweep. */
    interface View {
        /** The text now on screen. */
        fun read(): List<Ocr.Line>
        /** Drag from [from] to [to]; true when the view moved. */
        fun drag(from: Point, to: Point): Boolean
        /**
         * How far the map content really moved in the last [drag] that moved the view (fractions of the
         * screen, positive x = content moved right, positive y = down), or null when it is not measured.
         * A drag can move the content less than the finger moved (an edge stops it).
         */
        fun shift(): Point? = null
    }

    /** One drag that moved the view: where it started and ended (fractions of the screen). */
    data class Drag(val from: Point, val to: Point)

    /**
     * A [View] that remembers the drags that moved it, in order ([drags]). Sweep through it to learn the
     * pans from the view a sweep started at to the view where something was found, then give them to
     * [replay] on the next visit so the same map is reached with no searching.
     */
    class Recording(private val inner: View) : View {
        val drags = ArrayList<Drag>()
        /** The measured content shift of each drag of [drags] (null: not measured). */
        val shifts = ArrayList<Point?>()
        override fun read() = inner.read()
        override fun shift() = inner.shift()
        override fun drag(from: Point, to: Point): Boolean = inner.drag(from, to).also {
            if (it) {
                drags += Drag(from, to); shifts += inner.shift()
                val m = shifts.last()
                RunTrail.event("pan", mapOf("from" to listOf(from.x, from.y), "to" to listOf(to.x, to.y),
                    "shift" to m?.let { s -> listOf("%.3f".format(s.x), "%.3f".format(s.y)) }))
            }
        }
        /** The shortest drags with the same net effect as [drags] (see [shortPath]); null when a shift is missing. */
        fun short(safe: Safe = Safe()): List<Drag>? = shortPath(drags, shifts, safe)
    }

    /** Content movement per finger movement of a drag nothing stopped. */
    private val CLEAN_GAIN = 0.85..1.25

    /** Net view movement below this (fraction of the screen) needs no drag. */
    private const val NO_NET_MOVE = 0.02

    /**
     * The fewest drags that move the map content as far as [drags] did in all, from the real [shifts] each one
     * measured (a drag stopped by an edge, or one that went back and forth, counts for what it really did).
     * Each returned drag runs through the middle of [safe] and at most 80% of its size. Returns null when
     * a shift is missing, so the caller keeps the recorded drags. An empty list means no net movement.
     */
    fun shortPath(drags: List<Drag>, shifts: List<Point?>, safe: Safe = Safe()): List<Drag>? {
        if (drags.isEmpty() || shifts.size != drags.size || shifts.any { it == null }) return null
        val moves = shifts.map { it!! }
        val netX = moves.sumOf { it.x }
        val netY = moves.sumOf { it.y }
        // how far the content goes per unit of finger movement (a drag can slip or be eased). Only drags that
        // moved about as far as the finger tell: one a label took or an edge stopped says nothing about it.
        fun gain(content: List<Double>, finger: List<Double>): Double {
            val clean = content.indices.filter { Math.abs(finger[it]) > 0.05 }
                .map { content[it] / finger[it] }.filter { it in CLEAN_GAIN }.sorted()
            return if (clean.isEmpty()) 1.0 else clean[clean.size / 2]
        }
        val gx = gain(moves.map { it.x }, drags.map { it.to.x - it.from.x })
        val gy = gain(moves.map { it.y }, drags.map { it.to.y - it.from.y })
        val fx = netX / gx
        val fy = netY / gy
        if (Math.abs(netX) < NO_NET_MOVE && Math.abs(netY) < NO_NET_MOVE) return emptyList()
        val n = Math.ceil(maxOf(Math.abs(fx) / (safe.width * 0.8), Math.abs(fy) / (safe.height * 0.8)) - 1e-9).toInt().coerceAtLeast(1)
        val dx = fx / n
        val dy = fy / n
        val mid = Point((safe.xMin + safe.xMax) / 2, (safe.yMin + safe.yMax) / 2)
        return List(n) { Drag(Point(mid.x - dx / 2, mid.y - dy / 2), Point(mid.x + dx / 2, mid.y + dy / 2)) }
    }

    /** Do [drags] one after the other on [view] (from the view they were recorded from); how many moved it. */
    fun replay(view: View, drags: List<Drag>): Int = drags.count { view.drag(it.from, it.to) }

    /** Different starts tried for one pan before the view counts as being at an edge. */
    const val STARTS_PER_PAN = 3
    /** Drags that started clear of every label and did not move the view, after which it is the edge. */
    private const val CLEAR_STARTS = 2
    private const val MAX_PANS_PER_ROW = 40
    private const val MAX_ROWS = 40
    /** Starts closer than this to one tried start are the same start. */
    private const val MIN_START_GAP = 0.08

    /**
     * Where a drag of ([dx], [dy]) can start, best first: off every label of [labels] and with the
     * whole drag inside [safe]. Labels sit thick on some maps, so starts across the width are tried.
     */
    fun dragStarts(dx: Double, dy: Double, labels: List<Ocr.Line>, safe: Safe = Safe()): List<Point> {
        fun free(p: Point) = clearOfLabels(p, labels)
        val mid = Point((safe.xMin + safe.xMax) / 2, (safe.yMin + safe.yMax) / 2)
        val all = ArrayList<Point>()
        val ys = listOf(0.0, -0.13, 0.13, -0.2, 0.2, -0.26, 0.26)
        for (ox in listOf(0.0, -0.12, 0.12, -0.24, 0.24, -0.36, 0.36)) for (oy in ys) {
            val p = Point(mid.x - dx / 2 + ox, mid.y - dy / 2 + oy)
            if (safe.contains(p) && safe.contains(Point(p.x + dx, p.y + dy))) all += p
        }
        if (all.isEmpty()) all += Point((mid.x - dx / 2).coerceIn(safe.xMin, safe.xMax), (mid.y - dy / 2).coerceIn(safe.yMin, safe.yMax))
        return all.filter { free(it) } + all.filterNot { free(it) }
    }

    /** Whether [p] is clear of every label of [labels] (a little room around each one). */
    fun clearOfLabels(p: Point, labels: List<Ocr.Line>) = labels.none { l ->
        val b = l.box
        p.x in (b.x - 0.03)..(b.x + b.w + 0.03) && p.y in (b.y - 0.05)..(b.y + b.h + 0.05)
    }

    /**
     * Pan the view by ([dx], [dy]); true when it moved, false at an edge. A drag that did not move the
     * view is tried again from another start (see [dragStarts]): a label can take it, and the reader can
     * miss a label. It is the edge once two starts clear of every label did not move it, or after
     * [STARTS_PER_PAN] distinct starts. [labels] are the labels read, and any known to be there.
     */
    fun pan(view: View, dx: Double, dy: Double, labels: List<Ocr.Line>, safe: Safe = Safe(), log: (String) -> Unit = {}): Boolean {
        val tried = ArrayList<Point>()
        var clear = 0
        for (from in dragStarts(dx, dy, labels, safe)) {
            if (tried.any { Math.hypot(it.x - from.x, it.y - from.y) < MIN_START_GAP }) continue
            tried += from
            if (view.drag(from, Point(from.x + dx, from.y + dy))) return true
            log("map drag (${fmt(dx)}, ${fmt(dy)}) from (${fmt(from.x)}, ${fmt(from.y)}) didn't move the view")
            if (clearOfLabels(from, labels) && ++clear >= CLEAR_STARTS) { log("two starts clear of every label: the edge"); return false }
            if (tried.size >= STARTS_PER_PAN) break
        }
        return false
    }

    /**
     * [Ocr.norm] with the letters a small font swaps folded together (l, 1, | and ! -> i; 0 -> o), so a
     * short label read "lzana" still matches "Izana". (Kept here, not in the shell, so it ships
     * with the logic pack.)
     */
    fun fold(s: String) = Ocr.norm(s.replace('|', 'i').replace('!', 'i')).replace('l', 'i').replace('1', 'i').replace('0', 'o')

    /** [Ocr.similarity] of the [fold]ed texts: for short labels, where one swapped letter costs a lot. */
    fun looseSimilarity(a: String, b: String): Double = Ocr.similarity(fold(a), fold(b))

    private fun fmt(v: Double) = "%.2f".format(v)

    /**
     * Sweep the map shown: the view as it is, then every view from the top-left corner on, row by
     * row, calling [visit] with each view's text until it returns true (then true).
     * [stepX] and [stepY] are the pans along and down a row (fractions of the screen).
     */
    fun sweep(view: View, safe: Safe = Safe(), stepX: Double = 0.4, stepY: Double = 0.35,
              log: (String) -> Unit = {}, visit: (List<Ocr.Line>) -> Boolean): Boolean {
        var seen = view.read()
        if (visit(seen)) return true
        // the top-left corner: pan until the view stops moving, left then up
        val cornerX = minOf(0.6, safe.width * 0.8)
        val cornerY = minOf(0.4, safe.height * 0.8)
        var moved = false
        for (i in 0 until MAX_PANS_PER_ROW) {
            if (!pan(view, cornerX, 0.0, seen, safe, log)) break
            moved = true; seen = view.read()
        }
        for (i in 0 until MAX_ROWS) {
            if (!pan(view, 0.0, cornerY, seen, safe, log)) break
            moved = true; seen = view.read()
        }
        log("map sweep: top-left corner reached")
        if (moved && visit(seen)) return true
        var dir = -1.0   // the finger goes left: the view goes east
        for (row in 0 until MAX_ROWS) {
            for (i in 0 until MAX_PANS_PER_ROW) {
                if (!pan(view, dir * stepX, 0.0, seen, safe, log)) break
                seen = view.read()
                if (visit(seen)) return true
            }
            if (!pan(view, 0.0, -stepY, seen, safe, log)) break   // the bottom
            seen = view.read()
            if (visit(seen)) return true
            dir = -dir
        }
        log("map sweep: bottom reached")
        return false
    }

    /** Most drags one [explore] makes, and how many steps from the start it looks at most. */
    private const val MAX_EXPLORE_DRAGS = 250
    private const val MAX_RING = 20
    /** Views closer than this (both ways) show the same part. */
    private const val SAME_PART = 0.1

    /**
     * Look through the map for something, nearest parts first: the view as it is, then ring by ring
     * around it, one [stepX] / [stepY] apart, until [visit] returns true (then true). No part is read
     * twice, no corner is visited for its own sake, and once an edge stops a drag no drag goes past it.
     * [hidden] are labels known to be on screen that the reader may have missed: drags start off them.
     */
    fun explore(view: View, safe: Safe = Safe(), stepX: Double = 0.4, stepY: Double = 0.35,
                log: (String) -> Unit = {}, hidden: () -> List<Ocr.Line> = { emptyList() },
                visit: (List<Ocr.Line>) -> Boolean): Boolean {
        var seen = view.read()
        if (visit(seen)) return true
        // where the content is now, from where it was at the start, and how far it can go each way
        var x = 0.0
        var y = 0.0
        var minX = -Double.MAX_VALUE; var maxX = Double.MAX_VALUE
        var minY = -Double.MAX_VALUE; var maxY = Double.MAX_VALUE
        val read = arrayListOf(Point(0.0, 0.0))
        val skipped = HashSet<Pair<Int, Int>>()
        fun done(p: Point) = read.any { Math.abs(it.x - p.x) < SAME_PART && Math.abs(it.y - p.y) < SAME_PART }
        var drags = 0
        while (drags < MAX_EXPLORE_DRAGS) {
            // the nearest ring around the start that still has a part not read, the closest of it first
            var next: Pair<Int, Int>? = null
            var goal = Point(0.0, 0.0)
            for (ring in 1..MAX_RING) {
                var best = Double.MAX_VALUE
                for (i in -ring..ring) for (j in -ring..ring) {
                    if (maxOf(Math.abs(i), Math.abs(j)) != ring || (i to j) in skipped) continue
                    val p = Point((i * stepX).coerceIn(minX, maxX), (j * stepY).coerceIn(minY, maxY))
                    if (done(p)) continue
                    val cost = Math.abs(p.x - x) / stepX + Math.abs(p.y - y) / stepY
                    if (cost < best) { best = cost; next = i to j; goal = p }
                }
                if (next != null) break
            }
            val cell = next ?: break
            // one axis at a time, so a drag that stops short says which edge it met
            val alongX = Math.abs(goal.x - x) / stepX >= Math.abs(goal.y - y) / stepY
            val want = if (alongX) (goal.x - x).coerceIn(-stepX, stepX) else (goal.y - y).coerceIn(-stepY, stepY)
            drags++
            val moved = pan(view, if (alongX) want else 0.0, if (alongX) 0.0 else want, seen + hidden(), safe, log)
            val shift = if (moved) view.shift() else Point(0.0, 0.0)
            val went = shift?.let { if (alongX) it.x else it.y } ?: want
            if (alongX) x += went else y += went
            if (went / want < 0.6) {
                log("map search: an edge that way")
                if (alongX) { if (want > 0) maxX = x else minX = x } else { if (want > 0) maxY = y else minY = y }
                if (!moved) skipped += cell
            }
            if (!moved) continue
            seen = view.read()
            val here = Point(x, y)
            val fresh = !done(here)
            read += here
            if (fresh && visit(seen)) return true
        }
        log("map search: nothing left to look at")
        return false
    }

}
