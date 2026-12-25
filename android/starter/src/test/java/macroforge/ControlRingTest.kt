package macroforge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlRingTest {
    @Test fun eachStateAloneHasItsRing() {
        assertEquals(ControlRing.IDLE, ControlRing.of(recording = false, paused = false, running = false, claude = false))
        assertEquals(ControlRing.RECORDING, ControlRing.of(recording = true, paused = false, running = false, claude = false))
        assertEquals(ControlRing.PAUSED, ControlRing.of(recording = false, paused = true, running = false, claude = false))
        assertEquals(ControlRing.RUNNING, ControlRing.of(recording = false, paused = false, running = true, claude = false))
        assertEquals(ControlRing.CLAUDE, ControlRing.of(recording = false, paused = false, running = false, claude = true))
    }

    @Test fun recordingThenPausedThenRunningThenClaude() {
        assertEquals(ControlRing.RECORDING, ControlRing.of(recording = true, paused = true, running = true, claude = true))
        assertEquals(ControlRing.PAUSED, ControlRing.of(recording = false, paused = true, running = true, claude = true))
        assertEquals(ControlRing.RUNNING, ControlRing.of(recording = false, paused = false, running = true, claude = true))
    }

    @Test fun claudeIsInControlFromTheCallUntilAMinuteAfterIt() {
        val control = ClaudeControl()
        assertFalse(control.active(0))
        assertTrue(control.begin("walk"))
        // a call longer than the hold still counts while it runs
        assertTrue(control.active(5 * ClaudeControl.HOLD_MS))
        control.end(1_000)
        assertTrue(control.active(1_000 + ClaudeControl.HOLD_MS - 1))
        assertFalse(control.active(1_000 + ClaudeControl.HOLD_MS))
    }

    @Test fun statusChecksAndMacroFilesDoNotCount() {
        val control = ClaudeControl()
        for (name in listOf("macro_status", "start_macro", "stop_macro", "floating_controls", "save_macro", "read_trail", "update_app")) {
            assertFalse(name, control.begin(name))
        }
        assertFalse(control.active(0))
    }

    @Test fun turningTheConnectorOffEndsItAtOnce() {
        val control = ClaudeControl()
        control.begin("screenshot")
        control.clear()
        // the call that was running ends afterwards: it doesn't bring the ring back
        control.end(10)
        assertFalse(control.active(10))
    }
}
