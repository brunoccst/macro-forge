package macroforge

import kotlin.math.abs

/**
 * What Claude may tap. Checked in app code before every tap or swipe Claude asks for, so
 * the rules hold even when Claude misreads a screen:
 *  - only while the game is in front (no other apps, settings, store or browser);
 *  - never a purchase with the guarded currency or real money ([SpendGuard]): Context.tap's
 *    guard runs on every Claude tap, and such offers are refused here too;
 *  - taps on words that can't be undone (sell, discard, release, ...) ask the user first.
 */
object ClaudeSafety {
    /** The game's package (game.yaml). */
    val GAME: String get() = GameProfile.current.packageName

    sealed class Verdict {
        object Ok : Verdict()
        data class Refuse(val reason: String, val purchase: Boolean = false) : Verdict()
        data class Confirm(val what: String) : Verdict()
    }

    /** Near the tap: actions that can't be undone. The user decides. */
    private val RISKY_NEAR = listOf(
        "sell", "discard", "release", "delete", "dismantle", "reset", "transfer",
        "convert", "encounter", "skip story", "data link", "unlink", "log out", "logout", "uninstall",
    )

    fun gameInFront(ctx: Context): Boolean {
        var fg = ctx.foreground
        // a missed window event can leave another app (often the launcher) as "in front": look again
        if (fg != null && fg != GAME) fg = InputService.instance?.recheckForeground() ?: fg
        if (fg != null) return fg == GAME
        val f = ctx.frame ?: return false
        return !f.portraitAppInFront
    }

    /** A swipe that starts above this (screen fraction) can pull Android's notification panel down. */
    const val TOP_EDGE = 0.04

    /**
     * Is this window the open notification panel? A System UI window with the focus over more than half
     * of the screen's height ([screenShort]: the short side, the game being landscape). The status bar,
     * heads-up notifications and the capture chip are small or never take the focus.
     */
    fun isShade(systemWindow: Boolean, focused: Boolean, pkg: String?, height: Int, screenShort: Int): Boolean =
        systemWindow && focused && pkg == "com.android.systemui" && height > screenShort / 2

    /** The offer on screen that would spend or buy the guarded currency (game.yaml), or null. */
    fun offer(lines: List<Ocr.Line>, icon: Region? = null): String? =
        SpendGuard.offer(lines, GameProfile.current.guardedWords, GameProfile.current.rewardWords, icon)

    /** Check a tap (or the start of a swipe) at [p], with the text on screen now. */
    fun check(ctx: Context, p: Point): Verdict {
        // a blind tap on a black frame could land on anything
        if (ctx.frame?.allBlack == true) return Verdict.Refuse("the screen capture is all black, so the tap can't be checked: " +
            "call wake_screen, then screenshot")
        if (InputService.instance?.shadeOpen() == true) return Verdict.Refuse("Android's notification panel is open, " +
            "so a tap could change the phone's settings; close it with back")
        if (!gameInFront(ctx)) return Verdict.Refuse("${GameProfile.current.name} is not in front (${ctx.foreground ?: "unknown app"}); use launch_game first")
        return judge(ctx.readText(), p, ctx.frame?.let { ctx.guardedPicture(it) })
    }

    /** The word checks alone: [lines] is the text on screen, [p] where Claude wants to tap. */
    fun judge(lines: List<Ocr.Line>, p: Point, icon: Region? = null): Verdict {
        if (SpendGuard.backsOut(lines, p)) return Verdict.Ok
        offer(lines, icon)?.let {
            return Verdict.Refuse("the screen offers to spend or buy premium currency ('$it'); that is never allowed. " +
                "Don't try another way: tell the user. Close it with Back or its X", purchase = true)
        }
        val near = lines.filter { l ->
            val b = l.box
            p.x in (b.x - 0.04)..(b.x + b.w + 0.04) && p.y in (b.y - 0.04)..(b.y + b.h + 0.04) ||
                abs(l.center.x - p.x) < 0.06 && abs(l.center.y - p.y) < 0.05
        }
        for (l in near) {
            val n = " " + Ocr.norm(l.text) + " "
            RISKY_NEAR.firstOrNull { " $it " in n || n.contains(" $it") }?.let { return Verdict.Confirm(l.text.trim()) }
        }
        return Verdict.Ok
    }
}
