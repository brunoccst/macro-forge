package macroforge.logic

import macroforge.Ocr
import macroforge.Point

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
     * null when the view can't be located, a pan can't move it any more, or [maxPans] pans weren't
     * enough. The view is looked at first, so a label already in view takes no pan. After a pan whose
     * view shows no known labels, the offset is carried on by the measured (else expected) movement.
     */
    fun <T : Any> approach(
        view: MapSweep.View, known: List<Known>, target: Point, goal: Point = Point(0.5, 0.6),
        safe: MapSweep.Safe = MapSweep.Safe(), maxPans: Int = 3, minNames: Int = 2,
        log: (String) -> Unit = {}, found: (List<Ocr.Line>) -> T?,
    ): T? {
        var lines = view.read()
        found(lines)?.let { return it }
        var offset = locate(lines, known, minNames)?.also { log(describe(it)) }?.offset ?: return null
        repeat(maxPans) {
            val d = step(offset, target, goal) ?: return null
            if (!MapSweep.pan(view, d.x, d.y, lines, safe, log)) return null
            val moved = view.shift() ?: Point(d.x * GAIN, d.y * GAIN)
            lines = view.read()
            found(lines)?.let { return it }
            offset = locate(lines, known, minNames)?.offset ?: Point(offset.x + moved.x, offset.y + moved.y)
        }
        return null
    }

    private fun describe(f: Fix) = "view located by ${f.names.joinToString()}: offset (${"%.2f".format(f.offset.x)}, ${"%.2f".format(f.offset.y)})"
}
