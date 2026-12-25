package macroforge

import macroforge.logic.MapSweep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The map sweep (logic/MapSweep.kt) on a simulated map, bigger than a fixed sweep of 6 pans x 5 rows reaches. */
class MapSweepTest {
    private val safe = MapSweep.Safe(0.04, 0.9, 0.33, 0.9)

    /** A map of [mw] x [mh] screens; the view starts at ([ox], [oy]). Drags that start in the top bar or on a label do nothing. */
    private class FakeMap(val mw: Double, val mh: Double, var ox: Double, var oy: Double, val labels: List<Pair<String, Point>>) : MapSweep.View {
        val starts = ArrayList<Point>()
        var drags = 0
        private fun visible() = labels.filter { (_, p) -> p.x - ox in 0.05..0.95 && p.y - oy in 0.25..0.95 }
            .map { (n, p) -> Ocr.Line(n, Region(p.x - ox - 0.07, p.y - oy - 0.02, 0.14, 0.04)) }
        override fun read() = visible()
        override fun drag(from: Point, to: Point): Boolean {
            drags++; starts += from
            if (from.y < 0.33) return false                       // the top bar: no pan
            if (visible().any { it.box.contains(from) }) return false  // on a label: no pan
            val nx = (ox - (to.x - from.x)).coerceIn(0.0, mw - 1.0)
            val ny = (oy - (to.y - from.y)).coerceIn(0.0, mh - 1.0)
            val moved = nx != ox || ny != oy
            last = Point(ox - nx, oy - ny)
            ox = nx; oy = ny
            return moved
        }
        var last: Point? = null
        override fun shift() = last
    }

    private fun grid(mw: Double, mh: Double): List<Pair<String, Point>> {
        val out = ArrayList<Pair<String, Point>>()
        var n = 0
        var y = 0.4
        while (y < mh) { var x = 0.2; while (x < mw) { out += "L${n++}" to Point(x, y); x += 0.45 }; y += 0.3 }
        // the far corners
        out += "Corner" to Point(mw - 0.15, mh - 0.1)
        out += "Origin" to Point(0.15, 0.3)
        return out
    }

    @Test fun readsEveryLabelOfAMapBiggerThanAFixedSweep() {
        val labels = grid(5.5, 4.5)
        val map = FakeMap(5.5, 4.5, 2.0, 1.5, labels)
        val seen = HashSet<String>()
        MapSweep.sweep(map, safe) { read -> read.forEach { seen += it.text }; false }
        assertEquals(labels.map { it.first }.toSet(), seen)
    }

    @Test fun dragsStayInsideTheSafeArea() {
        val map = FakeMap(4.0, 3.0, 1.0, 1.0, grid(4.0, 3.0))
        MapSweep.sweep(map, safe) { false }
        assertTrue(map.drags > 0)
        assertTrue(map.starts.all { safe.contains(it) })
    }

    @Test fun stopsWhenAVisitSucceeds() {
        val map = FakeMap(4.0, 3.0, 0.0, 0.0, grid(4.0, 3.0))
        assertTrue(MapSweep.sweep(map, safe) { read -> read.any { it.text == "Corner" } })
        assertTrue(map.ox > 2.0)
    }

    @Test fun aMapThatNeverMovesEndsInFewDrags() {
        val map = FakeMap(1.0, 1.0, 0.0, 0.0, grid(1.0, 1.0))
        MapSweep.sweep(map, safe) { false }
        // one pan to the left, one up, one east, one down: three starts each
        assertTrue("drags ${map.drags}", map.drags <= 4 * MapSweep.STARTS_PER_PAN)
    }

    /** A view that records the starts of its drags and moves on the [moveOn]th one. */
    private class StallView(val moveOn: Int) : MapSweep.View {
        val starts = ArrayList<Point>()
        override fun read() = emptyList<Ocr.Line>()
        override fun drag(from: Point, to: Point): Boolean { starts += from; return starts.size == moveOn }
    }

    @Test fun aStalledDragThatBeganOnALabelTriesDistinctStarts() {
        // a label over the whole safe area: every start is on it
        val covering = listOf(Ocr.Line("A", Region(0.0, 0.0, 1.0, 1.0)))
        val view = StallView(3)
        assertTrue("the third start moves it", MapSweep.pan(view, 0.4, 0.0, covering, safe))
        assertEquals(3, view.starts.size)
    }

    @Test fun aStalledDragThatBeganClearOfEveryLabelIsTriedOnceMoreThenItIsTheEdge() {
        val view = StallView(3)
        assertTrue(!MapSweep.pan(view, 0.4, 0.0, emptyList(), safe))
        assertEquals("two drags only", 2, view.starts.size)
    }

    /** A view's position after each read that followed a drag, so reading a part twice shows. */
    private fun positions(map: FakeMap, target: String): Pair<Boolean, List<Point>> {
        val at = arrayListOf(Point(map.ox, map.oy))
        val found = MapSweep.explore(map, safe) { read -> at += Point(map.ox, map.oy); read.any { it.text == target } }
        return found to at.drop(1)
    }

    @Test fun exploringFindsALabelNextDoorInAFewDrags() {
        val labels = grid(5.5, 4.5) + ("Near" to Point(3.3, 2.0))
        val map = FakeMap(5.5, 4.5, 2.0, 1.5, labels)
        assertTrue(positions(map, "Near").first)
        assertTrue("drags ${map.drags}", map.drags <= 4)
    }

    @Test fun exploringReadsEveryLabelAndNoPartTwice() {
        val labels = grid(5.5, 4.5)
        val map = FakeMap(5.5, 4.5, 2.0, 1.5, labels)
        val seen = HashSet<String>()
        val views = ArrayList<Point>()
        MapSweep.explore(map, safe) { read -> read.forEach { seen += it.text }; views += Point(map.ox, map.oy); false }
        assertEquals(labels.map { it.first }.toSet(), seen)
        for (i in views.indices) for (j in 0 until i)
            assertTrue("view $i is view $j again", Math.abs(views[i].x - views[j].x) > 0.1 || Math.abs(views[i].y - views[j].y) > 0.1)
    }

    @Test fun exploringAMapThatNeverMovesEnds() {
        val map = FakeMap(1.0, 1.0, 0.0, 0.0, grid(1.0, 1.0))
        assertTrue(!MapSweep.explore(map, safe) { false })
        assertTrue("drags ${map.drags}", map.drags <= 4 * MapSweep.STARTS_PER_PAN)
    }

    @Test fun drags_thatDidNotMoveDoNotSkewTheShortPath() {
        fun drag(dx: Double) = MapSweep.Drag(Point(0.5, 0.5), Point(0.5 + dx, 0.5))
        // one clean drag, one a label took and one an edge cut short: the clean one tells the gain
        val short = MapSweep.shortPath(listOf(drag(-0.4), drag(-0.4), drag(-0.4)),
            listOf(Point(-0.414, 0.0), Point(0.0, 0.0), Point(-0.05, 0.0)), safe)!!
        assertEquals(1, short.size)
        assertEquals(-0.464 / 1.035, short[0].to.x - short[0].from.x, 1e-3)
    }

    @Test fun dragStartsLeaveARoomForTheWholeDrag() {
        val labels = listOf(Ocr.Line("A", Region(0.45, 0.5, 0.2, 0.05)))
        for (p in MapSweep.dragStarts(-0.4, 0.0, labels, safe).take(10)) {
            assertTrue(safe.contains(p) && safe.contains(Point(p.x - 0.4, p.y)))
        }
    }

    @Test fun shortLabelsMatchDespiteSwappedLetters() {
        assertTrue(Ocr.similarity("lzana", "Izana") < 0.85)
        assertEquals(1.0, MapSweep.looseSimilarity("lzana", "Izana"), 1e-9)
        assertEquals(1.0, MapSweep.looseSimilarity("N0rth", "North"), 1e-9)
        // a capital I read as a bar: the bar is not a letter, so a plain norm would drop it
        assertEquals(1.0, MapSweep.looseSimilarity("|zana", "Izana"), 1e-9)
        assertTrue(MapSweep.looseSimilarity("Izana", "Baruoki") < 0.5)
    }

    @Test fun aRecordedPathReachesTheSameViewWithNoSearching() {
        val labels = grid(2.4, 2.0)
        val first = FakeMap(2.4, 2.0, 0.0, 0.0, labels)
        val rec = MapSweep.Recording(first)
        MapSweep.sweep(rec, safe) { read -> read.any { it.text == "Corner" } }
        assertTrue(rec.drags.isNotEmpty())
        // a fresh map at the same start, the recorded drags only: the label is in view
        val again = FakeMap(2.4, 2.0, 0.0, 0.0, labels)
        assertEquals(rec.drags.size, MapSweep.replay(again, rec.drags))
        assertTrue(again.read().any { it.text == "Corner" })
        assertEquals(first.ox, again.ox, 1e-9)
        assertEquals(first.oy, again.oy, 1e-9)
        assertEquals(rec.drags.size, again.drags)
    }

    @Test fun aShortPathReachesTheSameViewWithFewerDrags() {
        val labels = grid(2.4, 2.0)
        val first = FakeMap(2.4, 2.0, 0.5, 0.4, labels)
        val rec = MapSweep.Recording(first)
        MapSweep.sweep(rec, safe) { read -> read.any { it.text == "Corner" } }
        val short = rec.short(safe)!!
        assertTrue("short ${short.size} vs ${rec.drags.size}", short.size < rec.drags.size)
        val again = FakeMap(2.4, 2.0, 0.5, 0.4, labels)
        MapSweep.replay(again, short)
        assertEquals(first.ox, again.ox, 0.02)
        assertEquals(first.oy, again.oy, 0.02)
        assertTrue(again.read().any { it.text == "Corner" })
    }

    @Test fun noShortPathWhenAShiftIsNotMeasured() {
        val d = listOf(MapSweep.Drag(Point(0.5, 0.5), Point(0.3, 0.5)))
        assertEquals(null, MapSweep.shortPath(d, listOf(null), safe))
        assertEquals(emptyList<MapSweep.Drag>(), MapSweep.shortPath(d + d, listOf(Point(-0.2, 0.0), Point(0.2, 0.0)), safe))
    }
}
