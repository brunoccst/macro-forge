package macroforge

import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfInt
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** A tool's answer: text, or a JPEG screenshot (base64), and whether it failed. */
class ToolResult(val text: String, val imageJpegB64: String? = null, val isError: Boolean = false)

/**
 * What Claude can do on the phone through the phone connector (PhoneConnector, the user's
 * Claude chat through the relay). Every tap and swipe goes through ClaudeSafety and
 * Context.tap's purchase guard.
 *
 * Coordinates are screenshot pixels: screenshots are at most [shotMax] px on the long side.
 * [confirmTimeoutMs] is how long the Allow/Deny overlay waits before a risky tap is denied.
 */
class PhoneTools(
    val app: android.content.Context,
    val capture: Capture,
    val stop: AtomicBoolean,
    private val shotMax: Int = 1280,
    private val jpegQuality: Int = 80,
    private val confirmTimeoutMs: Long = 5 * 60_000L,
) {
    // a broken template file only loses its own templates (LoadProblems): the tools keep working
    val library = Library.load(MacroLibrary.files(app), *templateFolders(app)).apply { addDir(Scenarios.userTemplates(app)) }
    private val vision = Vision(library)
    val ctx = Context(capture, MacroLibrary.files(app), vision, emptyMap(), stop)
    val shotW = minOf(shotMax, capture.width)
    val shotH = (capture.height * shotW.toDouble() / capture.width).roundToInt()
    /** Set by a refused purchase tap or swipe: no tap, swipe or walk until that screen is gone. */
    private var purchaseLock = false

    fun back(): ToolResult { ctx.back(); Thread.sleep(600); return ToolResult("OK (Android Back)") }
    fun wait(seconds: Double?): ToolResult { ctx.wait((seconds ?: 1.0).coerceIn(0.1, 60.0)); return ToolResult("OK") }

    /**
     * Screen (or the [region] of it, in screenshot pixels) as a JPEG, longest side at most shotMax.
     * An all-black frame turns the screen on and is taken again; if it stays black the answer
     * says why, next to the image, so Claude doesn't take it for a game screen.
     */
    fun screenshot(region: IntArray?): ToolResult {
        Thread.sleep(250) // the result of the last input
        var bgr = LiveLog.without { capture.grabColor() } ?: throw StopScenario("no screen capture (allow screen capture first)")
        var note = ""
        if (Frame.isBlack(bgr)) {
            if (ScreenWake.wakeNow()) {
                bgr.release()
                capture.grab(1_000)?.gray?.release() // a fresh frame after waking
                bgr = LiveLog.without { capture.grabColor() } ?: throw StopScenario("no screen capture (allow screen capture first)")
                note = "The screen was off; it was turned on for this screenshot. "
            }
            // just woken (often by the connector before this call): the game takes a moment to draw again
            val end = System.currentTimeMillis() + 3_000
            while (Frame.isBlack(bgr) && ScreenWake.isOn() == true && System.currentTimeMillis() < end) {
                Thread.sleep(300)
                bgr.release()
                bgr = LiveLog.without { capture.grabColor() } ?: throw StopScenario("no screen capture (allow screen capture first)")
            }
            if (Frame.isBlack(bgr)) note += "WARNING: this frame is ALL BLACK, it is not a game screen: " +
                ScreenWake.blackReason(ScreenWake.isOn(), capture.frameAgeMs()) + ". Don't tap blind: call wake_screen and look again."
        }
        val scale = capture.width.toDouble() / shotW
        val crop: Mat = if (region == null) bgr else {
            val x0 = (region[0] * scale).roundToInt().coerceIn(0, capture.width - 1)
            val y0 = (region[1] * scale).roundToInt().coerceIn(0, capture.height - 1)
            val x1 = (region[2] * scale).roundToInt().coerceIn(x0 + 1, capture.width)
            val y1 = (region[3] * scale).roundToInt().coerceIn(y0 + 1, capture.height)
            Mat(bgr, Rect(x0, y0, x1 - x0, y1 - y0))
        }
        val f = minOf(1.0, shotMax.toDouble() / maxOf(crop.cols(), crop.rows()))
        val out = Mat()
        if (f < 1.0) Imgproc.resize(crop, out, Size(crop.cols() * f, crop.rows() * f), 0.0, 0.0, Imgproc.INTER_AREA) else crop.copyTo(out)
        val buf = MatOfByte()
        Imgcodecs.imencode(".jpg", out, buf, MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, jpegQuality))
        val b64 = android.util.Base64.encodeToString(buf.toArray(), android.util.Base64.NO_WRAP)
        buf.release(); out.release()
        if (crop !== bgr) crop.release()
        bgr.release()
        return ToolResult(note, b64)
    }

    /** Turn the screen on if it is off (the connector also does it before each tool) and say how it is. */
    fun wakeScreen(): ToolResult {
        val wasOff = ScreenWake.wakeNow()
        capture.grab(1_000)?.let { f ->
            val black = f.allBlack
            f.gray.release()
            val state = screenState(black)
            val head = if (wasOff) "the screen was off; " + (if (ScreenWake.isOn() == true) "it is on now" else "it could not be turned on") else "the screen was already on"
            return ToolResult("$head. $state" + if (black) ". " + ScreenWake.blackReason(ScreenWake.isOn(), capture.frameAgeMs()) else "", isError = black)
        }
        return ToolResult("no screen capture: " + ScreenWake.blackReason(ScreenWake.isOn(), null), isError = true)
    }

    /** One line on the screen and the capture (black = the last frame was all black, null = not checked). */
    fun screenState(black: Boolean?): String = ScreenWake.describe(ScreenWake.isOn(), capture.frameAgeMs(), black)

    /** A tap Claude asked for, after the safety checks. */
    fun tap(p: Point, times: Int): ToolResult {
        clearControls(p)?.let { return it }
        ctx.refresh()
        // the way out of a purchase screen: the shop's X, found on screen and tapped by its picture
        if (onCloseButton(p)) {
            ctx.tap(GameProfile.current.shopClose)
            return ToolResult("OK (the close button)")
        }
        // backing out (Cancel, No) stays possible while everything else is locked
        if (stillLocked() && !(SpendGuard.backsOut(ctx.readText(), p) && ClaudeSafety.gameInFront(ctx))) return refused(LOCKED, purchase = true)
        when (val v = ClaudeSafety.check(ctx, p)) {
            is ClaudeSafety.Verdict.Refuse -> return refused(v.reason, v.purchase)
            is ClaudeSafety.Verdict.Confirm -> when (confirm(v.what, "Claude wants to tap '${v.what}'. Allow it?")) {
                Answer.ALLOWED -> {}
                Answer.DENIED -> return ToolResult("the user did not allow tapping '${v.what}'; don't try it again, pick another way or ask the user", isError = true)
                Answer.DEFERRED -> return deferred(v.what)
            }
            ClaudeSafety.Verdict.Ok -> {}
        }
        try {
            repeat(times) { i -> if (i > 0) Thread.sleep(120); ctx.tap(p) }
        } catch (s: StopScenario) {
            if (s.message == "stop requested") throw s
            val why = s.message ?: "the purchase guard refused the tap"
            return refused(why, purchase = why.startsWith("safety stop"))
        }
        return ToolResult("OK")
    }

    fun swipe(from: Point, to: Point, ms: Long): ToolResult {
        clearControls(from)?.let { return it }
        if (from.y < ClaudeSafety.TOP_EDGE) return refused("a swipe from the very top edge can open Android's notification panel; start lower")
        ctx.refresh()
        if (stillLocked()) return refused(LOCKED, purchase = true)
        when (val v = ClaudeSafety.check(ctx, from)) {
            is ClaudeSafety.Verdict.Refuse -> return refused(v.reason, v.purchase)
            is ClaudeSafety.Verdict.Confirm -> when (confirm(v.what, "Claude wants to swipe on '${v.what}'. Allow it?")) {
                Answer.ALLOWED -> {}
                Answer.DENIED -> return ToolResult("the user did not allow it", isError = true)
                Answer.DEFERRED -> return deferred(v.what)
            }
            ClaudeSafety.Verdict.Ok -> {}
        }
        ctx.drag(from, to, ms)
        return ToolResult("OK")
    }

    // --- the app's own floating buttons ---------------------------------------------------------

    /** Is [p] (screen fractions) inside [r] (screen pixels)? */
    private fun inside(p: Point, r: android.graphics.Rect?): Boolean {
        if (r == null) return false
        val (x, y) = p.toPx(capture.width, capture.height)
        return r.contains(x.roundToInt(), y.roundToInt())
    }

    /**
     * The unfolded floating buttons' window swallows every tap inside it (the empty part too,
     * e.g. over the World Map's Expand button): fold them before a tap or swipe that starts
     * there. Null = go ahead; a result = the point is under the handle itself.
     */
    private fun clearControls(p: Point): ToolResult? {
        val input = InputService.instance ?: return null
        val (folded, area) = input.controls() ?: return null
        if (!inside(p, area)) return null
        if (!folded) {
            MacroLog.i("Claude: folded the floating buttons, they covered the tap")
            input.controls(fold = true)
            Thread.sleep(400) // the window shrinks on the next layout
            if (!inside(p, input.controls()?.second)) return null
        }
        return ToolResult("that point is under this app's floating handle (the round AM badge), not the game; ask the user to drag the handle elsewhere", isError = true)
    }

    /** Fold, unfold or report the app's floating buttons (connector tool floating_controls). */
    fun floatingControls(input: Map<String, Any?>): ToolResult {
        val svc = InputService.instance ?: return ToolResult("the floating buttons aren't on screen (taps are off)", isError = true)
        val action = input["action"]?.toString() ?: "status"
        val fold = when (action) {
            "fold" -> true; "unfold" -> false; "status" -> null
            else -> throw IllegalArgumentException("action must be fold, unfold or status")
        }
        if (svc.controls(fold) == null) return ToolResult("the floating buttons aren't on screen (screen capture is off)", isError = true)
        if (fold != null) Thread.sleep(400)
        val (folded, area) = svc.controls() ?: return ToolResult("the floating buttons are gone", isError = true)
        val where = area?.let { r ->
            val f = shotW.toDouble() / capture.width
            " They cover [${(r.left * f).roundToInt()}, ${(r.top * f).roundToInt()}, ${(r.right * f).roundToInt()}, ${(r.bottom * f).roundToInt()}] in screenshot pixels."
        }.orEmpty()
        return ToolResult((if (folded) "folded (only the round badge handle shows)." else "unfolded.") + where)
    }

    private fun refused(reason: String, purchase: Boolean = false): ToolResult {
        if (purchase) purchaseLock = true
        MacroLog.i("SAFETY (Claude): refused: $reason")
        return ToolResult("Refused by the app: $reason", isError = true)
    }

    private fun shopOpen(): Boolean {
        val shop = GameProfile.current.shopScreen
        val f = ctx.frame ?: return false
        return shop.isNotEmpty() && vision.find(f, shop) != null
    }

    /** Is the purchase lock still on? Looks at the screen now ([ctx] refreshed); a black frame keeps it. */
    private fun stillLocked(): Boolean {
        if (purchaseLock && ctx.frame?.allBlack != true) purchaseLock = ClaudeSafety.offer(ctx.readText(), ctx.frame?.let { ctx.guardedPicture(it) }) != null || shopOpen()
        return purchaseLock
    }

    /**
     * Is [p] on the shop's close button while a purchase screen shows? Only a button found on screen
     * (game.yaml shop_close, one of shop_safe) counts, so nothing else can be tapped this way.
     */
    private fun onCloseButton(p: Point): Boolean {
        val game = GameProfile.current
        if (game.shopClose.isEmpty() || game.shopClose !in game.shopSafe) return false
        val f = ctx.frame ?: return false
        if (f.allBlack || InputService.instance?.shadeOpen() == true || !ClaudeSafety.gameInFront(ctx)) return false
        val button = vision.find(f, game.shopClose) ?: return false
        val r = button.region
        if (p.x !in r.x..(r.x + r.w) || p.y !in r.y..(r.y + r.h)) return false
        return shopOpen() || ClaudeSafety.offer(ctx.readText(), ctx.frame?.let { ctx.guardedPicture(it) }) != null
    }

    private enum class Answer { ALLOWED, DENIED, DEFERRED }

    /**
     * Ask the user before a risky tap on [what]: an answer they already gave in the notification
     * (see [Approvals]) counts once; otherwise the Allow/Deny overlay. No answer in time (the user
     * is away): the question moves to a notification and the call ends as DEFERRED.
     */
    private fun confirm(what: String, question: String): Answer {
        Approvals.take(what)?.let { return if (it) Answer.ALLOWED else Answer.DENIED }
        MacroLog.status("Claude: waiting for you to answer")
        return when (AskOverlay.ask(question, listOf("Allow", "Deny"), stop, timeoutMs = confirmTimeoutMs)) {
            0 -> Answer.ALLOWED
            null -> if (stop.get()) Answer.DENIED else { Approvals.defer(app, what, question); Answer.DEFERRED }
            else -> Answer.DENIED
        }
    }

    private fun deferred(what: String) = ToolResult(
        "the user didn't answer on the phone's screen in time (they may be away from it). The question is now in a notification " +
            "with Allow and Deny, for ${Approvals.TTL_MS / 60_000} minutes. Tell the user in the chat what you want to tap and why, and " +
            "ask them to answer the notification. Then call the same tap again: if they allowed it, it goes through without asking again; " +
            "macro_status shows their answer under news.", isError = true)

    // --- app tools -------------------------------------------------------------------------

    fun walk(input: Map<String, Any?>): ToolResult {
        if (ctx.refresh().allBlack) return refused("the screen capture is all black: call wake_screen, then screenshot")
        if (InputService.instance?.shadeOpen() == true) return refused("Android's notification panel is open; close it with back")
        if (!ClaudeSafety.gameInFront(ctx)) return refused("${GameProfile.current.name} is not in front; use launch_game first")
        if (stillLocked()) return refused(LOCKED, purchase = true)
        val ms = (num(input["ms"]) ?: 1500.0).coerceIn(200.0, 6000.0).toLong()
        when (input["direction"]) {
            "left" -> Stick.walk(ctx, -1.0, ms); "right" -> Stick.walk(ctx, 1.0, ms)
            "up" -> Stick.walkVertical(ctx, -1.0, ms); "down" -> Stick.walkVertical(ctx, 1.0, ms)
            else -> throw IllegalArgumentException("direction must be left, right, up or down")
        }
        return ToolResult("OK")
    }

    fun readText(input: Map<String, Any?>): ToolResult {
        val r = box(input["region"])
        val lines = if (r == null) ctx.readText() else ctx.readText(Region(r[0].toDouble() / shotW, r[1].toDouble() / shotH, (r[2] - r[0]).toDouble() / shotW, (r[3] - r[1]).toDouble() / shotH))
        return ToolResult(if (lines.isEmpty()) "no text found" else lines.joinToString("\n") { l -> "\"${l.text}\" at (${px(l.center.x, shotW)}, ${px(l.center.y, shotH)})" })
    }

    fun findTemplate(input: Map<String, Any?>): ToolResult {
        val n = input["name"]?.toString().orEmpty()
        if (library.templates[n]?.available != true) return ToolResult("unknown template '$n' (see list_templates)", isError = true)
        ctx.refresh()
        val m = ctx.find(n)
        return ToolResult(if (m == null) "'$n' not found on screen" else "'$n' found at (${px(m.center.x, shotW)}, ${px(m.center.y, shotH)}), score ${"%.2f".format(m.score)}")
    }

    fun listTemplates() = ToolResult(library.templates.values.filter { it.available }.joinToString(", ") { it.name })

    fun listMacros() = ToolResult(Scenarios.all(app).joinToString("\n") { s ->
        val own = s.params.filterValues { it.from == null }
        val inner = s.params.filterValues { it.from != null }.keys.groupBy { it.substringBefore('.') }
        "${s.name}: ${s.description}" +
            (if (own.isEmpty()) "" else "\n  params: " + own.entries.joinToString("; ") { (k, p) -> "$k=${p.default} (${p.help})" }) +
            // taken over from the macros it runs: its own settings for them (unset = that macro's own)
            (if (inner.isEmpty()) "" else "\n  its own settings for the macros it runs: " +
                inner.entries.joinToString("; ") { (m, keys) -> "$m.{${keys.joinToString(",") { it.substringAfter('.') }}}" })
    } + problems())

    /** The files that couldn't be loaded (each skipped on its own), for list_macros and macro_status. */
    private fun problems(brokenOnly: Boolean = false): String {
        MacroLibrary.checkOnce(app)
        val all = if (brokenOnly) LoadProblems.broken() else LoadProblems.all()
        return if (all.isEmpty()) "" else "\n\nfiles the app could not load (skipped; everything else works; tell the user, fix them in the repo):\n" + LoadProblems.describe(all)
    }

    fun launchGame(): ToolResult { ctx.launchApp(ClaudeSafety.GAME); ctx.wait(4.0); return ToolResult("OK (the game may still be loading)") }

    private fun macro(input: Map<String, Any?>): Pair<Scenario, Map<String, String>> {
        val name = input["name"]?.toString().orEmpty()
        val s = runCatching { Scenarios.get(app, name) }.getOrElse { throw IllegalArgumentException("${it.message} (see list_macros)") }
        @Suppress("UNCHECKED_CAST")
        val given = (input["params"] as? Map<String, Any?>).orEmpty().mapValues { it.value.toString() }
        return s to given
    }

    /** Start a macro in the background and return at once (the connector: tool calls time out after 240 s). */
    fun startMacro(input: Map<String, Any?>): ToolResult {
        if (Runner.isRunning) return ToolResult("a macro is already running (${Runner.current}); see macro_status or stop_macro", isError = true)
        if (Recorder.isRecording) return ToolResult("a recording is running: stop_recording first", isError = true)
        val (s, given) = macro(input)
        Background.result = null
        Background.name = s.name
        MacroLog.i("Claude started macro ${s.name}")
        // a routine (steps: [...]) runs its macros one after another in the app's service, like ▶ does
        if ((s as? FlowScenario)?.steps?.isNotEmpty() == true) {
            Background.thread = null
            app.startService(LastRun.intent(app, s.name, MacroParams.load(app, s.name) + given).putExtra(MacroService.EXTRA_SOURCE, "connector"))
            Thread.sleep(1500)
            if (!Runner.isRunning) return ToolResult("the routine ${s.name} didn't start; the last log lines in macro_status say why", isError = true)
            return ToolResult("started the routine ${s.name} (${s.steps.joinToString()}); its steps run one after another on the phone. " +
                "Check it with macro_status: its outcome shows there when the last step ends.")
        }
        Background.thread = Thread({
            val reason = Runner.run(s, MacroParams.load(app, s.name) + given, capture, app, source = "connector")
            Background.result = reason
        }, "macro").apply { start() }
        Thread.sleep(500)
        return ToolResult("started ${s.name}; check it with macro_status (it runs on the phone without you)")
    }

    fun macroStatus(input: Map<String, Any?> = emptyMap()): ToolResult {
        val running = Runner.isRunning
        // more lines (up to the whole kept log), or only those containing some text: what happened
        // a few minutes ago is often gone from the last 15
        val n = (input["lines"] as? Number)?.toInt()?.coerceIn(1, 600) ?: input["lines"]?.toString()?.toIntOrNull()?.coerceIn(1, 600) ?: 15
        val find = input["find"]?.toString()?.trim().orEmpty()
        val all = MacroLog.text().lines()
        val log = (if (find.isEmpty()) all else all.filter { it.contains(find, ignoreCase = true) }).takeLast(n).joinToString("\n")
        val head = when {
            running -> "running: ${Runner.current} — now: ${MacroLog.shown.ifEmpty { "-" }}"
            Background.name != null && Background.result != null -> "not running; ${Background.name} stopped: ${Background.result}"
            else -> "no macro running"
        }
        // what happened since Claude last looked (macro outcomes, scheduled runs, answers to its questions),
        // kept across app restarts; each is listed once
        PhoneEvents.init(app)
        DailySchedule.reportMissed(app)
        val news = PhoneEvents.takeUnreported()
        val newsText = if (news.isEmpty()) "" else "\n\nnews since you last looked (tell the user what matters):\n" + PhoneEvents.describe(news)
        // a black frame is the usual reason for "the game isn't in front" loops: say it plainly
        val black = capture.grab(0)?.let { f -> f.allBlack.also { f.gray.release() } }
        val warn = if (black == true || ScreenWake.isOn() == false) "\nWARNING: " + ScreenWake.blackReason(ScreenWake.isOn(), capture.frameAgeMs()) + " (wake_screen turns it on)" else ""
        return ToolResult("$head\n${screenState(black)}\n${PhoneState.line(app)}\n${DailySchedule.status(app)}$warn$newsText${problems(brokenOnly = true)}\n\nlast log lines:\n$log")
    }

    /**
     * A screenshot the app saved when a macro got stuck or failed ([StuckShots]): the one named, or
     * the newest; with the list of the others.
     */
    fun stuckScreenshot(input: Map<String, Any?>): ToolResult {
        val dir = StuckShots.dir(app.filesDir)
        val kind = input["kind"]?.toString()?.trim()?.lowercase()?.takeIf { it == StuckShots.KIND_STUCK || it == StuckShots.KIND_MISSING }
        val shots = StuckShots.list(dir, kind)
        if (shots.isEmpty()) return ToolResult("no screenshots saved yet: one is saved each time a macro gets stuck, fails, makes a safety stop, or does not find something it expected (kind \"missing\")")
        val want = input["name"]?.toString()?.trim().orEmpty()
        val shot = if (want.isEmpty()) shots.first() else shots.firstOrNull { it.name == want || it.name == "$want.jpg" }
            ?: return ToolResult("no saved screenshot named $want; saved:\n" + shots.joinToString("\n") { StuckShots.describe(it) }, isError = true)
        val bytes = StuckShots.read(dir, shot.name) ?: return ToolResult("could not read ${shot.name}", isError = true)
        val others = shots.filter { it != shot }
        val text = "This is ${StuckShots.describe(shot)}. It is a saved picture of that moment, not the screen now." +
            if (others.isEmpty()) "" else "\n\nother saved screenshots (newest first; pass a name to see one):\n" + others.joinToString("\n") { StuckShots.describe(it) }
        return ToolResult(text, android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
    }

    /** list_trails: the kept trails of past runs, newest first. */
    fun listTrails(input: Map<String, Any?>): ToolResult {
        RunTrail.init(app.filesDir)
        val limit = (num(input["limit"]) ?: 20.0).toInt().coerceIn(1, 200)
        val all = RunTrail.list(input["macro"]?.toString()?.trim()?.ifEmpty { null })
        if (all.isEmpty()) return ToolResult("no trails kept yet: every macro run saves one when it ends")
        val mb = all.sumOf { it.bytes } / 1024.0 / 1024.0
        return ToolResult("${all.size} trails kept (%.1f MB; up to ${RunTrail.MAX_BYTES / 1024 / 1024} MB and ${RunTrail.MAX_DAYS} days), newest first:\n".format(mb) +
            all.take(limit).joinToString("\n") { RunTrail.describe(it) } + "\n\nread_trail(run = <file name>) reads one.")
    }

    /** read_trail: a page of one run's trail. */
    fun readTrail(input: Map<String, Any?>): ToolResult {
        RunTrail.init(app.filesDir)
        val run = input["run"]?.toString().orEmpty()
        val f = RunTrail.find(run) ?: return ToolResult("no trail matches '$run' (see list_trails)", isError = true)
        val kinds = (input["kinds"] as? List<*>)?.mapNotNull { it?.toString() }?.toSet().orEmpty()
        val from = (num(input["from"]) ?: 0.0).toInt().coerceAtLeast(0)
        val limit = (num(input["limit"]) ?: 100.0).toInt().coerceIn(1, 500)
        val (lines, more) = RunTrail.read(f, kinds, input["find"]?.toString().orEmpty(), from, limit)
        val head = "${f.name}: ${lines.size} event(s) from #$from" + if (more) "; more follow: pass from=${from + lines.size}" else "; that is all"
        return ToolResult(head + "\n" + lines.joinToString("\n"))
    }

    /** list_fallbacks: the open fallbacks of the kept trails. */
    fun listFallbacks(input: Map<String, Any?>): ToolResult {
        RunTrail.init(app.filesDir)
        val open = RunTrail.fallbacks(input["macro"]?.toString()?.trim()?.ifEmpty { null })
        if (open.isEmpty()) return ToolResult("no open fallbacks in the kept trails: no run used discovery, or later runs fixed them")
        val zone = java.util.TimeZone.getDefault()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply { timeZone = zone }
        return ToolResult("${open.size} open fallback(s), most often first:\n" + open.joinToString("\n") { o ->
            "${o.macro} — ${o.what} (x${o.n}, last ${fmt.format(java.util.Date(o.last))}, trail ${o.run.removeSuffix(".jsonl.gz")}) " +
                ObjectMapperHolder.json.writeValueAsString(o.fields)
        })
    }

    private object ObjectMapperHolder { val json = com.fasterxml.jackson.databind.ObjectMapper() }

    /** read_list: the lists a macro saved ([SavedLists]), filtered by a search. */
    fun readList(input: Map<String, Any?>): ToolResult {
        val wanted = input["macro"]?.toString()?.trim().orEmpty()
        val names = if (wanted.isEmpty()) Scenarios.all(app).map { it.name } else listOf(wanted)
        val saved = names.associateWith { SavedLists.all(MacroStore.of(it)) }.filterValues { it.isNotEmpty() }
        if (saved.isEmpty()) return ToolResult(if (wanted.isEmpty()) "no macro has saved a list yet" else "'$wanted' has saved no list yet")
        val query = input["query"]?.toString().orEmpty()
        val limit = (num(input["limit"]) ?: 200.0).toInt().coerceIn(1, 2000)
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
        val out = StringBuilder()
        var shown = 0
        var cut = 0
        for ((macro, lists) in saved) {
            val hits = SavedLists.search(lists, query)
            for (list in hits) {
                out.append("$macro / ${list.title} (read ${fmt.format(java.util.Date(list.updated))}, ${list.items.size} entries)\n")
                for (item in list.items) if (shown < limit) { out.append("  ${SavedLists.line(item)}\n"); shown++ } else cut++
            }
        }
        if (out.isEmpty()) return ToolResult("nothing matches '$query' in the saved lists. It may never have been read: that is unknown, not zero.")
        if (cut > 0) out.append("$cut more entries not shown: narrow the query or raise limit\n")
        return ToolResult(out.toString().trimEnd())
    }

    fun stopMacro(): ToolResult {
        if (!Runner.isRunning) return ToolResult("no macro running")
        Runner.requestStop()
        val t = Background.thread
        if (t != null) t.join(15_000)
        else { var waited = 0; while (Runner.isRunning && waited < 15_000) { Thread.sleep(250); waited += 250 } } // a routine (no thread of ours)
        val how = Background.result ?: if (Runner.isRunning) "still stopping" else "stop requested"
        return ToolResult("stop requested; ${Background.name ?: "the macro"} stopped: $how")
    }

    fun saveTemplate(input: Map<String, Any?>): ToolResult {
        val name = input["name"]?.toString().orEmpty()
        if (!TemplateCapture.validName(name)) return ToolResult("name must be lowercase letters, digits and _ (2-41 characters)", isError = true)
        val r = box(input["region"]) ?: return ToolResult("region [x0, y0, x1, y1] needed", isError = true)
        val scale = capture.width.toDouble() / shotW
        val rect = Rect((r[0] * scale).roundToInt(), (r[1] * scale).roundToInt(), ((r[2] - r[0]) * scale).roundToInt().coerceAtLeast(4), ((r[3] - r[1]) * scale).roundToInt().coerceAtLeast(4))
        val path = LiveLog.without { TemplateCapture.saveScreen(app) } ?: return ToolResult("no screen capture", isError = true)
        TemplateCapture.save(app, path, name, rect, input["notes"]?.toString().orEmpty())
        library.addDir(Scenarios.userTemplates(app))
        val m = TemplateCapture.test(app, path, name)
        return ToolResult("saved template '$name'" + (m?.let { ", it matches this screen (score ${"%.2f".format(it.score)})" } ?: ", but it doesn't match this screen; try a larger box"))
    }

    fun saveMacro(yaml: String): ToolResult {
        val macro = try { FlowScenario.parse(yaml, "claude") } catch (e: Exception) { return ToolResult("not a valid macro: ${e.message}", isError = true) }
        if (macro.unsupported.isNotEmpty()) return ToolResult("this app doesn't know these steps: ${macro.unsupported.joinToString()}", isError = true)
        val inLibrary = Scenarios.parseAll(MacroLibrary.files(app)).any { it.name == macro.name }
        if (inLibrary) return ToolResult("'${macro.name}' is a macro of the library; pick another name", isError = true)
        java.io.File(Scenarios.userDir(app), "${macro.name}.yaml").writeText(yaml)
        MacroLog.i("Claude saved custom macro '${macro.name}'")
        val publish = if (macro.declaredGroup in setOf("custom", "other")) "" else
            " It is a draft: its group '${macro.declaredGroup}' is a library category, so once it works publish it to the GitHub repo " +
                "(macros/${macro.declaredGroup}/${macro.name}.yaml, built from the basic macros) and delete this copy with delete_macro."
        return ToolResult("saved custom macro '${macro.name}' (listed under Custom; screens: ${macro.screens.joinToString()}; params: ${macro.params.keys.joinToString()}).$publish")
    }

    /** Remove a custom macro (e.g. once it is published to the library). */
    fun deleteMacro(input: Map<String, Any?>): ToolResult {
        val name = input["name"]?.toString().orEmpty()
        val f = Scenarios.userDir(app).listFiles().orEmpty().firstOrNull { f ->
            f.name.endsWith(".yaml") && runCatching { FlowScenario.parse(f.readText(), f.name).name }.getOrNull() == name
        } ?: return ToolResult("no custom macro named '$name' (library macros are changed in the repo)", isError = true)
        f.delete()
        MacroStore.delete(name)
        MacroLog.i("Claude deleted custom macro '$name'")
        return ToolResult("deleted custom macro '$name'")
    }

    fun readMacro(input: Map<String, Any?>): ToolResult {
        val name = input["name"]?.toString().orEmpty()
        val user = java.io.File(Scenarios.userDir(app), "$name.yaml")
        if (user.isFile) return ToolResult(user.readText())
        val s = Scenarios.parseAll(MacroLibrary.files(app)).firstOrNull { it.name == name } as? FlowScenario
            ?: return ToolResult("no macro named '$name' (see list_macros)", isError = true)
        return ToolResult(MacroLibrary.files(app).open(s.source).bufferedReader().use { it.readText() })
    }

    // --- recording a run played by hand (Recorder.kt) -------------------------------------------

    /** Start recording the user's own play: the touches (through the app's ADB), a frame every 0.5 s, banner text, map views. */
    fun startRecording(): ToolResult {
        val err = Recorder.start(app)
        return if (err != null) ToolResult(err, isError = true)
        else ToolResult("recording. The user plays by hand on the phone now; don't tap or swipe (those tools are refused meanwhile). " +
            "When they say they are done, call stop_recording with a name (or they tap the red stop button on the floating buttons).")
    }

    /** Stop recording and keep it on the phone under [name] (lowercase letters, digits, - and _). */
    fun stopRecording(input: Map<String, Any?>): ToolResult {
        val name = input["name"]?.toString()?.let { Recorder.suggestName(it) }.orEmpty()
        if (!Recorder.validName(name)) return ToolResult("name needed: lowercase letters, digits, - and _ (e.g. dungeon-map-1); still recording", isError = true)
        val r = Recorder.stop(app)
        val dir = r.dir ?: return ToolResult(r.message, isError = true)
        Recorder.save(app, dir, name)
        return ToolResult("saved recording '$name' on the phone. Read it with read_recording (the moves, text lines and map views as JSON; frames by time).")
    }

    fun listRecordings() = ToolResult(Recorder.describe(app))

    fun deleteRecording(input: Map<String, Any?>): ToolResult {
        val name = input["name"]?.toString().orEmpty()
        return if (Recorder.delete(app, name)) ToolResult("deleted recording '$name'") else ToolResult("no recording named '$name' (see list_recordings)", isError = true)
    }

    /**
     * A recording's JSON text (moves with points, "lines" = banner text with the time it showed, "map_views" =
     * the times the area map was open), or one of its frames as a picture: [frame_ms] = the frame nearest to that
     * time since the start, [map_view] = the Nth map view.
     */
    fun readRecording(input: Map<String, Any?>): ToolResult {
        val name = input["name"]?.toString().orEmpty()
        val ms = num(input["frame_ms"])?.toLong()
        val view = num(input["map_view"])?.toInt()
        if (ms != null || view != null) {
            val (at, bytes) = Recorder.frame(app, name, ms, view) ?: return ToolResult("no such frame in '$name' (see read_recording without frame_ms)", isError = true)
            return ToolResult("frame of '$name' at ${at} ms after the start", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
        }
        val text = Recorder.read(app, name, input["points"] != false) ?: return ToolResult("no recording named '$name' (see list_recordings)", isError = true)
        return ToolResult(text)
    }

    // --- helpers ---------------------------------------------------------------------------
    fun point(v: Any?): Point {
        val l = v as? List<*> ?: throw IllegalArgumentException("coordinate [x, y] needed")
        if (l.size != 2) throw IllegalArgumentException("coordinate must be [x, y]")
        val x = (l[0] as Number).toDouble() / shotW
        val y = (l[1] as Number).toDouble() / shotH
        return Point(x.coerceIn(0.0, 0.999), y.coerceIn(0.0, 0.999))
    }

    fun box(v: Any?): IntArray? {
        val l = v as? List<*> ?: return null
        if (l.size != 4) throw IllegalArgumentException("region must be [x0, y0, x1, y1]")
        val a = l.map { (it as Number).toInt() }
        return intArrayOf(minOf(a[0], a[2]).coerceIn(0, shotW), minOf(a[1], a[3]).coerceIn(0, shotH), maxOf(a[0], a[2]).coerceIn(0, shotW), maxOf(a[1], a[3]).coerceIn(0, shotH))
    }

    fun num(v: Any?): Double? = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull()
    private fun px(f: Double, size: Int) = (f * size).roundToInt()

    /** The macro Claude started with start_macro (one at a time, like every macro). */
    private object Background {
        @Volatile var thread: Thread? = null
        @Volatile var name: String? = null
        @Volatile var result: String? = null
    }

    companion object {
        private const val LOCKED = "a purchase screen is showing, so tap, swipe and walk are locked until it is gone: " +
            "use back, or tap the shop's X"

        fun templateFolders(app: android.content.Context): Array<String> =
            (listOf("templates/common") + MacroLibrary.files(app).list("templates").filter { it != "common" }.map { "templates/$it" }).toTypedArray()
    }
}
