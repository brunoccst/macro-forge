package macroforge

/**
 * Decides when a `run: {until: [...]}` screen really is back: it must be seen continuously for
 * [stableMs] (the same screen on every frame, nothing else in between, not even a commercial).
 * A screen that flashes up between two commercials of a group never lasts that long.
 */
class UntilGate(private val stableMs: Long) {
    private var screen: String? = null
    private var since = 0L

    /** Feed one frame's [back] screen (null: none of the caller's screens) at [now]; the screen once it is stable, else null. */
    fun seen(back: String?, now: Long): String? {
        if (back == null || back != screen) { screen = back; since = now }
        return if (back != null && now - since >= stableMs) back else null
    }

    fun reset() { screen = null }
}
