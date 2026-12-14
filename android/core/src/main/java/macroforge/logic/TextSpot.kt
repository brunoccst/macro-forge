package macroforge.logic

import macroforge.Ocr

/** Where a text is on the screen: the helper behind the `text_x` / `text_y` expressions. */
object TextSpot {
    /**
     * The centre (x, y, both 0..1) of the top-left-most line whose text contains [want] (case and
     * punctuation ignored) and whose centre lies in the box x0..x1, y0..y1; null when there is none.
     */
    fun find(lines: List<Ocr.Line>, want: String, x0: Double, y0: Double, x1: Double, y1: Double): Pair<Double, Double>? {
        val w = Ocr.norm(want)
        if (w.isEmpty()) return null
        return lines
            .filter { it.center.x in x0..x1 && it.center.y in y0..y1 && Ocr.norm(it.text).contains(w) }
            .minWithOrNull(compareBy({ it.center.y }, { it.center.x }))
            ?.let { it.center.x to it.center.y }
    }
}
