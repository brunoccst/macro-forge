package macroforge

/**
 * How a routine (`steps:`) goes on after one of its steps: every step runs, whatever the one
 * before it did, unless a step the routine marks `required:` fails. Then the steps after it
 * are skipped (they'd only time out one after another without what it does, e.g. a game that
 * didn't open), except the ones marked `always:` (e.g. the one that turns the game off).
 * A step the user switched off ([switchKey]) is skipped and listed as "skipped (off)".
 * The options `from` and `to` run only the steps from one to another ([partRun]); the steps
 * before `from` are skipped and the routine ends after `to` (not even an `always:` step runs).
 * A `required:` step before `from` runs all the same ([runsFirst]).
 */
object Routine {
    /** A picked step whose option says this runs nothing. */
    const val NONE = "none"

    /**
     * The routine option that switches a step on or off ("Include <step>", on by default): its key
     * is `include_` and the step's macro name, or its option name for a picked step ("{dungeon}").
     */
    fun switchKey(macro: String) = "include_" + macro.trim('{', '}', ' ')

    /** Whether the user switched [step] off in the routine's [options]. */
    fun isOff(step: RoutineStep, options: Map<String, String>) = options[switchKey(step.macro)]?.trim()?.lowercase() == "false"

    /**
     * The macro and the options a routine step runs with, the routine's [options] filled in:
     * "{dungeon}" becomes the macro picked in the option dungeon, and so do "{...}" in the step's
     * params. Null: nothing picked (empty or [NONE]), the step is left out.
     */
    fun fill(step: RoutineStep, options: Map<String, String>): Pair<String, Map<String, String>>? {
        fun f(t: String) = Regex("""\{([A-Za-z0-9_.\-]+)\}""").replace(t) { options[it.groupValues[1]]?.trim() ?: it.value }
        val name = f(step.macro).trim()
        if (name.isEmpty() || name == NONE) return null
        return name to step.params.mapValues { f(it.value) }
    }

    /**
     * The names a user can give `from` / `to` for each of a routine's [steps]: its number, the
     * name it is written with ("{dungeon}" is "dungeon", the option's name), and the macro it runs
     * now (the one picked in that option).
     */
    fun partNames(steps: List<RoutineStep>, options: Map<String, String>): List<List<String>> =
        steps.map { s -> listOfNotNull(s.macro.trim('{', '}', ' '), fill(s, options)?.first).distinct() }

    /** The steps a routine runs: [from] to [to] (0-based, both included), or the [error] to stop with. */
    data class Range(val from: Int, val to: Int, val partial: Boolean, val error: String? = null)

    /**
     * The steps the routine's options `from` and `to` ask for: a step's number (1-based) or name
     * ([partNames]), empty = the first / the last. (The shell cannot use the logic pack's Parts.)
     */
    fun partRun(steps: List<RoutineStep>, options: Map<String, String>): Range {
        val names = partNames(steps, options)
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        fun one(key: String, default: Int): Pair<Int, Boolean>? {
            val raw = options[key]?.trim().orEmpty().removeSuffix(".0")
            if (raw.isEmpty() || raw.lowercase() in setOf("first", "last", "all")) return default to false
            raw.toIntOrNull()?.let { return if (it in 1..names.size) (it - 1 to true) else null }
            val n = norm(raw)
            val hits = names.indices.filter { i -> names[i].any { norm(it) == n } }.ifEmpty { names.indices.filter { i -> names[i].any { norm(it).contains(n) } } }
            return hits.singleOrNull()?.let { it to true }
        }
        val from = one("from", 0) ?: return Range(0, 0, true, "from \"${options["from"]}\" is not one of the ${names.size} steps (numbers 1-${names.size} or a name)")
        val to = one("to", names.size - 1) ?: return Range(0, 0, true, "to \"${options["to"]}\" is not one of the ${names.size} steps (numbers 1-${names.size} or a name)")
        if (from.first > to.first) return Range(0, 0, true, "from (step ${from.first + 1}) is after to (step ${to.first + 1})")
        return Range(from.first, to.first, from.second || to.second)
    }

    /**
     * The `required:` steps before `from` that run all the same (0-based), so a run that starts
     * further on still has what they do (e.g. the game open). None when the user switched them
     * off, or when no step from `from` to `to` would run but `always:` ones (e.g. only the one
     * that turns the game off).
     */
    fun runsFirst(steps: List<RoutineStep>, options: Map<String, String>, range: Range, required: Set<String>, always: Set<String>): Set<Int> {
        fun name(i: Int) = if (isOff(steps[i], options)) null else fill(steps[i], options)?.first
        if (range.error != null || (range.from..range.to).none { i -> name(i).let { it != null && it !in always } }) return emptySet()
        return (0 until range.from).filter { name(it) in required }.toSet()
    }

    /** A step's stop reason that counts as failed: it got stuck, crashed, or said `stop: "failed: ..."`. */
    fun failed(reason: String) = RunStats.classify(reason).let { it == RunStats.Outcome.STUCK || it == RunStats.Outcome.ERROR }

    /**
     * Whether [step] runs, given why the routine is skipping (null: it isn't): the [always]
     * steps run anyway.
     */
    fun runs(step: String, skipping: String?, always: Set<String>) = skipping == null || step in always

    /**
     * Why the routine skips its remaining steps after [step] ended on [reason] (an unknown
     * macro: null [reason]); null = it goes on.
     */
    fun skipAfter(step: String, reason: String?, required: Set<String>): String? = when {
        step !in required -> null
        reason == null -> "$step is not installed"
        failed(reason) -> "$step failed"
        else -> null
    }

    /**
     * Whether the routine runs its [recovery] macro (game.yaml `recovery_macro`, "" = none) after
     * [step]: between every pair of steps, whatever the step ended on, so the next one always
     * starts on the same screen. Not when the routine is already skipping, when no step
     * ([moreSteps]: up to `to`) follows, or after the recovery itself.
     */
    fun recoversAfter(step: String, skipping: String?, recovery: String, moreSteps: Boolean) =
        recovery.isNotEmpty() && step != recovery && skipping == null && moreSteps
}
