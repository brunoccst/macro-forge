package macroforge.logic

import macroforge.FlowScenario
import macroforge.MacroLog
import macroforge.Scenario

/**
 * The macros of one run, read once. The app's own lookup ([find]) reads and parses every macro
 * file on each call, and each `run:` step asks for its macro more than once. This reads them all
 * on the first call ([loadAll]) and answers from memory until the run ends, so a macro saved or
 * updated during a run is used from the next run.
 *
 * Every lookup gets its own [FlowScenario]: a scenario holds the engine of its run, which a macro
 * running inside itself would otherwise overwrite.
 *
 * When [loadAll] can't load (null, or it fails), [find] answers as before.
 */
class MacroCache(private val find: (String) -> Scenario?, private val log: (String) -> Unit = { MacroLog.i(it) },
                 private val loadAll: () -> List<Scenario>?) : (String) -> Scenario? {
    private val all: Map<String, Scenario>? by lazy {
        val start = System.currentTimeMillis()
        runCatching { loadAll() }.onFailure { log("could not load the macros at once: ${it.message}") }.getOrNull()
            ?.associateBy { it.name }
            ?.also { log("loaded ${it.size} macros for this run in ${System.currentTimeMillis() - start} ms") }
    }

    override fun invoke(name: String): Scenario? {
        val loaded = all ?: return find(name)
        val s = loaded[name] ?: return null
        if (s !is FlowScenario) return s
        return FlowScenario(s.spec, s.source, s.custom).also { it.innerParams = s.innerParams }
    }
}
