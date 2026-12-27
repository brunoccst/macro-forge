package macroforge

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

class StopScenario(reason: String) : Exception(reason)

/** A macro stops when every frame stays black this long (the screen won't turn on, or capture stopped). */
const val BLACK_STOP_MS = 120_000L

/**
 * A user-tunable option, given as text (from the app's form or an intent extra).
 * [choices] makes the form show a dropdown; [type] "bool" a checkbox, "number" a number box;
 * otherwise a text box.
 */
data class Param(val default: String, val help: String, val choices: List<String> = emptyList(), val type: String = "text",
                 /** Shown in the app only while this switch param is on (e.g. the boss skills under boss_setup). */
                 val showIf: String? = null,
                 /**
                  * Set on an option this macro takes over from a macro it runs (see [InnerParams]): that
                  * macro's name. The option's key is then "<from>.<its key there>", e.g. battle.skill_1.
                  */
                 val from: String? = null,
                 /** The macros between this one and [from], [from] last (e.g. [daily-quest, battle]). */
                 val via: List<String> = emptyList(),
                 /**
                  * A switch drawn on the side of another option's box instead of on its own row
                  * (e.g. all_keys next to runs); while it is on, that box is greyed out.
                  */
                 val beside: String? = null,
                 /** The folded section of the options page it belongs to (`section:`), or null: always shown. */
                 val section: String? = null,
                 /**
                  * The global parameter (System → Settings → Global parameters, see [Globals]) this
                  * option follows while it is set to [Globals.VALUE] ("global"), e.g. skill_1.
                  */
                 val global: String? = null) {
    val isBool get() = type == "bool"
    val isNumber get() = type == "number"
    /** Choices picked from a list that filters as you type (`type: search`): for long lists. */
    val isSearch get() = type == "search"
    /** Its key in the macro it comes from (skill_1 for battle.skill_1). */
    fun innerKey(key: String) = if (from == null) key else key.removePrefix("$from.")
}

/** What a handler gets: the current frame, vision, input and helpers. Mirrors the Python tool's Context. */
class Context(
    private val capture: Capture,
    private val files: LibraryFiles,
    val vision: Vision,
    val params: Map<String, String>,
    private val stopRequested: AtomicBoolean,
    /** How many macros this one runs inside (Flow's run:); 0 for the macro the user started. */
    val depth: Int = 0,
    /** Where the run's time goes; shared with the macros it runs (theirs nest under their names). */
    val timings: Timings = Timings(),
) {
    /** Time [block] as the part [label] of the run ([Timings]): e.g. a dungeon's map, a leg, a battle. */
    /** Time [block] as the part [label]; [parMs] = how long one run of it should take (shown when it runs well over). */
    fun <T> timed(label: String, parMs: Long = 0, block: () -> T): T = timings.timed(label, parMs, block)

    /** What this macro keeps between runs ([MacroStore]). */
    var store: MacroStore = MacroStore.of("")
        internal set

    val stats = LinkedHashMap<String, Int>()
    /** What the macro got (rewards, items), for the outcome message and the Statistics page. */
    val items = LinkedHashMap<String, Int>()
    var frame: Frame? = null
        private set
    var screen: String? = null
    private val input: InputService
        get() = InputService.instance ?: throw StopScenario("taps are off: enable ${GameProfile.current.appName} in Accessibility settings")

    fun int(name: String) = params.getValue(name).trim().toInt()
    fun double(name: String) = params.getValue(name).trim().toDouble()
    fun str(name: String) = params.getValue(name).trim()

    fun count(stat: String, by: Int = 1) { stats[stat] = (stats[stat] ?: 0) + by }

    // --- the run's trail ([RunTrail]) ----------------------------------------------------------

    private fun round(v: Double) = Math.round(v * 1000) / 1000.0
    private fun pt(p: Point) = listOf(round(p.x), round(p.y))

    /**
     * Add an event to the run's trail (kept long after the log's 600 lines): [kind] says what it is
     * ("leg", "map", "pickup"...), [fields] what the game knows (positions as screen fractions, names, counts).
     */
    fun trail(kind: String, fields: Map<String, Any?> = emptyMap()) = RunTrail.event(kind, fields)

    /** What this run (and the macros it runs) fell back to, as lines for the outcome message; shared with the macros run inside. */
    var fallbacks: MutableList<String> = ArrayList()
        internal set

    /**
     * The macro fell back to discovery (a search, a look around) where a fixed path or stored spot
     * should have worked. [what] names it in plain words; [fields] say what was expected and what was
     * found (e.g. "expected" and "found" positions), so the stored spot can be fixed afterwards. It is
     * logged, added to the run's outcome, and saved in the trail ([RunTrail.fallbacks] lists the open ones).
     * [key] groups the same fallback over runs (default: [what]).
     */
    fun fallback(what: String, fields: Map<String, Any?> = emptyMap(), key: String = what) {
        val shot = missingShot(key, what)
        MacroLog.i("FALLBACK (discovery): $what" + (shot?.let { " [screenshot $it]" } ?: ""))
        synchronized(fallbacks) { if (what !in fallbacks && fallbacks.size < 30) fallbacks += what + (shot?.let { " [screenshot $it]" } ?: "") }
        RunTrail.fallback(what, fields + ("key" to key) + (shot?.let { mapOf("shot" to it) } ?: emptyMap()))
    }

    /**
     * Something the macro expected on screen (a marker, a character, a button) is not there, and the
     * macro does not search for it. Like [fallback] it saves a screenshot ([StuckShots] kind "missing":
     * once per [key] per run, [MAX_MISSING_SHOTS] per run), logs it, adds it to the run's outcome and
     * writes a "missing" trail event with the shot's name.
     */
    fun missing(what: String, fields: Map<String, Any?> = emptyMap(), key: String = what) {
        val shot = missingShot(key, what)
        val tail = shot?.let { " [screenshot $it]" } ?: ""
        MacroLog.i("MISSING: $what$tail")
        synchronized(fallbacks) { if (fallbacks.size < 30) fallbacks += "Missing: $what$tail" }
        RunTrail.event("missing", linkedMapOf<String, Any?>("what" to what, "key" to key) + fields + (shot?.let { mapOf("shot" to it) } ?: emptyMap()))
    }

    /** Keys that already have a "missing" shot in this run, shared with the macros run inside. */
    private val missingKeys: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** Saves the screen as a "missing" shot (set by [Runner.run]); its file name. */
    var missingShotSaver: ((String, String) -> String?)? = null

    private fun missingShot(key: String, what: String): String? {
        val saver = missingShotSaver ?: return null
        synchronized(missingKeys) {
            if (missingKeys.size >= Runner.MAX_MISSING_SHOTS || !missingKeys.add(key)) return null
        }
        val text = runCatching { readText().joinToString(" ") { it.text }.take(300) }.getOrDefault("")
        return runCatching { saver(what, text) }.getOrNull()
    }

    /** The fixed path or stored spot [key] worked this time: an open fallback with that key is closed ([RunTrail.fallbacks]). */
    fun fixed(key: String) = RunTrail.event("fixed", mapOf("key" to key))

    /** The macro got [n] of [item]. */
    fun got(item: String, n: Int = 1) {
        val name = item.trim().ifEmpty { return }
        val key = items.keys.firstOrNull { it.equals(name, ignoreCase = true) } ?: name
        items[key] = (items[key] ?: 0) + n
    }

    /** The items named in a reward text ("Rewards received: Gold Coin x5"); how many were read. */
    fun gotText(text: String): Int {
        val found = RunSummary.parseItems(text)
        for ((k, v) in found) got(k, v)
        return found.size
    }

    fun refresh(): Frame {
        frame?.gray?.release()
        frame = null
        var f = capture.grab() ?: throw StopScenario("no screen capture (allow screen capture first)")
        if (f.allBlack) {
            // the screen went off (timeout, power button): turn it on and look again
            if (ScreenWake.wakeNow()) {
                f.gray.release()
                f = capture.grab(1_000) ?: throw StopScenario("no screen capture (allow screen capture first)")
            }
        }
        val now = System.currentTimeMillis()
        if (!f.allBlack) blackSince = 0L
        else if (blackSince == 0L) blackSince = now
        else if (now - blackSince > BLACK_STOP_MS) {
            f.gray.release()
            throw StopScenario("the screen stayed black for ${BLACK_STOP_MS / 1000} s: " + ScreenWake.blackReason(ScreenWake.isOn(), capture.frameAgeMs()))
        }
        frame = f
        return f
    }

    /** Since when every frame was black (0: the last one wasn't). Loading screens are black for a few seconds only. */
    private var blackSince = 0L

    fun find(template: String): Match? = frame?.let { vision.find(it, template) }

    /** The current screen in colour as BGR (caller releases it). */
    fun colorMat(): org.opencv.core.Mat? = capture.grabColor()

    /** The current screen in colour (RGBA bitmap), for text recognition. */
    fun colorBitmap(): android.graphics.Bitmap? {
        val bgr = capture.grabColor() ?: return null
        val rgba = org.opencv.core.Mat()
        org.opencv.imgproc.Imgproc.cvtColor(bgr, rgba, org.opencv.imgproc.Imgproc.COLOR_BGR2RGBA)
        bgr.release()
        val bmp = android.graphics.Bitmap.createBitmap(rgba.cols(), rgba.rows(), android.graphics.Bitmap.Config.ARGB_8888)
        org.opencv.android.Utils.matToBitmap(rgba, bmp)
        rgba.release()
        return bmp
    }

    /** Text lines on screen right now (on-device OCR), with normalized positions. */
    fun readText(): List<Ocr.Line> {
        Thread.sleep(150) // let the latest frame arrive
        val bmp = colorBitmap() ?: return emptyList()
        // the live log overlay is on the screen capture too: never read our own words as the game's
        val own = LiveLog.area
        // so are the floating buttons (their badge reads as "AM"-like text): leave them out too
        val buttons = InputService.instance?.controls()?.second
        return try {
            Ocr.read(bmp).filter { l ->
                (own == null || !own.contains(l.center)) &&
                    (buttons == null || !buttons.contains((l.center.x * bmp.width).toInt(), (l.center.y * bmp.height).toInt()))
            }
        } finally { bmp.recycle() }
    }

    /** Text in one part of the screen only (faster: a smaller image to read). */
    fun readText(part: Region): List<Ocr.Line> {
        val bmp = colorBitmap() ?: return emptyList()
        val (l, t, r, b) = part.toPx(bmp.width, bmp.height).toList()
        val crop = android.graphics.Bitmap.createBitmap(bmp, l, t, (r - l).coerceAtLeast(1), (b - t).coerceAtLeast(1))
        bmp.recycle()
        return try {
            Ocr.read(crop).map { line ->
                Ocr.Line(line.text, Region(part.x + line.box.x * part.w, part.y + line.box.y * part.h, line.box.w * part.w, line.box.h * part.h))
            }
        } finally { crop.recycle() }
    }

    private fun px(p: Point): Pair<Float, Float> = p.toPx(capture.width, capture.height)

    private fun point(target: Any): Point = when (target) {
        is Point -> target
        is Match -> jitter(target.region)
        is Region -> jitter(target)
        is String -> find(target)?.let { jitter(it.region) } ?: throw IllegalStateException("'$target' not visible")
        else -> throw IllegalArgumentException("can't tap $target")
    }

    // land somewhere in the middle half of a button, like a finger would
    private fun jitter(r: Region) = Point(r.x + r.w * Random.nextDouble(0.25, 0.75), r.y + r.h * Random.nextDouble(0.25, 0.75))

    /**
     * Before any input: no tap, swipe or hold goes out while the macro is paused (the user plays by
     * hand then; an injected touch cancels his). Waits for resume, or throws on stop.
     */
    private fun beforeInput() {
        if (stopRequested.get()) throw StopScenario("stop requested")
        Runner.waitWhilePaused(stopRequested)
    }

    fun tap(target: Any) {
        beforeInput()
        val p = point(target)
        if (!guardPurchases(target as? String, blind = target !is String, at = p)) return
        val (x, y) = px(p)
        RunTrail.event("tap", mapOf("x" to round(p.x), "y" to round(p.y), "on" to (target as? String)))
        input.tap(x, y)
    }

    // --- safety: the purchase guard (SpendGuard) ---------------------------------------
    /** Templates that may be tapped while the shop is open: the free offers, their dialogs, the close button (game.yaml). */
    private val SHOP_SAFE get() = GameProfile.current.shopSafe

    /** Where the guarded currency's picture shows in [frame] (game.yaml guarded_pictures), or null. */
    fun guardedPicture(frame: Frame): Region? = GameProfile.current.guardedPictures.firstNotNullOfOrNull { name ->
        if (vision.library.templates[name]?.available == true) vision.find(frame, name)?.region else null
    }

    /**
     * Before every tap. False: the tap is just left out (the app store is in front, where a tap could
     * pay). Throws when the paid shop is open or the screen offers to spend or buy the guarded currency
     * ([SpendGuard]): the popup is cancelled, the shop closed and the macro stops. A blind tap and a
     * safe template outside the shop (an OK button) read the screen's text for such an offer.
     */
    private fun guardPurchases(template: String?, blind: Boolean, at: Point? = null): Boolean {
        if (foreground == SpendGuard.STORE) {
            MacroLog.i("SAFETY: no tap while the app store is in front")
            return false
        }
        val game = GameProfile.current
        if (template != null && template == game.shopClose) return true
        val safe = template != null && template in SHOP_SAFE
        val f = capture.grab() ?: return true
        var icon: Region? = null
        val inShop = try {
            icon = guardedPicture(f)
            game.shopScreen.isNotEmpty() && vision.find(f, game.shopScreen) != null
        } finally { f.gray.release() }
        if (safe && inShop) return true
        val lines = if (blind || inShop || safe || icon != null) readText() else emptyList()
        if (!inShop && at != null && SpendGuard.backsOut(lines, at)) return true
        val offer = SpendGuard.offer(lines, game.guardedWords, game.rewardWords, icon)
        if (!inShop && offer == null) return true
        MacroLog.i("SAFETY: refused a ${template ?: "blind"} tap on ${if (offer != null) "'$offer'" else "the shop"}")
        lines.firstOrNull { Ocr.norm(it.text) == "cancel" }?.let { input.tap(px(it.center).first, px(it.center).second); Thread.sleep(1500) }
        val g = capture.grab()
        if (g != null) {
            try { if (game.shopClose.isNotEmpty()) vision.find(g, game.shopClose)?.let { m -> val (x, y) = px(m.region.center); input.tap(x, y) } } finally { g.gray.release() }
        }
        throw StopScenario("${SpendGuard.STOP}: the shop or an offer to spend premium currency was on screen (no tap made there)")
    }

    /** Press at [start], slide to [end] and keep holding until [durationMs] is up (walking). */
    fun drag(start: Point, end: Point, durationMs: Long) {
        beforeInput()
        val (x1, y1) = px(start)
        val (x2, y2) = px(end)
        RunTrail.event("drag", mapOf("from" to pt(start), "to" to pt(end), "ms" to durationMs))
        input.stroke(x1, y1, x2, y2, durationMs)
    }

    /**
     * What a [hold] did: how long the finger was down, and when [watch] asked to stop
     * (ms after the press; null when it ran its full time), [cancelled] if the system ended it early.
     */
    data class HoldResult(val heldMs: Long, val stoppedAtMs: Long?, val cancelled: Boolean)

    /**
     * Like [drag], but the screen can be watched while the finger is down: [watch] runs over and
     * over with the ms held so far, and returning true lifts the finger there (a battle started).
     */
    fun hold(start: Point, end: Point, durationMs: Long, watch: (Long) -> Boolean): HoldResult {
        beforeInput()
        val (x1, y1) = px(start)
        val (x2, y2) = px(end)
        val r = awaitHold(input.startHold(x1, y1, x2, y2, durationMs), durationMs, watch)
        RunTrail.event("hold", mapOf("from" to pt(start), "to" to pt(end), "ms" to durationMs, "held" to r.heldMs,
            "stopped" to r.stoppedAtMs, "cancelled" to r.cancelled.takeIf { it }))
        return r
    }

    /** How long the purchase check before the last [replayMove] tap took (ms): the replay takes it off the wait before the next move. */
    var lastGuardMs = 0L
        private set

    /**
     * Play one recorded move (the `replay` step): the finger follows [points] (ms since the press, x, y as
     * screen fractions, at least one) with the recorded timing, long holds chained as strokes. Like [hold],
     * [watch] sees the ms held so far and may lift the finger early by returning true. A [tap] first goes
     * through the purchase guard, like any other tap.
     */
    fun replayMove(points: List<Triple<Long, Double, Double>>, tap: Boolean, watch: (Long) -> Boolean): HoldResult {
        beforeInput()
        // a tap reads the text on screen for a purchase popup too; a hold or swipe only checks for the shop
        val t0 = System.currentTimeMillis()
        val allowed = guardPurchases(null, blind = tap)
        lastGuardMs = System.currentTimeMillis() - t0
        if (!allowed) return HoldResult(0, null, true)
        val total = maxOf(points.last().first, 40L)
        val w = capture.width.toFloat()
        val h = capture.height.toFloat()
        val finger = input.startPath(total, 100, 1f) { t ->
            val (x, y) = RecordedRuns.positionAt(points, t)
            (x * w).toFloat() to (y * h).toFloat()
        }
        val r = awaitHold(finger, total, watch)
        RunTrail.event("move", mapOf("from" to pt(Point(points.first().second, points.first().third)), "to" to pt(Point(points.last().second, points.last().third)),
            "ms" to total, "held" to r.heldMs, "stopped" to r.stoppedAtMs, "tap" to tap.takeIf { it }))
        return r
    }

    private fun awaitHold(h: InputService.Hold, durationMs: Long, watch: (Long) -> Boolean): HoldResult {
        var stoppedAt: Long? = null
        val giveUp = System.currentTimeMillis() + durationMs + 5000
        while (h.done.count > 0 && System.currentTimeMillis() < giveUp) {
            if (stopRequested.get()) h.stop.set(true)
            // paused mid-hold: lift the finger at once (counted like a stop, so the walk is resumed later)
            if (Runner.isPaused && stoppedAt == null) { stoppedAt = h.heldMs; h.stop.set(true) }
            if (stoppedAt == null && h.startedAt != 0L) {
                val t = h.heldMs
                if (watch(t)) { stoppedAt = t; h.stop.set(true) }
            } else h.done.await(20, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        h.stop.set(true)
        h.done.await(2000, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (stopRequested.get()) throw StopScenario("stop requested")
        return HoldResult(h.heldMs.coerceAtMost(durationMs + 500), stoppedAt, h.cancelled)
    }

    fun back() { RunTrail.event("back"); input.back() }

    /** Saves the screen now (picture and its text) as a [StuckShots] shot for a reason; set by [Runner.run]. */
    var screenShotSaver: ((String, String) -> Unit)? = null

    /** Save the screen now, with its text, e.g. before the game is force-closed. */
    fun saveScreenShot(reason: String) {
        val text = runCatching { readText().joinToString(" ") { it.text }.take(300) }.getOrDefault("")
        screenShotSaver?.invoke(reason, text)
    }

    /** Tap exactly at [p] (no jitter): for moving targets aimed at precisely. */
    fun tapExact(p: Point) {
        beforeInput()
        if (!guardPurchases(null, blind = false)) return
        val (x, y) = px(p)
        RunTrail.event("tap", mapOf("x" to round(p.x), "y" to round(p.y), "exact" to true))
        input.tap(x, y)
    }

    fun launchApp(pkg: String) = input.launchApp(pkg)

    /** Package of the app in front (from accessibility window events), or null if unknown. */
    val foreground: String? get() = InputService.instance?.foreground

    /** The macro library's files (templates, data). */
    val assets get() = files

    /** Find another macro by name, for Flow's run: (set by [Runner.run]). */
    var findMacro: (String) -> Scenario? = { null }

    /** The user's own captured templates, added to every library (set by [Runner.run]). */
    var userTemplates: java.io.File? = null

    /** Another macro's options as the user chose them in the app, over its defaults (set by [Runner.run]). */
    var optionsOf: (String) -> Map<String, String> = { emptyMap() }

    /**
     * Run the basic macro [name] here (see [Runner.runInside]) with its own options as the user
     * chose them, plus [given]; its stop reason.
     */
    fun runBasic(name: String, given: Map<String, String> = emptyMap(), until: List<String> = emptyList()): String {
        val sub = findMacro(name) ?: throw IllegalStateException(LoadProblems.forMacro(name)?.let { Scenarios.missing(name) } ?: "the basic macro '$name' is missing: update the macros")
        return Runner.runInside(sub, given, this, until)
    }

    /**
     * The options the basic macro [name] runs with inside this macro (without running it): its own
     * as the user chose them, then this macro's own settings for it (e.g. a quest's battle.skill_1).
     */
    fun innerOptions(name: String): Map<String, String> {
        val sub = findMacro(name) ?: return emptyMap()
        return Runner.resolve(sub, optionsOf(name) + InnerParams.scoped(params, name))
    }

    /** A context for a macro run inside this one: same screen, input, stop and pause. */
    fun child(vision: Vision, params: Map<String, String>) =
        Context(capture, files, vision, params, stopRequested, depth + 1, timings).also {
            it.fallbacks = fallbacks; it.store = store; it.debugDir = debugDir; it.findMacro = findMacro; it.userTemplates = userTemplates; it.optionsOf = optionsOf
        }

    /** Where macros may leave debug images (the app's own storage). */
    var debugDir: java.io.File = java.io.File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")

    fun bool(name: String) = params.getValue(name).trim().lowercase() in setOf("1", "true", "yes", "on", "y")

    fun wait(seconds: Double) {
        val end = System.currentTimeMillis() + (seconds * Random.nextDouble(0.9, 1.2) * 1000).toLong()
        while (System.currentTimeMillis() < end) {
            if (stopRequested.get()) throw StopScenario("stop requested")
            Thread.sleep(50)
        }
        Runner.waitWhilePaused(stopRequested)
    }

    /** Wait exactly [ms] (no random extra, unlike [wait]); a stop request ends the run, a pause holds it. */
    fun waitExact(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (stopRequested.get()) throw StopScenario("stop requested")
            Thread.sleep(minOf(20L, maxOf(1L, end - System.currentTimeMillis())))
        }
        Runner.waitWhilePaused(stopRequested)
    }

    /** The app's own Android context (for its files), or a stop when the accessibility service is off. */
    val appContext: android.content.Context get() = input

    fun stop(reason: String): Nothing = throw StopScenario(reason)
}

abstract class Scenario {
    abstract val name: String
    abstract val description: String
    /** Which group the app lists it under (the groups of game.yaml). */
    open val group: String = "other"
    /** Its icon in the app (chest, paw, crystal, key, swords, sun, power); empty = its group's. */
    open val icon: String = ""
    open val params: Map<String, Param> = emptyMap()
    /** Asset folders (under templates/) whose library.yaml this scenario uses, besides "common". */
    open val templateFolders: List<String> = emptyList()
    /** Screens to recognise, in priority order (first match wins). */
    abstract val screens: List<String>
    open val unknownTimeoutS: Double = 45.0
    open val tickS: Double = 0.4
    /**
     * Loop guard: a screen that may come back at most this many times in one run (`max_visits:
     * {title: 3}`). One more and the run stops as stuck in a loop (screenshot, notification), instead
     * of going round the same screens without getting anywhere.
     */
    open val maxVisits: Map<String, Int> = emptyMap()

    open fun setup(ctx: Context) {}
    open fun onUnknown(ctx: Context) {}
    /** Called with the recognised screen's name. */
    abstract fun onScreen(ctx: Context, screen: String)

    fun summary(stats: Map<String, Int>) =
        if (stats.isEmpty()) "nothing counted" else stats.entries.joinToString(", ") { "${it.key}=${it.value}" }
}

/**
 * Macros are .yaml files: the macro library downloaded from the GitHub project
 * (files/library/macros, see [MacroLibrary]), the custom ones Claude saved through the
 * phone connector (files/macros) and the recorded runs ([RecordedRuns]), which are listed under My macros.
 */
object Scenarios {
    fun userDir(context: android.content.Context) = java.io.File(context.filesDir, "macros").apply { mkdirs() }
    fun userTemplates(context: android.content.Context) = java.io.File(context.filesDir, "templates/user").apply { mkdirs() }

    fun all(context: android.content.Context): List<Scenario> {
        val found = LinkedHashMap<String, Scenario>()
        for (s in parseAll(MacroLibrary.files(context))) found[s.name] = s
        for (f in userDir(context).listFiles().orEmpty().filter { it.name.endsWith(".yaml") }.sortedBy { it.name }) {
            // a library macro keeps its name: a custom one can't replace it
            load({ f.readText() }, f.name, custom = true)?.let { if (it.name !in found) found[it.name] = it }
        }
        // the recorded runs, replayed by the `replay` step (listed with the custom macros)
        val battleFolders = found[GameProfile.current.replay.battleMacro]?.templateFolders.orEmpty()
        runCatching { RecordedRuns.scenarios(context, battleFolders) }.onFailure { MacroLog.e("could not list the recorded runs", it) }
            .getOrDefault(emptyList()).forEach { if (it.name !in found) found[it.name] = it }
        // each macro takes over the options of the macros it runs (custom ones too)
        link(found.values)
        return found.values.toList()
    }

    /** Every macro of a library: the .yaml files under macros/ (one folder per group). */
    fun parseAll(files: LibraryFiles): List<Scenario> {
        val out = ArrayList<Scenario>()
        fun walk(dir: String) {
            for (n in files.list(dir)) {
                val path = "$dir/$n"
                if (files.isDir(path)) walk(path)
                else if (n.endsWith(".yaml")) load({ files.open(path).bufferedReader().use { it.readText() } }, path)?.let { out += it }
            }
        }
        walk("macros")
        link(out)
        return out
    }

    /** The macro named [name]; a clear error when there is none, or when its file can't be loaded. */
    fun get(context: android.content.Context, name: String) =
        all(context).firstOrNull { it.name == name } ?: throw IllegalArgumentException(missing(name))

    /** "unknown macro 'x'", plus why when a file of that name failed to load (see [LoadProblems]). */
    fun missing(name: String): String = LoadProblems.forMacro(name)?.let {
        if (it.kind == "newer") "macro '$name' needs a newer app: ${it.message}"
        else "macro '$name' can't be loaded: its file ${it.file} is broken (${it.message}); the other macros still work"
    } ?: "unknown macro '$name'"

    /** Each macro takes over its inner macros' options; a problem there must not hide the macros. */
    private fun link(all: Collection<Scenario>) {
        runCatching { InnerParams.link(all) }.onFailure { MacroLog.e("could not link the macros' inner options", it) }
    }

    /**
     * One macro file: a file that can't be parsed (or that a step of it breaks) is skipped and
     * reported ([LoadProblems]), never taking the other macros down with it. Catches every
     * Throwable: a broken file may also trip an Error in the parser (e.g. a stack overflow).
     */
    private fun load(read: () -> String, source: String, custom: Boolean = false): Scenario? {
        val file = if (custom) "custom/$source" else source
        return try {
            val s = FlowScenario.parse(read(), source, custom)
            if (s.unsupported.isNotEmpty()) {
                LoadProblems.report(file, "newer", "unknown steps: ${s.unsupported.joinToString()}")
                null
            } else { LoadProblems.clear(file); s }
        } catch (e: Throwable) {
            if (e is VirtualMachineError && e !is StackOverflowError) throw e
            LoadProblems.report(file, "macro", "${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }
}

/** The run loop: screenshot, work out the screen, call its handler, repeat. Same design as the Python runner. */
object Runner {
    /** How long a macro run inside another ignores the caller's screen still showing (see [runInside]). */
    const val UNTIL_GRACE_MS = 12_000L

    /** How long the caller's screen must stay in front, with nothing else between, before `until:` counts it. */
    const val UNTIL_STABLE_MS = 3_000L
    /** The screen stays on while a macro runs (released when it stops). */
    private const val MACRO_HOLD_MS = 12 * 3600_000L
    private val stopRequested = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    /** A macro is running (one at a time: it drives the screen). */
    val isRunning get() = running.get()
    val isPaused get() = paused.get()
    var current: String? = null
        private set
    /** The last screen the running macro (or one it runs) recognised, as "macro: screen". */
    @Volatile var lastScreen: String? = null
        private set

    /** Notified (on any thread) whenever running/paused changes. */
    val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    internal fun changed() = listeners.forEach { runCatching { it() } }

    fun requestStop() { stopRequested.set(true); paused.set(false); changed() }

    fun setPaused(p: Boolean) {
        if (!isRunning) return
        paused.set(p)
        MacroLog.i(if (p) "paused" else "resumed")
        changed()
    }

    /** Block while paused; throw if a stop comes in meanwhile. */
    internal fun waitWhilePaused(stop: AtomicBoolean) {
        while (paused.get()) {
            if (stop.get()) throw StopScenario("stop requested")
            Thread.sleep(150)
        }
    }

    private var lastAnrCheck = 0L

    /**
     * Android's "<app> isn't responding" dialog (the game froze): close the app so the
     * macro can relaunch it. Checked only while Android's own window is in front.
     */
    private fun closeNotRespondingDialog(ctx: Context): Boolean {
        val fg = ctx.foreground ?: return false
        if (fg != "android" && fg != "com.android.systemui") return false
        val now = System.currentTimeMillis()
        if (now - lastAnrCheck < 3000) return false
        lastAnrCheck = now
        val lines = ctx.readText()
        val all = lines.joinToString(" ") { Ocr.norm(it.text) }
        if ("not responding" !in all && "isn t responding" !in all && "isnt responding" !in all) return false
        val button = listOf("close app", "stop now", "close").firstNotNullOfOrNull { want ->
            lines.firstOrNull { Ocr.norm(it.text) == want }
        } ?: return false.also { MacroLog.i("app-not-responding dialog seen but no close button read: $all") }
        MacroLog.i("app-not-responding dialog: tapping '${button.text}'")
        ctx.count("not_responding_closed")
        ctx.tapExact(button.center)
        ctx.wait(3.0)
        return true
    }

    /** Params starting with this reach a macro's logic although it doesn't declare them (test hooks). */
    const val TEST_PREFIX = "test_"

    /**
     * The params a run uses: the macro's defaults, then [given] (only names it has, plus test hooks: a name starting with
     * [TEST_PREFIX] that the macro's logic reads, passed only by whoever starts a run, never one of
     * the macro's options). Options taken
     * over from the macros it runs (battle.skill_1, see [InnerParams]) get no default here: unset,
     * the inner macro runs with its own. An option set to "global" takes its global parameter's
     * value ([Globals]).
     */
    fun resolve(scenario: Scenario, given: Map<String, String>) = Globals.fill(scenario.params,
        scenario.params.filterValues { it.from == null }.mapValues { it.value.default } + given.filterKeys { it in scenario.params || it.startsWith(TEST_PREFIX) })

    private fun library(scenario: Scenario, files: LibraryFiles, userTemplates: java.io.File?): Library {
        val library = Library.load(files, "templates/common", *scenario.templateFolders.map { "templates/$it" }.toTypedArray())
        userTemplates?.let { library.addDir(it) }
        (scenario as? FlowScenario)?.let { library.addScreens(it.screenDefs) }
        return library
    }

    /**
     * Run [scenario] until it stops; the reason. [given] are its params (missing ones: defaults).
     * Templates and data come from the macro library ([MacroLibrary]).
     */
    fun run(scenario: Scenario, given: Map<String, String>, capture: Capture, app: android.content.Context,
            /** Who started it, for the Statistics page: "app" (floating buttons) or "connector" (Claude). */
            source: String = "app",
            /** The routine this run is a step of, if any. */
            routine: String? = null): String {
        if (!running.compareAndSet(false, true)) return "a macro is already running"
        // the floating buttons fold at once, so they never cover a tap target while the macro starts
        InputService.instance?.controls(fold = true)
        AppAdb.notReady = null
        val startedAt = System.currentTimeMillis()
        RunStats.init(app)
        RunTrail.init(app.filesDir)
        MacroStore.init(app)
        RunTrail.begin(scenario.name, startedAt, source, routine)
        val reportsMark = RunStats.reportsMark(app.filesDir)
        stopRequested.set(false)
        paused.set(false)
        current = scenario.name
        lastScreen = null
        // a card left over from an earlier run closes as soon as any macro starts (it would take the Back presses)
        RunSummary.hide()
        changed()
        val files = MacroLibrary.files(app)
        val userTemplates = Scenarios.userTemplates(app)
        Globals.init(app)
        val params = resolve(scenario, given)
        val ctx = Context(capture, files, Vision(library(scenario, files, userTemplates)), params, stopRequested)
        ctx.store = MacroStore.of(scenario.name)
        ctx.missingShotSaver = { why, text -> saveStuckShot(capture, app, scenario.name, why, MacroLog.status.ifEmpty { null }, text.ifEmpty { lastScreen }, StuckShots.KIND_MISSING) }
        ctx.screenShotSaver = { why, text -> saveStuckShot(capture, app, scenario.name, why, MacroLog.status.ifEmpty { null }, text.ifEmpty { lastScreen }) }
        ctx.debugDir = java.io.File(app.filesDir, "debug").apply { mkdirs() }
        ctx.userTemplates = userTemplates
        ctx.findMacro = { n -> runCatching { Scenarios.get(app, n) }.getOrNull() }
        ctx.optionsOf = { n -> ctx.findMacro(n)?.let { resolve(it, MacroParams.load(app, n)) } ?: emptyMap() }
        var reason = "finished"
        InputService.instance?.keepScreenOn(true)
        ScreenWake.ensureOn("macro", MACRO_HOLD_MS)
        Logic.init(app)
        MacroLog.i("running ${scenario.name} with $params (${Logic.describe()})")
        MacroLog.status("${scenario.name}: starting")
        try {
            loop(scenario, ctx)
        } catch (s: StopScenario) {
            reason = s.message ?: "stopped"
        } catch (t: Throwable) {
            reason = "error: ${t.javaClass.simpleName}: ${t.message}"
            MacroLog.e("macro crashed", t)
        } finally {
            InputService.instance?.keepScreenOn(false)
            ScreenWake.release("macro")
            ctx.frame?.gray?.release()
            running.set(false)
            paused.set(false)
            changed()
        }
        MacroLog.i("stopped: $reason — ${scenario.summary(ctx.stats)}")
        val step = MacroLog.status.ifEmpty { null }
        // stuck, failed or a safety stop: keep the screen as it is now, to see afterwards what stopped it
        val shot = if (StuckShots.wanted(reason)) saveStuckShot(capture, app, scenario.name, reason, step, lastScreen) else null
        val trail = RunTrail.end(reason, RunStats.classify(reason).name, shot)
        val record = RunStats.Record(scenario.name, startedAt, System.currentTimeMillis(), reason, HashMap(ctx.stats),
            runCatching { RunStats.reportsSince(app.filesDir, reportsMark) }.getOrDefault(emptyList()), source, routine,
            LinkedHashMap(ctx.items), step, lastScreen, shot, ctx.timings.snapshot(), synchronized(ctx.fallbacks) { ctx.fallbacks.toList() }, trail)
        // where the time went, in one line (the parts themselves are in the run's statistics)
        Timings.hotspots(record.times, 5).takeIf { it.isNotEmpty() }?.let { h ->
            MacroLog.i("time: " + h.joinToString("; ") { Timings.line(it.first, it.second, record.ms) })
        }
        runCatching { RunStats.record(record) }.onFailure { MacroLog.e("could not save the run's statistics", it) }
        // the outcome message: once at the end (a routine shows one for all its steps when it ends)
        // (runs Claude started: the text goes to macro_status, and the card would cover its screenshots)
        if (routine == null) runCatching { RunSummary.finished(app, RunSummary.of(record), show = source != "connector") }.onFailure { MacroLog.e("could not show the outcome", it) }
        return reason
    }

    /** The screen now as a JPEG the size of the connector's screenshots, saved as a [StuckShots] shot; its file name. */
    private fun saveStuckShot(capture: Capture, app: android.content.Context, macro: String, reason: String,
                              step: String?, screen: String?, kind: String = StuckShots.KIND_STUCK): String? = runCatching {
        val bgr = LiveLog.without { capture.grabColor() } ?: throw IllegalStateException("no screen capture")
        val f = minOf(1.0, STUCK_SHOT_MAX.toDouble() / maxOf(bgr.cols(), bgr.rows()))
        val out = org.opencv.core.Mat()
        if (f < 1.0) org.opencv.imgproc.Imgproc.resize(bgr, out, org.opencv.core.Size(bgr.cols() * f, bgr.rows() * f), 0.0, 0.0,
            org.opencv.imgproc.Imgproc.INTER_AREA) else bgr.copyTo(out)
        val buf = org.opencv.core.MatOfByte()
        org.opencv.imgcodecs.Imgcodecs.imencode(".jpg", out, buf, org.opencv.core.MatOfInt(org.opencv.imgcodecs.Imgcodecs.IMWRITE_JPEG_QUALITY, 75))
        val bytes = buf.toArray()
        buf.release(); out.release(); bgr.release()
        val shot = StuckShots.save(StuckShots.dir(app.filesDir), bytes, macro, reason, step, screen, kind = kind)
        if (kind == StuckShots.KIND_STUCK) MacroLog.i("screenshot of where it stopped saved: ${shot.name}")
        shot.name
    }.onFailure { MacroLog.e("could not save the screenshot of where it stopped", it) }.getOrNull()

    /** Whether [screen], now shown for the [visits]-th time, came back more often than the macro's `max_visits` allows. */
    fun loopedOut(screen: String, visits: Int, maxVisits: Map<String, Int>) = maxVisits[screen]?.let { visits > it } ?: false

    /** The stop reason of the loop guard (a "stuck" one: screenshot, notification, a routine's required step failed). */
    fun loopReason(screen: String, visits: Int) = "stuck in a loop: the $screen screen came back $visits times"

    /** The longest side of a [StuckShots] screenshot: the connector's screenshot size, so its coordinates fit. */
    private const val STUCK_SHOT_MAX = 1024

    /** At most this many "missing" screenshots per run (see [Context.missing]). */
    const val MAX_MISSING_SHOTS = 8

    /**
     * Run [sub] inside the running macro (Flow's `run:` step) and return its stop reason, for the
     * caller to go on. It starts from its own options as the user chose them in the app, then the
     * caller's own settings for it (the options the caller took over from it, e.g. a quest's
     * battle.skill_1, see [InnerParams]), then [given]. It ends like any macro (its own stop), or as soon as one of [until] (the
     * caller's screens) shows: "back to <screen>". A stop request or a safety stop ends the caller
     * too. Its counters are added to the caller's.
     */
    fun runInside(sub: Scenario, given: Map<String, String>, parent: Context, until: List<String>): String {
        if (parent.depth >= 4) throw IllegalStateException("macros run inside each other too deep (at ${sub.name})")
        val lib = library(sub, parent.assets, parent.userTemplates)
        // the caller's templates and screens too: [until] is made of them
        lib.addMissing(parent.vision.library)
        // its own options, then the caller's own settings for it (battle.skill_1 -> skill_1), then the step's params
        val params = resolve(sub, parent.optionsOf(sub.name) + InnerParams.scoped(parent.params, sub.name) + given)
        val ctx = parent.child(Vision(lib), params)
        ctx.store = MacroStore.of(sub.name)
        MacroLog.i("running ${sub.name} inside it with $params")
        val reason = try {
            parent.timed(sub.name) { loop(sub, ctx, until) }
            "finished"
        } catch (s: StopScenario) {
            s.message ?: "stopped"
        } finally {
            ctx.frame?.gray?.release()
            for ((k, v) in ctx.stats) parent.count(k, v)
            for ((k, v) in ctx.items) parent.got(k, v)
        }
        MacroLog.i("${sub.name} ended: $reason")
        if (reason == "stop requested" || reason.startsWith("safety stop")) throw StopScenario(reason)
        return reason
    }

    /** The run loop proper: setup, then screenshot → screen → handler until a stop. */
    private fun loop(scenario: Scenario, ctx: Context, until: List<String> = emptyList()) {
        val library = ctx.vision.library
        val missing = scenario.screens.flatMap { library.screens[it]?.require ?: emptyList() }.filter { it in library.missing() }
        if (missing.isNotEmpty()) MacroLog.i("templates not captured yet: ${missing.distinct().joinToString()}")
        ctx.timed("setup") { scenario.setup(ctx) }
        var unknownSince: Long? = null
        var last: String? = "-"
        val visits = HashMap<String, Int>()
        // [until] counts once the caller's screen was gone at least once (what was started took
        // over), or after a grace time (it never did): not while the caller's screen still lingers
        val started = System.currentTimeMillis()
        var away = false
        val gate = UntilGate(UNTIL_STABLE_MS)
        while (true) {
            if (stopRequested.get()) throw StopScenario("stop requested")
            waitWhilePaused(stopRequested)
            val frame = ctx.refresh()
            ctx.screen = ctx.vision.identify(frame, scenario.screens)
            if (ctx.screen == null && until.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val back = ctx.vision.identify(frame, until)
                if (back == null) away = true
                // the caller's screen counts only once it stayed (it flashes between two commercials of a group)
                val stable = gate.seen(back, now)
                if (stable != null && (away || now - started > UNTIL_GRACE_MS)) ctx.stop("back to $stable")
                else if (back != null) { Thread.sleep((scenario.tickS * 1000).toLong()); continue }
            } else { away = true; gate.reset() }
            if (ctx.screen != last) {
                MacroLog.i("screen: ${ctx.screen ?: "unknown"}")
                RunTrail.event("screen", mapOf("name" to ctx.screen))
                last = ctx.screen
                ctx.screen?.let { lastScreen = "${scenario.name}: $it" }
                ctx.screen?.let { s ->
                    val n = visits.merge(s, 1, Int::plus)!!
                    if (loopedOut(s, n, scenario.maxVisits)) ctx.stop(loopReason(s, n))
                }
            }
            val screen = ctx.screen
            if (screen == null) {
                val now = System.currentTimeMillis()
                unknownSince = unknownSince ?: now
                if (now - unknownSince > scenario.unknownTimeoutS * 1000) {
                    ctx.stop("stuck on an unrecognised screen for ${scenario.unknownTimeoutS.toInt()}s")
                }
                if (!closeNotRespondingDialog(ctx)) ctx.timed("unknown screen") { scenario.onUnknown(ctx) }
            } else {
                unknownSince = null
                ctx.timed("on $screen") { scenario.onScreen(ctx, screen) }
            }
            Thread.sleep((scenario.tickS * 1000).toLong())
        }
    }
}
