package macroforge

import android.content.Context

/**
 * Global parameters: options many macros share, set once on System → Settings → Global parameters
 * instead of on one macro the others take them from (e.g. the party to use, the skill for each
 * party slot). The game declares them in game.yaml `globals:` (docs/game-profile.md); the macro
 * pack's copy wins over the one the app was built with, so a new global reaches the phone with the pack.
 *
 * A macro option follows one with `global: <key>` in its params. It then has one more value,
 * "global" ([VALUE], its default unless it says otherwise): while set to it, the option takes the
 * global parameter's value at run time ([fill]). Any other value is the macro's own and wins, so
 * each macro still keeps its own config.
 */
object Globals {
    /** The option value that means "use the global parameter". */
    const val VALUE = "global"
    private const val PREFS = "global_params"

    @Volatile private var app: Context? = null
    @Volatile private var cached: Pair<String, Map<String, Param>>? = null

    /** Remember the app, for [fill] (call before runs and when the app starts). */
    fun init(c: Context) { app = c.applicationContext }

    /** The global parameters the game declares: the macro pack's game.yaml, else the app's own. */
    fun defs(c: Context): Map<String, Param> {
        val text = runCatching { MacroLibrary.files(c).open("game.yaml").bufferedReader().use { it.readText() } }.getOrNull()
            ?: return GameProfile.current.globals
        cached?.let { (t, d) -> if (t == text) return d }
        val d = runCatching { GameProfile.parse(text).globals }.getOrNull() ?: return GameProfile.current.globals
        cached = text to d
        return d
    }

    /** What the user set on the Global parameters page (only the ones changed from their defaults). */
    fun saved(c: Context): Map<String, String> = MacroParams.decode(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("values", "").orEmpty())

    /** The value of the global parameter [key] now: as set, else its default; null when the game has no such global. */
    fun value(c: Context, key: String): String? {
        val p = defs(c)[key] ?: GameProfile.current.globals[key] ?: return null
        return saved(c)[key] ?: p.default
    }

    fun set(c: Context, key: String, value: String) {
        val all = saved(c) + (key to value)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("values", MacroParams.encode(all)).apply()
        MacroLog.i("global parameter $key = $value")
    }

    /**
     * [values] with every option of [params] that is set to "global" replaced by its global
     * parameter's value (one whose global the game doesn't have: its first choice, else empty).
     */
    fun fill(params: Map<String, Param>, values: Map<String, String>): Map<String, String> {
        if (values.none { it.value.trim() == VALUE }) return values
        val c = app
        return values.mapValues { (k, v) ->
            if (v.trim() != VALUE) return@mapValues v
            val p = params[k]
            val g = p?.global ?: return@mapValues v
            c?.let { value(it, g) } ?: GameProfile.current.globals[g]?.default ?: p.choices.firstOrNull { it != VALUE } ?: ""
        }
    }

    /** One option of one macro that has its own value instead of following a global parameter. */
    data class Override(val macro: String, val option: String, val global: String, val value: String)

    /**
     * The options of [macros] that follow a global parameter ([key], or any when null) but hold
     * their own value instead of "global". [saved] = a macro's saved options. An option takes its
     * saved value, else its default (a macro can default to a fixed value). An option taken over
     * from an inner macro counts only when the outer macro saved its own copy: unset, it follows
     * the inner macro's, which is listed under that macro.
     */
    fun overrides(macros: Collection<Scenario>, key: String?, saved: (String) -> Map<String, String>): List<Override> {
        val out = ArrayList<Override>()
        for (s in macros) {
            val own = saved(s.name)
            for ((k, p) in s.params) {
                val g = p.global ?: continue
                if (key != null && g != key) continue
                val v = own[k] ?: (if (p.from != null) continue else p.default)
                if (v.trim() != VALUE) out += Override(s.name, k, g, v.trim())
            }
        }
        return out
    }

    /** [overrides] of the macros installed on the phone. */
    fun overrides(c: Context, key: String? = null): List<Override> =
        overrides(Scenarios.all(c), key) { MacroParams.load(c, it) }

    /**
     * Put every option that follows [key] (every global when null) back on "global", in every
     * macro: saved explicitly, because a default isn't always "global" and deleting the saved value
     * would bring that default back. Nothing else changes. Returns how many options were reset.
     */
    fun resetAll(c: Context, key: String? = null): Int {
        val found = overrides(c, key)
        for ((macro, list) in found.groupBy { it.macro }) {
            MacroParams.save(c, macro, MacroParams.load(c, macro) + list.associate { it.option to VALUE })
        }
        MacroLog.i("macros reset to global${key?.let { " ($it)" }.orEmpty()}: ${found.size} option(s) in ${found.map { it.macro }.toSet().size} macro(s)")
        return found.size
    }

    /** How the app shows the "global" choice of [p]: "Global (4)". */
    fun label(c: Context, p: Param): String = p.global?.let { g -> value(c, g)?.let { "Global ($it)" } } ?: "Global"
}
