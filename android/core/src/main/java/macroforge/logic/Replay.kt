package macroforge.logic

import macroforge.Context
import macroforge.Frame
import macroforge.MacroLog
import macroforge.Ocr
import macroforge.Recorder
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The `replay` step: play a recording of a run made by hand ([Recorder], docs/recording.md) again.
 *
 * Every recorded tap, hold and swipe is played through the accessibility service along the same
 * finger path with the same timing (long holds chained as strokes, [Context.replayMove]). Before a tap
 * that landed on a word the recorder saw, it waits until that word shows near the same spot (option
 * wait_for_labels); if the word never shows, the run stops and says where. A battle that starts and
 * isn't in the recording is fought with the game's battle macro (game.yaml `replay:`, option
 * fight_battles) and the walk it cut off is played again; without that section the run stops at a
 * battle. Every tap goes through the purchase guard ([Context.replayMove]).
 */
object Replay {
    /** One recorded move: its finger path (ms since the press, x, y as screen fractions) and the word under a tap. */
    class Move(val i: Int, val downMs: Long, val durMs: Long, val points: List<Triple<Long, Double, Double>>,
               val label: String?, val multiTouch: Boolean) {
        val tap: Boolean get() = isTap(points, durMs)
        val x: Double get() = points.first().second
        val y: Double get() = points.first().third
    }

    class Recording(val name: String, val moves: List<Move>)

    fun parse(name: String, text: String): Recording {
        val g = JSONObject(text).optJSONArray("gestures") ?: JSONArray()
        val moves = ArrayList<Move>()
        for (k in 0 until g.length()) {
            val o = g.getJSONObject(k)
            val pts = o.optJSONArray("points") ?: continue
            val points = (0 until pts.length()).map { p -> pts.getJSONArray(p).let { Triple(it.getLong(0), it.getDouble(1), it.getDouble(2)) } }
            if (points.isEmpty()) continue
            moves += Move(moves.size, o.optLong("down_ms"), o.optLong("dur_ms", points.last().first), points,
                o.optString("label", "").takeIf { it.isNotBlank() }, o.optBoolean("multi_touch", false))
        }
        return Recording(name, moves)
    }

    /** A short press that stayed in place (the same rule the recorder uses to give a move a label). */
    fun isTap(points: List<Triple<Long, Double, Double>>, durMs: Long): Boolean {
        val (_, x0, y0) = points.first()
        val far = points.maxOf { hypot(it.second - x0, (it.third - y0) * 0.45) }
        return durMs < 500 && far < 0.012
    }

    /** Whether the text [seen] on screen is the word [wanted] the recorder saw (case and punctuation ignored, OCR slips allowed). */
    fun labelMatches(wanted: String, seen: String): Boolean {
        val w = Ocr.norm(wanted)
        val s = Ocr.norm(seen)
        if (w.isEmpty() || s.isEmpty()) return false
        return s.contains(w) || (s.length >= 3 && w.contains(s)) || Ocr.similarity(w, s) >= 0.75
    }

    /** Whether a line centred at ([x], [y]) is near the spot ([tx], [ty]) where the recorded tap landed. */
    fun nearSpot(x: Double, y: Double, tx: Double, ty: Double) = abs(x - tx) <= 0.12 && abs(y - ty) <= 0.12

    /** Whether the recording showed a battle around [ms] (so the recorded taps there fight it), given the times of its battle frames. */
    fun recordedBattleAt(battleTimes: List<Long>, ms: Long) = battleTimes.any { abs(it - ms) <= BATTLE_NEAR_MS }

    /** The wait before a move: the recorded gap since the last one ended, less what the replay already spent, within sane limits. */
    fun waitBefore(gapMs: Long, spentMs: Long, first: Boolean) = (gapMs.coerceIn(0, if (first) FIRST_GAP_MAX_MS else GAP_MAX_MS) - spentMs).coerceAtLeast(0)

    /**
     * Replay [name] as many times as the option repeat says; how many rounds were played. Stops the run
     * (failed: ...) where it can't go on.
     */
    fun run(ctx: Context, name: String): Int {
        val app = ctx.appContext
        val dir = File(Recorder.root(app), name)
        val file = File(dir, "recording.json")
        if (!file.isFile) ctx.stop("failed: the recording '$name' is not on the phone")
        val rec = try { parse(name, file.readText()) } catch (e: Exception) { ctx.stop("failed: the recording '$name' can't be read (${e.message})") }
        if (rec.moves.isEmpty()) ctx.stop("failed: the recording '$name' has no moves")
        fun flag(key: String) = ctx.params[key]?.trim()?.lowercase()?.let { it in setOf("1", "true", "yes", "on", "y") } ?: true
        val rounds = (ctx.params["repeat"]?.trim()?.toDoubleOrNull()?.toInt() ?: 1).coerceIn(1, 999)
        val labels = flag("wait_for_labels")
        val fight = flag("fight_battles")
        val cfg = Game.of(ctx).replay
        val battles = Battles(ctx, dir, cfg.battleScreen, cfg.battleMacro, fight)
        for (round in 1..rounds) {
            val where = if (rounds > 1) "round $round of $rounds, " else ""
            var prevEndMs = 0L
            var prevDoneAt = System.currentTimeMillis()
            for (m in rec.moves) {
                val label = "replay '$name': ${where}move ${m.i + 1} of ${rec.moves.size}"
                var tries = 0
                var gap = true
                while (true) {
                    if (gap) {
                        val wait = waitBefore(m.downMs - prevEndMs, System.currentTimeMillis() - prevDoneAt + ctx.lastGuardMs, m.i == 0)
                        if (wait > 0) { MacroLog.status("$label: waiting ${wait / 1000.0} s like in the recording"); ctx.waitExact(wait) }
                        gap = false
                    }
                    if (battles.unexpected(m.downMs)) { battles.fight("before $label"); continue }
                    if (labels && m.tap && m.label != null) waitForLabel(ctx, battles, m, label)
                    MacroLog.status("$label: ${describe(m)}")
                    if (m.multiTouch) MacroLog.i("$label was made with more than one finger: replayed with one")
                    var lastCheck = 0L
                    val result = ctx.replayMove(m.points, m.tap) { held ->
                        if (m.tap || !battles.canWatch) false
                        else if (System.currentTimeMillis() - lastCheck < WATCH_EVERY_MS) { Thread.sleep(15); false }
                        else { lastCheck = System.currentTimeMillis(); battles.unexpected(m.downMs + held) }
                    }
                    if (result.stoppedAtMs != null) {
                        // a battle began mid-walk: fight it, then play the walk again from its start
                        battles.fight("during $label")
                        if (++tries > MAX_REDO) ctx.stop("failed: $label was cut off by battles $MAX_REDO times")
                        continue
                    }
                    break
                }
                ctx.count("moves")
                prevEndMs = m.downMs + m.durMs
                prevDoneAt = System.currentTimeMillis()
            }
            ctx.count("rounds")
        }
        return rounds
    }

    private fun describe(m: Move) =
        if (m.tap) "tap at (${pct(m.x)}, ${pct(m.y)})" + (m.label?.let { " on '$it'" } ?: "")
        else "${if (m.durMs >= 500) "hold or swipe" else "swipe"} of ${m.durMs} ms from (${pct(m.x)}, ${pct(m.y)})"

    private fun pct(v: Double) = "${Math.round(v * 100)}%"

    /** Wait until the word the tap landed on shows near the same spot; stop (failed) where it never does. */
    private fun waitForLabel(ctx: Context, battles: Battles, m: Move, label: String) {
        val wanted = m.label ?: return
        val until = System.currentTimeMillis() + LABEL_WAIT_MS
        while (true) {
            MacroLog.status("$label: waiting for '$wanted' near (${pct(m.x)}, ${pct(m.y)})")
            if (ctx.readText().any { labelMatches(wanted, it.text) && nearSpot(it.center.x, it.center.y, m.x, m.y) }) return
            if (battles.unexpected(m.downMs)) { battles.fight("while waiting for '$wanted'"); continue }
            if (System.currentTimeMillis() > until) {
                ctx.stop("failed: the word '$wanted' never showed near (${pct(m.x)}, ${pct(m.y)}) before $label " +
                    "(${m.downMs / 1000} s into the recording)")
            }
            ctx.waitExact(300)
        }
    }

    /**
     * The battles of a replay: whether the screen shows one that the recording doesn't have at this point,
     * and fighting it. Which screen is a battle and which macro fights comes from game.yaml `replay:`.
     */
    private class Battles(val ctx: Context, dir: File, val screen: String, val macro: String, val fightOn: Boolean) {
        /** Times (ms into the recording) of the recording's own battle frames, so battles it has aren't fought twice. */
        private val recorded: List<Long> by lazy { recordedBattleTimes(ctx, dir, screen) }
        val canWatch: Boolean get() = screen.isNotEmpty()

        fun unexpected(recMs: Long): Boolean {
            if (screen.isEmpty()) return false
            val frame = ctx.refresh()
            if (!ctx.vision.isScreen(frame, screen)) return false
            return !recordedBattleAt(recorded, recMs)
        }

        fun fight(where: String) {
            if (!fightOn) ctx.stop("failed: a battle started that is not in the recording ($where); Fight battles is off")
            if (macro.isEmpty()) ctx.stop("failed: a battle started that is not in the recording ($where); game.yaml has no replay: battle_macro")
            MacroLog.i("a battle that is not in the recording started ($where): fighting it with $macro")
            MacroLog.status("replay: fighting a battle that is not in the recording ($where)")
            val reason = ctx.runBasic(macro)
            ctx.count("battles")
            if (reason.startsWith("stuck") || reason.startsWith("failed") || reason.startsWith("error")) {
                ctx.stop("failed: the battle macro $macro ended: $reason ($where)")
            }
        }
    }

    /** The times of the recording's frames that show the battle [screen] (one frame a second is looked at). */
    private fun recordedBattleTimes(ctx: Context, dir: File, screen: String): List<Long> {
        if (screen.isEmpty()) return emptyList()
        val frames = File(dir, "frames").listFiles().orEmpty()
            .mapNotNull { f -> f.name.removePrefix("f").removeSuffix(".jpg").toLongOrNull()?.let { it to f } }.sortedBy { it.first }
        val out = ArrayList<Long>()
        var last = -BATTLE_SCAN_MS
        for ((ms, f) in frames) {
            if (ms - last < BATTLE_SCAN_MS) continue
            last = ms
            val gray = Imgcodecs.imread(f.path, Imgcodecs.IMREAD_GRAYSCALE)
            try { if (!gray.empty() && ctx.vision.isScreen(Frame(gray), screen)) out += ms } finally { gray.release() }
        }
        return out
    }

    /** A battle frame this close in time to a move (ms) means the recording had that battle. */
    private const val BATTLE_NEAR_MS = 2500L
    private const val BATTLE_SCAN_MS = 1000L
    private const val WATCH_EVERY_MS = 400L
    private const val LABEL_WAIT_MS = 20_000L
    private const val FIRST_GAP_MAX_MS = 2_000L
    private const val GAP_MAX_MS = 60_000L
    private const val MAX_REDO = 5
}
