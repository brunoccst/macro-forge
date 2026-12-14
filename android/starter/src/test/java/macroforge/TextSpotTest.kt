package macroforge

import macroforge.logic.TextSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Finding a text inside a box of the screen (logic/TextSpot.kt), on made-up OCR lines. */
class TextSpotTest {
    private fun line(t: String, x: Double, y: Double) = Ocr.Line(t, Region(x, y, 0.1, 0.04))

    private val lines = listOf(
        line("Google Play", 0.02, 0.03),
        line("Google Play Store", 0.6, 0.7),
        line("Reward granted", 0.8, 0.03),
    )

    @Test fun findsTextInTheBox() {
        val at = TextSpot.find(lines, "google play", 0.0, 0.0, 0.35, 0.25)!!
        assertEquals(0.07, at.first, 0.001)
        assertEquals(0.05, at.second, 0.001)
    }

    @Test fun ignoresTextOutsideTheBoxAndMissingText() {
        assertNull(TextSpot.find(lines, "reward granted", 0.0, 0.0, 0.35, 0.25))
        assertNull(TextSpot.find(lines, "install", 0.0, 0.0, 1.0, 1.0))
        assertNull(TextSpot.find(lines, "", 0.0, 0.0, 1.0, 1.0))
    }

    @Test fun ignoresCaseAndPunctuation() {
        assertEquals(0.05, TextSpot.find(lines, "GOOGLE-PLAY!", 0.0, 0.0, 0.35, 0.25)!!.second, 0.001)
    }
}
