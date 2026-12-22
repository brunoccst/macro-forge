package macroforge

/**
 * The walking gesture: the virtual stick is pressed at [PRESS] and slid [REACH] toward the direction.
 * Every walk (the connector's `walk` tool, the macro `walk:` step and a game's logic) uses it, so a
 * hold of N ms moves the party the same distance whoever asked. A path measured with one gesture is
 * only valid when replayed with the same one.
 */
object Stick {
    val PRESS = Point(0.5, 0.65)
    /** How far the finger slides from [PRESS], as a share of the screen. */
    const val REACH = 0.1

    /** The point the finger slides to: [dx] and [dy] are -1..1 shares of [REACH]. */
    fun end(dx: Double, dy: Double = 0.0) = Point(PRESS.x + REACH * dx, PRESS.y + REACH * dy)

    /** Walk sideways: [dir] -1 left, 1 right (or a share of it). */
    fun walk(ctx: Context, dir: Double, ms: Long) = ctx.drag(PRESS, end(dir), ms)

    /** Walk up (-1) or down (1), for doors and stairs. */
    fun walkVertical(ctx: Context, dir: Double, ms: Long) = ctx.drag(PRESS, end(0.0, dir), ms)
}
