package macroforge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Auto-update from GitHub Releases: the latest release's APK asset is compared
 * with the installed version and, if newer, downloaded and handed to Android's
 * PackageInstaller. Android asks the user to confirm (one tap); on Android 12+
 * an app updating itself may be installed without asking. All releases are signed
 * with the same key, so the update keeps the app's settings and permissions.
 */
object Updater {
    private val REPO get() = GameProfile.current.repo
    private val API get() = "https://api.github.com/repos/$REPO/releases/latest"

    /**
     * A build: [shell] and [logicUrl] only for CI dev builds, whose logic pack can be loaded instead
     * of installing the APK when the shell is the installed app's (see Logic.kt).
     */
    data class Release(val version: String, val apkUrl: String, val notes: String, val page: String,
                       val shell: String = "", val logicUrl: String? = null) {
        /** Only the logic changed: load its pack, no install (and no Play Protect prompt). */
        val logicOnly get() = logicUrl != null && shell == BuildConfig.SHELL_ID
    }

    // --- progress: shown as a bar on System → Updates, in a notification and on the live log ----

    /** Where an update is: [percent] 0-100, or -1 while the length is unknown; [active] false once it ended. */
    data class Progress(val text: String, val percent: Int, val active: Boolean)

    /** The update in progress (or the last one's result), null if none since the app started. */
    @Volatile var progress: Progress? = null
        private set
    /** Called on the main thread on every change. */
    val progressListeners = CopyOnWriteArrayList<(Progress) -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 7

    fun report(c: Context, text: String, percent: Int = -1, active: Boolean = true) {
        val p = Progress(text, percent.coerceIn(-1, 100), active)
        progress = p
        main.post { progressListeners.forEach { it(p) } }
        MacroLog.show(if (percent >= 0 && active) "$text $percent%" else text)
        runCatching { notify(c.applicationContext, p) }
    }

    private fun notify(c: Context, p: Progress) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(c, 7, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(c)
        b.setSmallIcon(if (p.active) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
            .setContentTitle("${GameProfile.current.appName} update")
            .setContentText(if (p.percent >= 0 && p.active) "${p.text} ${p.percent}%" else p.text)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(p.active)
            .setAutoCancel(!p.active)
        if (p.active) b.setProgress(100, p.percent.coerceAtLeast(0), p.percent < 0)
        nm.notify(NOTIFICATION_ID, b.build())
    }

    /** The app just (re)started: an update notification left by the replaced app is stale. */
    fun clearNotification(c: Context) {
        if (progress != null) return
        runCatching { (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID) }
    }

    /** The latest release if it is newer than this build, else null. Blocking: call off the main thread. */
    fun checkNewer(): Release? {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 10000
            readTimeout = 15000
        }
        try {
            if (conn.responseCode == 404) return null // no release published yet
            if (conn.responseCode != 200) throw IllegalStateException("GitHub answered ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val version = json.getString("tag_name").removePrefix("v")
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
            val release = Release(version, apk.getString("browser_download_url"), json.optString("body"), json.optString("html_url"))
            return if (isNewer(version, BuildConfig.VERSION_NAME)) release else null
        } finally {
            conn.disconnect()
        }
    }

    // --- dev builds: CI publishes every push's APK as a pre-release "dev-<branch>" -----------

    /** The branch whose CI builds this phone follows ("main" unless Claude picked another for a test). */
    fun channel(c: Context): String = c.getSharedPreferences("updates", Context.MODE_PRIVATE).getString("channel", BuildConfig.BRANCH.ifEmpty { "main" })!!
    fun setChannel(c: Context, branch: String) = c.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putString("channel", branch).apply()

    /** "claude/project-thread-x" -> "dev-claude-project-thread-x": the pre-release CI keeps for a branch. */
    fun devTag(branch: String) = "dev-" + branch.trim().replace(Regex("[^A-Za-z0-9._-]"), "-")

    /**
     * The newest CI build of [branch] if it is new to this phone, else null: a build with this app's
     * shell when its logic is another commit's than the logic in use, any other build when its
     * versionCode is above this app's and the loaded logic pack's. Blocking.
     */
    fun checkDev(branch: String): Release? {
        val conn = (URL("https://api.github.com/repos/$REPO/releases/tags/${devTag(branch)}").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 10000
            readTimeout = 15000
        }
        try {
            if (conn.responseCode == 404) throw IllegalStateException("no CI build published for branch '$branch' yet")
            if (conn.responseCode != 200) throw IllegalStateException("GitHub answered ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val body = json.optString("body")
            val code = Regex("""versionCode:\s*(\d+)""").find(body)?.groupValues?.get(1)?.toLongOrNull()
                ?: throw IllegalStateException("the build's notes carry no versionCode")
            val name = Regex("""versionName:\s*(\S+)""").find(body)?.groupValues?.get(1) ?: code.toString()
            val assets = json.getJSONArray("assets")
            val all = (0 until assets.length()).map { assets.getJSONObject(it) }
            val apk = all.firstOrNull { it.getString("name").endsWith(".apk") } ?: throw IllegalStateException("the build has no APK")
            val logic = all.firstOrNull { it.getString("name") == "logic.zip" }?.getString("browser_download_url")
            val shell = Regex("""shell:\s*(\S+)""").find(body)?.groupValues?.get(1) ?: ""
            val commit = Regex("""commit:\s*([0-9a-f]+)""").find(body)?.groupValues?.get(1) ?: ""
            val release = Release(name, apk.getString("browser_download_url"), body, json.optString("html_url"), shell, logic)
            // a logic pack is new when it is another commit's (also an older one: the phone switched branch);
            // an app build only when it is newer
            // (not a pack that already broke on this phone: Logic.packBroken)
            return if (release.logicOnly && commit.isNotEmpty()) release.takeIf { commit != Logic.current().commit && commit != Logic.rejected() }
            else if (code > Logic.code()) release else null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Until when (ms) the app may confirm its own update and its own screen-capture request on
     * the user's behalf (the accessibility service presses Update / Start now), and that after the
     * restart it should turn capture and the connector back on. Set only by [update].
     */
    fun resumeUntil(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE).getLong("resume_until", 0)

    /**
     * True only right after an unattended update really replaced the app: inside the window AND this
     * build is the one that was being installed. A failed or blocked install leaves nothing behind, so
     * turning taps on later never starts screen capture by itself (the user turns it on).
     */
    fun resumePending(c: Context): Boolean {
        val p = c.getSharedPreferences("updates", Context.MODE_PRIVATE)
        // dev builds only, or an Away mode restore the user switched on: a release build never updates itself
        if (BuildConfig.BRANCH.isEmpty() && !p.getBoolean("restore_away", false)) return false
        if (System.currentTimeMillis() >= p.getLong("resume_until", 0)) return false
        if (p.getString("installing_version", null) == BuildConfig.VERSION_NAME) return true
        clearResume(c)
        return false
    }
    fun clearResume(c: Context) {
        c.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .remove("resume_until").remove("auto_confirm_until").remove("capture_tries").remove("restore_asked")
            .remove("restore_away").apply()
        cancelRestoreNotice(c)
    }

    /** Is the restore under way an Away mode one (not an update's)? */
    fun awayRestore(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE).getBoolean("restore_away", false)

    /**
     * Away mode lost screen capture without the user turning it off: open the same window an update
     * opens, so the app asks for capture and the accessibility service answers. False when there is
     * nothing to restore, an update is under way, or it was tried too often (then a notification stays).
     */
    fun startAwayRestore(c: Context): Boolean {
        if (!ClaudeSettings.away(c) || !ClaudeSettings.captureWanted(c)) return false
        val p = c.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now < p.getLong("resume_until", 0)) return false
        val earlier = p.getString("away_restores", "")!!.split(",").mapNotNull { it.toLongOrNull() }
        if (!AwayRestores.allowed(earlier, now)) {
            MacroLog.i("Away mode: screen capture was lost too often, leaving it to the user")
            p.edit().putBoolean("restore_away", true).putBoolean("resume_connector", ClaudeSettings.connectorWanted(c)).apply()
            askUserToRestore(c)
            return false
        }
        p.edit()
            .putString("away_restores", (earlier.filter { now - it < AwayRestores.WINDOW_MS } + now).joinToString(","))
            .putLong("resume_until", now + RESUME_WINDOW_MS)
            .putLong("auto_confirm_until", now + RESUME_WINDOW_MS)
            .putString("installing_version", BuildConfig.VERSION_NAME)
            .putBoolean("resume_connector", ClaudeSettings.connectorWanted(c))
            .putBoolean("restore_away", true)
            .remove("capture_tries").remove("restore_asked")
            .apply()
        return true
    }

    /** How long after the install starts the new build may still bring capture back by itself. */
    const val RESUME_WINDOW_MS = 10 * 60_000L

    /** How many times the restarted app asks for screen capture by itself before it asks the user. */
    const val CAPTURE_TRIES = 3

    /** One more automatic screen-capture request after an update; false once [CAPTURE_TRIES] are used. */
    fun nextCaptureTry(c: Context): Boolean {
        val p = c.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val n = p.getInt("capture_tries", 0)
        if (n >= CAPTURE_TRIES) return false
        p.edit().putInt("capture_tries", n + 1).apply()
        return true
    }

    /**
     * The automatic tries after an update failed: stop pressing anything, and leave a notification the
     * user taps to allow screen capture themselves. Once they do, the connector comes back too
     * ([restoreAsked]).
     */
    fun askUserToRestore(c: Context) {
        c.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .remove("resume_until").remove("auto_confirm_until").remove("capture_tries")
            .putBoolean("restore_asked", true).apply()
        MacroLog.i("screen capture didn't come back by itself: tap the notification to allow it")
        restoreNotice(c, "Screen capture is off", "Tap to turn it back on (the connector comes back with it)")
    }

    /** The user was asked (notification) to allow capture after an update: the connector follows it. */
    fun restoreAsked(c: Context) = (BuildConfig.BRANCH.isNotEmpty() || awayRestore(c)) &&
        c.getSharedPreferences("updates", Context.MODE_PRIVATE).getBoolean("restore_asked", false)

    private const val RESTORE_NOTIFICATION_ID = 8

    /** A notification that opens the app and asks for screen capture (a tap the user makes, so the dialog is theirs). */
    fun restoreNotice(c: Context, title: String, text: String) = runCatching {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(c, RESTORE_NOTIFICATION_ID,
            Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_RESTORE_CAPTURE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(c)
        b.setSmallIcon(android.R.drawable.ic_menu_camera).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setAutoCancel(true)
        nm.notify(RESTORE_NOTIFICATION_ID, b.build())
    }

    fun cancelRestoreNotice(c: Context) {
        runCatching { (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(RESTORE_NOTIFICATION_ID) }
    }

    /**
     * The app was just replaced (MY_PACKAGE_REPLACED). After an unattended dev update, leave a
     * notification at once: the accessibility service normally brings capture back within seconds and
     * removes it, and if it can't (taps were turned off, the dialog was missed), one tap does it.
     */
    class Replaced : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED || !resumePending(context)) return
            MacroLog.i("updated to ${BuildConfig.VERSION_NAME}: bringing screen capture and the connector back")
            restoreNotice(context, "Updated to ${BuildConfig.VERSION_NAME}", "Turning screen capture back on… tap here if it doesn't come back")
        }
    }

    /**
     * Until when (ms) the accessibility service may press the installer's Update and Play Protect's
     * "Got it" by itself. Only for an update nobody is watching (Claude's update_app or the automatic
     * check), never for one the user started: then every dialog is the user's.
     */
    fun autoConfirmUntil(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE).getLong("auto_confirm_until", 0)

    /** Play Protect blocked [version]: stop pressing anything and don't retry it by itself (the user installs it). */
    fun blocked(c: Context, version: String?) {
        val e = c.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .remove("auto_confirm_until").remove("resume_until")
        if (version != null) e.putString("blocked_version", version)
        e.apply()
    }
    fun blockedVersion(c: Context): String? = c.getSharedPreferences("updates", Context.MODE_PRIVATE).getString("blocked_version", null)

    /**
     * Check [branch]'s CI build and, if newer, load its logic pack (when only the logic changed) or
     * install it with no taps. Blocking. A message for the log/Claude. Unless [userStarted], a logic
     * pack that doesn't load throws (no install instead), and Away mode installs nothing.
     */
    fun update(c: Context, branch: String, userStarted: Boolean = false): String {
        setChannel(c, branch)
        Logic.init(c)
        val r = checkDev(branch) ?: return "up to date: this is already the newest build of '$branch' (${BuildConfig.VERSION_NAME}, ${Logic.describe()})"
        if (r.logicOnly) {
            report(c, "Loading the logic of ${r.version}…", -1)
            try {
                val message = Logic.install(c, r.logicUrl!!)
                report(c, "Logic of ${r.version} loaded (no install needed)", active = false)
                return message
            } catch (e: Exception) {
                // unattended: never an install instead (it closes the app); the next check tries again
                if (!userStarted) {
                    report(c, "Logic of ${r.version} didn't load", active = false)
                    throw IllegalStateException("the logic pack didn't load (${e.message}); nothing was installed, it is tried again later")
                }
                // the user is there: install the whole app
                MacroLog.e("logic pack of ${r.version} failed (${e.message}): installing the app instead")
            }
        }
        if (!userStarted && ClaudeSettings.away(c)) return "Away mode is on: build ${r.version} needs an install, so nothing was installed"
        if (!canInstall(c)) {
            openInstallPermission(c)
            return "the phone doesn't let ${GameProfile.current.appName} install apps yet: the user must allow \"Install unknown apps\" for it once (the settings page is open on the phone)"
        }
        // the user started it: every dialog and screen capture afterwards is theirs to answer
        val until = if (userStarted) 0L else System.currentTimeMillis() + RESUME_WINDOW_MS
        c.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putLong("resume_until", until)
            .putLong("auto_confirm_until", until)
            .putString("installing_version", r.version)
            .putBoolean("resume_connector", PhoneConnector.isOn)
            .remove("capture_tries").remove("restore_asked").remove("restore_away")
            .apply()
        downloadAndInstall(c, r)
        return "installing ${r.version} (was ${BuildConfig.VERSION_NAME}): the app restarts, turns screen capture and the connector back on by itself and opens the game (about a minute)"
    }

    fun resumeConnector(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE).getBoolean("resume_connector", true)

    /** Semantic version compare; dev builds ("0.0.0-dev") are older than any release. */
    fun isNewer(candidate: String, installed: String): Boolean {
        fun parts(v: String) = Regex("""^(\d+)\.(\d+)\.(\d+)""").find(v)?.destructured
            ?.let { (a, b, c) -> listOf(a.toInt(), b.toInt(), c.toInt()) } ?: listOf(0, 0, 0)
        val a = parts(candidate)
        val b = parts(installed)
        for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    /** Android must allow this app to install packages ("Install unknown apps"). */
    fun canInstall(context: Context) =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Download [release]'s APK and start installing it. Blocking: call off the main thread. */
    fun downloadAndInstall(context: Context, release: Release) {
        try {
            downloadAndInstallOrThrow(context, release)
        } catch (e: Exception) {
            report(context, "Update to ${release.version} failed: ${e.message}", active = false)
            throw e
        }
    }

    private fun downloadAndInstallOrThrow(context: Context, release: Release) {
        MacroLog.i("downloading update ${release.version}…")
        report(context, "Downloading ${release.version}…", 0)
        val file = File(context.cacheDir, "update.apk")
        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 60000
        }
        try {
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else -1
                        // every 2% is plenty (each step also updates the notification)
                        if (pct < 0 && shown < 0 || pct >= shown + 2) {
                            shown = pct.coerceAtLeast(0)
                            val mb = "%.1f".format(done / 1_000_000.0) + (if (total > 0) " of %.1f MB".format(total / 1_000_000.0) else " MB")
                            report(context, "Downloading ${release.version} ($mb)", pct)
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        MacroLog.i("installing update ${release.version} (${file.length() / 1_000_000} MB)")
        report(context, "Installing ${release.version}…", -1)
        // the window counts from here, not from the download's start (a slow download used it up)
        val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        if (prefs.getLong("resume_until", 0) > System.currentTimeMillis()) {
            val until = System.currentTimeMillis() + RESUME_WINDOW_MS
            prefs.edit().putLong("resume_until", until).putLong("auto_confirm_until", until).apply()
        }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("update.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val callback = PendingIntent.getBroadcast(context, id, Intent(context, InstallResult::class.java), flags)
            session.commit(callback.intentSender)
        }
        report(context, "Installing ${release.version}: the app restarts by itself when it's done", -1)
    }

    /** Install progress: shows Android's confirmation when needed, logs the result. */
    class InstallResult : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
                    report(context, "Installing: confirm with Update if Android asks", -1)
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    MacroLog.i("update installed")
                    report(context, "Update installed", active = false)
                }
                else -> {
                    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    // a late failure for the build that is already running (a second install of the
                    // same version, seen right after a successful one): the update worked, so it must
                    // not cancel bringing capture and the connector back, nor mark the build blocked
                    val installing = context.getSharedPreferences("updates", Context.MODE_PRIVATE).getString("installing_version", null)
                    if (installing != null && installing == BuildConfig.VERSION_NAME) {
                        MacroLog.i("ignored a late install result for $installing ($status: $message): it is already installed")
                        return
                    }
                    MacroLog.e("update failed ($status): $message")
                    report(context, "Update failed: ${message ?: "status $status"}", active = false)
                    // whatever went wrong, the app was not replaced: nothing may be pressed or resumed later
                    clearResume(context)
                    // Play Protect said no: the automatic check must not loop on it (each try pops the
                    // dialog again and closes it); the user installs this one with "Install anyway"
                    if (message?.contains("VERIFICATION", ignoreCase = true) == true || status == PackageInstaller.STATUS_FAILURE_BLOCKED) {
                        val v = context.getSharedPreferences("updates", Context.MODE_PRIVATE).getString("installing_version", null)
                        blocked(context, v)
                        MacroLog.i("Play Protect blocked $v: no more automatic tries; install it from System → Updates and choose Install anyway")
                    }
                }
            }
        }
    }
}
