package macroforge

import macroforge.logic.MacroCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The macros of one run are loaded once ([MacroCache]). */
class MacroCacheTest {
    private val inner = FlowScenario.parse("name: inner\nparams:\n  tries: {default: 3}\nhandlers: {}\n", "inner.yaml")
    private val outer = FlowScenario.parse("name: outer\nsetup: [{run: inner}]\nhandlers: {}\n", "outer.yaml")

    private var loads = 0
    private var finds = 0
    private fun cache(all: () -> List<Scenario>?) = MacroCache({ finds++; inner }, log = {}) { loads++; all() }

    @Test fun loadsAllOnceHoweverOftenAsked() {
        InnerParams.link(listOf(inner, outer))
        val c = cache { listOf(inner, outer) }
        repeat(3) { assertEquals("inner", c("inner")!!.name) }
        assertEquals("outer", c("outer")!!.name)
        assertNull(c("nothing"))
        assertEquals(1, loads)
        assertEquals(0, finds)
    }

    @Test fun eachLookupIsItsOwnScenarioWithTheSameOptions() {
        InnerParams.link(listOf(inner, outer))
        val c = cache { listOf(inner, outer) }
        assertNotSame(c("outer"), c("outer"))
        assertEquals(setOf("inner.tries"), c("outer")!!.params.keys)
    }

    @Test fun nothingLoadsBeforeTheFirstLookup() {
        cache { listOf(inner) }
        assertEquals(0, loads)
    }

    @Test fun withoutALoadTheAppsLookupAnswers() {
        for (all in listOf<() -> List<Scenario>?>({ null }, { throw IllegalStateException("no") })) {
            assertSame(inner, cache(all)("inner"))
        }
    }
}
