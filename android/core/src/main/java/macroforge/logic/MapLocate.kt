package macroforge.logic

import macroforge.Ocr
import macroforge.Point
import macroforge.Region

/**
 * Finds which part of a pannable map is on screen from the labels in view, and pans straight to a
 * known spot, so no stored swipe path or search is needed.
 *
 * Map coordinates are in screen fractions of one fixed reference view (usually the view the map
 * opens on): a label at map position m shows at screen position m + offset, where the offset is
 * how far the content has moved from the reference view. Coordinates only need to be roughly right
 * (within [TOLERANCE]): every pan is followed by a fresh look.
 *
 * Plain Kotlin over a [MapSweep.View], so it is tested on the JVM with a simulated map.
 */
object MapLocate {
    /** A label whose place on the map is known. */
    data class Known(val name: String, val at: Point)

    /** Where the view is: [offset] (screen = map + offset) and the labels that agree on it. */
    data class Fix(val offset: Point, val names: List<String>)

    /** How far (x or y, fractions of the screen) two labels' offsets may differ and still agree. */
    const val TOLERANCE = 0.08

    /** How alike a line must read to a known name. */
    private const val SIMILAR = 0.85

    /** Content movement per unit of finger movement on a pan that no edge stops. */
    const val GAIN = 1.035

    /** The longest single pan (finger movement, fractions of the screen). */
    private const val MAX_STEP_X = 0.6
    private const val MAX_STEP_Y = 0.4

    /** A spot this close to the goal needs no pan. */
    private const val NEAR = 0.03

    /**
     * The view's offset by the known labels among [lines], or null when fewer than [minNames]
     * different names agree on one offset, or two offsets are backed equally well.
     */
    fun locate(lines: List<Ocr.Line>, known: List<Known>, minNames: Int = 2): Fix? {
        class Vote(val name: String, val offset: Point)
        val votes = ArrayList<Vote>()
        for (line in lines) {
            val t = Ocr.norm(line.text)
            if (t.length < 3) continue
            val scored = known.map { k -> k to if (Ocr.norm(k.name) == t) 1.0 else Ocr.similarity(line.text, k.name) }
            val best = scored.maxOfOrNull { it.second } ?: continue
            if (best < SIMILAR) continue
            // the same name can be known at several spots: each is a vote, the others sort it out
            for ((k, s) in scored) if (s == best) votes += Vote(Ocr.norm(k.name), Point(line.center.x - k.at.x, line.center.y - k.at.y))
        }
        fun agree(a: Point, b: Point) = Math.abs(a.x - b.x) <= TOLERANCE && Math.abs(a.y - b.y) <= TOLERANCE
        val groups = votes.map { v -> votes.filter { agree(it.offset, v.offset) }.distinctBy { it.name } }
        val top = groups.maxByOrNull { it.size } ?: return null
        if (top.size < minNames) return null
        val x = median(top.map { it.offset.x })
        val y = median(top.map { it.offset.y })
        val rival = groups.any { it.size == top.size && !agree(Point(median(it.map { v -> v.offset.x }), median(it.map { v -> v.offset.y })), Point(x, y)) }
        if (rival) return null
        return Fix(Point(x, y), top.map { it.name })
    }

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /**
     * The finger movement of the next pan that brings the map spot [target] toward the screen spot
     * [goal] from a view at [offset]; null when it is already there.
     */
    fun step(offset: Point, target: Point, goal: Point): Point? {
        val dx = goal.x - (target.x + offset.x)
        val dy = goal.y - (target.y + offset.y)
        if (Math.abs(dx) <= NEAR && Math.abs(dy) <= NEAR) return null
        return Point((dx / GAIN).coerceIn(-MAX_STEP_X, MAX_STEP_X), (dy / GAIN).coerceIn(-MAX_STEP_Y, MAX_STEP_Y))
    }

    /**
     * Pan the view toward the map spot [target] until [found] reports it: what [found] returned, or
     * null when the view can't be located (and no [start] offset is given), a pan can't move it any
     * more, or [maxPans] pans weren't enough. A map can open on any view, so the labels in it are what
     * tell where it is; a single one is enough to start on, the views after it correct the offset. The view is looked at first, so a label already in view takes no pan. After a pan whose
     * view shows no known labels, the offset is carried on by the measured (else expected) movement.
     */
    fun <T : Any> approach(
        view: MapSweep.View, known: List<Known>, target: Point, goal: Point = Point(0.5, 0.6),
        safe: MapSweep.Safe = MapSweep.Safe(), maxPans: Int = 3, minNames: Int = 2,
        log: (String) -> Unit = {}, start: Point? = null, found: (List<Ocr.Line>) -> T?,
    ): T? {
        var lines = view.read()
        found(lines)?.let { return it }
        var offset = (locate(lines, known, minNames) ?: locate(lines, known, 1))?.also { log(describe(it)) }?.offset ?: start ?: return null
        repeat(maxPans) {
            val d = step(offset, target, goal) ?: return null
            if (!MapSweep.pan(view, d.x, d.y, lines + boxes(known, offset, target), safe, log)) return null
            val moved = plausible(view.shift(), d) ?: Point(d.x * GAIN, d.y * GAIN)
            lines = view.read()
            found(lines)?.let { return it }
            offset = locate(lines, known, minNames)?.offset ?: Point(offset.x + moved.x, offset.y + moved.y)
        }
        return null
    }

    /** How much further than the finger (times [GAIN]) a measured shift may be and still be believed. */
    private const val OVERSHOOT = 1.15

    /**
     * [measured] (the content's shift by a drag of [finger]), with what a drag can't do taken out: content
     * goes the finger's way, no further than it, and not sideways. An axis that claims otherwise is taken
     * as the finger's own movement. A shorter shift stays (an edge stopped it). Null when not measured.
     */
    fun plausible(measured: Point?, finger: Point): Point? {
        if (measured == null) return null
        fun axis(m: Double, f: Double): Double {
            if (Math.abs(f) < 0.02) return 0.0
            val expected = f * GAIN
            val part = m / expected
            return if (part > OVERSHOOT || part < -0.1) expected else m
        }
        return Point(axis(measured.x, finger.x), axis(measured.y, finger.y))
    }

    /** The fewest pans from a view at [offset] that bring the map spot [target] to [goal] (see [step]). */
    fun pans(offset: Point, target: Point, goal: Point = Point(0.5, 0.6)): Int {
        val dx = Math.abs(goal.x - (target.x + offset.x))
        val dy = Math.abs(goal.y - (target.y + offset.y))
        if (dx <= NEAR && dy <= NEAR) return 0
        return Math.ceil(maxOf(dx / (MAX_STEP_X * GAIN), dy / (MAX_STEP_Y * GAIN))).toInt().coerceAtLeast(1)
    }

    /** Where labels of roughly usual size would be on screen at [offset]: the known ones and one at [also]. */
    fun boxes(known: List<Known>, offset: Point, also: Point? = null): List<Ocr.Line> =
        (known.map { it.name to it.at } + listOfNotNull(also?.let { "" to it })).map { (name, at) ->
            Ocr.Line(name, Region(at.x + offset.x - LABEL_W / 2, at.y + offset.y - LABEL_H / 2, LABEL_W, LABEL_H))
        }

    private const val LABEL_W = 0.14
    private const val LABEL_H = 0.05

    /**
     * A view that follows where it is: every drag moves [moved] by what the content really did, and any
     * read that shows enough known labels fixes where the whole trail started, so [offset] is then known
     * at every view of it, also at ones with no labels.
     */
    class Tracked(private val inner: MapSweep.View, private val known: List<Known>, private val minNames: Int = 2,
                  private val log: (String) -> Unit = {}) : MapSweep.View {
        /** How far the content moved since this view was made. */
        var moved = Point(0.0, 0.0)
            private set
        /** Drags that moved the content. */
        var drags = 0
            private set
        private var start: Point? = null
        /** Whether [start] comes from fewer than [minNames] labels: the next enough of them replaces it. */
        private var tentative = false
        private var last: Point? = null

        /** The map offset (screen = map + offset) of the view this trail started at, once known. */
        val startOffset: Point? get() = start

        /** The map offset of the view now, once known. */
        val offset: Point? get() = start?.let { Point(it.x + moved.x, it.y + moved.y) }

        override fun read(): List<Ocr.Line> = inner.read().also { lines ->
            val sure = locate(lines, known, minNames)
            val fix = sure ?: (if (start == null || tentative) locate(lines, known, 1) else null) ?: return@also
            if (start == null) log(describe(fix))
            tentative = sure == null
            // the labels in view are the truth: the trail's start follows them
            start = Point(fix.offset.x - moved.x, fix.offset.y - moved.y)
        }

        override fun drag(from: Point, to: Point): Boolean {
            val did = inner.drag(from, to)
            val finger = Point(to.x - from.x, to.y - from.y)
            last = if (did) plausible(inner.shift(), finger) ?: Point(finger.x * GAIN, finger.y * GAIN) else Point(0.0, 0.0)
            if (did) { drags++; moved = Point(moved.x + last!!.x, moved.y + last!!.y) }
            return did
        }

        override fun shift() = last
    }

    private fun describe(f: Fix) = "view located by ${f.names.joinToString()}: offset (${"%.2f".format(f.offset.x)}, ${"%.2f".format(f.offset.y)})"
}
