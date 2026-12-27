package macroforge

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager

/** The phone's state as macro_status reports it: what could soon cut the connector off. */
object PhoneState {
    fun line(c: Context): String {
        val battery = runCatching { c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val wifi = runCatching {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }.getOrNull()
        return format(if (level >= 0 && scale > 0) level * 100 / scale else null, plugged, wifi, ClaudeSettings.keepOn(c), ClaudeSettings.away(c))
    }

    fun format(battery: Int?, plugged: Boolean, wifi: Boolean?, keepOn: Boolean, away: Boolean): String =
        "battery ${battery?.let { "$it%" } ?: "unknown"}${if (plugged) " (charging)" else " (not charging)"}, " +
            "Wi-Fi ${when (wifi) { true -> "connected"; false -> "NOT connected"; null -> "unknown" }}, " +
            "stay on ${if (keepOn) "on" else "off"}, Away mode ${if (away) "on" else "off"}"
}

/** At most [MAX] automatic restores in [WINDOW_MS], so a crash loop ends. */
object AwayRestores {
    const val MAX = 3
    const val WINDOW_MS = 30 * 60_000L

    fun allowed(earlier: List<Long>, now: Long) = earlier.count { now - it < WINDOW_MS } < MAX
}
