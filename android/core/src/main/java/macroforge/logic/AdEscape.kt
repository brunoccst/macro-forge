package macroforge.logic

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import macroforge.AppAdb
import macroforge.Context
import macroforge.InputService
import macroforge.MacroLog

/**
 * A way out of a commercial that can't be closed: some playable commercials show no close X, not
 * even on their end card, and ignore Back. Bringing the game back (launch) isn't enough either,
 * because the commercial is an activity inside the game's own task and comes back with it.
 *
 * [leave]: start the game's own activity with CLEAR_TOP + SINGLE_TOP. Android
 * then closes every activity above the game's (the commercial) and hands the running game the
 * intent, so the game carries on where it was (it isn't restarted). Nothing is tapped inside the
 * commercial (never its "Play Now" or a store page). The commercial's reward is usually lost.
 * Some commercials come straight back (and play again) after this.
 *
 * [forceClose]: the last resort. The app's own ADB link runs `am force-stop` on the game (see below).
 */
object AdEscape {
    /** Why ADB couldn't be reached in the current run (null: not tried or fine); reset when a macro starts. */
    @Volatile var adbNotReady: String? = null

    fun home(): Boolean = InputService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) ?: false

    fun leave(ctx: Context) {
        val s = InputService.instance ?: throw IllegalStateException("taps are off: turn the accessibility service on")
        MacroLog.i("leaving a commercial that won't close: back to the game's own screen (closes the commercial)")
        val game = Game.of(ctx)
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        val direct = Intent(Intent.ACTION_MAIN).setClassName(game.packageName, game.activity).addFlags(flags)
        val started = runCatching { s.startActivity(direct) }.onFailure { MacroLog.e("could not open the game's own screen", it) }.isSuccess ||
            // the game's launch screen with the same flags (the game's activity may not be reachable by name)
            runCatching {
                s.startActivity(s.packageManager.getLaunchIntentForPackage(game.packageName)!!.addFlags(flags))
            }.onFailure { MacroLog.e("could not open the game", it) }.isSuccess
        if (!started) ctx.launchApp(game.packageName)
        ctx.wait(4.0)
    }

    /**
     * Force-close the game with the app's own ADB link: `am force-stop <package>`, then check that the
     * game's process is gone. Nothing is swiped and Home is not pressed. When ADB isn't ready (not
     * paired, Wireless debugging off) nothing else is tried: the log says why and the result is false.
     * True when the game's process is gone. The caller starts the game again (fresh).
     */
    fun forceClose(ctx: Context): Boolean {
        val s = InputService.instance ?: throw IllegalStateException("taps are off: turn the accessibility service on")
        val pkg = Game.of(ctx).packageName
        // ADB failed earlier in this run: don't search for it again
        adbNotReady?.let { MacroLog.e("force close skipped: ADB not ready earlier in this run ($it)", null); return false }
        MacroLog.i("force-closing the game with ADB (a commercial won't close)")
        if (!AppAdb.paired(s)) {
            MacroLog.e("force close failed: ADB not ready: the app isn't paired with Wireless debugging yet (System page, recording setup)", null)
            return false
        }
        // a connection left over from earlier use can be dead ("Stream closed"): one fresh try
        for (attempt in 0..1) {
            AppAdb.ensureWirelessDebugging(s)
            val why = AppAdb.connect(s)
            if (why != null) {
                adbNotReady = why
                MacroLog.e("force close failed: ADB not ready: $why", null)
                return false
            }
            try {
                adb(s, "am force-stop $pkg")
                ctx.wait(1.5)
                val left = adb(s, "pidof $pkg").trim()
                if (left.isEmpty()) MacroLog.i("the game is closed (am force-stop)")
                else MacroLog.e("force close failed: the game is still running (process $left) after am force-stop", null)
                return left.isEmpty()
            } catch (e: Exception) {
                if (attempt == 0) {
                    MacroLog.i("force close: the ADB connection was dead (${e.javaClass.simpleName}); connecting again")
                    AppAdb.reset()
                    continue
                }
                MacroLog.e("force close failed: ADB command failed", e)
                return false
            }
        }
        return false
    }

    /** One ADB shell command. A command that prints nothing may end its stream with "Stream closed": that is empty output, not a failure. */
    private fun adb(s: android.content.Context, command: String): String =
        try { AppAdb.shell(s, command) } catch (e: java.io.IOException) {
            if (e.message?.contains("Stream closed", ignoreCase = true) == true) "" else throw e
        }
}
