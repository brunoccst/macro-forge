package macroforge

import macroforge.logic.MapLocate
import macroforge.logic.MapSweep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MapLocateTest {
    private val known = listOf(
        MapLocate.Known("Old Mill", Point(0.3, 0.5)), MapLocate.Known("Stone Bridge", Point(0.6, 0.4)),
        MapLocate.Known("Far Tower", Point(1.4, 0.9)), MapLocate.Known("Green Well", Point(0.2, 0.7)),
    )

    private fun line(name: String, x: Double, y: Double) = Ocr.Line(name, Region(x - 0.05, y - 0.02, 0.1, 0.04))

    /** A map whose content sits at [off]; a drag moves it [gain] as far as the finger, within [minX]..[maxX]. */
    private inner class Sim(var off: Point, val minX: Double = -1.0, val maxX: Double = 0.5) : MapSweep.View {
        var drags = 0
        override fun read() = known.map { it.name to Point(it.at.x + off.x, it.at.y + off.y) }
            .filter { (_, p) -> p.x in 0.0..1.0 && p.y in 0.1..1.0 }.map { (n, p) -> line(n, p.x, p.y) }
        override fun drag(from: Point, to: Point): Boolean {
            val nx = (off.x + (to.x - from.x) * MapLocate.GAIN).coerceIn(minX, maxX)
            val ny = (off.y + (to.y - from.y) * MapLocate.GAIN).coerceIn(-1.0, 0.5)
            if (nx == off.x && ny == off.y) return false
            off = Point(nx, ny); drags++
            return true
        }
    }

    @Test fun locatesAViewFromAgreeingLabels() {
        val fix = MapLocate.locate(listOf(line("Old Mill", 0.1, 0.5), line("Stone Bridge", 0.41, 0.4)), known)
        assertNotNull(fix)
        assertEquals(-0.195, fix!!.offset.x, 0.01)
        assertEquals(0.0, fix.offset.y, 0.01)
    }

    @Test fun oneLabelIsNotEnoughUnlessAsked() {
        val lines = listOf(line("Old Mill", 0.1, 0.5))
        assertNull(MapLocate.locate(lines, known))
        assertNotNull(MapLocate.locate(lines, known, minNames = 1))
    }

    @Test fun labelsThatDisagreeGiveNoFix() {
        val lines = listOf(line("Old Mill", 0.1, 0.5), line("Stone Bridge", 0.9, 0.8))
        assertNull(MapLocate.locate(lines, known, minNames = 1))
    }

    @Test fun approachPansStraightToTheTarget() {
        val sim = Sim(Point(0.0, 0.0))
        val hit = MapLocate.approach(sim, known, Point(1.4, 0.9)) { l -> l.firstOrNull { it.text == "Far Tower" && it.center.x < 0.85 } }
        assertNotNull(hit)
        assert(sim.drags <= 3) { "took ${sim.drags} drags" }
    }

    @Test fun approachStopsAtAnEdge() {
        val sim = Sim(Point(0.0, 0.0), minX = 0.0, maxX = 0.0)
        assertNull(MapLocate.approach(sim, known, Point(2.0, 0.5)) { null as String? })
    }

    @Test fun approachNeedsALocatedView() {
        val sim = Sim(Point(0.0, 0.0))
        assertNull(MapLocate.approach(sim, emptyList(), Point(1.4, 0.9)) { null as String? })
        assertEquals(0, sim.drags)
    }

    @Test fun approachCountsFromAGivenStartWhenNoLabelLocatesTheView() {
        val sim = Sim(Point(0.0, 0.0))
        assertNull(MapLocate.approach(sim, emptyList(), Point(1.4, 0.9), start = Point(0.0, 0.0)) { null as String? })
        assert(sim.drags in 1..3) { "took ${sim.drags} drags" }
    }

    @Test fun aShiftADragCantMakeIsNotBelieved() {
        // content can't go sideways, or further than the finger; a shorter shift (an edge) stays
        assertEquals(Point(-0.414, 0.0), MapLocate.plausible(Point(-1.18, 0.376), Point(-0.4, 0.0)))
        assertEquals(Point(-0.05, 0.0), MapLocate.plausible(Point(-0.05, 0.0), Point(-0.4, 0.0)))
        assertNull(MapLocate.plausible(null, Point(-0.4, 0.0)))
    }

    @Test fun pansCountsTheFewestDrags() {
        assertEquals(0, MapLocate.pans(Point(0.0, 0.0), Point(0.5, 0.6), Point(0.5, 0.6)))
        assertEquals(2, MapLocate.pans(Point(0.0, 0.0), Point(1.4, 0.45)))
    }

    @Test fun aTrackedViewKnowsItsOffsetAlsoWhereNoLabelShows() {
        val sim = Sim(Point(0.0, 0.0))
        val view = MapLocate.Tracked(sim, known)
        view.read()
        val from = view.offset!!
        view.drag(Point(0.8, 0.5), Point(0.2, 0.5))
        assertEquals(from.x - 0.6 * MapLocate.GAIN, view.offset!!.x, 0.01)
        assertEquals(1, view.drags)
        assertEquals(from.x, view.startOffset!!.x, 0.01)
    }

    @Test fun aSpotIsReachedFromAnyOpeningViewThatShowsALabel() {
        val target = Point(1.4, 0.6)
        val labels = known + MapLocate.Known("Far Tower", target)
        // around the target, the usual view, half way, and the far side
        var located = 0
        for (from in listOf(Point(-0.9, 0.0), Point(0.0, 0.0), Point(-0.45, 0.1), Point(0.3, -0.1))) {
            val sim = Sim(from, minX = -1.5, maxX = 0.5)
            if (MapLocate.locate(sim.read(), labels, 1) == null) continue
            located++
            val hit = MapLocate.approach(sim, labels, target) { l -> l.firstOrNull { it.text == "Far Tower" && it.center.x in 0.1..0.9 } }
            assertNotNull("from $from", hit)
            assert(sim.drags <= MapLocate.pans(from, target)) { "from $from: ${sim.drags} drags" }
        }
        assert(located >= 3) { "only $located views had a label" }
    }
}
