package macroforge

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/**
 * The game this app plays, from `game.yaml` at the top of the repo (docs/game-profile.md). The
 * build bakes the file into the app ([BuildConfig.GAME_YAML]), so the app's own code never names
 * the game: it asks [current]. The logic pack may read a newer copy from the macro pack.
 */
data class GameProfile(
    /** The game's name, used in logs. */
    val name: String,
    /** This app's name. */
    val appName: String,
    /** One line under the app's name. */
    val tagline: String,
    /** A few sentences on the Home page: what the app does. */
    val about: String,
    /** The game's Android package. */
    val packageName: String,
    /** The game's own activity: the same package with another activity in front is a commercial. */
    val activity: String,
    /** The GitHub repo ("owner/name") that hosts this app's code, builds and packs. */
    val repo: String,
    /** The game plugin: the Kotlin object (full name) with the game's own macro steps, or "" for none. */
    val plugin: String = "",
    /** The relay setup guide's web address, or "" for the repo's relay/README.md. */
    val relayGuide: String = "",
    /** The name the phone's Wireless debugging list shows for this app's pairing, or "" for [appName]. */
    val adbName: String = "",
    /** Words that mean an offer to pay: never tapped (lowercase). */
    val purchaseWords: List<String>,
    /** Words that mean premium currency: taps there need the user's OK (lowercase). */
    val premiumWords: List<String>,
    /** The currency nothing may spend or buy ([SpendGuard]); [premiumWords] when game.yaml names none (lowercase). */
    val guardedWords: List<String> = premiumWords,
    /** Templates that show that currency's picture beside a price ([SpendGuard]); one not captured yet is skipped. */
    val guardedPictures: List<String> = emptyList(),
    /**
     * Words that show the premium currency on screen is a reward being received (a commercial's
     * reward, a login bonus), not spent: with one of them on screen, [premiumWords] don't ask (lowercase).
     * [purchaseWords] and irreversible buttons still count.
     */
    val rewardWords: List<String> = emptyList(),
    /** The template that shows the game's shop is open (purchase guard), or "" for none. */
    val shopScreen: String,
    /** The template of the shop's close button, or "". */
    val shopClose: String,
    /** Templates a macro may tap while the shop is open (free offers, their dialogs, the close button). */
    val shopSafe: Set<String>,
    /** How the app groups macros (a macro's `group:`), in tab order. */
    val groups: List<Group>,
    /** What Claude is told about this game (the connector's instructions). */
    val claude: Claude,
    /** How run reports are shown (the outcome card, Statistics). */
    val reports: Reports = Reports("", emptyList()),
    /**
     * The global parameters (System → Settings → Global parameters): options many macros share,
     * set once for all of them (e.g. a party, a skill per slot). A macro option follows one with
     * `global: <key>` while it is set to "global" ([Globals]). In game.yaml order.
     */
    val globals: Map<String, Param> = emptyMap(),
    /** The game's daily reset, in minutes after midnight UTC (`daily_reset: "15:00"`), or null if game.yaml has none. */
    val dailyResetUtcMin: Int? = null,
    /** The macro a routine runs after one of its steps fails (`recovery_macro: some-macro`), or "" for none. */
    val recoveryMacro: String = "",
    /** What a walk that stops in front of a "!" may answer by itself (`blockers:`), see [Blockers]. */
    val blockers: Blockers = Blockers(),
    /** What a recording of a manual run keeps besides the touches (`recording:`), see [Recording]. */
    val recording: Recording = Recording(),
    /** What replaying a recorded run needs from the game (`replay:`), see [Replay]. */
    val replay: Replay = Replay(),
) {
    /**
     * How a recorded run is replayed (the `replay` step, docs/recording.md): [battleMacro] is the macro that
     * fights a battle the recording doesn't have, and [battleScreen] the screen (a name from the macros' `screens`)
     * that shows a battle is on. Without them a replay stops when a battle starts that isn't in the recording.
     */
    data class Replay(val battleMacro: String = "", val battleScreen: String = "")

    /**
     * What a recording (Recorder.kt) keeps besides the touches: a frame of the screen every [frameMs],
     * the screen's text lines that match one of [text] (regular expressions, case ignored: e.g. the
     * banner that shows an item was picked up), and the frames whose text matches one of [mapViews]
     * (an area map the player opened), kept as map views. [mapViewTemplates] are template names: a frame
     * that shows one of them is a map view too (for a map that shows no words, only a mark). Without `recording:` in game.yaml the defaults apply.
     */
    data class Recording(
        val frameMs: Long = 500,
        val text: List<String> = listOf("obtained", "received", "acquired"),
        val mapViews: List<String> = listOf("area map", "world map"),
        val mapViewTemplates: List<String> = emptyList(),
    ) {
        private fun matcher(patterns: List<String>) = patterns.mapNotNull { runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull() }
        private val textRx by lazy { matcher(text) }
        private val mapRx by lazy { matcher(mapViews) }
        fun matchesText(line: String) = textRx.any { it.containsMatchIn(line) }
        fun matchesMap(line: String) = mapRx.any { it.containsMatchIn(line) }
    }

    /**
     * Questions the game asks when the party stops in front of something that blocks a street (a "!"
     * bubble above it). [bubble] are the templates of that "!"; a question whose text holds a rule's
     * [Rule.phrase] is answered by tapping the rule's [Rule.button]. A rule with an [Rule.option] only
     * counts while the running macro has that option switched on (items the game uses up).
     */
    data class Blockers(val bubble: List<String> = emptyList(), val rules: List<Rule> = emptyList()) {
        data class Rule(val phrase: String, val button: String, val option: String = "")
    }

    /** The run reports macros write: [title] of the Statistics section, [fields] in line order. */
    data class Reports(val title: String, val fields: List<ReportField>)

    /**
     * One field of a run report: [show] in a report's line ({value}; a switch shows it when on),
     * [total] in the totals (a switch counts, a number adds up, with [of] "x of y", a text counts
     * each value as {Value}), [card] also on the outcome card; [duration]: seconds shown as a time.
     */
    data class ReportField(val key: String, val show: String = "", val total: String = "", val of: String = "",
                           val card: String = "", val duration: Boolean = false)

    data class Group(val id: String, val title: String, val icon: String)

    data class Claude(
        /** Extra "How to work" lines about the game (how the party moves, which macros to use). */
        val howToWork: List<String>,
        /** Examples of premium currency, for the safety rule ("gems, paid coins"). */
        val premiumExamples: String,
        /** An installed macro that is a complete example of the format. */
        val exampleMacro: String,
        /** An example reward text for got: ("Gold x5"). */
        val rewardExample: String,
        /** Extra lines for the macro format: the game's own steps, built-in screens. */
        val format: List<String>,
    )

    /** Words that mean the game wants something bought: [purchaseWords] and [premiumWords]. */
    val buyWords: List<String> get() = purchaseWords + premiumWords

    /** The device name the Wireless debugging pairing carries. */
    val pairingName: String get() = adbDeviceName(adbName.ifBlank { appName })

    /** The repo's web address. */
    val repoUrl: String get() = "https://github.com/$repo"

    companion object {
        /**
         * [name] as the pairing's device name. Android shows only the text before the first space (a
         * no-break space counts too), so spaces become hyphens; characters other than letters, digits
         * and `. _ -` are dropped.
         */
        fun adbDeviceName(name: String): String =
            name.replace(Regex("[\\s\\p{Z}]+"), "-").replace(Regex("[^\\p{L}\\p{N}._-]"), "")
                .replace(Regex("-{2,}"), "-").trim('-').ifEmpty { "macroforge" }

        /** The profile this app was built with. */
        val current: GameProfile by lazy { parse(BuildConfig.GAME_YAML) }

        /** The profile in [text] (game.yaml). Missing keys are empty, never another game's values. */
        fun parse(text: String): GameProfile {
            val y = runCatching { Load(LoadSettings.builder().build()).loadFromString(text) as? Map<*, *> }.getOrNull()
                ?: throw IllegalArgumentException("game.yaml: not a map of keys")
            fun map(v: Any?) = v as? Map<*, *> ?: emptyMap<Any, Any>()
            fun str(v: Any?) = v?.toString()?.trim().orEmpty()
            fun list(v: Any?) = (v as? List<*>)?.map { it.toString() }.orEmpty()
            val safety = map(y["safety"])
            val claude = map(y["claude"])
            return GameProfile(
                name = str(y["name"]),
                appName = str(y["app_name"]),
                tagline = str(y["tagline"]),
                about = str(y["about"]),
                packageName = str(y["package"]),
                activity = str(y["activity"]),
                repo = str(y["repo"]),
                plugin = str(y["plugin"]),
                relayGuide = str(y["relay_guide"]),
                adbName = str(y["adb_name"]),
                purchaseWords = list(safety["purchase_words"]).map { it.lowercase() },
                premiumWords = list(safety["premium_words"]).map { it.lowercase() },
                guardedWords = list(safety["guarded_words"] ?: safety["premium_words"]).map { it.lowercase() },
                guardedPictures = list(safety["guarded_pictures"]),
                rewardWords = list(safety["reward_words"]).map { it.lowercase() },
                shopScreen = str(safety["shop_screen"]),
                shopClose = str(safety["shop_close"]),
                shopSafe = list(safety["shop_safe"]).toSet(),
                groups = (y["groups"] as? List<*>).orEmpty().map { g -> map(g).let { Group(str(it["id"]), str(it["title"]), str(it["icon"])) } },
                claude = Claude(
                    howToWork = list(claude["how_to_work"]),
                    premiumExamples = str(claude["premium_examples"]),
                    exampleMacro = str(claude["example_macro"]),
                    rewardExample = str(claude["reward_example"]),
                    format = list(claude["format"]),
                ),
                reports = map(y["reports"]).let { r ->
                    Reports(str(r["title"]), (r["fields"] as? List<*>).orEmpty().map { f -> map(f).let {
                        ReportField(str(it["key"]), str(it["show"]), str(it["total"]), str(it["of"]), str(it["card"]), it["duration"] == true)
                    } })
                },
                globals = map(y["globals"]).entries.associate { (k, v) ->
                    val m = map(v)
                    val default = m["default"] ?: v.takeIf { it !is Map<*, *> }
                    val type = str(m["type"]).ifEmpty { if (default is Boolean) "bool" else "text" }
                    str(k) to Param(Expr.str(default), str(m["help"]), (m["choices"] as? List<*>).orEmpty().map { Expr.str(it) }, type)
                },
                dailyResetUtcMin = parseClock(str(y["daily_reset"])),
                recoveryMacro = str(y["recovery_macro"]).trim(),
                recording = map(y["recording"]).let { r ->
                    val d = Recording()
                    Recording(
                        frameMs = (r["frame_ms"] as? Number)?.toLong()?.coerceIn(200, 5000) ?: d.frameMs,
                        text = if (r.containsKey("text")) list(r["text"]) else d.text,
                        mapViews = if (r.containsKey("map_views")) list(r["map_views"]) else d.mapViews,
                        mapViewTemplates = if (r.containsKey("map_view_templates")) list(r["map_view_templates"]) else d.mapViewTemplates,
                    )
                },
                replay = map(y["replay"]).let { r -> Replay(str(r["battle_macro"]), str(r["battle_screen"])) },
                blockers = map(y["blockers"]).let { b ->
                    Blockers(
                        bubble = list(b["bubble"]),
                        rules = (b["rules"] as? List<*>).orEmpty().map { map(it) }
                            .filter { str(it["phrase"]).isNotEmpty() }
                            .map { Blockers.Rule(str(it["phrase"]), str(it["button"]).ifEmpty { "Yes" }, str(it["option"])) },
                    )
                },
            )
        }

        /** "HH:MM" (or "H") as minutes after midnight, or null if it isn't a time of day. */
        fun parseClock(s: String): Int? {
            val m = Regex("""^(\d{1,2})(?::(\d{2}))?$""").matchEntire(s.trim()) ?: return null
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            return if (h in 0..23 && min in 0..59) h * 60 + min else null
        }

        /** Minutes after midnight as "HH:MM". */
        fun clock(min: Int) = "%02d:%02d".format(min / 60, min % 60)
    }
}
