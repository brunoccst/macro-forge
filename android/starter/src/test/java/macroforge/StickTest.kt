package macroforge

import org.junit.Assert.assertEquals
import org.junit.Test

class StickTest {
    @Test fun slidesFromThePressPoint() {
        val left = Stick.end(-1.0)
        assertEquals(0.4, left.x, 1e-9); assertEquals(0.65, left.y, 1e-9)
        val down = Stick.end(0.0, 1.0)
        assertEquals(0.5, down.x, 1e-9); assertEquals(0.75, down.y, 1e-9)
    }
}
