package macroforge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The checks that keep the phone reachable: purchase refusals, the notification panel, Away mode. */
class ConnectionGuardTest {
    private fun line(text: String) = Ocr.Line(text, Region(0.4, 0.4, 0.1, 0.04))

    @Test fun purchaseRefusalsSayTheyArePurchases() {
        val v = ClaudeSafety.judge(listOf(line("Not enough Gems")), Point(0.1, 0.1))
        assertTrue((v as ClaudeSafety.Verdict.Refuse).purchase)
        assertEquals("purchase", ClaudeSafety.purchaseWord(listOf(line("Purchase for 500?"))))
        assertNull(ClaudeSafety.purchaseWord(listOf(line("Quest"), line("Menu"))))
    }

    @Test fun onlyTheOpenNotificationPanelCounts() {
        val ui = "com.android.systemui"
        assertTrue(ClaudeSafety.isShade(true, true, ui, 1080, 1080))
        assertFalse("status bar", ClaudeSafety.isShade(true, true, ui, 90, 1080))
        assertFalse("no focus", ClaudeSafety.isShade(true, false, ui, 1080, 1080))
        assertFalse("an app's window", ClaudeSafety.isShade(false, true, ui, 1080, 1080))
        assertFalse("another package", ClaudeSafety.isShade(true, true, "com.example.game", 1080, 1080))
    }

    @Test fun awayRestoresStopAfterAFewInARow() {
        val now = 100 * 60_000L
        assertTrue(AwayRestores.allowed(emptyList(), now))
        assertTrue(AwayRestores.allowed(listOf(now - 1000, now - 2000), now))
        assertFalse(AwayRestores.allowed(listOf(now - 1000, now - 2000, now - 3000), now))
        assertTrue("old ones don't count", AwayRestores.allowed(listOf(now - 31 * 60_000L, now - 32 * 60_000L, now - 1000), now))
    }

    @Test fun statusLineNamesWhatCouldCutTheConnection() {
        assertEquals("battery 80% (charging), Wi-Fi connected, stay on on, Away mode off",
            PhoneState.format(80, true, true, true, false))
        assertEquals("battery unknown (not charging), Wi-Fi NOT connected, stay on off, Away mode on",
            PhoneState.format(null, false, false, false, true))
    }
}
