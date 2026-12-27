package macroforge


import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The word checks Claude's taps go through (text positions are normalized 0..1, like OCR's). */
class ClaudeSafetyTest {
    private fun line(text: String, x: Double, y: Double) = Ocr.Line(text, Region(x - 0.05, y - 0.02, 0.1, 0.04))

    private fun refused(vararg lines: Ocr.Line, at: Point = Point(0.6, 0.7)) =
        ClaudeSafety.judge(lines.toList(), at) is ClaudeSafety.Verdict.Refuse

    @Test fun premiumOffersAreRefused() {
        assertTrue(refused(line("Purchase for 500 Gems?", 0.5, 0.4), line("OK", 0.6, 0.7)))
        assertTrue(refused(line("Use 100", 0.4, 0.4), line("Gems?", 0.55, 0.4), line("OK", 0.6, 0.7)))
        // no spending word, but a box that asks
        assertTrue(refused(line("Gem x50", 0.5, 0.4), line("Cancel", 0.3, 0.7), line("OK", 0.6, 0.7)))
        // its Cancel stays tappable
        assertFalse(refused(line("Gem x50", 0.5, 0.4), line("Cancel", 0.3, 0.7), line("OK", 0.6, 0.7), at = Point(0.3, 0.7)))
    }

    @Test fun otherCurrenciesAndBalancesPass() {
        assertFalse(refused(line("Exchange 5 Gold Coins for a key?", 0.5, 0.4), line("Cancel", 0.3, 0.7), line("OK", 0.6, 0.7)))
        assertFalse(refused(line("Not enough Gold", 0.5, 0.4)))
        assertFalse("a balance in the top bar", refused(line("Gem 120", 0.8, 0.03), line("Cancel", 0.3, 0.7)))
        assertFalse("received", refused(line("Obtained Gem x5", 0.5, 0.4), line("OK", 0.6, 0.7)))
    }

    @Test fun irreversibleButtonsAskFirst() {
        val v = ClaudeSafety.judge(listOf(line("Sell", 0.8, 0.85), line("Back", 0.1, 0.9)), Point(0.8, 0.85))
        assertEquals(ClaudeSafety.Verdict.Confirm("Sell"), v)
        // the same screen, tapping Back instead, is fine
        assertEquals(ClaudeSafety.Verdict.Ok, ClaudeSafety.judge(listOf(line("Sell", 0.8, 0.85), line("Back", 0.1, 0.9)), Point(0.1, 0.9)))
    }

    @Test fun aPriceWithOnlyThePictureIsRefused() {
        val icon = Region(0.4, 0.48, 0.03, 0.05)
        val box = listOf(line("100", 0.48, 0.5), line("Cancel", 0.3, 0.7), line("OK", 0.6, 0.7))
        assertTrue(ClaudeSafety.judge(box, Point(0.6, 0.7), icon) is ClaudeSafety.Verdict.Refuse)
        assertEquals(ClaudeSafety.Verdict.Ok, ClaudeSafety.judge(box, Point(0.6, 0.7)))
        // the picture beside a number on a screen that asks nothing (a reward, a list) passes
        assertEquals(ClaudeSafety.Verdict.Ok, ClaudeSafety.judge(listOf(line("100", 0.48, 0.5), line("OK", 0.6, 0.7)), Point(0.6, 0.7), icon))
    }

    @Test fun premiumCurrencyAsARewardPasses() {
        // the starter's reward_words: a commercial that gives gems is fine to tap
        val ad = listOf(line("Get 20 Gems for watching!", 0.5, 0.3), line("Reward for Watching Video", 0.5, 0.45), line("Watch Video", 0.6, 0.7))
        assertEquals(ClaudeSafety.Verdict.Ok, ClaudeSafety.judge(ad, Point(0.6, 0.7)))
        // irreversible buttons still ask
        assertEquals(ClaudeSafety.Verdict.Confirm("Sell"), ClaudeSafety.judge(ad + line("Sell", 0.2, 0.85), Point(0.2, 0.85)))
    }

    @Test fun ordinaryScreensAreOk() {
        val lines = listOf(line("Quest", 0.3, 0.2), line("Menu", 0.9, 0.1), line("Village", 0.5, 0.05))
        assertEquals(ClaudeSafety.Verdict.Ok, ClaudeSafety.judge(lines, Point(0.3, 0.2)))
        // "Reselling" or "Released" in a story line far from the tap don't trigger
        assertEquals(ClaudeSafety.Verdict.Ok, ClaudeSafety.judge(listOf(line("The seal was released long ago", 0.5, 0.8)), Point(0.5, 0.2)))
    }
}
