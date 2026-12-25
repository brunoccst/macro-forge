package macroforge

/** Which state ring the floating controls show around their handle ([SpinnerRing]). */
enum class ControlRing {
    IDLE, RECORDING, PAUSED, RUNNING, CLAUDE;

    companion object {
        /** When several apply: recording, then paused, then a running macro (also one Claude started), then Claude. */
        fun of(recording: Boolean, paused: Boolean, running: Boolean, claude: Boolean) = when {
            recording -> RECORDING
            paused -> PAUSED
            running -> RUNNING
            claude -> CLAUDE
            else -> IDLE
        }
    }
}

/**
 * When the floating buttons fold by themselves: as a macro starts and as Claude takes control. Only
 * the start folds them, so buttons the user opens afterwards (to press ■) stay open. When both are
 * over they come back: always after a macro, after Claude alone only if they were open before.
 */
class AutoFold {
    private var macro = false
    private var busy = false
    private var reopen = false

    /** The state now; returns true to fold, false to unfold, null to leave the buttons as they are. */
    fun update(running: Boolean, claude: Boolean, folded: Boolean): Boolean? {
        val macroStarted = running && !macro
        macro = running
        if (running || claude) {
            val first = !busy
            if (first) { busy = true; reopen = !folded }
            if (macroStarted) reopen = true
            return if (first || macroStarted) true else null
        }
        if (!busy) return null
        busy = false
        return if (reopen) false else null
    }
}

/**
 * Whether Claude is controlling the game through the phone connector: from the start of a call
 * that looks at or touches the screen until [HOLD_MS] after the last one ended (calls come one
 * at a time, with pauses while Claude thinks). Times are passed in, in ms of one monotonic clock.
 */
class ClaudeControl {
    @Volatile private var inCall = false
    @Volatile private var lastEnd: Long? = null

    /** A call to tool [name] starts; false when that tool doesn't count. */
    fun begin(name: String): Boolean {
        if (name !in TOOLS) return false
        inCall = true
        return true
    }

    /** The counted call ended. A [clear] while it ran wins: nothing is kept. */
    fun end(now: Long) {
        if (!inCall) return
        lastEnd = now
        inCall = false
    }

    fun clear() {
        inCall = false
        lastEnd = null
    }

    fun active(now: Long): Boolean = inCall || lastEnd?.let { now - it < HOLD_MS } == true

    companion object {
        const val HOLD_MS = 60_000L
        /** The tools that look at or touch the screen. Status checks and macro files don't count. */
        val TOOLS = setOf("screenshot", "zoom", "wake_screen", "tap", "swipe", "back", "wait", "walk",
            "read_text", "find_template", "save_template", "launch_game")
    }
}
