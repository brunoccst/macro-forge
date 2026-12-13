package macroforge

import macroforge.logic.Parts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Part runs: the from / to / repeat / dry_run options and the start check (logic/Parts.kt). */
class PartsTest {
    private val names = listOf(listOf("Entry Hall"), listOf("Long Stairs", "Stairs"), listOf("Roof"), listOf("Boss Room"))

    @Test fun noOptionsMeansTheWholeMacro() {
        val r = Parts.parse(emptyMap(), names).range!!
        assertEquals(0, r.from); assertEquals(3, r.to); assertFalse(r.partial)
    }

    @Test fun partsByNumberOrName() {
        val r = Parts.parse(mapOf("from" to "2", "to" to "roof"), names).range!!
        assertEquals(1, r.from); assertEquals(2, r.to); assertTrue(r.partial); assertTrue(r.stopsBeforeExit)
        assertEquals("maps 2-3", r.label())
        assertEquals(1, Parts.parse(mapOf("from" to "stairs", "to" to "2"), names).range!!.from)
    }

    @Test fun badOptionsGiveAnError() {
        assertNotNull(Parts.parse(mapOf("from" to "9"), names).error)
        assertNotNull(Parts.parse(mapOf("from" to "3", "to" to "2"), names).error)
        // a repeat over several parts is refused
        assertNotNull(Parts.parse(mapOf("from" to "1", "to" to "2", "repeat" to "3", "dry_run" to "on"), names).error)
        // a repeat without a dry run is refused
        assertNotNull(Parts.parse(mapOf("from" to "2", "to" to "2", "repeat" to "3"), names).error)
        assertNull(Parts.parse(mapOf("from" to "2", "to" to "2", "repeat" to "3", "dry_run" to "true"), names).error)
    }

    @Test fun aWrongMapStopsAtOnce() {
        val r = Parts.parse(mapOf("from" to "2"), names).range!!
        assertEquals("party is on map 1, not map 2", Parts.startError(r, 0))
        assertNull(Parts.startError(r, 1))
    }

    @Test fun neverEntersPastPartOne() {
        val past = Parts.parse(mapOf("from" to "2"), names).range!!
        assertTrue(past.neverEnters)
        assertTrue(Parts.startError(past, null)!!.contains("nothing entered"))
        val first = Parts.parse(mapOf("from" to "1", "to" to "2"), names).range!!
        assertFalse(first.neverEnters)
        assertNull(Parts.startError(first, null))
    }

    @Test fun outcomeAndDryLines() {
        val r = Parts.parse(mapOf("from" to "2", "to" to "2", "repeat" to "3", "dry_run" to "1"), names).range!!
        assertEquals("part run: maps 2-2, pass 1/3, dry run", Parts.outcome(r, 1))
        assertEquals("dry run: chest 2/5 at (0.250, 0.500): ! seen", Parts.dryStop("chest", 2, 5, 0.25, 0.5, true))
    }
}
