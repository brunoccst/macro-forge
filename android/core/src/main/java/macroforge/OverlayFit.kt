package macroforge

/** The sizes that keep the floating buttons on the screen ([ControlsOverlay]), in pixels. */
object OverlayFit {
    /** The fewest columns in which [count] buttons, [rowPx] high each, fit into [freePx]; at most one row. */
    fun columns(count: Int, rowPx: Int, freePx: Int): Int =
        (1..count).firstOrNull { (count + it - 1) / it * rowPx <= freePx } ?: count.coerceAtLeast(1)

    /** How far the handle (at [yPx] from the top) moves up so that [needPx] fit under it, where [freePx] are free now. */
    fun lift(needPx: Int, freePx: Int, yPx: Int): Int = (needPx - freePx).coerceIn(0, yPx.coerceAtLeast(0))
}
