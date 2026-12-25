package macroforge

import org.json.JSONObject
import java.io.File

/**
 * The recordings of runs played by hand ([Recorder]) as macros: each one is listed in the app's "My
 * macros" tab and the floating picker as a "Recorded run" and can be started like any macro. It runs
 * the `replay` step (logic/Replay.kt), with the options repeat, wait_for_labels and fight_battles.
 * The macro is made from the recording's folder each time the macros are listed; nothing is saved
 * apart from the recording itself.
 */
object RecordedRuns {
    /** A recorded run's macro is named "replay-<recording>". */
    const val PREFIX = "replay-"

    fun macroName(recording: String) = PREFIX + recording

    /** What the macro list shows of a recording. */
    data class Info(val name: String, val seconds: Long, val moves: Int)

    private val cache = HashMap<String, Triple<Long, Long, Info?>>()

    /** The recording [name]'s length and move count (read again only when its file changed), or null if unreadable. */
    @Synchronized
    fun info(context: android.content.Context, name: String): Info? {
        val f = File(File(Recorder.root(context), name), "recording.json")
        if (!f.isFile) return null
        val key = Triple(f.lastModified(), f.length(), null as Info?)
        cache[name]?.let { if (it.first == key.first && it.second == key.second) return it.third }
        val info = runCatching {
            val j = JSONObject(f.readText())
            Info(name, j.optLong("end_ms") / 1000, j.optJSONArray("gestures")?.length() ?: 0)
        }.getOrNull()
        cache[name] = Triple(key.first, key.second, info)
        return info
    }

    /** "3 min 13 s". */
    fun length(seconds: Long) = if (seconds >= 60) "${seconds / 60} min ${seconds % 60} s" else "$seconds s"

    /** The macros of the saved recordings, to list beside the others. */
    fun scenarios(context: android.content.Context, battleFolders: List<String>): List<FlowScenario> =
        Recorder.list(context).mapNotNull { n -> info(context, n)?.let { scenario(it, battleFolders) } }

    /**
     * The macro that replays a recording. [battleFolders] are the template folders of the game's battle macro
     * (game.yaml `replay:`), so the replay can tell a battle screen from the others.
     */
    fun scenario(info: Info, battleFolders: List<String> = emptyList()): FlowScenario {
        val battle = GameProfile.current.replay.battleMacro
        val spec = LinkedHashMap<String, Any?>()
        spec["name"] = macroName(info.name)
        spec["description"] = "Recorded run · ${length(info.seconds)}, ${info.moves} moves"
        spec["group"] = Groups.CUSTOM
        spec["recorded"] = info.name
        spec["picture_folders"] = battleFolders
        spec["params"] = linkedMapOf(
            "repeat" to mapOf("default" to 1, "help" to "How many times to play the run in a row."),
            "wait_for_labels" to mapOf("default" to true,
                "help" to "Before each tap that landed on a word, wait until that word shows near the same spot; stop where it never does."),
            "fight_battles" to mapOf("default" to true,
                "help" to "Fight a battle that isn't in the recording with the game's battle macro, then redo the walk it cut off."),
        )
        if (battle.isNotEmpty()) spec["uses"] = listOf(battle)
        spec["how"] = listOf(
            "Plays every move of the recorded run '${info.name}' again: the same taps, holds and swipes, along the same finger path, with the same timing.",
            "Before a tap that landed on a word, waits until that word shows near the same spot (option Wait for labels).",
            "A battle that isn't in the recording is fought with the game's battle macro, then the walk it cut off is played again (option Fight battles).",
        )
        spec["setup"] = listOf(mapOf("replay" to info.name), mapOf("stop" to "replayed the recorded run '${info.name}' {replayed} time(s)"))
        return FlowScenario(spec, "recording/${info.name}", custom = true)
    }

    /** The finger's position (x, y as screen fractions) [t] ms after the press along [points] (ms, x, y), by straight lines between them. */
    fun positionAt(points: List<Triple<Long, Double, Double>>, t: Long): Pair<Double, Double> {
        val first = points.first()
        if (t <= first.first) return first.second to first.third
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            if (t <= b.first) {
                val span = b.first - a.first
                val f = if (span <= 0) 1.0 else (t - a.first).toDouble() / span
                return (a.second + (b.second - a.second) * f) to (a.third + (b.third - a.third) * f)
            }
        }
        val last = points.last()
        return last.second to last.third
    }
}
