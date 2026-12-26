package macroforge

import macroforge.logic.ScrollRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class ScrollRowsTest {
    /**
     * A list on a made-up screen: rows 0.12 apart, shown between 0.11 and 0.91. A drag moves a bit
     * less than asked and the list stops at its end.
     */
    private class Fake(val names: List<String>, seed: Int = 1, val ignoreEvery: Int = 0, val hide: Int = -1) : ScrollRows.View<Int> {
        private val random = Random(seed)
        private val end = maxOf(0.0, (names.size - 7) * PITCH)
        var at = 0.0
        var drags = 0
        var tops = 0
        override fun read(): List<ScrollRows.Seen<Int>> = names.indices.mapNotNull { i ->
            val y = 0.15 + i * PITCH - at
            if (y !in 0.11..0.91 || i == hide) null
            else ScrollRows.Seen(names[i], y + random.nextDouble(-0.004, 0.004), i)
        }
        override fun scroll(rows: Double) {
            drags++
            if (ignoreEvery > 0 && drags % ignoreEvery == 0) return
            val move = if (rows < 1) (rows - random.nextDouble(0.1, 0.2)) else rows + random.nextDouble(-0.4, 0.6)
            at = (at + move * PITCH).coerceIn(0.0, end)
        }
        override fun top() { at = 0.0 }
    }

    private fun read(view: Fake) = ScrollRows.read(view, PITCH, { a: Int, _: Int -> a })?.map { it.key }

    private val words = listOf("Apple", "Bread", "Candle", "Drum", "Ember", "Flute", "Glass", "Hammer", "Ink", "Jug", "Kite", "Lamp", "Mirror", "Needle", "Oar", "Pipe", "Quill", "Rope", "Saddle", "Tent")

    @Test fun readsDistinctRowsOnce() {
        for (seed in 1..50) assertEquals("seed $seed", words, read(Fake(words, seed)))
    }

    @Test fun countsEveryCopyInARunOfTheSameRow() {
        val lists = listOf(
            words.take(5) + List(14) { "Iron Sword" } + words.takeLast(5),
            words.take(9) + List(11) { "Iron Sword" },
            List(23) { "Iron Sword" },
            List(9) { "Iron Sword" },
            words.take(3) + List(30) { if (it % 2 == 0) "Iron Sword" else "Oak Bow" },
        )
        for ((n, list) in lists.withIndex()) for (seed in 1..30) assertEquals("list $n seed $seed", list, read(Fake(list, seed)))
    }

    /** A list that moves as dragged, with a scroll bar. */
    private class Barred(
        val names: List<String>, seed: Int = 1, val ignoreEvery: Int = 0,
        /** The bar can't be read beyond this; [told] says whether the reader is told. */
        val covered: Double = 1.0, val told: Boolean = true,
    ) : ScrollRows.View<Int> {
        private val random = Random(seed)
        private val end = maxOf(0.0, (names.size - 6.75) * PITCH)
        private var at = 0.0
        var drags = 0
        var tops = 0
        override fun read(): List<ScrollRows.Seen<Int>> = names.indices.mapNotNull { i ->
            val y = 0.15 + i * PITCH - at
            if (y !in 0.11..0.91) null else ScrollRows.Seen(names[i], y + random.nextDouble(-0.004, 0.004), i)
        }
        override fun scroll(rows: Double) {
            drags++
            if (ignoreEvery > 0 && drags % ignoreEvery == 0) return
            val move = if (rows < 1) rows - random.nextDouble(0.1, 0.2) else rows + random.nextDouble(-0.03, 0.03)
            at = (at + move * PITCH).coerceIn(0.0, end)
        }
        override fun top() { tops++; at = 0.0 }
        override fun position(): Double? = if (end > 0) (at / end).takeIf { it <= covered } else null
        override fun reach(): Double = if (told) covered else 1.0
    }

    @Test fun aScrollBarAllowsLongScrollsOverRowsThatLookAlike() {
        val lists = listOf(
            List(300) { "Iron Sword" },
            words + List(100) { "Iron Sword" } + words,
            words.take(5) + List(14) { "Iron Sword" } + words.takeLast(5),
            List(9) { "Iron Sword" },
            List(23) { "Iron Sword" },
        )
        for ((n, list) in lists.withIndex()) for (seed in 1..30) {
            val view = Barred(list, seed)
            assertEquals("list $n seed $seed", list, ScrollRows.read(view, PITCH, { a: Int, _: Int -> a }, long = 3.0)?.map { it.key })
            // no list is opened again because a long scroll ran into its end
            assertEquals("list $n seed $seed", 0, view.tops)
        }
        val view = Barred(lists[0])
        ScrollRows.read(view, PITCH, { a: Int, _: Int -> a }, long = 3.0)
        // short scrolls alone take about 700
        assert(view.drags < 160) { "${view.drags} drags" }
    }

    @Test fun longScrollsStopShortOfABarWhoseFootIsCovered() {
        val list = words + List(100) { "Iron Sword" } + words
        for (seed in 1..30) {
            val view = Barred(list, seed, covered = 0.85)
            assertEquals("seed $seed", list, ScrollRows.read(view, PITCH, { a: Int, _: Int -> a }, long = 3.0)?.map { it.key })
            assertEquals("seed $seed", 0, view.tops)
        }
        // a reader that is not told scrolls into the cover and starts again from the top
        val view = Barred(list, covered = 0.85, told = false)
        assertEquals(list, ScrollRows.read(view, PITCH, { a: Int, _: Int -> a }, long = 3.0)?.map { it.key })
        assertEquals(1, view.tops)
    }

    @Test fun oneRowReadWrongDoesNotStopALongScroll() {
        val list = words + words.reversed() + words
        for (seed in 1..30) {
            val view = Barred(list, seed)
            val misread = object : ScrollRows.View<Int> by view {
                override fun read(): List<ScrollRows.Seen<Int>> =
                    view.read().mapIndexed { i, row -> if (i == 0 && view.drags > 0) row.copy(key = "?????") else row }
            }
            assertEquals("seed $seed", list, ScrollRows.read(misread, PITCH, { a: Int, _: Int -> a }, long = 5.0)?.map { it.key })
            assertEquals("seed $seed", 0, view.tops)
        }
    }

    @Test fun anIgnoredLongDragDoesNotCountRowsTwice() {
        val list = List(120) { "Iron Sword" }
        for (seed in 1..20) {
            val view = Barred(list, seed, ignoreEvery = 4)
            assertEquals("seed $seed", list, ScrollRows.read(view, PITCH, { a: Int, _: Int -> a }, long = 3.0)?.map { it.key })
        }
    }

    @Test fun aShortListNeedsNoScrolling() {
        assertEquals(words.take(3), read(Fake(words.take(3))))
        assertEquals(List(7) { "Oak Bow" }, read(Fake(List(7) { "Oak Bow" })))
        assertEquals(emptyList<String>(), read(Fake(emptyList())))
    }

    @Test fun anIgnoredDragIsNotTheEnd() {
        val list = words + List(8) { "Iron Sword" } + words.take(6)
        for (seed in 1..20) assertEquals("seed $seed", list, read(Fake(list, seed, ignoreEvery = 5)))
    }

    @Test fun aRowMissedOnSomeScreensIsStillCounted() {
        val list = words.take(6) + List(9) { "Iron Sword" } + words.takeLast(9)
        for (seed in 1..30) {
            val fake = Fake(list, seed)
            var reads = 0
            val flaky = object : ScrollRows.View<Int> by fake {
                override fun read(): List<ScrollRows.Seen<Int>> {
                    val screen = fake.read()
                    reads++
                    return if (reads % 3 == 0 && screen.size > 3) screen.filterIndexed { i, _ -> i != reads % screen.size } else screen
                }
            }
            assertEquals("seed $seed", list, ScrollRows.read(flaky, PITCH, { a: Int, _: Int -> a })?.map { it.key })
        }
    }

    @Test fun aRowThatIsNeverReadFailsTheList() {
        assertNull(read(Fake(words, hide = 9)))
    }

    @Test fun namesThatDifferInAFewLettersStillJoinWithLongScrolls() {
        val kinds = listOf("Sword", "Katana", "Ax", "Lance", "Bow", "Staff", "Fists", "Hammer")
        val list = kinds.flatMap { listOf("Raise attack at full health ($it)") } + words + kinds.map { "Raise speed at low health ($it)" }
        for (seed in 1..30) assertEquals("seed $seed", list, read(Fake(list, seed)))
    }

    @Test fun aListThatFitsTwoWaysIsReadWithShortScrolls() {
        val list = List(6) { listOf("Apple", "Bread") }.flatten() + words.takeLast(4)
        for (seed in 1..30) {
            val view = Fake(list, seed)
            assertEquals("seed $seed", list, read(view))
            assert(abs(view.at - (list.size - 7) * PITCH) < 1e-9)
        }
    }

    @Test fun readsRowsOfUnequalHeightsWithShortScrolls() {
        val heights = listOf(0.20, 0.35, 0.35, 0.22, 0.40, 0.20, 0.20, 0.30, 0.25, 0.25)
        val tops = heights.runningFold(0.15) { at, h -> at + h }
        var at = 0.0
        val view = object : ScrollRows.View<Int> {
            override fun read() = heights.indices.mapNotNull { i ->
                val y = tops[i] - at
                if (y !in 0.11..0.91) null else ScrollRows.Seen("card ${i / 2}", y, i)
            }
            override fun scroll(rows: Double) { at = (at + (rows - 0.1) * 0.2).coerceAtMost(tops.last() - 0.9) }
            override fun top() { at = 0.0 }
        }
        val read = ScrollRows.read(view, 0.2, { a: Int, _: Int -> a }, long = 0.0, tallest = 2.0)
        assertEquals(heights.indices.toList(), read?.map { it.value })
    }

    private companion object { const val PITCH = 0.12 }
}
