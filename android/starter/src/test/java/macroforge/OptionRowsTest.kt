package macroforge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The options page: how choices read, what counts as changed or on, and the folded sections. */
class OptionRowsTest {
    @Test fun plainChoicesReadAsWords() {
        assertEquals("Keep going", OptionRows.choiceLabel("keep_going"))
        assertEquals("Off", OptionRows.choiceLabel("off"))
        assertEquals("10", OptionRows.choiceLabel("10"))
        assertEquals("sea-cave", OptionRows.choiceLabel("sea-cave"))
    }

    @Test fun theSameValueWrittenAnotherWayIsNotAChange() {
        assertTrue(OptionRows.same("3", "3.0"))
        assertTrue(OptionRows.same("on", "true"))
        assertFalse(OptionRows.same("global", "off"))
    }

    @Test fun anOnOffChoiceFollowsItsGlobal() {
        assertTrue(OptionRows.isOn("on", null))
        assertFalse(OptionRows.isOn("off", "on"))
        assertTrue(OptionRows.isOn("global", "on"))
        assertFalse(OptionRows.isOn("global", null))
    }

    @Test fun anOptionNamesItsSection() {
        val m = FlowScenario.parse("name: m\nparams:\n  a: {default: 1, section: Test runs}\n  b: {default: 2}\nhandlers: {}\n", "m.yaml")
        assertEquals("Test runs", m.params.getValue("a").section)
        assertNull(m.params.getValue("b").section)
    }
}
