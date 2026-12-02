package macroforge.logic

import macroforge.Context
import macroforge.GameProfile
import macroforge.MacroLog
import macroforge.Ocr

/**
 * A walk stopped with no battle and a "!" is in front: something blocks the street. The "!" is
 * tapped and its question read; when the game profile's `blockers:` has a rule whose phrase the
 * question holds, the rule's button is pressed and the walk goes on. Any other question is left
 * as it is for the caller (a walk that doesn't know it opens or closes it).
 *
 * Never answers while a purchase word is on screen ([GameProfile.buyWords]).
 */
object BlockedWalk {
    /**
     * What the hook did: [cleared] = a rule answered it ([rule] is its phrase); [text] = the question's text
     * (lowercased, plain words); [sawBubble] = there was a "!" to tap.
     */
    data class Result(val cleared: Boolean, val text: String, val sawBubble: Boolean, val rule: String = "")

    /** The first rule whose phrase [text] holds and whose option [enabled] says is on; null if none. */
    fun match(blockers: GameProfile.Blockers, text: String, enabled: (String) -> Boolean): GameProfile.Blockers.Rule? {
        val plain = Ocr.norm(text)
        return blockers.rules.firstOrNull { r ->
            val p = Ocr.norm(r.phrase)
            p.isNotEmpty() && p in plain && (r.option.isEmpty() || enabled(r.option))
        }
    }

    /** True if [text] holds one of the profile's purchase or premium-currency words. */
    fun buying(profile: GameProfile, text: String): String? {
        val plain = text.lowercase()
        return profile.buyWords.firstOrNull { it.isNotEmpty() && it in plain }
    }

    /**
     * Tap the "!" in front of the party, read what it asks, answer it when a rule matches. The macro's
     * own options (a rule's `option`) are read from [Context.params].
     */
    fun clear(ctx: Context): Result {
        val profile = Game.of(ctx)
        if (profile.blockers.bubble.isEmpty() || profile.blockers.rules.isEmpty()) return Result(false, "", false)
        ctx.refresh()
        val bubble = profile.blockers.bubble.firstNotNullOfOrNull { ctx.find(it) } ?: return Result(false, "", false)
        ctx.tap(bubble); ctx.wait(1.2)
        val lines = ctx.readText()
        val text = lines.joinToString(" ") { it.text }
        val enabled = { option: String -> ctx.params[option]?.trim()?.lowercase() in setOf("1", "true", "yes", "on", "y") }
        buying(profile, text)?.let { w ->
            MacroLog.i("blocked walk: the question mentions '$w': left alone, nothing answered")
            return Result(false, Ocr.norm(text), true)
        }
        val rule = match(profile.blockers, text, enabled) ?: return Result(false, Ocr.norm(text), true)
        repeat(3) { tryNo ->
            val read = if (tryNo == 0) lines else ctx.readText()
            val button = read.firstOrNull { Ocr.norm(it.text) == Ocr.norm(rule.button) }
            if (button != null) {
                ctx.tapExact(button.center)
                MacroLog.i("blocked walk: \"${rule.phrase}\" -> ${rule.button} (${text.take(80)})")
                ctx.wait(2.5)
                return Result(true, Ocr.norm(text), true, rule.phrase)
            }
            ctx.wait(1.0)
        }
        MacroLog.i("blocked walk: \"${rule.phrase}\" matched but no ${rule.button} button was found")
        return Result(false, Ocr.norm(text), true)
    }
}
