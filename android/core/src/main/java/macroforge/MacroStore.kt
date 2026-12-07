package macroforge

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.File

/**
 * A small key-value store for the logic code of one macro: text values that must outlive a run
 * (counters, the last answer of a step). One JSON file per macro under files/macro-store/, kept on
 * the phone only. Read it through `ctx.store`; the file goes away when the macro is deleted.
 */
class MacroStore private constructor(private val file: File?) {
    private val values = LinkedHashMap<String, String>()
    private var loaded = false

    private fun load() {
        if (loaded) return
        loaded = true
        val f = file ?: return
        if (!f.isFile) return
        runCatching {
            val node = mapper.readTree(f)
            node.fields().forEach { (k, v) -> if (v.isTextual) values[k] = v.asText() }
        }
    }

    @Synchronized fun get(key: String): String? { load(); return values[key] }

    @Synchronized fun put(key: String, text: String) {
        load()
        values[key] = text
        save()
    }

    @Synchronized fun remove(key: String) {
        load()
        if (values.remove(key) != null) save()
    }

    @Synchronized fun keys(): List<String> { load(); return values.keys.toList() }

    /** Forget everything this macro stored. */
    @Synchronized fun clear() {
        values.clear()
        loaded = true
        file?.delete()
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(mapper.writeValueAsString(values))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    companion object {
        private val mapper = ObjectMapper()
        private var dir: File? = null

        fun init(context: android.content.Context) { if (dir == null) dir = File(context.filesDir, "macro-store") }

        /** For tests: keep the files in [d]. */
        fun useDir(d: File?) { dir = d }

        private fun fileName(macro: String) = macro.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json"

        /** The store of the macro [name] (kept in a file once the app has set a folder, else in memory). */
        fun of(name: String): MacroStore = MacroStore(dir?.let { File(it, fileName(name)) })

        /** The macro [name] was deleted: its stored values go too. */
        fun delete(name: String) { dir?.let { File(it, fileName(name)).delete() } }
    }
}
