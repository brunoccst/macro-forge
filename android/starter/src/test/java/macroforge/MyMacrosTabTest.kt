package macroforge

import macroforge.logic.Replay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "My macros" tab and the recorded runs listed in it. */
class MyMacrosTabTest {
    private fun macro(name: String, group: String = "daily") = FlowScenario(mapOf("name" to name, "group" to group), name)
    private fun custom(name: String) = FlowScenario(mapOf("name" to name, "group" to "daily"), name, custom = true)

    @Test fun theTabShowsWhenThereIsNoCustomMacro() {
        val tabs = Groups.tabs(emptyList())
        assertEquals(listOf(Groups.CUSTOM), tabs.map { it.id })
        assertEquals("My macros", tabs.first().title)
    }

    @Test fun theTabComesFirstAfterInUseAndOnlyOnce() {
        val tabs = Groups.tabs(listOf(macro("a"), custom("mine"), macro("b", "other")))
        assertEquals(listOf(Groups.CUSTOM, "daily", "other"), tabs.map { it.id })
    }

    @Test fun anEmptyCustomGroupStaysOutOfTheInUseList() {
        assertTrue(Groups.sort(listOf(macro("a"))).none { it.first.id == Groups.CUSTOM })
    }

    @Test fun recordedRunsAreListedBelowTheCustomMacros() {
        val run = RecordedRuns.scenario(RecordedRuns.Info("run-1", 193, 73))
        val tab = Groups.inTab(listOf(run, custom("mine"), macro("a")), Groups.CUSTOM)
        assertEquals(listOf("mine", "replay-run-1"), tab.map { it.name })
    }

    @Test fun aRecordedRunIsAMacroThatReplaysTheRecording() {
        val run = RecordedRuns.scenario(RecordedRuns.Info("run-1", 193, 73))
        assertEquals("replay-run-1", run.name)
        assertEquals("run-1", run.recorded)
        assertEquals(Groups.CUSTOM, run.group)
        assertEquals("Recorded run · 3 min 13 s, 73 moves", run.description)
        assertEquals(setOf("repeat", "wait_for_labels", "fight_battles"), run.ownParams.keys)
        assertEquals("1", run.ownParams.getValue("repeat").default)
        assertEquals("true", run.ownParams.getValue("wait_for_labels").default)
        assertEquals("true", run.ownParams.getValue("fight_battles").default)
        assertNull(macro("a").recorded)
    }

    @Test fun lengthsAreShownForPeople() {
        assertEquals("45 s", RecordedRuns.length(45))
        assertEquals("1 min 5 s", RecordedRuns.length(65))
    }

    @Test fun theFingerFollowsTheRecordedPathWithItsTiming() {
        val pts = listOf(Triple(0L, 0.1, 0.2), Triple(100L, 0.3, 0.2), Triple(300L, 0.3, 0.6))
        assertEquals(0.1 to 0.2, RecordedRuns.positionAt(pts, -5))
        assertEquals(0.2 to 0.2, RecordedRuns.positionAt(pts, 50).let { Math.round(it.first * 100) / 100.0 to it.second })
        assertEquals(0.3 to 0.4, RecordedRuns.positionAt(pts, 200).let { it.first to Math.round(it.second * 100) / 100.0 })
        assertEquals(0.3 to 0.6, RecordedRuns.positionAt(pts, 9999))
    }

    @Test fun theReplayKnowsATapFromASwipe() {
        assertTrue(Replay.isTap(listOf(Triple(0L, 0.5, 0.5), Triple(60L, 0.5, 0.5)), 60))
        assertFalse(Replay.isTap(listOf(Triple(0L, 0.5, 0.5), Triple(300L, 0.5, 0.7)), 300))
        assertFalse(Replay.isTap(listOf(Triple(0L, 0.5, 0.5), Triple(900L, 0.5, 0.5)), 900))
    }

    @Test fun aLabelMatchesLooselyAndOnlyNearTheSpot() {
        assertTrue(Replay.labelMatches("Start Quest", "start  quest!"))
        assertTrue(Replay.labelMatches("Attack", "Attac"))
        assertFalse(Replay.labelMatches("Attack", "Retreat"))
        assertFalse(Replay.labelMatches("", "anything"))
        assertTrue(Replay.nearSpot(0.52, 0.5, 0.5, 0.55))
        assertFalse(Replay.nearSpot(0.9, 0.5, 0.5, 0.55))
    }

    @Test fun aBattleTheRecordingHasIsNotFoughtAgain() {
        val times = listOf(10_000L, 11_000L, 12_000L)
        assertTrue(Replay.recordedBattleAt(times, 11_500))
        assertTrue(Replay.recordedBattleAt(times, 14_000))
        assertFalse(Replay.recordedBattleAt(times, 30_000))
        assertFalse(Replay.recordedBattleAt(emptyList(), 0))
    }

    @Test fun theWaitBeforeAMoveKeepsTheRecordedGapLessWhatWasSpent() {
        assertEquals(800L, Replay.waitBefore(1000, 200, first = false))
        assertEquals(0L, Replay.waitBefore(1000, 1500, first = false))
        assertEquals(0L, Replay.waitBefore(-50, 0, first = false))
        assertEquals(60_000L, Replay.waitBefore(500_000, 0, first = false))
        assertEquals(2_000L, Replay.waitBefore(9_000, 0, first = true))
    }

    @Test fun theProfileReadsHowToFightInAReplay() {
        val p = GameProfile.parse("name: X\nreplay:\n  battle_macro: fight\n  battle_screen: battle_on\n")
        assertEquals(GameProfile.Replay("fight", "battle_on"), p.replay)
        assertNotNull(GameProfile.parse("name: X").replay)
        assertEquals(GameProfile.Replay(), GameProfile.parse("name: X").replay)
    }
}
