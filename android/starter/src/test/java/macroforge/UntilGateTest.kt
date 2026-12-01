package macroforge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UntilGateTest {
    @Test fun aScreenCountsOnlyOnceItStaysLongEnough() {
        val g = UntilGate(3000)
        assertNull(g.seen("shop", 0))
        assertNull(g.seen("shop", 2900))
        assertEquals("shop", g.seen("shop", 3000))
    }

    @Test fun aFlashBetweenTwoCommercialsNeverCounts() {
        val g = UntilGate(3000)
        assertNull(g.seen("shop", 0))
        assertNull(g.seen("shop", 1000))
        // a commercial is in front again: the clock starts over
        assertNull(g.seen(null, 1500))
        assertNull(g.seen("shop", 2000))
        assertNull(g.seen("shop", 4900))
        assertEquals("shop", g.seen("shop", 5000))
    }

    @Test fun anotherScreenStartsOver() {
        val g = UntilGate(1000)
        assertNull(g.seen("a", 0))
        assertNull(g.seen("b", 900))
        assertNull(g.seen("b", 1800))
        assertEquals("b", g.seen("b", 1900))
    }

    @Test fun resetForgetsWhatWasSeen() {
        val g = UntilGate(1000)
        g.seen("a", 0)
        g.reset()
        assertNull(g.seen("a", 1500))
    }
}
