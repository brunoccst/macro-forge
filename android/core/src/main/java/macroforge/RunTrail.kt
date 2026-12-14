package macroforge

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The trail of a run: a lasting record of every step it took, kept on the phone (files/trails) long
 * after the app log's 600 lines are gone. One file per macro run, one JSON line per event with the
 * ms since the run started: `{"t":1234,"k":"tap","x":0.5,...}`.
 *
 * The core writes the events every macro has (log lines, status lines, taps, drags, holds, Back,
 * screens, timed parts, the end). Game code adds its own with [Context.trail] and reports a
 * discovery with [Context.fallback] (kind "fallback", see [fallbacks]).
 *
 * While a run goes the file is plain text (a crash loses nothing); when it ends it is gzipped and a
 * line is added to the index (trails/index.jsonl). Old trails go by [rotate]: past [MAX_DAYS] days,
 * then oldest first past [MAX_BYTES]. A write that fails never stops the run. Plain JVM code (no
 * Android classes), so it is unit tested without a device.
 */
object RunTrail {
    /** Kept at most this long (days) and this big (bytes, the files together). */
    const val MAX_DAYS = 90
    const val MAX_BYTES = 100L * 1024 * 1024

    /** Events of one run kept at most (a loop that logs without end can't fill the phone). */
    const val MAX_EVENTS = 400_000

    /** What one finished run adds to the index and to [list]. */
    data class Info(
        val file: String,
        val macro: String,
        val start: Long,
        val end: Long,
        val outcome: String,
        val reason: String,
        val fallbacks: Int,
        val bytes: Long,
        val source: String = "app",
        val routine: String? = null,
    ) {
        val ms get() = (end - start).coerceAtLeast(0)
    }

    private val json = ObjectMapper()
    private val lock = Any()
    private var dir: File? = null

    // the run being written (null: none)
    private var out: BufferedWriter? = null
    private var plain: File? = null
    private var macro = ""
    private var startedAt = 0L
    private var source = "app"
    private var routine: String? = null
    private var events = 0
    private var dropped = 0
    private var fallbackCount = 0

    fun init(filesDir: File) {
        synchronized(lock) {
            if (dir != null) return
            dir = File(filesDir, "trails")
            runCatching { recover() }
        }
    }

    /** For tests: keep the trails in [d]. */
    fun useDir(d: File) = synchronized(lock) { dir = d; out = null; plain = null }

    /** True while a run's trail is being written. */
    val active: Boolean get() = out != null

    /** Start the trail of a run of [macroName]. */
    fun begin(macroName: String, startMs: Long, from: String, inRoutine: String?) {
        synchronized(lock) {
            val d = dir ?: return
            runCatching {
                d.mkdirs()
                close(null)
                macro = macroName; startedAt = startMs; source = from; routine = inRoutine
                events = 0; dropped = 0; fallbackCount = 0
                val f = File(d, fileName(macroName, startMs) + ".jsonl")
                plain = f
                out = BufferedWriter(OutputStreamWriter(FileOutputStream(f), Charsets.UTF_8), 16 * 1024)
                val m = LinkedHashMap<String, Any?>()
                m["k"] = "start"; m["macro"] = macroName; m["start"] = startMs; m["source"] = from
                if (inRoutine != null) m["routine"] = inRoutine
                write(m, 0)
            }.onFailure { out = null; plain = null }
        }
    }

    /** One event of kind [kind] with [fields]; nothing when no run is being written. */
    fun event(kind: String, fields: Map<String, Any?> = emptyMap()) {
        if (out == null) return
        synchronized(lock) {
            if (out == null) return
            if (events >= MAX_EVENTS) { dropped++; return }
            val m = LinkedHashMap<String, Any?>()
            m["k"] = kind
            m.putAll(fields)
            runCatching { write(m, System.currentTimeMillis() - startedAt) }.onFailure { out = null }
        }
    }

    /** A fallback (a discovery, a search where a fixed path should have been): an event of its own, counted per run. */
    fun fallback(what: String, fields: Map<String, Any?>) {
        synchronized(lock) { if (out != null) fallbackCount++ }
        event("fallback", linkedMapOf<String, Any?>("what" to what) + fields)
    }

    private fun write(m: Map<String, Any?>, t: Long) {
        val o = out ?: return
        val line = LinkedHashMap<String, Any?>()
        line["t"] = t
        line.putAll(m)
        o.write(json.writeValueAsString(line))
        o.write("\n")
        events++
    }

    /** End the run: close, gzip, index. The trail's file name (null when nothing was written). */
    fun end(reason: String, outcome: String, shot: String?): String? {
        synchronized(lock) {
            if (out == null) return null
            runCatching {
                val m = LinkedHashMap<String, Any?>()
                m["k"] = "end"; m["reason"] = reason; m["outcome"] = outcome; m["fallbacks"] = fallbackCount
                if (!shot.isNullOrEmpty()) m["shot"] = shot
                if (dropped > 0) m["dropped"] = dropped
                events = 0
                write(m, System.currentTimeMillis() - startedAt)
            }
            return close(Info("", macro, startedAt, System.currentTimeMillis(), outcome, reason, fallbackCount, 0, source, routine))
        }
    }

    /** Close the open file; with [info] gzip it and add it to the index. The final file name. */
    private fun close(info: Info?): String? {
        val o = out ?: return null
        val f = plain
        out = null; plain = null
        runCatching { o.flush(); o.close() }
        if (f == null || !f.exists()) return null
        val gz = File(f.parentFile, f.name + ".gz")
        return runCatching {
            gzip(f, gz)
            f.delete()
            if (info != null) {
                val done = info.copy(file = gz.name, bytes = gz.length())
                File(gz.parentFile, "index.jsonl").appendText(infoJson(done) + "\n")
                rotate()
            }
            gz.name
        }.getOrNull()
    }

    private fun gzip(from: File, to: File) {
        FileInputStream(from).use { i -> GZIPOutputStream(FileOutputStream(to)).use { o -> i.copyTo(o) } }
    }

    /** Plain files left by a run the app died in: gzip them and index what can be read of them. */
    private fun recover() {
        val d = dir ?: return
        for (f in d.listFiles { x -> x.name.endsWith(".jsonl") && x.name != "index.jsonl" }.orEmpty()) {
            if (f == plain) continue
            val gz = File(d, f.name + ".gz")
            runCatching {
                gzip(f, gz)
                f.delete()
                val info = scan(gz)?.copy(file = gz.name, bytes = gz.length(), outcome = "app died", reason = "the app stopped during the run")
                if (info != null) File(d, "index.jsonl").appendText(infoJson(info) + "\n")
            }
        }
    }

    private fun scan(gz: File): Info? = lines(gz).firstOrNull()?.let { first ->
        Info(gz.name, first["macro"]?.toString() ?: return null, (first["start"] as? Number)?.toLong() ?: return null,
            gz.lastModified(), "", "", 0, gz.length(), first["source"]?.toString() ?: "app", first["routine"]?.toString())
    }

    // --- reading ------------------------------------------------------------------------------

    private fun infoJson(i: Info): String {
        val m = LinkedHashMap<String, Any?>()
        m["file"] = i.file; m["macro"] = i.macro; m["start"] = i.start; m["end"] = i.end; m["outcome"] = i.outcome
        m["reason"] = i.reason; m["fallbacks"] = i.fallbacks; m["bytes"] = i.bytes; m["source"] = i.source
        if (i.routine != null) m["routine"] = i.routine
        return json.writeValueAsString(m)
    }

    @Suppress("UNCHECKED_CAST")
    private fun infoFrom(line: String): Info? = runCatching {
        val m = json.readValue(line, Map::class.java) as Map<String, Any?>
        Info(m["file"]?.toString() ?: return null, m["macro"]?.toString() ?: return null, (m["start"] as? Number)?.toLong() ?: return null,
            (m["end"] as? Number)?.toLong() ?: return null, m["outcome"]?.toString().orEmpty(), m["reason"]?.toString().orEmpty(),
            (m["fallbacks"] as? Number)?.toInt() ?: 0, (m["bytes"] as? Number)?.toLong() ?: 0, m["source"]?.toString() ?: "app", m["routine"]?.toString())
    }.getOrNull()

    /** The finished trails still on the phone, newest first; [macro] only that macro's. */
    fun list(macro: String? = null): List<Info> = synchronized(lock) {
        val d = dir ?: return emptyList()
        val idx = File(d, "index.jsonl")
        if (!idx.exists()) return emptyList()
        idx.readLines().mapNotNull { if (it.isBlank()) null else infoFrom(it) }
            .filter { File(d, it.file).exists() && (macro == null || it.macro == macro) }
            .sortedByDescending { it.start }
    }

    /** The events of the trail file [name], in order; a line that doesn't parse is skipped. */
    @Suppress("UNCHECKED_CAST")
    fun lines(f: File): Sequence<Map<String, Any?>> = sequence {
        val input = if (f.name.endsWith(".gz")) GZIPInputStream(FileInputStream(f)) else FileInputStream(f)
        input.bufferedReader(Charsets.UTF_8).use { r ->
            for (l in r.lineSequence()) {
                if (l.isBlank()) continue
                val m = runCatching { json.readValue(l, Map::class.java) as Map<String, Any?> }.getOrNull() ?: continue
                yield(m)
            }
        }
    }

    /** The file of a run: [run] is its file name, or the start of one ("20261214-0830"), or "last"; null when none matches. */
    fun find(run: String, macro: String? = null): File? {
        val d = dir ?: return null
        val all = list(macro)
        val want = run.trim().removeSuffix(".gz").removeSuffix(".jsonl")
        val hit = if (want.isEmpty() || want == "last") all.firstOrNull() else all.firstOrNull { it.file.removeSuffix(".jsonl.gz") == want }
            ?: all.firstOrNull { it.file.startsWith(want) }
        return hit?.let { File(d, it.file) }
    }

    /**
     * A page of a run's events: only those of [kinds] (empty: all) whose JSON contains [contains]
     * (case ignored), the [from]-th matching one on, at most [limit]; the lines as JSON, and whether more follow.
     */
    fun read(f: File, kinds: Set<String>, contains: String, from: Int, limit: Int): Pair<List<String>, Boolean> {
        val needle = contains.trim().lowercase()
        val got = ArrayList<String>()
        var i = 0
        var more = false
        for (m in lines(f)) {
            if (kinds.isNotEmpty() && m["k"]?.toString() !in kinds) continue
            val s = json.writeValueAsString(m)
            if (needle.isNotEmpty() && needle !in s.lowercase()) continue
            if (i++ < from) continue
            if (got.size >= limit) { more = true; break }
            got += s
        }
        return got to more
    }

    /** One fallback as the open list shows it: what was expected, what was found, how often and when. */
    data class Open(val macro: String, val key: String, val what: String, val fields: Map<String, Any?>, val n: Int, val first: Long, val last: Long, val run: String)

    /**
     * Every fallback of the kept trails (newest [maxRuns] runs, [macro] only that macro's) that later
     * runs have not fixed: grouped by macro and the fallback's `key` (default: what), most often first.
     * A "fixed" event with the same key after the last fallback (the fixed path was walked) removes it.
     */
    fun fallbacks(macro: String? = null, maxRuns: Int = 60): List<Open> {
        val d = dir ?: return emptyList()
        val runs = list(macro).take(maxRuns).reversed() // oldest first
        val open = LinkedHashMap<String, Open>()
        for (r in runs) {
            val f = File(d, r.file)
            runCatching {
                for (m in lines(f)) {
                    val k = m["k"]?.toString()
                    if (k != "fallback" && k != "fixed") continue
                    val key = r.macro + "|" + (m["key"]?.toString() ?: m["what"]?.toString().orEmpty())
                    val at = r.start + ((m["t"] as? Number)?.toLong() ?: 0)
                    if (k == "fixed") { open.remove(key); continue }
                    val prev = open[key]
                    val fields = m.filterKeys { it !in setOf("t", "k", "key") }
                    open[key] = Open(r.macro, key.substringAfter('|'), m["what"]?.toString().orEmpty(), fields, (prev?.n ?: 0) + 1, prev?.first ?: at, at, r.file)
                }
            }
        }
        return open.values.sortedWith(compareByDescending<Open> { it.n }.thenByDescending { it.last })
    }

    // --- keeping the folder small --------------------------------------------------------------

    /** Delete trails older than [maxDays] days, then the oldest ones until the rest fit [maxBytes]; [now] for tests. */
    fun rotate(maxDays: Int = MAX_DAYS, maxBytes: Long = MAX_BYTES, now: Long = System.currentTimeMillis()) {
        val d = dir ?: return
        runCatching {
            val files = d.listFiles { x -> x.name.endsWith(".jsonl.gz") }.orEmpty().sortedBy { it.lastModified() }
            val cutoff = now - maxDays * 86_400_000L
            val keep = ArrayList<File>()
            for (f in files) if (f.lastModified() < cutoff) f.delete() else keep += f
            var total = keep.sumOf { it.length() }
            for (f in keep) {
                if (total <= maxBytes) break
                total -= f.length()
                f.delete()
            }
            val idx = File(d, "index.jsonl")
            if (idx.exists()) {
                val live = idx.readLines().filter { it.isNotBlank() && infoFrom(it)?.let { i -> File(d, i.file).exists() } == true }
                idx.writeText(if (live.isEmpty()) "" else live.joinToString("\n", postfix = "\n"))
            }
        }
    }

    /** The file name of a trail of [macro] started at [time] (local time, sortable). */
    fun fileName(macro: String, time: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = zone }.format(Date(time))
        val safe = macro.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(40).ifEmpty { "macro" }
        return "$stamp-$safe"
    }

    /** A line about [i] for lists: when, macro, length, outcome, fallbacks, size. */
    fun describe(i: Info, zone: TimeZone = TimeZone.getDefault()): String {
        val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = zone }.format(Date(i.start))
        return "${i.file.removeSuffix(".jsonl.gz")}  $at  ${i.macro}  ${RunStats.duration(i.ms)}  ${i.outcome.ifEmpty { "?" }}" +
            "  fallbacks: ${i.fallbacks}  ${i.bytes / 1024} KB" + if (i.routine != null) "  (in ${i.routine})" else ""
    }
}
