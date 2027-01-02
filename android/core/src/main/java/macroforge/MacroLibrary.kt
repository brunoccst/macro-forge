package macroforge

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

/**
 * The macro library: the macros (.yaml), their templates and their data, downloaded from the
 * GitHub project instead of built into the app, so macro fixes and new macros arrive without an
 * app update.
 *
 * CI packs the repo's `macros/` and template folders into `macros.zip`. A dev build takes it from
 * the pre-release `dev-<branch>` of the branch it follows (see macro-pack.yml), or from the older
 * `macros-<branch>` one, then from main's. A release build takes the pack attached to its own
 * release, so the macros always match the app. The release notes carry the commit the pack was
 * built from; a different commit than the installed one is an update. Installing unpacks into a fresh folder and swaps it in, so a failed
 * download never leaves half a library.
 *
 * Layout on the phone (files/library): macros/<group>/<name>.yaml, templates/<folder>/library.yaml
 * and PNGs (templates/common: the shared ones), version.json.
 */
object MacroLibrary {
    private val REPO get() = GameProfile.current.repo
    private const val CHECK_EVERY_MS = 15 * 60_000L

    fun dir(c: Context) = File(c.filesDir, "library")
    fun files(c: Context) = LibraryFiles(dir(c))

    /** Notified (on any thread) after a new library was installed. */
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** What the app shows about the library: "", "checking…", the last error. */
    @Volatile var state: String = ""
        private set

    data class Installed(val commit: String, val branch: String, val built: String)
    data class Pack(val tag: String, val branch: String, val commit: String, val url: String)

    /**
     * A GitHub release that may hold the pack: its [tag], the [branch] it stands for and the notes line
     * ([key]) with the pack's commit. An empty [key]: a version's release, where the tag itself is it.
     */
    data class Source(val tag: String, val branch: String, val key: String)

    fun installed(c: Context): Installed? = runCatching {
        val j = JSONObject(File(dir(c), "version.json").readText())
        Installed(j.getString("commit"), j.optString("branch"), j.optString("built"))
    }.getOrNull()

    fun isInstalled(c: Context) = installed(c) != null

    private fun isDev(version: String) = version.contains("-dev")

    /** Where app [version] following [branch] looks for its pack, best first. */
    fun sources(version: String, branch: String): List<Source> =
        if (!isDev(version)) listOf(Source("v$version", "release", ""))
        else listOf(branch, "main").distinct().flatMap { listOf(Source("dev-" + tag(it).removePrefix("macros-"), it, "macros"), Source(tag(it), it, "commit")) }

    /** The pack's commit in a release's [notes], null if they don't carry it. */
    fun commitOf(source: Source, notes: String): String? =
        if (source.key.isEmpty()) source.tag
        else Regex("""(?m)^\s*${source.key}:\s*([0-9a-f]{7,40})""").find(notes)?.groupValues?.get(1)

    /** "claude/x" -> "macros-claude-x" (same rule as the dev builds' tags). */
    fun tag(branch: String) = "macros-" + branch.trim().replace(Regex("[^A-Za-z0-9._-]"), "-")

    /** The pack in [source]'s release, or null if there is no such release or it has no pack. Blocking. */
    private fun read(source: Source): Pack? {
        val conn = (URL("https://api.github.com/repos/$REPO/releases/tags/${source.tag}").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 10000
            readTimeout = 15000
        }
        try {
            if (conn.responseCode == 404) return null
            if (conn.responseCode != 200) throw IllegalStateException("GitHub answered ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val assets = json.getJSONArray("assets")
            val zip = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name") == "macros.zip" } ?: return null
            val commit = commitOf(source, json.optString("body"))
                ?: throw IllegalStateException("the macro pack's notes carry no commit")
            return Pack(source.tag, source.branch, commit, zip.getString("browser_download_url"))
        } finally {
            conn.disconnect()
        }
    }

    /** The pack to install if it differs from the installed one, else null. Blocking. */
    fun checkNewer(c: Context): Pack? {
        val version = BuildConfig.VERSION_NAME
        val branch = if (isDev(version)) Updater.channel(c) else "main"
        val pack = sources(version, branch).firstNotNullOfOrNull { read(it) }
            ?: throw IllegalStateException("no macro pack published yet")
        return if (pack.commit != installed(c)?.commit) pack else null
    }

    /** Download [pack] and swap it in. Blocking. */
    fun install(c: Context, pack: Pack) {
        val root = dir(c)
        val fresh = File(c.filesDir, "library.new").apply { deleteRecursively(); mkdirs() }
        val conn = (URL(pack.url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 60000
        }
        try {
            conn.inputStream.use { unzip(it, fresh) }
        } finally {
            conn.disconnect()
        }
        // the old pack's problems go with it; the new one's are found again (each bad file fails on its own)
        LoadProblems.clearUnder("macros/"); LoadProblems.clearUnder("templates/"); LoadProblems.clear("game.yaml")
        val macros = Scenarios.parseAll(LibraryFiles(fresh))
        if (macros.isEmpty()) { fresh.deleteRecursively(); throw IllegalStateException("the macro pack holds no macros") }
        val broken = checkFiles(LibraryFiles(fresh))
        File(fresh, "version.json").writeText(JSONObject()
            .put("commit", pack.commit).put("branch", pack.branch)
            .put("built", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()))
            .toString())
        val old = File(c.filesDir, "library.old").apply { deleteRecursively() }
        if (root.exists() && !root.renameTo(old)) throw IllegalStateException("could not replace the old library")
        if (!fresh.renameTo(root)) { old.renameTo(root); throw IllegalStateException("could not install the new library") }
        old.deleteRecursively()
        checked = pack.commit
        MacroLog.i("macros updated to ${pack.branch}@${pack.commit.take(7)} (${macros.size} macros)")
        if (broken.isNotEmpty()) runCatching {
            PhoneEvents.init(c)
            PhoneEvents.add("problem", "Macro pack ${pack.commit.take(7)}: ${broken.size} file(s) can't be loaded",
                "Skipped; everything else works:\n" + LoadProblems.describe(broken), ok = false)
        }
        listeners.forEach { runCatching { it() } }
    }

    @Volatile private var checked: String? = null

    /** Check the installed library's files once per installed pack (see [checkFiles]). */
    fun checkOnce(c: Context) {
        val commit = installed(c)?.commit ?: return
        if (checked == commit) return
        checked = commit
        runCatching { checkFiles(files(c)) }.onFailure { MacroLog.e("could not check the macro files", it) }
    }

    /**
     * Parse every YAML file of a library (macros, template libraries, data files, game.yaml) on its
     * own and report each one that doesn't parse ([LoadProblems]); the broken ones. Nothing here
     * throws: a bad file only fails itself (the macro or template folder that uses it).
     */
    fun checkFiles(files: LibraryFiles): List<LoadProblems.Problem> {
        val out = ArrayList<LoadProblems.Problem>()
        fun walk(dir: String) {
            for (n in files.list(dir)) {
                val path = if (dir.isEmpty()) n else "$dir/$n"
                if (files.isDir(path)) { walk(path); continue }
                if (!n.endsWith(".yaml") && !n.endsWith(".yml")) continue
                val kind = when {
                    path.startsWith("macros/") -> "macro"
                    n == "library.yaml" -> "templates"
                    else -> "data"
                }
                try {
                    files.open(path).bufferedReader().use { org.snakeyaml.engine.v2.api.Load(org.snakeyaml.engine.v2.api.LoadSettings.builder().build()).loadFromString(it.readText()) }
                    if (kind == "data") LoadProblems.clear(path)
                } catch (e: Throwable) {
                    if (e is VirtualMachineError && e !is StackOverflowError) throw e
                    LoadProblems.report(path, kind, "${e.javaClass.simpleName}: ${e.message}")
                    LoadProblems.all().firstOrNull { it.file == path }?.let { out += it }
                }
            }
        }
        walk("")
        return out
    }

    private val busy = AtomicBoolean(false)
    @Volatile private var lastCheck = 0L

    /**
     * Check for a newer pack and install it, off the main thread. Skipped while a macro runs (it
     * reads the library) and, unless [force], within 15 minutes of the last check when a library
     * is installed. [done] gets a line for the app (on the worker thread).
     */
    fun updateAsync(c: Context, force: Boolean = false, done: (String) -> Unit = {}) {
        val app = c.applicationContext
        if (Runner.isRunning) { done("a macro is running: macro updates wait until it stops"); return }
        if (!force && isInstalled(app) && System.currentTimeMillis() - lastCheck < CHECK_EVERY_MS) return
        if (!busy.compareAndSet(false, true)) return
        lastCheck = System.currentTimeMillis()
        Thread {
            try {
                state = "checking for macro updates…"
                val msg = try {
                    val pack = checkNewer(app)
                    if (pack == null) "macros are up to date"
                    else if (Runner.isRunning) "a macro is running: macro updates wait until it stops"
                    else { state = "downloading the macros…"; install(app, pack); "macros updated" }
                } catch (e: Exception) {
                    MacroLog.e("macro update failed: ${e.message}")
                    "could not update the macros: ${e.message}"
                }
                state = if (msg.startsWith("could not")) msg else ""
                done(msg)
            } finally { busy.set(false) }
        }.start()
    }

    /** Unpack [zip] into [into], refusing entries that would land outside it. */
    fun unzip(zip: InputStream, into: File) {
        val base = into.canonicalPath + File.separator
        ZipInputStream(zip.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val out = File(into, e.name)
                if (!out.canonicalPath.startsWith(base)) throw SecurityException("bad entry in the macro pack: ${e.name}")
                if (e.isDirectory) out.mkdirs()
                else { out.parentFile?.mkdirs(); out.outputStream().use { z.copyTo(it) } }
            }
        }
    }
}

/** Read-only files of the macro library (what the APK's assets used to be). */
class LibraryFiles(val root: File) {
    fun open(path: String): InputStream {
        val f = File(root, path)
        if (!f.isFile) throw FileNotFoundException(path)
        return f.inputStream()
    }

    /** Names in a folder of the library, sorted; empty when there is none. */
    fun list(path: String): Array<String> = File(root, path).list()?.sorted()?.toTypedArray() ?: emptyArray()

    fun isDir(path: String) = File(root, path).isDirectory
}

/**
 * Each macro's own options, as the user last chose them (Macros → Select this macro). Every run
 * starts from them: from the floating buttons, a routine's steps and Claude's start_macro.
 */
object MacroParams {
    private const val PREFS = "macro_params"

    fun load(c: Context, name: String): Map<String, String> {
        val saved = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(name, null)
        if (saved == null) {
            // before options were kept per macro, only the last run's were: that macro's, and its
            // skills for any macro with skills (the battle macro took them over from the fight macros)
            val last = LastRun.load(c) ?: return emptyMap()
            return if (last.first == name) last.second else last.second.filterKeys { it.startsWith("skill_") }
        }
        return decode(saved)
    }

    fun save(c: Context, name: String, params: Map<String, String>) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(name, encode(params)).apply()
    }

    fun encode(params: Map<String, String>) = params.entries.joinToString("\n") { "${it.key}=${it.value}" }
    fun decode(s: String) = s.lines().mapNotNull {
        val kv = it.split("=", limit = 2)
        if (kv.size == 2) kv[0] to kv[1] else null
    }.toMap()
}
