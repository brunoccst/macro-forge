package starter

import java.nio.file.Files
import macroforge.MacroStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The per-macro store keeps text between runs and goes away with its macro. */
class MacroStoreTest {
    private val dir = Files.createTempDirectory("macro-store").toFile()

    @Before fun setUp() = MacroStore.useDir(dir)
    @After fun tearDown() { MacroStore.useDir(null); dir.deleteRecursively() }

    @Test fun valuesSurviveANewStore() {
        MacroStore.of("quest").put("leg", "3")
        assertEquals("3", MacroStore.of("quest").get("leg"))
        assertEquals(listOf("leg"), MacroStore.of("quest").keys())
    }

    @Test fun macrosKeepSeparateValues() {
        MacroStore.of("a").put("k", "1")
        assertNull(MacroStore.of("b").get("k"))
    }

    @Test fun removeAndDelete() {
        val s = MacroStore.of("a")
        s.put("k", "1"); s.put("j", "2")
        s.remove("k")
        assertNull(MacroStore.of("a").get("k"))
        MacroStore.delete("a")
        assertNull(MacroStore.of("a").get("j"))
    }
}
