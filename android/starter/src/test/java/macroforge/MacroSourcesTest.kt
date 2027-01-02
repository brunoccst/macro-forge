package macroforge

import macroforge.MacroLibrary.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MacroSourcesTest {
    @Test fun aReleaseBuildTakesOnlyItsOwnReleasesPack() {
        assertEquals(listOf(Source("v2.1.0", "release", "")), MacroLibrary.sources("2.1.0", "main"))
        assertEquals("v2.1.0", MacroLibrary.commitOf(Source("v2.1.0", "release", ""), "What's new"))
    }

    @Test fun aDevBuildLooksAtItsBranchFirstAndThenMain() {
        assertEquals(listOf("dev-claude-x", "macros-claude-x", "dev-main", "macros-main"),
            MacroLibrary.sources("0.0.7-dev", "claude/x").map { it.tag })
        assertEquals(listOf("dev-main", "macros-main"), MacroLibrary.sources("0.0.7-dev", "main").map { it.tag })
    }

    @Test fun theAppsCommitAndThePacksAreReadFromTheirOwnLines() {
        val notes = "Dev build of `main`\nversionCode: 5\nshell: ab\ncommit: 1111111aaaa\nmacros: 2222222bbbb"
        assertEquals("2222222bbbb", MacroLibrary.commitOf(Source("dev-main", "main", "macros"), notes))
        assertEquals("1111111aaaa", MacroLibrary.commitOf(Source("macros-main", "main", "commit"), notes))
        assertNull(MacroLibrary.commitOf(Source("dev-main", "main", "macros"), "commit: 1111111aaaa"))
    }
}
