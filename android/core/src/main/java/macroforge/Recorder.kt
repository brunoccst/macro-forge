package macroforge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

/**
 * Record a run played by hand, so it can be turned into a fixed macro (docs/recording.md).
 *
 * Android gives an app no way to watch the touches another app gets, but ADB's shell can read the
 * touchscreen itself (`getevent`) without getting in the way. So while recording the game gets every
 * touch as usual (live, long holds, turns mid-swipe) and the touchscreen is read through the app's
 * own ADB ([AppAdb], paired once with Wireless debugging). Meanwhile the app keeps a frame of the
 * screen every `recording.frame_ms` (game.yaml, [GameProfile.Recording]), reads the text on each
 * frame, and keeps the lines that match `recording.text` (e.g. a banner that says an item was
 * picked up) and the frames that match `recording.map_views` (an area map the player opened).
 *
 * Saved per recording, in the app's external files folder (never commit it: the frames are
 * screenshots of an account):
 *   recordings/<name>/recording.json   the moves, the text lines, the map views (see [Session.finish])
 *   recordings/<name>/frames/fMMMMMMM.jpg   the screen MMMMMMM ms after the start
 *
 * Started by the floating ⏺ button or the connector's start_recording; stopped by ⏹ (it asks for a
 * name, [RecordingActivity]) or stop_recording. Claude reads it with read_recording; the Python side
 * (tools/macroforge_recording.py) splits the moves into taps, holds, flicks and turning swipes.
 */
object Recorder {
    /** A move as the finger made it: [points] are (ms since the press, x, y), x and y as fractions of the screen. */
    class Gesture(val downMs: Long, val points: List<Triple<Long, Double, Double>>, val multiTouch: Boolean) {
        val durMs: Long get() = points.last().first
        var gapMs = 0L
        var frame: String? = null
        var label: String? = null
    }

    /** A text line of the screen that matched `recording.text`: [ms] since the start, its centre as screen fractions. */
    class Line(val ms: Long, val text: String, val x: Double, val y: Double)

    @Volatile
    var session: Session? = null
        private set
    val isRecording get() = session != null

    /** Notified (on the main thread) when recording starts or stops. */
    val listeners = CopyOnWriteArrayList<() -> Unit>()
    private fun changed() = Handler(Looper.getMainLooper()).post { listeners.forEach { runCatching { it() } } }

    private val NAME = Regex("^[a-z0-9][a-z0-9_-]{0,47}$")
    fun validName(name: String) = NAME.matches(name)

    /** Turn "Dungeon Map 1" into "dungeon-map-1". */
    fun suggestName(raw: String) = raw.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(48)

    fun root(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "recordings").apply { mkdirs() }

    fun list(context: Context): List<String> =
        root(context).listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") && File(it, "recording.json").isFile }
            .map { it.name }.sorted()

    /**
     * Start recording. Null = recording; else why it didn't start (not paired, Wireless debugging off,
     * a macro running...). Blocking for up to 40 s while the app's ADB connects: call off the main thread.
     */
    fun start(context: Context): String? {
        val app = context.applicationContext
        synchronized(this) {
            if (session != null) return "already recording: stop it first (stop_recording, or ⏹ on the phone)"
            if (Runner.isRunning) return "a macro is running (${Runner.current}): stop it before recording"
            if (!AppAdb.paired(app)) {
                Handler(Looper.getMainLooper()).post {
                    runCatching { app.startActivity(android.content.Intent(app, AdbSetupActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                return "recording isn't set up: the app must be paired once with Wireless debugging. The setup screen is open on the phone " +
                    "(System → Setup → Recording); the user has to do it (docs/recording.md)."
            }
            if (AppAdb.wirelessDebuggingOn(app) == false) return AppAdb.status(app)
            root(app).listFiles().orEmpty().filter { it.name.startsWith(".pending") }.forEach { it.deleteRecursively() }
            val dir = File(root(app), ".pending-${System.currentTimeMillis()}").apply { mkdirs() }
            session = Session(app, dir)
        }
        val s = session ?: return "already recording"
        s.start()
        val err = s.awaitReady(40_000)
        if (err != null) {
            abort(s, err)
            return err
        }
        if (MacroService.capture == null) MacroLog.i("recording touches without the screen (allow screen capture to keep frames)")
        MacroLog.status("recording: make your moves, then ⏹")
        changed()
        return null
    }

    /** Result of [stop]: the pending folder, or why there is none. */
    class Stopped(val dir: File?, val message: String)

    /**
     * Stop and write the pending recording (name it with [save]). Blocking: call off the main thread.
     * Moves that start on the floating buttons (the ⏹ press) are left out.
     */
    fun stop(context: Context): Stopped {
        val s = synchronized(this) { session.also { session = null } } ?: return Stopped(null, "not recording")
        s.close()
        changed()
        val dir = runCatching { s.finish(exclude(context)) }.onFailure { MacroLog.e("recording: could not save", it) }.getOrNull()
        return if (dir != null) Stopped(dir, "recorded; name it to save it") else Stopped(null, s.problem() ?: "nothing was recorded (no touches)")
    }

    /** The area of the floating buttons as screen fractions, or null. */
    private fun exclude(context: Context): Region? {
        val r = InputService.instance?.controls()?.second ?: return null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val p = android.graphics.Point()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
        if (p.x == 0 || p.y == 0) return null
        return Region(r.left.toDouble() / p.x, r.top.toDouble() / p.y, r.width().toDouble() / p.x, r.height().toDouble() / p.y)
    }

    /** Give a pending recording its name (a name used again is replaced). */
    fun save(context: Context, pending: File, name: String): File {
        require(validName(name)) { "use lowercase letters, digits, - and _ (e.g. dungeon-map-1)" }
        val dest = File(root(context), name)
        if (dest.exists()) dest.deleteRecursively()
        require(pending.renameTo(dest)) { "could not save the recording" }
        val json = File(dest, "recording.json")
        json.writeText(JSONObject(json.readText()).put("name", name).toString(1))
        MacroLog.i("recording '$name' saved")
        return dest
    }

    fun delete(context: Context, name: String): Boolean {
        if (!validName(name)) return false
        val d = File(root(context), name)
        return d.isDirectory && d.deleteRecursively()
    }

    /** Give the saved recording [from] the name [to]; null when done, else why not (a recording with that name is kept). */
    fun rename(context: Context, from: String, to: String): String? {
        if (!validName(to)) return "use lowercase letters, digits, - and _ (e.g. dungeon-map-1)"
        val src = File(root(context), from).takeIf { validName(from) && it.isDirectory } ?: return "there is no recording '$from'"
        if (from == to) return null
        val dest = File(root(context), to)
        if (dest.exists()) return "a recording named '$to' exists already"
        if (!src.renameTo(dest)) return "could not rename the recording"
        runCatching {
            val json = File(dest, "recording.json")
            json.writeText(JSONObject(json.readText()).put("name", to).toString(1))
        }
        MacroLog.i("recording '$from' renamed to '$to'")
        return null
    }

    /** One line per saved recording, for list_recordings. */
    fun describe(context: Context): String {
        val names = list(context)
        if (names.isEmpty()) return "no recordings saved" + if (isRecording) " (one is being recorded)" else ""
        return names.joinToString("\n") { n ->
            val j = runCatching { JSONObject(File(root(context), n).resolve("recording.json").readText()) }.getOrNull()
            if (j == null) "$n: unreadable"
            else "$n: ${j.optJSONArray("gestures")?.length() ?: 0} moves, ${j.optLong("end_ms") / 1000}s, ${j.optJSONArray("lines")?.length() ?: 0} text lines, " +
                "${j.optJSONArray("map_views")?.length() ?: 0} map views, ${j.optString("created")}"
        } + if (isRecording) "\n(one is being recorded now)" else ""
    }

    /**
     * The recording's data as JSON text for read_recording: moves (points thinned to one per 40 ms unless
     * [points] is false), text lines, map views. Frames are separate ([frame]).
     */
    fun read(context: Context, name: String, points: Boolean): String? {
        if (!validName(name)) return null
        val f = File(File(root(context), name), "recording.json").takeIf { it.isFile } ?: return null
        val j = JSONObject(f.readText())
        val g = j.optJSONArray("gestures") ?: JSONArray()
        for (i in 0 until g.length()) {
            val o = g.getJSONObject(i)
            val pts = o.optJSONArray("points") ?: continue
            if (!points) { o.remove("points"); continue }
            val out = JSONArray()
            var last = -1000L
            for (k in 0 until pts.length()) {
                val p = pts.getJSONArray(k)
                if (k == 0 || k == pts.length() - 1 || p.getLong(0) - last >= 40) { out.put(p); last = p.getLong(0) }
            }
            o.put("points", out)
        }
        return j.toString()
    }

    /** The frame of [name] nearest to [ms] after the start (or the [index]th map view), as JPEG bytes with its time. */
    fun frame(context: Context, name: String, ms: Long?, mapView: Int?): Pair<Long, ByteArray>? {
        if (!validName(name)) return null
        val dir = File(root(context), name)
        val frames = File(dir, "frames").listFiles().orEmpty().mapNotNull { f -> f.name.removePrefix("f").removeSuffix(".jpg").toLongOrNull()?.let { it to f } }
        if (frames.isEmpty()) return null
        val want = when {
            mapView != null -> {
                val v = runCatching { JSONObject(File(dir, "recording.json").readText()).optJSONArray("map_views") }.getOrNull() ?: return null
                if (mapView !in 0 until v.length()) return null
                v.getJSONObject(mapView).getLong("ms")
            }
            ms != null -> ms
            else -> 0L
        }
        val best = frames.minByOrNull { kotlin.math.abs(it.first - want) } ?: return null
        return best.first to best.second.readBytes()
    }

    /** Ends a recording that couldn't start or lost its touch reader (any thread). */
    internal fun abort(s: Session, why: String) {
        synchronized(this) { if (session === s) session = null else return }
        s.close()
        s.dir.deleteRecursively()
        MacroLog.i("recording failed: $why")
        toast(s.context, "Recording failed: $why")
        changed()
    }

    internal fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post { android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show() }
    }

    /** A recording in progress. */
    class Session(internal val context: Context, val dir: File) {
        private val profile = GameProfile.current.recording
        private val startUptime = SystemClock.uptimeMillis()
        private val startWall = System.currentTimeMillis()
        @Volatile private var running = true
        @Volatile private var failed: String? = null
        @Volatile private var stream: io.github.muntashirakon.adb.AdbStream? = null
        private val ready = CountDownLatch(1)
        private var reader: Thread? = null
        private var framer: Thread? = null
        private val frames = File(dir, "frames")
        private var width = 0
        private var height = 0
        private var rotation = 1
        private val lines = ArrayList<Line>()
        private val mapViews = ArrayList<Pair<Long, String>>()

        /** The templates that mark a map view (`recording.map_view_templates`); null when there are none or they can't be loaded. */
        private val mapVision: Vision? by lazy {
            if (profile.mapViewTemplates.isEmpty()) return@lazy null
            runCatching {
                val files = MacroLibrary.files(context)
                val folders = (listOf("templates/common") + files.list("templates").filter { it != "common" }.map { "templates/$it" }).toTypedArray()
                Vision(Library.load(files, *folders).apply { addDir(Scenarios.userTemplates(context)) })
            }.onFailure { MacroLog.e("recording: map view templates not loaded", it) }.getOrNull()
        }

        /** True when [small] (a BGR frame) shows one of the map view templates. */
        private fun showsMapMark(small: Mat): Boolean {
            val v = mapVision ?: return false
            val gray = Mat()
            Imgproc.cvtColor(small, gray, Imgproc.COLOR_BGR2GRAY)
            val frame = Frame(gray)
            try {
                return profile.mapViewTemplates.any { n -> runCatching { v.find(frame, n) != null }.getOrDefault(false) }
            } finally { gray.release() }
        }

        fun problem(): String? = failed

        fun start() {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val p = android.graphics.Point()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
            width = p.x; height = p.y
            @Suppress("DEPRECATION") rotation = wm.defaultDisplay.rotation
            frames.mkdirs()
            reader = Thread { readTouches() }.apply { isDaemon = true; start() }
            framer = Thread { frameLoop() }.apply { isDaemon = true; start() }
        }

        /** Null when the touch reader is running, else why it isn't. */
        fun awaitReady(timeoutMs: Long): String? {
            ready.await(timeoutMs, TimeUnit.MILLISECONDS)
            return failed ?: if (ready.count > 0) "the app's ADB didn't connect in time: is Wireless debugging on? (${AppAdb.status(context)})" else null
        }

        /** The app's own ADB: `getevent -pl` once, then `getevent -lt` line by line into touches.log. */
        private fun readTouches() {
            // a connection left over from an earlier recording can be dead ("Stream closed"): one fresh try
            for (attempt in 0..1) {
                val err = AppAdb.connect(context)
                if (err != null) { failed = err; ready.countDown(); if (running) abort(this, err); return }
                try {
                    File(dir, "device.txt").writeText(AppAdb.shell(context, "getevent -pl"))
                    val s = AppAdb.stream(context, "getevent -lt")
                    stream = s
                    MacroLog.i("recording: reading the touchscreen")
                    ready.countDown()
                    File(dir, "touches.log").bufferedWriter().use { out ->
                        s.openInputStream().bufferedReader().forEachLine { line ->
                            out.write(line.trimEnd('\r')); out.newLine(); out.flush()
                        }
                    }
                    return
                } catch (e: Exception) {
                    if (!running) return
                    if (attempt == 0 && ready.count > 0L) {
                        MacroLog.i("recording: the ADB connection was dead (${e.javaClass.simpleName}); connecting again")
                        AppAdb.reset()
                        continue
                    }
                    failed = "the touch reader stopped (${e.javaClass.simpleName}: ${e.message})"
                    MacroLog.e("recording: touch reader", e)
                    ready.countDown()
                    abort(this, failed ?: "the touch reader stopped")
                    return
                }
            }
        }

        /** A frame of the screen every frame_ms: saved, its text read (matching lines and map views kept). */
        private fun frameLoop() {
            val seen = HashMap<String, Long>()
            var lastMap = -1_000_000L
            while (running) {
                val t0 = SystemClock.uptimeMillis()
                val mat = MacroService.capture?.grabColor()
                if (mat != null) {
                    try {
                        val ms = t0 - startUptime
                        val small = Mat()
                        val scale = FRAME_WIDTH.toDouble() / mat.cols()
                        Imgproc.resize(mat, small, Size(FRAME_WIDTH.toDouble(), Math.round(mat.rows() * scale).toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                        val name = "f%07d.jpg".format(ms)
                        Imgcodecs.imwrite(File(frames, name).path, small, MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, 75))
                        val read = runCatching { readLines(small) }.getOrDefault(emptyList())
                        val marked = showsMapMark(small)
                        small.release()
                        val own = LiveLog.area
                        for (l in read) {
                            if (own != null && own.contains(l.center)) continue // this app's own log line is on the capture too
                            if (profile.matchesText(l.text)) {
                                val key = Ocr.norm(l.text)
                                val last = seen[key]
                                if (last == null || ms - last > TEXT_AGAIN_MS) lines += Line(ms, l.text, Math.round(l.center.x * 10000) / 10000.0, Math.round(l.center.y * 10000) / 10000.0)
                                seen[key] = ms
                            }
                        }
                        if ((marked || read.any { profile.matchesMap(it.text) }) && ms - lastMap > MAP_AGAIN_MS) { mapViews += ms to name; lastMap = ms }
                    } finally {
                        mat.release()
                    }
                }
                val wait = profile.frameMs - (SystemClock.uptimeMillis() - t0)
                if (wait > 0) Thread.sleep(wait)
            }
        }

        fun close() {
            running = false
            Thread { runCatching { stream?.close() } }.start()
        }

        /** Write recording.json from the touch log; null (and nothing kept) if no move was made. */
        fun finish(exclude: Region?): File? {
            val endMs = SystemClock.uptimeMillis() - startUptime
            reader?.join(5000)
            framer?.join(5000)
            failed?.let { MacroLog.i("recording failed: $it"); dir.deleteRecursively(); return null }
            val device = File(dir, "device.txt").takeIf { it.isFile }?.readText() ?: run { dir.deleteRecursively(); return null }
            val log = File(dir, "touches.log").takeIf { it.isFile }?.readText().orEmpty()
            val ts = TouchLog.parseDevices(device, log) ?: run { failed = "no touchscreen found in getevent"; dir.deleteRecursively(); return null }
            val moves = TouchLog.parseEvents(log, ts, rotation)
            val clock = if (moves.firstOrNull()?.let { it.downS > 1e8 } == true) "realtime" else "monotonic"
            // getevent's clock: since boot (same as uptimeMillis) or wall time
            val offset = if (clock == "realtime") startUptime - startWall else 0L
            val shots = frames.listFiles().orEmpty().mapNotNull { f -> f.name.removePrefix("f").removeSuffix(".jpg").toLongOrNull()?.let { it to f } }.sortedBy { it.first }
            val list = ArrayList<Gesture>()
            var prevEnd = 0L
            for (m in moves) {
                val down = Math.round(m.downS * 1000) + offset - startUptime
                if (down < -500) continue
                val pts = m.points
                if (pts.isEmpty()) continue
                // the ⏹ press itself (and anything else on the floating buttons)
                if (exclude != null && exclude.contains(Point(pts[0].second, pts[0].third))) continue
                val g = Gesture(down.coerceAtLeast(0), pts, m.multiTouch)
                g.gapMs = (g.downMs - prevEnd).coerceAtLeast(0)
                prevEnd = g.downMs + g.durMs
                shots.lastOrNull { it.first <= g.downMs - 30 }?.let { (_, f) ->
                    g.frame = "frames/${f.name}"
                    if (isTap(g)) {
                        val bgr = Imgcodecs.imread(f.path)
                        if (!bgr.empty()) g.label = runCatching { labelAt(bgr, pts[0].second, pts[0].third) }.getOrNull()
                        bgr.release()
                    }
                }
                list += g
            }
            if (list.isEmpty()) { dir.deleteRecursively(); return null }
            File(dir, "touches.log").delete()
            File(dir, "device.txt").delete()
            File(dir, "recording.json").writeText(toJson(list, endMs, clock).toString(1))
            MacroLog.status("recording: ${list.size} moves, ${endMs / 1000}s; name it to save")
            return dir
        }

        private fun toJson(gestures: List<Gesture>, endMs: Long, clock: String): JSONObject {
            val arr = JSONArray()
            gestures.forEachIndexed { i, g ->
                arr.put(JSONObject().apply {
                    put("i", i)
                    put("down_ms", g.downMs)
                    put("gap_ms", g.gapMs)
                    put("dur_ms", g.durMs)
                    if (g.multiTouch) put("multi_touch", true)
                    g.frame?.let { put("frame", it) }
                    g.label?.let { put("label", it) }
                    put("points", JSONArray().apply { g.points.forEach { (t, x, y) -> put(JSONArray().put(t).put(x).put(y)) } })
                })
            }
            return JSONObject().apply {
                put("version", 2)
                put("created", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US).format(java.util.Date()))
                put("app_version", BuildConfig.VERSION_NAME)
                put("screen", JSONArray().put(width).put(height))
                put("rotation", rotation)
                put("clock", clock)
                put("end_ms", endMs)
                put("frame_ms", profile.frameMs)
                put("gestures", arr)
                put("lines", JSONArray().apply {
                    lines.forEach { put(JSONObject().put("ms", it.ms).put("text", it.text).put("x", it.x).put("y", it.y)) }
                })
                put("map_views", JSONArray().apply {
                    mapViews.forEach { (ms, f) -> put(JSONObject().put("ms", ms).put("frame", "frames/$f")) }
                })
            }
        }
    }

    /** The text lines of a BGR frame. */
    private fun readLines(bgr: Mat): List<Ocr.Line> {
        val rgba = Mat()
        Imgproc.cvtColor(bgr, rgba, Imgproc.COLOR_BGR2RGBA)
        val bmp = android.graphics.Bitmap.createBitmap(rgba.cols(), rgba.rows(), android.graphics.Bitmap.Config.ARGB_8888)
        org.opencv.android.Utils.matToBitmap(rgba, bmp)
        rgba.release()
        return try { Ocr.read(bmp) } finally { bmp.recycle() }
    }

    /** The text line a tap at ([x], [y]) landed on (or the nearest one close by), read on [bgr]. */
    internal fun labelAt(bgr: Mat, x: Double, y: Double): String? {
        val lines = readLines(bgr)
        val p = Point(x, y)
        lines.firstOrNull { Region(it.box.x - 0.01, it.box.y - 0.015, it.box.w + 0.02, it.box.h + 0.03).contains(p) }?.let { return it.text }
        return lines.map { it to hypot(it.center.x - x, (it.center.y - y) * 0.45) }
            .filter { it.second < 0.04 }.minByOrNull { it.second }?.first?.text
    }

    internal fun isTap(g: Gesture): Boolean {
        val (_, x0, y0) = g.points.first()
        val far = g.points.maxOf { hypot(it.second - x0, (it.third - y0) * 0.45) }
        return g.durMs < 500 && far < 0.012
    }

    const val FRAME_WIDTH = 1024
    /** The same banner this long after it was last seen counts as a new one (ms). */
    private const val TEXT_AGAIN_MS = 4000L
    /** A map view is kept at most this often (ms). */
    private const val MAP_AGAIN_MS = 1500L
}
