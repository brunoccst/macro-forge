package macroforge

import macroforge.logic.MapSweep
import macroforge.logic.ViewShift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

/** The drag-hinted shift measure (logic/ViewShift.kt) on synthetic shifted pictures, with a brute-force engine instead of OpenCV. */
class ViewShiftTest {
    private val w = 160
    private val h = 90
    private val safe = MapSweep.Safe(0.04, 0.9, 0.33, 0.9)

    /** Brute force: the shift of [b] against [a] within +-[reach] px that best matches, sure when it matches well. */
    private class Brute(val reach: Int) : ViewShift.Engine {
        override fun correlate(a: ViewShift.Gray, b: ViewShift.Gray): ViewShift.Hit? {
            var best = Double.MAX_VALUE; var bx = 0; var by = 0
            for (dy in -reach..reach) for (dx in -reach..reach) {
                var sum = 0.0; var n = 0
                for (y in 0 until a.h) { val y2 = y + dy; if (y2 !in 0 until b.h) continue
                    for (x in 0 until a.w) { val x2 = x + dx; if (x2 !in 0 until b.w) continue
                        sum += Math.abs(a.px[y * a.w + x] - b.px[y2 * b.w + x2]); n++ } }
                if (n < a.w * a.h / 2) continue
                val m = sum / n
                if (m < best) { best = m; bx = dx; by = dy }
            }
            return if (best > 20) null else ViewShift.Hit(bx.toDouble(), by.toDouble(), 1.0 - best / 255.0)
        }
    }

    /** A noisy world; the view is its [w] x [h] cut at ([ox], [oy]). */
    private val world = Random(7).let { r -> FloatArray(400 * 300) { (r.nextInt(256)).toFloat() } }
    private fun view(ox: Int, oy: Int) = ViewShift.Gray(w, h, FloatArray(w * h) { world[(oy + it / w) * 400 + ox + it % w] })

    @Test fun measuresAPanBiggerThanHalfTheWindow() {
        // content moves right by 0.4 of the screen (64 px): the view moves left in the world
        val got = ViewShift.measure(view(100, 100), view(36, 100), safe, Point(0.4, 0.0), Brute(3))
        assertNotNull(got)
        assertEquals(0.4, got!!.x, 0.01); assertEquals(0.0, got.y, 0.01)
    }

    @Test fun measuresAPanTheEdgeCutShort() {
        // the finger dragged 0.5 (80 px) but the content only moved 0.25 (40 px, half of it)
        val got = ViewShift.measure(view(100, 100), view(60, 100), safe, Point(0.5, 0.0), Brute(3))
        assertNotNull(got)
        assertEquals(0.25, got!!.x, 0.01)
    }

    @Test fun measuresDiagonalAndVerticalPans() {
        val got = ViewShift.measure(view(100, 100), view(100 + 20, 100 - 18), safe, Point(-0.12, 0.2), Brute(3))
        assertNotNull(got)
        assertEquals(-20.0 / w, got!!.x, 0.01); assertEquals(18.0 / h, got.y, 0.01)
    }

    @Test fun noMovementIsAZeroShift() {
        val got = ViewShift.measure(view(100, 100), view(100, 100), safe, Point(0.3, 0.0), Brute(3))
        assertNotNull(got)
        assertEquals(0.0, got!!.x, 0.01)
    }

    @Test fun unrelatedPicturesAreNoMeasurement() {
        assertNull(ViewShift.measure(view(10, 10), view(250, 180), safe, Point(0.3, 0.0), Brute(3)))
    }

    @Test fun aShiftAgainstTheFingerIsNoMeasurement() {
        // content moved left while the finger went right: not a pan the drag made
        assertNull(ViewShift.measure(view(100, 100), view(130, 100), safe, Point(0.4, 0.0), Brute(3)))
    }
}
