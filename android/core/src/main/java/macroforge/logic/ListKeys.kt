package macroforge.logic

import macroforge.AppAdb
import macroforge.InputService
import macroforge.MacroLog

/**
 * The step `press_key`: a key that scrolls a list, sent over the app's own ADB link ([AppAdb]).
 * Only these keys exist: none of them can confirm or choose anything on screen.
 */
object ListKeys {
    val COMMANDS = mapOf(
        "page_up" to "input keyevent KEYCODE_PAGE_UP",
        "page_down" to "input keyevent KEYCODE_PAGE_DOWN",
        "wheel_up" to "input mouse scroll --axis VSCROLL,1",
        "wheel_down" to "input mouse scroll --axis VSCROLL,-1",
    )

    /** True when the key was sent; false, with the reason in the log, when it could not be. */
    fun press(key: String): Boolean {
        val command = COMMANDS[key] ?: throw IllegalArgumentException("press_key: '$key' is not one of ${COMMANDS.keys.joinToString()}")
        val s = InputService.instance ?: throw IllegalStateException("taps are off: turn the accessibility service on")
        AppAdb.notReady?.let { MacroLog.i("press_key: ADB not ready earlier in this run ($it)"); return false }
        if (!AppAdb.paired(s)) { MacroLog.i("press_key: the app isn't paired with Wireless debugging yet"); return false }
        // a connection left over from earlier use can be dead: one fresh try
        for (attempt in 0..1) {
            val why = AppAdb.connect(s)
            if (why != null) { AppAdb.notReady = why; MacroLog.i("press_key: ADB not ready: $why"); return false }
            try {
                // the command prints nothing when it works; anything else is its complaint
                val said = AppAdb.shell(s, "$command 2>&1").trim()
                if (said.isNotEmpty()) MacroLog.i("press_key: $key was refused: ${said.take(200)}")
                return said.isEmpty()
            } catch (e: java.io.IOException) {
                if (attempt == 1) MacroLog.i("press_key: ADB command failed: ${e.message}")
                AppAdb.reset()
            }
        }
        return false
    }
}
