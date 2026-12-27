package macroforge

import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone connector: lets the user's own Claude chat (claude.ai, the Claude apps,
 * Claude Code threads) control the game, with no Termux and no API key.
 *
 * Claude's servers call a remote MCP server, which a phone can't host (no public address).
 * So the phone keeps a WebSocket open to the user's relay (relay/, a Cloudflare Worker on
 * their own account). The relay passes each MCP request from Claude to the phone and
 * the answer back. Requests run one at a time on one thread, through PhoneTools, so the
 * same safety layer applies to every tap.
 *
 * Off by default; turns itself off after [IDLE_OFF_MS] without tool calls, unless the user
 * chose to keep it on until they turn it off (ClaudeSettings.keepOn).
 */
object PhoneConnector {
    enum class State { OFF, CONNECTING, ONLINE }

    @Volatile var state = State.OFF
        private set
    /** What the connector screen shows under the switch (last error, idle time, ...). */
    @Volatile var detail = ""
        private set
    val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private fun changed() { listeners.forEach { runCatching { it() } } }

    private val control = ClaudeControl()
    /** Claude is looking at or touching the game (or did within the last minute): see [ClaudeControl]. */
    val controlling: Boolean get() = control.active(android.os.SystemClock.uptimeMillis())
    /** Tells the listeners when [controlling] runs out. */
    private val controlOver = Runnable { changed() }

    private const val IDLE_OFF_MS = 30 * 60_000L
    /**
     * Claude's connector tool calls time out after 60 s (claude.ai): answer before that, so the tap
     * returns "moved to a notification" instead of timing out with an unknown outcome.
     */
    private const val CONFIRM_TIMEOUT_MS = 45_000L
    private const val SHOT_MAX = 1024
    private const val JPEG_QUALITY = 70
    /** The screen stays on this long after Claude's last tool call (then it may time out as usual). */
    private const val SCREEN_HOLD_MS = 10 * 60_000L

    private val json = ObjectMapper()
    private val enabled = AtomicBoolean(false)
    private val stop = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "connector") }
    private val http = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private var socket: WebSocket? = null
    private var tools: PhoneTools? = null
    private var server: McpServer? = null
    @Volatile private var lastCall = 0L
    private var retryMs = 2000L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    val isOn get() = enabled.get()

    /** Stop the tool call running now (the floating ■ and the notification's Stop). The connector stays on. */
    fun requestStop() = stop.set(true)

    fun start(app: android.content.Context) {
        val url = ClaudeSettings.relayUrl(app)
        val token = ClaudeSettings.phoneToken(app)
        if (url.isEmpty() || token == null) { set(State.OFF, "set the relay address and make tokens first"); return }
        if (!url.startsWith("https://")) { set(State.OFF, "the relay address must start with https://"); return }
        if (MacroService.capture == null) { set(State.OFF, "allow screen capture first (System → Setup)"); return }
        if (!enabled.compareAndSet(false, true)) return
        ClaudeSettings.setConnectorWanted(app, true)
        lastCall = System.currentTimeMillis()
        retryMs = 2000L
        MacroLog.i("phone connector on")
        connect(app.applicationContext, url, token)
        scheduleIdleCheck(app.applicationContext)
        scheduleAutoUpdate(app.applicationContext)
    }

    /** The user turned it off: Away mode doesn't bring it back. */
    fun stopByUser(context: android.content.Context, why: String = "off") {
        ClaudeSettings.setConnectorWanted(context, false)
        stopConnector(why)
    }

    fun stopConnector(why: String = "off") {
        if (!enabled.compareAndSet(true, false)) return
        stop.set(true)
        main.removeCallbacks(controlOver)
        control.clear()
        socket?.close(1000, "off")
        socket = null
        ScreenWake.release("connector")
        MacroLog.i("phone connector off ($why)")
        set(State.OFF, why)
    }

    private fun set(s: State, d: String) { state = s; detail = d; changed() }

    private fun connect(app: android.content.Context, url: String, token: String) {
        if (!enabled.get()) return
        set(State.CONNECTING, "connecting to the relay")
        val req = Request.Builder().url("$url/phone").header("Authorization", "Bearer $token").build()
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                retryMs = 2000L
                set(State.ONLINE, "online: Claude can use the phone")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                worker.execute { answer(app, webSocket, text) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket !== webSocket) return
                if (response?.code == 401 || response?.code == 403) {
                    stopConnector("the relay refused the phone token: put the new tokens in the relay")
                    return
                }
                retry(app, url, token, "relay unreachable (${response?.code ?: t.javaClass.simpleName}); retrying")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket !== webSocket) return
                retry(app, url, token, "relay closed the connection; reconnecting")
            }
        })
    }

    private fun retry(app: android.content.Context, url: String, token: String, why: String) {
        if (!enabled.get()) return
        set(State.CONNECTING, why)
        val wait = retryMs
        retryMs = (retryMs * 2).coerceAtMost(60_000L)
        main.postDelayed({ connect(app, url, token) }, wait)
    }

    private fun scheduleIdleCheck(app: android.content.Context) {
        main.postDelayed({
            if (!enabled.get()) return@postDelayed
            val idle = System.currentTimeMillis() - lastCall > IDLE_OFF_MS
            if (idle && !Runner.isRunning && !ClaudeSettings.keepOn(app) && !ClaudeSettings.away(app))
                stopByUser(app, "turned off after 30 minutes without use")
            else scheduleIdleCheck(app)
        }, 60_000L)
    }

    private val updating = AtomicBoolean(false)

    /**
     * A dev build (CI build of a branch) installs that branch's newer CI builds by itself, every few
     * minutes while the connector is on, no macro runs and Claude made no call in the last minute.
     * The app restarts and turns capture and the connector back on (see [Updater.update]).
     */
    private fun scheduleAutoUpdate(app: android.content.Context) {
        main.postDelayed({
            if (!enabled.get()) return@postDelayed
            val branch = BuildConfig.BRANCH
            val idle = System.currentTimeMillis() - lastCall > 60_000L
            // the macro library too (any build): it checks GitHub at most every 15 minutes
            if (idle && !Runner.isRunning) MacroLibrary.updateAsync(app)
            if (branch.isNotEmpty() && idle && !Runner.isRunning && updating.compareAndSet(false, true)) {
                Thread {
                    try {
                        Logic.init(app)
                        val newer = runCatching { Updater.checkDev(Updater.channel(app)) }.getOrNull()
                        // a build Play Protect blocked waits for the user (System → Updates → Install anyway);
                        // a build that only changed the logic loads its logic pack: no install, nothing to block
                        if (newer != null && !newer.logicOnly &&
                            (ClaudeSettings.away(app) || newer.version == Updater.blockedVersion(app) || !Updater.canInstall(app))) {
                            // nothing: no retry loop of dialogs opening and closing
                        } else if (newer != null && !Runner.isRunning && enabled.get()) {
                            MacroLog.i("auto-update: ${newer.version} from '$branch' (this is ${BuildConfig.VERSION_NAME})")
                            runCatching { Updater.update(app, Updater.channel(app)) }.onSuccess { MacroLog.i(it) }.onFailure { MacroLog.e("auto-update failed: ${it.message}") }
                        }
                    } finally { updating.set(false) }
                }.start()
            }
            scheduleAutoUpdate(app)
        }, 3 * 60_000L)
    }

    /** One message from the relay: {"id": "...", "body": "<JSON-RPC>"}; the answer goes back with the same id. */
    private fun answer(app: android.content.Context, ws: WebSocket, text: String) {
        val msg = runCatching { json.readTree(text) }.getOrNull() ?: return
        val id = msg.path("id").asText("")
        val body = msg.path("body").asText("")
        val out = try {
            server(app)?.handle(body)
        } catch (t: Throwable) {
            // answer with the error (e.g. a macro pack file that doesn't parse): no answer leaves
            // Claude waiting until its call times out, with no clue why
            MacroLog.e("connector request failed", t)
            failure(body, "the phone could not answer: ${t.javaClass.simpleName}: ${t.message?.take(300)}")
        }
        val reply = json.createObjectNode().put("id", id)
        if (out != null) reply.put("body", out) else reply.putNull("body")
        ws.send(json.writeValueAsString(reply))
    }

    /** A JSON-RPC error answer to [body] (null for a notification, which gets no answer). */
    private fun failure(body: String, message: String): String? {
        val id = runCatching { json.readTree(body).get("id") }.getOrNull()
        if (id == null || id.isNull) return null
        val err = json.createObjectNode().put("code", -32603).put("message", message)
        return json.writeValueAsString(json.createObjectNode().put("jsonrpc", "2.0").set<com.fasterxml.jackson.databind.node.ObjectNode>("id", id).set<com.fasterxml.jackson.databind.node.ObjectNode>("error", err))
    }

    /** The MCP server over this capture (made again when the capture changes). */
    private fun server(app: android.content.Context): McpServer? {
        val cap = MacroService.capture
        if (tools?.capture !== cap) { tools = null; server = null }
        server?.let { return it }
        if (cap == null) {
            return McpServer(TOOLS, "The phone's screen capture is off.") { name, args ->
                if (name == "update_app") updateApp(app, args)
                else ToolResult("screen capture is off on the phone: open ${GameProfile.current.appName} and allow screen capture", isError = true)
            }
        }
        val t = PhoneTools(app, cap, stop, shotMax = SHOT_MAX, jpegQuality = JPEG_QUALITY, confirmTimeoutMs = CONFIRM_TIMEOUT_MS)
        tools = t
        return McpServer(TOOLS, ClaudePrompt.connector(t.shotW, t.shotH)) { name, args -> call(t, name, args) }.also { server = it }
    }

    /** Tools that don't need the screen on (macro files, updates). */
    private val NO_SCREEN = setOf("list_templates", "list_macros", "read_macro", "save_macro", "delete_macro", "update_app", "update_macros", "stuck_screenshot",
        "list_recordings", "read_recording", "delete_recording", "list_trails", "read_trail", "list_fallbacks", "read_list")

    /** Tools that touch the screen: not while a macro is driving it. */
    private val DRIVES = setOf("tap", "swipe", "back", "walk", "launch_game")

    private fun call(t: PhoneTools, name: String, a: Map<String, Any?>): ToolResult {
        lastCall = System.currentTimeMillis()
        if (Runner.isRunning && name in DRIVES) {
            return ToolResult("a macro (${Runner.current}) is running; use macro_status, or stop_macro first", isError = true)
        }
        if (Recorder.isRecording && name in DRIVES) {
            return ToolResult("the user is recording a run by hand: don't tap or swipe; call stop_recording when they are done", isError = true)
        }
        stop.set(false)
        if (!Runner.isRunning) MacroLog.show("Claude (connector): $name") // a running macro keeps its own status line
        // the screen on (and kept on while Claude works): with it off the capture is black and taps land nowhere
        if (name !in NO_SCREEN) ScreenWake.ensureOn("connector", SCREEN_HOLD_MS)
        // not after the connector was turned off with this call still queued: the ring stays off
        val counted = enabled.get() && control.begin(name)
        if (counted) {
            main.removeCallbacks(controlOver)
            changed()
        }
        return try {
            when (name) {
                "screenshot" -> t.screenshot(null)
                "zoom" -> t.screenshot(t.box(a["region"]) ?: throw IllegalArgumentException("region [x0, y0, x1, y1] needed"))
                "wake_screen" -> t.wakeScreen()
                "tap" -> t.tap(t.point(listOf(a["x"], a["y"])), if (a["double"] == true) 2 else 1)
                "swipe" -> t.swipe(t.point(a["from"]), t.point(a["to"]), (t.num(a["ms"]) ?: 450.0).coerceIn(100.0, 6000.0).toLong())
                "back" -> t.back()
                "wait" -> t.wait(t.num(a["seconds"])?.coerceAtMost(30.0))
                "walk" -> t.walk(a)
                "read_text" -> t.readText(a)
                "find_template" -> t.findTemplate(a)
                "list_templates" -> t.listTemplates()
                "list_macros" -> t.listMacros()
                "read_macro" -> t.readMacro(a)
                "start_macro" -> t.startMacro(a)
                "macro_status" -> t.macroStatus(a)
                "stop_macro" -> t.stopMacro()
                "stuck_screenshot" -> t.stuckScreenshot(a)
                "save_template" -> t.saveTemplate(a)
                "save_macro" -> t.saveMacro(a["yaml"]?.toString().orEmpty())
                "delete_macro" -> t.deleteMacro(a)
                "launch_game" -> t.launchGame()
                "floating_controls" -> t.floatingControls(a)
                "start_recording" -> t.startRecording()
                "stop_recording" -> t.stopRecording(a)
                "list_trails" -> t.listTrails(a)
                "read_trail" -> t.readTrail(a)
                "list_fallbacks" -> t.listFallbacks(a)
                "read_list" -> t.readList(a)
                "list_recordings" -> t.listRecordings()
                "read_recording" -> t.readRecording(a)
                "delete_recording" -> t.deleteRecording(a)
                "update_app" -> updateApp(t.app, a)
                "update_macros" -> updateMacros(t.app)
                else -> ToolResult("unknown tool $name", isError = true)
            }
        } catch (s: StopScenario) {
            val why = s.message ?: "stopped"
            if (why == "stop requested" || stop.get()) ToolResult("stopped by the user on the phone", isError = true)
            else ToolResult(why, isError = true)
        } finally {
            if (counted) {
                control.end(android.os.SystemClock.uptimeMillis())
                main.removeCallbacks(controlOver)
                if (enabled.get()) main.postDelayed(controlOver, ClaudeControl.HOLD_MS)
            }
        }
    }

    /**
     * Install the newest CI build of a branch (default: the one the phone follows, "main" at first)
     * with no taps from the user: the app restarts and comes back with capture and the connector on.
     */
    private fun updateApp(app: android.content.Context, a: Map<String, Any?>): ToolResult {
        if (Runner.isRunning) return ToolResult("a macro (${Runner.current}) is running: stop_macro first", isError = true)
        val branch = a["branch"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: Updater.channel(app)
        Logic.init(app)
        val newer = try { Updater.checkDev(branch) } catch (e: Exception) { return ToolResult("can't check '$branch': ${e.message}", isError = true) }
            ?: return ToolResult("up to date: already the newest build of '$branch' (${BuildConfig.VERSION_NAME}, ${Logic.describe()})")
        // only the logic changed: load its pack now (seconds, no install, no restart, no Play Protect)
        if (newer.logicOnly) {
            val message = try { Updater.update(app, branch) } catch (e: Exception) { return ToolResult("update failed: ${e.message}", isError = true) }
            return ToolResult(if (message.startsWith("installing")) "$message. The connector is offline meanwhile: wait about 90 seconds, then call macro_status to check."
                else "$message (build ${newer.version} of '$branch')")
        }
        if (ClaudeSettings.away(app)) return ToolResult("Away mode is on: build ${newer.version} of '$branch' needs an install, which closes " +
            "the app, so nothing was installed. The user turns Away mode off on System → Claude when they are at the phone.", isError = true)
        if (!Updater.canInstall(app)) {
            main.post { Updater.openInstallPermission(app) }
            return ToolResult("the user must allow \"Install unknown apps\" for ${GameProfile.current.appName} once (the settings page is now open on the phone), then call update_app again", isError = true)
        }
        // the download and install run after this answer: the app is replaced (and restarts) at the end
        Thread {
            val r = runCatching { Updater.update(app, branch) }
            r.onSuccess { MacroLog.i(it) }.onFailure { MacroLog.e("update failed: ${it.message}") }
        }.start()
        return ToolResult("updating to ${newer.version} from '$branch' (this phone has ${BuildConfig.VERSION_NAME}). The app restarts and turns " +
            "screen capture and the connector back on by itself, then opens the game: wait about 90 seconds (the connector is offline meanwhile), " +
            "then call macro_status to check.")
    }

    /** Download the newest macro pack (macros, templates, data) of the branch the phone follows. Blocking. */
    private fun updateMacros(app: android.content.Context): ToolResult {
        if (Runner.isRunning) return ToolResult("a macro (${Runner.current}) is running: stop_macro first", isError = true)
        val pack = try { MacroLibrary.checkNewer(app) } catch (e: Exception) { return ToolResult("can't check the macros: ${e.message}", isError = true) }
            ?: return ToolResult("the macros are up to date (${MacroLibrary.installed(app)?.let { "${it.branch}@${it.commit.take(7)}" }})")
        return try {
            MacroLibrary.install(app, pack)
            ToolResult("macros updated to ${pack.branch}@${pack.commit.take(7)}; the next start_macro uses them (templates for these tools: turn the connector off and on)")
        } catch (e: Exception) { ToolResult("macro update failed: ${e.message}", isError = true) }
    }

    private fun str(d: String) = mapOf("type" to "string", "description" to d)
    private fun int(d: String) = mapOf("type" to "integer", "description" to d)
    private fun xy(d: String) = mapOf("type" to "array", "items" to mapOf("type" to "integer"), "minItems" to 2, "maxItems" to 2, "description" to d)
    private fun box() = mapOf("type" to "array", "items" to mapOf("type" to "integer"), "minItems" to 4, "maxItems" to 4, "description" to "[x0, y0, x1, y1] in screenshot pixels")

    /** The connector's tools (flat names: Claude chats have no computer use toolset). */
    val TOOLS: List<McpServer.McpTool> = listOf(
        McpServer.McpTool("screenshot", "Take a screenshot of the phone (${GameProfile.current.name}, landscape). Coordinates for the other tools are pixels in this image.", emptyMap()),
        McpServer.McpTool("wake_screen", "Turn the phone's screen on if it is off, and say whether the screen and the screen capture work (an all-black screenshot means the screen is off or capture stopped). The other tools also turn the screen on by themselves.", emptyMap()),
        McpServer.McpTool("zoom", "A closer screenshot of one part of the screen, for small text or icons.", mapOf("region" to box()), listOf("region")),
        McpServer.McpTool("tap", "Tap the screen at (x, y) in screenshot pixels. The app refuses taps that could spend or buy premium currency or pay real money, and nothing can allow them: stop and tell the user (then tap, swipe and walk stay locked until that screen is gone: use back, or tap the shop's X) and asks the user on the phone before risky taps.",
            mapOf("x" to int("x in screenshot pixels"), "y" to int("y in screenshot pixels"), "double" to mapOf("type" to "boolean", "description" to "double tap")), listOf("x", "y")),
        McpServer.McpTool("swipe", "Swipe (drag a finger) from one point to another, in screenshot pixels: scroll lists, pan maps.",
            mapOf("from" to xy("[x, y] start"), "to" to xy("[x, y] end"), "ms" to int("duration, 100-6000, default 450")), listOf("from", "to")),
        McpServer.McpTool("back", "Press Android Back (closes most game dialogs).", emptyMap()),
        McpServer.McpTool("wait", "Wait a few seconds (up to 30) for the game to load or animate.", mapOf("seconds" to mapOf("type" to "number", "description" to "0.1-30")), listOf("seconds")),
        McpServer.McpTool("walk", "Move the party on a field map: hold the virtual stick in one direction for ms milliseconds (left/right to walk, up/down for doors and stairs).",
            mapOf("direction" to mapOf("type" to "string", "enum" to listOf("left", "right", "up", "down")), "ms" to int("how long to hold, 200-6000")), listOf("direction")),
        McpServer.McpTool("read_text", "On-device OCR: every text line on screen (or inside region) with its centre in screenshot pixels. Cheaper and more exact than a screenshot for labels and numbers.",
            mapOf("region" to box())),
        McpServer.McpTool("find_template", "Look for a known UI element (template) on screen; returns its centre in screenshot pixels and the match score.",
            mapOf("name" to str("template name, see list_templates")), listOf("name")),
        McpServer.McpTool("list_templates", "Names of the UI templates the app knows (from the macro library and the user's own).", emptyMap()),
        McpServer.McpTool("list_macros", "The macros in the app (the macro library downloaded from GitHub, plus custom ones saved with save_macro), with their descriptions and params.", emptyMap()),
        McpServer.McpTool("read_macro", "The YAML of a macro (battle, grind-battles, watch-ad, open-menu and back-to-field are basic macros other macros run with `run:`).",
            mapOf("name" to str("macro name")), listOf("name")),
        McpServer.McpTool("start_macro", "Start a macro or a routine (its macros one after another); it runs on the phone without you, with the options the user chose for it in the app plus params. Returns at once: follow it with macro_status.",
            mapOf("name" to str("macro name"), "params" to mapOf("type" to "object", "description" to "param values, e.g. {\"battles\": 5}", "additionalProperties" to mapOf("type" to "string"))), listOf("name")),
        McpServer.McpTool("macro_status", "Whether a macro is running, what it is doing now, why the last one stopped, the phone's battery, Wi-Fi and Away mode, whether the screen is on and the capture shows it (warns about an all-black capture), news since a Claude last looked (macro outcomes, scheduled runs, answers to Allow/Deny questions; each listed once), and the last log lines.",
            mapOf("lines" to mapOf("type" to "integer", "description" to "how many of the last log lines (default 15, up to 600)"),
                "find" to str("only log lines containing this text (case ignored)"))),
        McpServer.McpTool("stop_macro", "Stop the running macro.", emptyMap()),
        McpServer.McpTool("stuck_screenshot", "The screenshot the app saved when a macro got stuck, failed or made a safety stop (the screen at that moment, also for scheduled runs nobody watched), with the macro, the reason and where it was; the newest one, or the one named. Also lists the other saved ones. macro_status outcomes name the file.",
            mapOf("name" to str("file name from macro_status or the list, e.g. 20261118-150412-start-game.jpg (default: the newest)"),
                "kind" to str("\"stuck\" (stuck, failed or safety stop) or \"missing\" (a macro did not find what it expected); default: both"))),
        McpServer.McpTool("save_template", "Save a small box of the current screen as a named template (a stable label or icon, no numbers or moving parts), usable in macros by name.",
            mapOf("name" to str("lowercase letters, digits and _, e.g. quest_board_title"), "region" to box(), "notes" to str("what it is")), listOf("name", "region")),
        McpServer.McpTool("save_macro", "Save a custom macro (YAML in the app's macro format), listed under Custom, replacing the custom macro with that name. Use it for drafts and exceptional one-offs: a macro that fits a library category (one of the game's groups, or basic) is published to the GitHub repo once it works, for every user. Library macros can't be replaced here: change them in the repo.",
            mapOf("yaml" to str("the whole macro file")), listOf("yaml")),
        McpServer.McpTool("delete_macro", "Delete a custom macro (e.g. after publishing it to the library).", mapOf("name" to str("macro name")), listOf("name")),
        McpServer.McpTool("launch_game", "Open ${GameProfile.current.name} (or bring it to the front).", emptyMap()),
        McpServer.McpTool("floating_controls", "Fold or unfold this app's floating buttons near the right edge (never tap them), or see whether they are folded and the area they cover. " +
            "Unfolded they block game taps under them; tap and swipe fold them by themselves when needed.",
            mapOf("action" to mapOf("type" to "string", "enum" to listOf("fold", "unfold", "status"), "description" to "default status")), listOf("action")),
        McpServer.McpTool("start_recording", "Start recording a run the USER plays by hand on the phone (needs the one-time Wireless debugging pairing; if it isn't set up the phone shows the setup and this says so). The app keeps every touch (taps, holds, turning swipes), a frame of the screen every 0.5 s, the text of item banners and the area map views. Tell the user to play, then stop with stop_recording. Taps and swipes by you are refused while it runs.", emptyMap()),
        McpServer.McpTool("stop_recording", "Stop the recording and keep it on the phone under a name. It never leaves the phone except through read_recording.",
            mapOf("name" to str("lowercase letters, digits, - and _, e.g. dungeon-map-1")), listOf("name")),
        McpServer.McpTool("list_trails", "The trails of past macro runs kept on the phone (every run's taps, holds, log lines, screens and what the game steps added: legs, map reads, pickups, fallbacks), newest first: file, start, macro, length, outcome, how many fallbacks, size. Kept up to 100 MB and 90 days, long after macro_status's 600 log lines are gone.",
            mapOf("macro" to str("only this macro's trails"), "limit" to mapOf("type" to "integer", "description" to "how many (default 20)"))),
        McpServer.McpTool("read_trail", "Read one run's trail as JSON lines (t = ms since the run started, k = kind: start, log, status, tap, drag, hold, move, back, screen, part, fallback, fixed, end, plus the game's own kinds). Page through it, and filter, so only what you need comes back.",
            mapOf("run" to str("file name from list_trails, the start of one (e.g. 20261214-0830), or last (default)"),
                "kinds" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "only these kinds, e.g. [\"leg\", \"fallback\"] (default: all)"),
                "find" to str("only events containing this text (case ignored)"),
                "from" to mapOf("type" to "integer", "description" to "skip this many matching events (default 0)"),
                "limit" to mapOf("type" to "integer", "description" to "how many events (default 100, up to 500)"))),
        McpServer.McpTool("list_fallbacks", "The open fallbacks: every time a macro fell back to discovery where a fixed path or stored spot should have worked, from the kept trails, grouped (macro and spot), most often first, with what was expected and what was found. A fallback leaves the list once a later run passed that spot on the fixed path. Each one is a bug to fix.",
            mapOf("macro" to str("only this macro's"))),
        McpServer.McpTool("read_list", "The lists that macros read off the game and saved on the phone (for example an inventory): each entry with its amount and when the list was read. Needs no game. An entry that is missing or shows ? was never read: unknown, not zero.",
            mapOf("query" to str("only entries whose name or list title has every one of these words"), "macro" to str("only this macro's lists"),
                "limit" to mapOf("type" to "integer", "description" to "how many entries (default 200)"))),
        McpServer.McpTool("list_recordings", "The recordings saved on the phone, with their size.", emptyMap()),
        McpServer.McpTool("read_recording", "A saved recording as JSON: gestures (down_ms, gap_ms, dur_ms, points [ms since the press, x, y as screen fractions], label = the text under a tap), lines (banner texts that matched, with the time), map_views (times the area map was open). Save the JSON to a file and split it into taps, holds and turns with tools/macroforge_recording.py. With frame_ms or map_view it returns a picture instead: the frame nearest to that time, or the Nth map view.",
            mapOf("name" to str("recording name"), "points" to mapOf("type" to "boolean", "description" to "include each move's points (default true)"),
                "frame_ms" to int("a picture: the frame nearest to this many ms after the start"), "map_view" to int("a picture: the Nth (from 0) map view")), listOf("name")),
        McpServer.McpTool("delete_recording", "Delete a saved recording from the phone.", mapOf("name" to str("recording name")), listOf("name")),
        McpServer.McpTool("update_app", "Update the ${GameProfile.current.appName} app itself to the newest CI build of a GitHub branch of ${GameProfile.current.repo}, with no taps from the user. The app restarts; the connector is back in about 90 s.",
            mapOf("branch" to str("branch whose build to install, e.g. main (default: the branch the phone follows now)"))),
        McpServer.McpTool("update_macros", "Download the newest macro pack (macros, templates, data files) published by CI for the branch the phone follows (falls back to main). No app restart.", emptyMap()),
    )
}
