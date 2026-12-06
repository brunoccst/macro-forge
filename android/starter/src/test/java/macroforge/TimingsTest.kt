package macroforge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimingsTest {
    @Test fun nestsPartsAndAddsThemUp() {
        val t = Timings()
        t.timed("on field") {
            t.timed("dungeon") {
                t.add("battle", 4000)
                t.add("battle", 6000)
                t.timed("map 1") { t.add("fish", 2000) }
            }
        }
        val s = t.snapshot()
        assertEquals(Timings.Entry(10_000, 2), s["on field › dungeon › battle"])
        assertEquals(Timings.Entry(2000, 1), s["on field › dungeon › map 1 › fish"])
        assertNotNull(s["on field › dungeon › map 1"])
        assertEquals(1, s.getValue("on field").n)
    }

    @Test fun hotspotsCountOwnTimeOnly() {
        val times = mapOf(
            "run" to Timings.Entry(100_000, 1),
            "run › map 1" to Timings.Entry(60_000, 1),
            "run › map 1 › fish" to Timings.Entry(45_000, 3),
            "run › boss" to Timings.Entry(30_000, 1),
        )
        assertEquals(15_000, Timings.own(times, "run › map 1"))
        val h = Timings.hotspots(times, top = 2)
        assertEquals(listOf("run › map 1 › fish", "run › boss"), h.map { it.first })
        assertEquals("run › map 1 › fish 45s (45%, 3×)", Timings.line(h[0].first, h[0].second, 100_000))
    }

    @Test fun capsAndSurvivesAStop() {
        val t = Timings()
        try { t.timed("a") { throw StopScenario("stop requested") } } catch (_: StopScenario) {}
        t.timed("b") {}
        assertTrue(t.snapshot().containsKey("b")) // not "a › b": the stop left the part
        repeat(Timings.MAX_PARTS + 20) { t.add("p$it", 1) }
        assertEquals(Timings.MAX_PARTS, t.snapshot().size)
    }

    @Test fun beginAndEndAroundALoop() {
        val t = Timings()
        for (i in 1..3) {
            val p = t.begin("try")
            try { t.begin("left open"); if (i == 2) continue; t.add("x", 1) } finally { t.end(p) }
        }
        t.add("after", 1)
        val s = t.snapshot()
        assertEquals(3, s.getValue("try").n)
        assertTrue(s.keys.toString(), "after" in s) // the part left open inside ended with it
    }

    @Test fun sinceGivesOneRound() {
        val t = Timings()
        t.add("walk", 1000)
        val before = t.snapshot()
        t.add("walk", 500); t.add("fish", 200)
        assertEquals(mapOf("walk" to Timings.Entry(500, 1), "fish" to Timings.Entry(200, 1)), t.since(before))
    }

    @Test fun savedWithTheRun() {
        val r = RunStats.Record("sea", 0L, 60_000L, "done", times = mapOf("on field › map 1" to Timings.Entry(42_000, 2)))
        val back = RunStats.fromJson(RunStats.toJson(r))!!
        assertEquals(r.times, back.times)
        val line = RunSummary.timeLine(back)!!
        assertTrue(line, line.startsWith("Time went to: on field › map 1 42s (70%, 2×)"))
    }

    @Test fun partsOverTheirPar() {
        val t = Timings()
        t.timed("map 1", parMs = 60_000) { t.add("walk", 10) }
        assertEquals(60_000L, t.snapshot().getValue("map 1").par)
        val times = mapOf(
            "run › map 1" to Timings.Entry(250_000, 2, 60_000),   // 125 s a run: over
            "run › map 2" to Timings.Entry(80_000, 1, 60_000),    // 80 s: within 1.5 x
            "run › boss" to Timings.Entry(90_000, 1),             // no par
        )
        val o = Timings.over(times)
        assertEquals(listOf("run › map 1"), o.map { it.first })
        assertEquals("map 1: 2m 05s, par 1m 00s (+1m 05s)", Timings.overLine(o[0]))
    }

    @Test fun parIsSavedWithTheRun() {
        val r = RunStats.Record("sea", 0L, 300_000L, "done", times = mapOf("on field › map 1" to Timings.Entry(250_000, 1, 100_000)))
        val back = RunStats.fromJson(RunStats.toJson(r))!!
        assertEquals(100_000L, back.times.getValue("on field › map 1").par)
        assertTrue(RunSummary.overParLine(back)!!.startsWith("Over par: map 1: "))
    }
}
