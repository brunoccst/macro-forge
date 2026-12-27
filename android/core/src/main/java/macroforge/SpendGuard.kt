package macroforge

import kotlin.math.abs

/**
 * The one purchase guard: nothing may spend or buy the guarded currency (game.yaml
 * `safety.guarded_words`; without it, `premium_words`), use the paid shop or pay real money.
 * Nothing and nobody can allow it. Other in-game currencies are not checked here: a macro reads
 * item, price and currency itself. No phone here (unit tested).
 */
object SpendGuard {
    /** How a macro's stop by this guard starts: it ends that macro, not the routine around it. */
    const val STOP = "safety stop: purchase refused"
    /** Android's app store: its payment sheet is real money. */
    const val STORE = "com.android.vending"

    private val VERBS = Regex("""\b(use[ds]?|using|spend(s|ing)?|costs?|price|pay|consume[ds]?|required|buy|purchase|exchange)\b""")
    private val DECLINE = setOf("cancel", "no")
    private val WAYS_OUT = DECLINE + setOf("close", "back", "return")

    /**
     * The text on screen that offers to spend or buy a [guarded] currency, or null: the game's purchase
     * popup, or a guarded word next to a spending word, or in a box with Cancel / No. A balance in the top
     * bar and a reward being received ([reward] phrases) are not offers. [icon]: where the currency's
     * picture was found on screen (game.yaml `safety.guarded_pictures`), for a price that names no word.
     */
    fun offer(lines: List<Ocr.Line>, guarded: List<String>, reward: List<String>, icon: Region? = null): String? {
        lines.firstOrNull { l ->
            val n = Ocr.norm(l.text)
            n == "purchase" || n.startsWith("purchase for") || "remaining purchases" in n
        }?.let { return Ocr.norm(it.text) }
        val words = guarded.map { Ocr.norm(it) }.filter { it.isNotEmpty() }
        val all = lines.joinToString(" ") { Ocr.norm(it.text) }
        if (reward.map { Ocr.norm(it) }.any { it.isNotEmpty() && it in all }) return null
        val box = lines.any { Ocr.norm(it.text) in DECLINE }
        // the currency's picture beside a number, on a screen that asks: a price
        if (icon != null && (box || VERBS.containsMatchIn(all))) lines.firstOrNull {
            it.text.any(Char::isDigit) && abs(it.center.y - icon.center.y) < 0.04 && abs(it.center.x - icon.center.x) < 0.2
        }?.let { return "premium currency picture by " + Ocr.norm(it.text) }
        if (words.isEmpty()) return null
        fun read(from: Double, to: Double) = lines.filter { it.center.y in from..to }
            .sortedWith(compareBy({ it.center.y }, { it.center.x })).joinToString(" ") { Ocr.norm(it.text) }
        for (l in lines.sortedBy { it.center.y }) {
            // a word can wrap onto the next row
            val wrapped = read(l.center.y - 0.001, l.center.y + 0.07)
            if (words.none { it in wrapped }) continue
            val around = read(l.center.y - 0.08, l.center.y + 0.08)
            if (VERBS.containsMatchIn(around) || box && l.center.y > 0.12) return around
        }
        return null
    }

    /** Is [p] on a button that only backs out (Cancel, No, Close)? Those are never refused. */
    fun backsOut(lines: List<Ocr.Line>, p: Point): Boolean = lines.any {
        Ocr.norm(it.text) in WAYS_OUT && p.x in (it.box.x - 0.03)..(it.box.x + it.box.w + 0.03) &&
            p.y in (it.box.y - 0.03)..(it.box.y + it.box.h + 0.03)
    }
}
