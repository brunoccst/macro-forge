package macroforge

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/**
 * A macro defined as data (a .yaml file) instead of code.
 *
 *   name: grind-battles
 *   description: ...
 *   picture_folders: [battle]           # picture folders besides "common" (and the user's own)
 *   params:  {battles: {default: 10, help: "..."}}
 *   screens: [battle_result, battle_command, field]   # priority order
 *   define_screens: {my_screen: {require: [my_template]}}   # optional, for your own screens
 *   unknown_timeout_s: 45
 *   setup:   [actions]                   # once at the start
 *   handlers: {field: [actions], battle_command: [actions]}
 *   unknown: [actions]                   # when no screen matches
 *
 * Actions (one key each):
 *   tap: template_name | {x: expr, y: expr}      tap_exact: {x: expr, y: expr}
 *   drag: {from: [x, y], to: [x, y], ms: expr}    walk: {dir: expr, ms: expr}   (-1 left, 1 right, 'up', 'down')
 *   back: true        wait: seconds        launch: package        log: "text {expr}"
 *   status: "text {expr}"       (log it and show it on the live log: what the macro is doing now)
 *   set: {var: expr, ...}       count: stat_name        stop: "text {expr}"
 *   got: "reward text {expr}"   (items it names, "Gold Coin x5", go in the outcome message) | got: {item: "text", n: expr}
 *   if: expr  then: [actions]  else: [actions]          repeat: {times: expr, do: [actions]}
 *   reset_view: true            (forget the last view for view_moved())
 *   replay: recording-name      (play a recorded run again: Replay.kt; made by the app for each recording)
 *   fight: skill_       (fight the battle on screen until the field is back, with skills from params
 *                        skill_1..skill_4 = auto|1-4; sets `outcome` to won/lost/none; stops on a wipe)
 *   run: watch-ad | {macro: watch-ad, params: {ad_wait_s: expr}, until: [shop]}
 *                       (run another macro here, then go on: the basic macros are made for this. It ends
 *                        with its own stop, or when one of [until] (this macro's screens) has stayed in front for about 3 seconds, with no
 *                        commercial between; sets
 *                        `result` to how it ended. A stop request or a safety stop ends this macro too.
 *                        This macro takes over the options of every macro it runs, as "<macro>.<option>"
 *                        (battle.skill_1), with no need to declare them: see [InnerParams])
 *   uses: [battle]      (top level, optional: macros it runs some other way, to take over their options too)
 *   ...                 (any step of the game's plugin, game.yaml `plugin:`: see logic/GamePlugin.kt)
 *
 * The steps run in logic/FlowRun.kt, which ships in the downloadable logic pack (see Logic.kt).
 *
 * Expression functions: found('t'), captured('t'), text_has('s'), text_x('s', x0, y0, x1, y1), text_y('s', x0, y0, x1, y1), screen_text(y0, y1), game_in_front(), ad_in_front(), on_wifi(), view_moved(), now(), pick(i, a, b, ...)
 */
class FlowScenario(val spec: Map<String, Any?>, val source: String,
                   /** Saved by Claude through the phone connector, not from the macro library: listed under Custom. */
                   val custom: Boolean = false) : Scenario() {
    override val name = spec["name"] as? String ?: throw IllegalArgumentException("$source: missing name")
    override val description = spec["description"] as? String ?: ""
    /** The group the file asks for: for a custom macro, where it belongs once it's published to the library. */
    val declaredGroup = spec["group"] as? String ?: "other"
    override val group = if (custom) Groups.CUSTOM else declaredGroup
    /** The recording this macro replays ([RecordedRuns]), or null: it is a macro file. */
    val recorded: String? = spec["recorded"] as? String
    override val icon = spec["icon"] as? String ?: ""
    /** `picture_folders:`, or `templates:`, its old name (macros saved on a phone, and packs built for older apps). */
    override val templateFolders: List<String> = list(spec["picture_folders"] ?: spec["templates"]).map { it.toString() }
    /** The options this macro declares itself. */
    val ownParams: Map<String, Param> = map(spec["params"]).entries.associate { (k, v) ->
        val m = mapOrNull(v)
        val choices = list(m?.get("choices")).map { Expr.str(it) }
        // an option that follows a global parameter starts as "global" unless it says otherwise
        val global = m?.get("global")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val default = m?.get("default") ?: if (m != null && global != null) Globals.VALUE else v
        val type = m?.get("type")?.toString() ?: if (default is Boolean) "bool" else "text"
        k.toString() to Param(Expr.str(default), m?.get("help")?.toString() ?: "", choices, type, m?.get("show_if")?.toString(),
            beside = m?.get("beside")?.toString(), global = global,
            section = m?.get("section")?.toString()?.trim()?.takeIf { it.isNotEmpty() })
    }.let { declared ->
        // a routine gets one switch per step, "Include <step>" (see [Routine.switchKey]), unless it declares that option itself
        val switches = LinkedHashMap<String, Param>()
        for (rs in parseRoutineSteps(spec)) {
            val key = Routine.switchKey(rs.macro)
            if (key !in declared && key !in switches) switches[key] = Param("true", "Include ${rs.macro.trim('{', '}', ' ')}", type = "bool")
        }
        // ... and from / to, to run only some of its steps (see [Routine.partRun]), unless it declares them itself
        val range = LinkedHashMap<String, Param>()
        if (parseRoutineSteps(spec).isNotEmpty()) for ((k, help) in listOf(
            "from" to "First step to run (its number or name). Empty: the first.", "to" to "Last step to run (its number or name). Empty: the last.")) {
            if (k !in declared) range[k] = Param("", help)
        }
        declared + switches + range
    }
    /**
     * The options taken over from the macros it runs (battle.skill_1, ...): set by [InnerParams.link]
     * once every macro is loaded, so this macro keeps its own settings for them.
     */
    var innerParams: Map<String, Param> = emptyMap()
        internal set
    override val params: Map<String, Param> get() = ownParams + innerParams
    override val screens: List<String> = list(spec["screens"]).map { it.toString() }
    /**
     * A routine: other macros run one after another (steps: [start-game, daily-ads, ...]). A step
     * can also be {macro, params}: the macro, or "{option}" for the one picked in the routine's
     * option, with options for it ("{option}" in a value: that option's value); see [Routine.fill].
     */
    val routineSteps: List<RoutineStep> = parseRoutineSteps(spec)
    /** The routine's steps by macro name (as written: "{option}" for a picked one). */
    val steps: List<String> = routineSteps.map { it.macro }
    /**
     * A routine's steps the rest depends on (`required: [start-game]`): when one of them fails
     * ([Routine.failed]), the steps after it are skipped, except the [always] ones.
     */
    val required: Set<String> = list(spec["required"]).map { it.toString() }.toSet()
    /** A routine's steps that still run after a required step failed (`always: [stop-game]`). */
    val always: Set<String> = list(spec["always"]).map { it.toString() }.toSet()
    override val unknownTimeoutS = (spec["unknown_timeout_s"] as? Number)?.toDouble() ?: 45.0
    override val maxVisits: Map<String, Int> = map(spec["max_visits"]).entries.mapNotNull { (k, v) ->
        (v as? Number)?.toInt()?.let { k.toString() to it } }.toMap()
    val screenDefs: Map<String, ScreenDef> = map(spec["define_screens"]).entries.associate { (k, v) ->
        val m = mapOrNull(v)
        k.toString() to ScreenDef(k.toString(), list(m?.get("require")).map { it.toString() }, list(m?.get("reject")).map { it.toString() })
    }
    private fun parseRoutineSteps(spec: Map<String, Any?>): List<RoutineStep> = list(spec["steps"]).map { s ->
        mapOrNull(s)?.let { m -> RoutineStep(m["macro"].toString(), map(m["params"]).entries.associate { (k, v) -> k to Expr.str(v) }) }
            ?: RoutineStep(s.toString(), emptyMap())
    }
    private val handlers = map(spec["handlers"]).entries.associate { (k, v) -> k.toString() to list(v) }

    /** Steps the loaded logic doesn't know (a macro written for newer logic): it can't run here. */
    val unsupported: List<String> get() = Logic.current().entry.actions.let { known -> buildList {
        fun walk(actions: Any?) {
            for (a in list(actions)) {
                val m = mapOrNull(a) ?: continue
                m.keys.firstOrNull { it in known }?.let { k ->
                    when (k) {
                        "if" -> { walk(m["then"]); walk(m["else"]) }
                        "repeat" -> walk(map(m["repeat"])["do"])
                        else -> {}
                    }
                } ?: add(m.keys.joinToString())
            }
        }
        walk(spec["setup"]); walk(spec["unknown"]); handlers.values.forEach { walk(it) }
    }.distinct() }

    /**
     * The macros this one runs (for the app: what it's built from, and whose options it takes over):
     * its `run:` steps, a routine's steps, the basic macros its own steps run in code (e.g. a
     * game step that fights with the battle macro: [LogicEntry.stepUses]) and any it names
     * under `uses:`.
     */
    val uses: List<String>
    /** By macro it runs: the params every one of its `run:` steps gives it (the caller sets them, not the user). */
    val givenTo: Map<String, Set<String>>

    init {
        val stepUses = Logic.current().entry.stepUses
        val found = ArrayList<String>()
        val given = LinkedHashMap<String, Set<String>>()
        fun walk(actions: Any?) {
            for (a in list(actions)) {
                val m = mapOrNull(a) ?: continue
                when {
                    "if" in m -> { walk(m["then"]); walk(m["else"]) }
                    "repeat" in m -> walk(map(m["repeat"])["do"])
                    "run" in m -> {
                        val target = runTarget(m["run"])
                        found += target
                        val keys = map(mapOrNull(m["run"])?.get("params")).keys
                        given[target] = given[target]?.intersect(keys) ?: keys
                    }
                    else -> m.keys.forEach { k -> stepUses[k]?.let { found += it; it.forEach { u -> given[u] = emptySet() } } }
                }
            }
        }
        walk(spec["setup"]); walk(spec["unknown"]); handlers.values.forEach { walk(it) }
        // a macro picked in an option ("{dungeon}") is only known when the routine runs
        found += steps.filter { '{' !in it }
        found += list(spec["uses"]).map { it.toString() }
        uses = found.distinct()
        givenTo = given
    }

    /** Runs the steps: made by the loaded logic pack each time the macro starts (see Logic.kt). */
    private var engine: FlowEngine? = null

    override fun setup(ctx: Context) {
        engine = Logic.current().entry.engine(this).also { it.setup(ctx) }
    }

    override fun onScreen(ctx: Context, screen: String) = engine!!.onScreen(ctx, screen)
    override fun onUnknown(ctx: Context) = engine!!.onUnknown(ctx)

    companion object {
        /** The game's own activity; a commercial plays in another activity of the game's package. */
        val GAME_ACTIVITY: String get() = GameProfile.current.activity


        /** `run: name` or `run: {macro: name, ...}` -> name. */
        fun runTarget(v: Any?): String = (mapOrNull(v)?.get("macro") ?: v).toString()

        // also used by the logic pack's FlowRun: their signatures are part of the shell's API
        @Suppress("UNCHECKED_CAST")
        fun mapOrNull(v: Any?): Map<String, Any?>? = (v as? Map<*, *>)?.let { it as Map<String, Any?> }
        fun map(v: Any?): Map<String, Any?> = mapOrNull(v) ?: emptyMap()

        fun list(v: Any?): List<Any?> = when (v) { null -> emptyList(); is List<*> -> v; else -> listOf(v) }

        /** Params arrive as text: make numbers numbers and true/false booleans. */
        fun typed(v: String): Any = v.trim().let { t ->
            t.toDoubleOrNull() ?: when (t.lowercase()) { "true", "yes", "on" -> true; "false", "no", "off" -> false; else -> t }
        }

        @Suppress("UNCHECKED_CAST")
        fun parse(text: String, source: String, custom: Boolean = false): FlowScenario {
            val spec = mapOrNull(Load(LoadSettings.builder().build()).loadFromString(text))
                ?: throw IllegalArgumentException("$source: not a macro file")
            return FlowScenario(spec, source, custom)
        }
    }
}

/** One step of a routine: the macro (or "{option}": the one picked in that option) and the options it gets. */
data class RoutineStep(val macro: String, val params: Map<String, String>)
