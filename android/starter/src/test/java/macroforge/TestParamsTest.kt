package macroforge

import org.junit.Assert.assertEquals
import org.junit.Test

/** Params a run is started with: the macro's own, and test hooks that its logic reads. */
class TestParamsTest {
    private val m = FlowScenario.parse("name: m\nparams:\n  tries: {default: 3}\nhandlers: {}\n", "m.yaml")

    @Test fun testHooksReachTheMacroOthersAreDropped() {
        val got = Runner.resolve(m, mapOf("tries" to "5", "test_hook" to "2", "unknown" to "x"))
        assertEquals(mapOf("tries" to "5", "test_hook" to "2"), got)
    }

    @Test fun withoutOneTheDefaultsStand() {
        assertEquals(mapOf("tries" to "3"), Runner.resolve(m, emptyMap()))
    }
}
