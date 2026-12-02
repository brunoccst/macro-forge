package macroforge

import macroforge.logic.BlockedWalk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The blocked-walk answers: the profile's `blockers:` and the matching of a question's text (logic/BlockedWalk.kt). */
class BlockedWalkTest {
    private val profile = GameProfile.parse("""
        name: X
        safety: {purchase_words: [purchase], premium_words: [gems]}
        blockers:
          bubble: [bang]
          rules:
            - {phrase: "Clear the Rubble", button: "Yes"}
            - {phrase: "use a bomb", option: use_bombs}
            - {button: "Yes"}
    """.trimIndent())

    @Test fun theProfileReadsItsRules() {
        assertEquals(listOf("bang"), profile.blockers.bubble)
        // a rule without a phrase is dropped; a missing button is Yes
        assertEquals(listOf("Clear the Rubble", "use a bomb"), profile.blockers.rules.map { it.phrase })
        assertEquals("Yes", profile.blockers.rules[1].button)
        assertEquals("use_bombs", profile.blockers.rules[1].option)
    }

    @Test fun noBlockersMeansNoRules() {
        assertTrue(GameProfile.parse("name: X").blockers.rules.isEmpty())
    }

    @Test fun aQuestionWithAPhraseMatches() {
        val r = BlockedWalk.match(profile.blockers, "Do you want to clear the rubble?", { false })
        assertEquals("Clear the Rubble", r?.phrase)
    }

    @Test fun aRuleWithAnOptionNeedsItOn() {
        assertNull(BlockedWalk.match(profile.blockers, "Use a bomb here?", { false }))
        assertEquals("use_bombs", BlockedWalk.match(profile.blockers, "Use a bomb here?", { it == "use_bombs" })?.option)
    }

    @Test fun anotherQuestionIsNotAnswered() {
        assertNull(BlockedWalk.match(profile.blockers, "Open the door?", { true }))
    }

    @Test fun purchaseAndPremiumWordsAreSpotted() {
        assertEquals("purchase", BlockedWalk.buying(profile, "Confirm Purchase?"))
        assertEquals("gems", BlockedWalk.buying(profile, "Spend 5 Gems to clear the rubble?"))
        assertNull(BlockedWalk.buying(profile, "Clear the rubble?"))
    }
}
