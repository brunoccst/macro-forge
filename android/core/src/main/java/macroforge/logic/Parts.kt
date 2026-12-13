package macroforge.logic

/**
 * Part runs: a macro made of numbered parts (the maps of a dungeon, the worlds of a side dimension)
 * can be asked to do only some of them. The options, read from the macro's params:
 *
 *  - `from` / `to`: a part's number (1-based) or one of its names; empty = the first / the last.
 *  - `repeat`: how many passes over the chosen part (1 = one pass). Only for a single part.
 *  - `dry_run`: walk the fixed route and stop at each stop, but never tap it.
 *
 * This object only reads and words things; the macro's own logic walks and checks. Docs: writing-macros.md, "Run a part".
 */
object Parts {
    /** A parsed part run. [from] and [to] are 0-based indexes. */
    data class Range(
        val from: Int, val to: Int, val total: Int, val repeat: Int, val dryRun: Boolean,
        /** `from` was given. */ val fromGiven: Boolean,
        /** `to` was given. */ val toGiven: Boolean,
    ) {
        /** Any option asks for less than the whole macro. */
        val partial: Boolean get() = fromGiven || toGiven || repeat > 1 || dryRun
        /** The run stops on part [to] before taking its exit (the party stays there, ready for another pass). */
        val stopsBeforeExit: Boolean get() = toGiven || repeat > 1
        /** A pass begins on a part that is not the first: the macro must never enter (no key spent). */
        val neverEnters: Boolean get() = from > 0
        fun label(): String = "maps ${from + 1}-${to + 1}"
    }

    /** Result of [parse]: either a [Range] or the [error] to stop with. */
    data class Parsed(val range: Range?, val error: String?)

    private fun isOn(v: String?) = v?.trim()?.lowercase() in setOf("1", "true", "yes", "on", "y")

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    /** One option's value to a 0-based index: a number (1-based) or a name (exact, else the only one that contains it); null if none. */
    fun index(value: String, names: List<List<String>>): Int? {
        val v = value.trim().removeSuffix(".0")
        v.toIntOrNull()?.let { return if (it in 1..names.size) it - 1 else null }
        val n = norm(v)
        if (n.isEmpty()) return null
        names.indexOfFirst { l -> l.any { norm(it) == n } }.takeIf { it >= 0 }?.let { return it }
        val hits = names.indices.filter { i -> names[i].any { norm(it).contains(n) } }
        return hits.singleOrNull()
    }

    /** Read the part options of [params] for a macro whose parts have these [names] (each part: its names). */
    fun parse(params: Map<String, String>, names: List<List<String>>): Parsed {
        val total = names.size
        fun one(key: String, default: Int): Pair<Int, String?> {
            val raw = params[key]?.trim().orEmpty()
            if (raw.isEmpty() || raw.lowercase() in setOf("first", "last", "all")) return default to null
            val i = index(raw, names) ?: return default to "$key \"$raw\" is not one of the $total parts (numbers 1-$total or a name)"
            return i to null
        }
        val fromRaw = params["from"]?.trim().orEmpty().lowercase()
        val toRaw = params["to"]?.trim().orEmpty().lowercase()
        val fromGiven = fromRaw.isNotEmpty() && fromRaw !in setOf("first", "all")
        val toGiven = toRaw.isNotEmpty() && toRaw !in setOf("last", "all")
        val (from, e1) = one("from", 0)
        if (e1 != null) return Parsed(null, e1)
        val (to, e2) = one("to", total - 1)
        if (e2 != null) return Parsed(null, e2)
        if (from > to) return Parsed(null, "from (part ${from + 1}) is after to (part ${to + 1})")
        val repeat = params["repeat"]?.trim()?.removeSuffix(".0")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        if (repeat > 1 && from != to) return Parsed(null, "repeat needs one part: set from and to to the same part")
        val dry = isOn(params["dry_run"])
        // a stop taken in one pass is gone in the next: only a pass that taps nothing can be repeated
        if (repeat > 1 && !dry) return Parsed(null, "repeat needs dry_run on (a chest or pickup already taken is gone in the next pass)")
        return Parsed(Range(from, to, total, repeat, dry, fromGiven, toGiven), null)
    }

    /** The message to stop with when the party is on part [current] (0-based, null: not on any part) but the run starts at [range]'s `from`. */
    fun startError(range: Range, current: Int?, kind: String = "map"): String? = when {
        current == null -> if (range.neverEnters) "part run from $kind ${range.from + 1}: the party is not inside, nothing entered (no key spent)" else null
        current != range.from && (range.fromGiven) -> "party is on $kind ${current + 1}, not $kind ${range.from + 1}"
        else -> null
    }

    /** The run's outcome line: "part run: maps 2-2, pass 1/3, dry run". */
    fun outcome(range: Range, pass: Int, kind: String = "map"): String =
        "part run: ${kind}s ${range.from + 1}-${range.to + 1}, pass $pass/${range.repeat}" + if (range.dryRun) ", dry run" else ""

    /** The log line for a stop a dry run reached but did not tap. */
    fun dryStop(what: String, n: Int, total: Int, x: Double, y: Double, seen: Boolean?): String =
        "dry run: $what $n/$total at (${"%.3f".format(java.util.Locale.ROOT, x)}, ${"%.3f".format(java.util.Locale.ROOT, y)}): " +
            when (seen) { true -> "! seen"; false -> "! not seen"; null -> "reached, not tapped" }
}
