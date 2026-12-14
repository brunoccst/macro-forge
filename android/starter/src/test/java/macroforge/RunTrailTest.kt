package macroforge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.TimeZone

class RunTrailTest {
    private lateinit var dir: File

    @Before fun fresh() {
        dir = Files.createTempDirectory("trails").toFile()
        RunTrail.useDir(dir)
    }

    private fun run(macro: String, start: Long, body: () -> Unit = {}, outcome: String = "DONE"): String? {
        RunTrail.begin(macro, start, "app", null)
        body()
        return RunTrail.end("$macro done", outcome, null)
    }

    @Test fun nothingIsWrittenWithoutARun() {
        RunTrail.event("tap", mapOf("x" to 0.5))
        assertFalse(RunTrail.active)
        assertTrue(RunTrail.list().isEmpty())
    }

    @Test fun aRunIsGzippedIndexedAndReadBack() {
        val name = run("demo", 1_795_014_252_000L, {
            RunTrail.event("tap", mapOf("x" to 0.5, "y" to 0.25))
            RunTrail.event("log", mapOf("m" to "hello"))
        })
        assertNotNull(name)
        assertTrue(name!!.endsWith(".jsonl.gz"))
        assertEquals(listOf(name), dir.listFiles()!!.map { it.name }.filter { it.endsWith(".gz") })
        assertFalse(dir.listFiles()!!.any { it.name.endsWith(".jsonl") && it.name != "index.jsonl" })
        val info = RunTrail.list().single()
        assertEquals("demo", info.macro)
        assertEquals("DONE", info.outcome)
        val kinds = RunTrail.lines(File(dir, name)).map { it["k"] }.toList()
        assertEquals(listOf("start", "tap", "log", "end"), kinds)
    }

    @Test fun readPagesAndFilters() {
        val name = run("demo", 1_795_014_252_000L, { for (i in 0 until 5) RunTrail.event("leg", mapOf("i" to i)); RunTrail.event("tap") })!!
        val f = File(dir, name)
        val (first, more) = RunTrail.read(f, setOf("leg"), "", 0, 2)
        assertEquals(2, first.size); assertTrue(more)
        val (rest, more2) = RunTrail.read(f, setOf("leg"), "", 2, 10)
        assertEquals(3, rest.size); assertFalse(more2)
        assertEquals(1, RunTrail.read(f, emptySet(), "\"i\":3", 0, 10).first.size)
    }

    @Test fun findTakesAFileNameAPrefixOrLast() {
        val a = run("alpha", 1_795_014_252_000L)!!
        val b = run("beta", 1_795_014_352_000L)!!
        assertEquals(b, RunTrail.find("last")!!.name)
        assertEquals(a, RunTrail.find(a.removeSuffix(".jsonl.gz"))!!.name)
        assertNull(RunTrail.find("19990101"))
        assertEquals(1, RunTrail.list("alpha").size)
    }

    @Test fun fallbacksAreCountedGroupedAndClosedByAFixedPath() {
        run("demo", 1_795_014_252_000L, {
            RunTrail.fallback("looked around for the exit", mapOf("key" to "exit-1", "expected" to listOf(0.5, 0.2)))
            RunTrail.fallback("looked around for the chest", mapOf("key" to "chest-2"))
        })
        run("demo", 1_795_014_352_000L, { RunTrail.fallback("looked around for the exit", mapOf("key" to "exit-1")) })
        assertEquals(1, RunTrail.list().first().fallbacks)
        var open = RunTrail.fallbacks()
        assertEquals(listOf("exit-1", "chest-2"), open.map { it.key })
        assertEquals(2, open.first().n)
        // a later run walks chest-2 on the fixed path: it leaves the list
        run("demo", 1_795_014_452_000L, { RunTrail.event("fixed", mapOf("key" to "chest-2")) })
        open = RunTrail.fallbacks()
        assertEquals(listOf("exit-1"), open.map { it.key })
    }

    @Test fun oldAndOversizedTrailsGoOldestFirst() {
        val names = (0 until 4).map { run("demo", 1_795_014_252_000L + it * 1000L)!! }
        val now = System.currentTimeMillis()
        names.forEachIndexed { i, n -> File(dir, n).setLastModified(now - (3 - i) * 86_400_000L) } // 3, 2, 1, 0 days old
        RunTrail.rotate(maxDays = 90, maxBytes = Long.MAX_VALUE, now = now)
        assertEquals(4, RunTrail.list().size)
        RunTrail.rotate(maxDays = 2, maxBytes = Long.MAX_VALUE, now = now) // the 3-day-old one goes
        assertEquals(3, RunTrail.list().size)
        val size = File(dir, names[2]).length() + File(dir, names[3]).length()
        RunTrail.rotate(maxDays = 90, maxBytes = size, now = now) // only the two newest fit
        assertEquals(listOf(names[3], names[2]), RunTrail.list().map { it.file })
    }

    @Test fun aBrokenFileIsSkippedAndTheRestStillRead() {
        val name = run("demo", 1_795_014_252_000L, { RunTrail.event("tap") })!!
        val bad = File(dir, "20260101-000000-bad.jsonl.gz").apply { writeText("not gzip") }
        File(dir, "index.jsonl").appendText("{\"file\":\"${bad.name}\",\"macro\":\"bad\",\"start\":1,\"end\":2}\nnot json\n")
        assertEquals(setOf(name, bad.name), RunTrail.list().map { it.file }.toSet())
        assertTrue(RunTrail.fallbacks().isEmpty()) // reading the bad one fails on its own
        assertEquals(2, RunTrail.read(File(dir, name), setOf("start", "tap"), "", 0, 10).first.size)
    }

    @Test fun fileNamesAreSortableAndSafe() {
        assertEquals("20261118-150412-my-macro", RunTrail.fileName("My Macro!", 1_795_014_252_000L, TimeZone.getTimeZone("UTC")))
    }
}
