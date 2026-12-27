package macroforge

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The app: a top bar with ≡, a sidebar (drawer) and three pages:
 *  - Home: what the app is, how to use it, quick links (HomePage)
 *  - Macros: the macros in tabs by group (downloaded from the GitHub project), the ones you use,
 *    what each does, its options and "Select this macro"; the floating buttons run it (MacrosPage)
 *  - Statistics: every macro run (totals, graphs, each run), all macros or one; can be cleared (StatsPage)
 *  - System: taps / screen capture, the Claude phone connector, settings, updates and the log (SystemPage)
 *
 * Can also be driven from adb for testing:
 *   am start -n macroforge/.MainActivity --es run grind-battles --es params "battles=3,mode=skill"
 *   am start -n macroforge/.MainActivity --es page system
 *   am start -n macroforge/.MainActivity --es page stats --es macro sea-of-ice
 */
class MainActivity : Activity() {

    enum class Page(val id: String, val title: String, val iconRes: Int) {
        HOME("home", "Home", R.drawable.ic_home),
        MACROS("macros", "Macros", R.drawable.ic_macros),
        STATS("stats", "Statistics", R.drawable.ic_chart),
        SYSTEM("system", "System", R.drawable.ic_sliders),
    }

    internal lateinit var home: HomePage
    internal lateinit var macros: MacrosPage
    internal lateinit var system: SystemPage
    internal lateinit var stats: StatsPage
    private lateinit var pages: Map<Page, View>
    var page = Page.HOME
        private set

    private lateinit var pageTitle: TextView
    private lateinit var drawer: View
    private lateinit var scrim: View
    private var drawerOpen = false
    private val navRows = HashMap<Page, LinearLayout>()
    /** Every "taps / capture / running" chip trio on screen (Home and the sidebar). */
    private val chipSets = ArrayList<Triple<TextView, TextView, TextView>>()
    private val runListener: () -> Unit = { runOnUiThread { refreshStatus() } }

    internal fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Logic.init(this)
        Globals.init(this)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        home = HomePage(this)
        macros = MacrosPage(this)
        system = SystemPage(this)
        stats = StatsPage(this)
        pages = mapOf(Page.HOME to home.view, Page.MACROS to macros.view, Page.STATS to stats.view, Page.SYSTEM to system.view)

        // --- top bar: ≡ and the page's name --------------------------------------------
        pageTitle = Ui.text(this, "", 20f, bold = true)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(6), dp(6), dp(16), dp(6))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_menu)
                contentDescription = "Menu"
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = Ui.pressable(this@MainActivity, Ui.BG, 24)
                isClickable = true
                setOnClickListener { if (drawerOpen) closeDrawer() else openDrawer() }
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(6) }
            })
            addView(pageTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.text(this@MainActivity, BuildConfig.VERSION_NAME, 11f, Ui.MUTED))
        }

        val content = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        for (v in pages.values) content.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(topBar)
            addView(View(this@MainActivity).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
            addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        // --- the sidebar, over the page --------------------------------------------------
        scrim = View(this).apply {
            setBackgroundColor(android.graphics.Color.parseColor("#B3050810"))
            alpha = 0f
            visibility = View.GONE
            isClickable = true
            setOnClickListener { closeDrawer() }
        }
        val width = minOf(dp(300), (resources.displayMetrics.widthPixels * 0.82).toInt())
        drawer = buildDrawer().apply { translationX = -width.toFloat(); visibility = View.INVISIBLE }

        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Ui.BG)
            addView(main, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(drawer, FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))
        })

        val start = savedInstanceState?.getString(STATE_PAGE) ?: intent?.getStringExtra(EXTRA_PAGE)
        show(Page.values().firstOrNull { it.id == start } ?: Page.HOME)
        if (page == Page.STATS) intent?.getStringExtra(EXTRA_MACRO)?.let { stats.open(it) }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        Updater.clearNotification(this)
        handleAdbIntent(intent)
    }

    /**
     * The sidebar. Its content scrolls, so every page stays reachable on short screens; in
     * landscape the header is compacted (no subtitle, tighter spacing) so all items fit at once.
     */
    private fun buildDrawer(): View = ScrollView(this).apply {
        setBackgroundColor(Ui.CARD)
        isClickable = true // taps on the sidebar don't fall through to the page
        isFillViewport = true // the version line still sits at the bottom when there is room
        isVerticalScrollBarEnabled = false
        addView(buildDrawerContent(), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun buildDrawerContent(): LinearLayout = LinearLayout(this).apply {
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(if (land) 12 else 24), dp(12), dp(if (land) 10 else 16))
        addView(Ui.brand(this@MainActivity, if (land) 18f else 21f, if (land) 30 else 38).apply { setPadding(dp(4), 0, 0, if (land) dp(6) else dp(2)) })
        if (!land) addView(Ui.text(this@MainActivity, GameProfile.current.tagline, 12.5f, Ui.MUTED).apply { setPadding(dp(8), dp(2), 0, dp(10)) })
        addView(statusChips().apply { setPadding(dp(8), 0, 0, dp(if (land) 8 else 14)) })
        addView(View(this@MainActivity).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { bottomMargin = dp(if (land) 6 else 10) })
        for (p in Page.values()) {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(if (land) 8 else 12), dp(14), dp(if (land) 8 else 12))
                isClickable = true
                addView(Ui.icon(this@MainActivity, p.iconRes, 22).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(16) })
                addView(Ui.text(this@MainActivity, p.title, 16f, bold = true))
                setOnClickListener { show(p); closeDrawer() }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
            }
            navRows[p] = row
            addView(row)
        }
        addView(View(this@MainActivity), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(Ui.text(this@MainActivity, "Version ${BuildConfig.VERSION_NAME}", 12f, Ui.MUTED).apply { setPadding(dp(8), 0, 0, 0) })
    }

    /** Switch to page [p]. */
    fun show(p: Page) {
        page = p
        for ((k, v) in pages) v.visibility = if (k == p) View.VISIBLE else View.GONE
        pageTitle.text = p.title
        if (p == Page.STATS) stats.refresh()
        for ((k, row) in navRows) {
            val sel = k == p
            row.background = if (sel) Ui.rounded(Ui.ACCENT_DIM, dp(14).toFloat()) else Ui.pressable(this, Ui.CARD, 14)
            ((row.getChildAt(0) as ImageView)).imageTintList = android.content.res.ColorStateList.valueOf(if (sel) Ui.ACCENT else Ui.MUTED)
            (row.getChildAt(1) as TextView).setTextColor(if (sel) Ui.ACCENT else Ui.TEXT)
        }
    }

    private fun openDrawer() {
        drawerOpen = true
        drawer.visibility = View.VISIBLE
        scrim.visibility = View.VISIBLE
        drawer.animate().translationX(0f).setDuration(200).start()
        scrim.animate().alpha(1f).setDuration(200).start()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        drawer.animate().translationX(-drawer.width.toFloat()).setDuration(180).withEndAction { if (!drawerOpen) drawer.visibility = View.INVISIBLE }.start()
        scrim.animate().alpha(0f).setDuration(180).withEndAction { if (!drawerOpen) scrim.visibility = View.GONE }.start()
    }

    @Deprecated("Back: close the sidebar, then the open macro, then Home, then leave")
    override fun onBackPressed() {
        when {
            drawerOpen -> closeDrawer()
            page == Page.MACROS && macros.back() -> {}
            page == Page.STATS && stats.back() -> {}
            page != Page.HOME -> show(Page.HOME)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PAGE, page.id)
    }

    // --- status chips: taps, capture, running ---------------------------------------------

    /** A row of three status chips, kept up to date by [refreshStatus]. */
    internal fun statusChips(): View {
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val set = Triple(Ui.chip(this), Ui.chip(this), Ui.chip(this))
        chips.addView(set.first); chips.addView(set.second); chips.addView(set.third)
        chipSets += set
        return android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
    }

    internal fun refreshStatus() {
        val taps = InputService.instance != null
        val cap = MacroService.capture != null
        for ((tapsChip, captureChip, runChip) in chipSets) {
            Ui.setChip(tapsChip, if (taps) "Taps on" else "Taps off", if (taps) Ui.GOOD else Ui.BAD)
            Ui.setChip(captureChip, if (cap) "Capture on" else "Capture off", if (cap) Ui.GOOD else Ui.BAD)
            Ui.setChip(runChip, when {
                Runner.isPaused -> "Paused: ${Runner.current}"
                Runner.isRunning -> "Running: ${Runner.current}"
                else -> "Idle"
            }, when { Runner.isPaused -> Ui.WARN; Runner.isRunning -> Ui.ACCENT; else -> Ui.MUTED })
        }
        home.refresh(taps, cap)
        system.refreshSetup(taps, cap)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_PAGE)?.let { id -> Page.values().firstOrNull { it.id == id }?.let { show(it) } }
        intent.getStringExtra(EXTRA_MACRO)?.let { if (page == Page.STATS) stats.open(it) }
        handleAdbIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        Runner.listeners += runListener
        system.onResume()
        macros.onResume()
        stats.onResume()
        refreshStatus()
    }

    override fun onPause() {
        inFront = false
        Runner.listeners -= runListener
        system.onPause()
        macros.onPause()
        stats.onPause()
        super.onPause()
    }

    // --- screen capture, run (adb) -----------------------------------------------------

    internal fun requestCapture() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // Android 14+: the whole screen only (macros read the whole screen), so the question has no
        // "a single app" choice and its one button starts the capture
        val ask = if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
            else mpm.createScreenCaptureIntent()
        @Suppress("DEPRECATION")
        startActivityForResult(ask, REQUEST_CAPTURE)
    }

    /**
     * After an unattended dev update: turn the screen on (Android closes the capture question when
     * the screen goes off, which is what left capture off overnight) and keep it on, then ask for
     * screen capture; the accessibility service presses the question's start button
     * ([InputService.confirmCaptureSoon]).
     */
    private fun resumeCapture() {
        if (!Updater.resumePending(this) || !Updater.nextCaptureTry(this)) {
            if (Updater.resumePending(this)) Updater.askUserToRestore(this)
            return
        }
        MacroLog.i("turning screen capture back on (${BuildConfig.VERSION_NAME})")
        Thread {
            ScreenWake.init(this)
            ScreenWake.hold("resume", 3 * 60_000L)
            ScreenWake.wakeNow()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                requestCapture()
                InputService.instance?.confirmCaptureSoon()
            }
        }.start()
    }

    @Deprecated("startActivityForResult is enough here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            MacroLog.i("screen capture was not allowed")
            // after an unattended update: ask again (a few times), then leave it to the user
            if (Updater.resumePending(this)) pageTitle.postDelayed({ resumeCapture() }, 3000)
            return
        }
        val svc = MacroService.intent(this, MacroService.ACTION_START_CAPTURE)
            .putExtra(MacroService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(MacroService.EXTRA_RESULT_DATA, data)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
        pageTitle.postDelayed({ refreshStatus() }, 800)
        if (Updater.resumePending(this) || Updater.restoreAsked(this)) pageTitle.postDelayed({ resumeAfterUpdate() }, 2000)
    }

    /**
     * After a self-update: the connector back on (if it was), the game in front. After an Away mode
     * restore the game isn't opened, the app just steps back.
     */
    private fun resumeAfterUpdate() {
        if (MacroService.capture == null) { pageTitle.postDelayed({ resumeAfterUpdate() }, 1000); return }
        val connector = Updater.resumeConnector(this)
        val away = Updater.awayRestore(this)
        Updater.clearResume(this)
        ScreenWake.release("resume")
        if (connector) PhoneConnector.start(applicationContext)
        MacroLog.i("back after ${if (away) "Away mode restore" else "the update"} (${BuildConfig.VERSION_NAME}): " +
            "capture on${if (connector) ", connector on" else ""}")
        if (away) moveTaskToBack(true) else InputService.instance?.launchApp(ClaudeSafety.GAME)
    }

    /** Start a macro now: only for adb testing (users start macros from the floating buttons). */
    internal fun run(name: String, params: Map<String, String>) {
        if (MacroService.capture == null) { MacroLog.i("allow screen capture first (System → Setup)"); toast("Allow screen capture first: System → Setup."); return }
        if (InputService.instance == null) { MacroLog.i("turn on taps first (System → Setup)"); toast("Turn on taps first: System → Setup."); return }
        startService(LastRun.intent(this, name, params))
        // get out of the way so the game is in front
        moveTaskToBack(true)
    }

    internal fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    internal fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            .onFailure { toast("No browser to open $url") }
    }

    private fun handleAdbIntent(intent: Intent?) {
        // back from an update Claude started: allow screen capture again (the accessibility
        // service presses "Start now"), then the connector and the game come back on
        if (intent?.getBooleanExtra(EXTRA_RESUME, false) == true) {
            intent.removeExtra(EXTRA_RESUME)
            if (!Updater.resumePending(this)) return
            if (MacroService.capture == null) resumeCapture() else resumeAfterUpdate()
            return
        }
        // the user tapped "Screen capture is off after the update": the question is theirs to answer
        if (intent?.getBooleanExtra(EXTRA_RESTORE_CAPTURE, false) == true) {
            intent.removeExtra(EXTRA_RESTORE_CAPTURE)
            Updater.cancelRestoreNotice(this)
            if (MacroService.capture == null) requestCapture() else if (Updater.restoreAsked(this)) resumeAfterUpdate()
            return
        }
        val name = intent?.getStringExtra("run") ?: return
        val params = intent.getStringExtra("params").orEmpty().split(",").mapNotNull {
            val kv = it.split("=", limit = 2)
            if (kv.size == 2) kv[0].trim() to kv[1].trim() else null
        }.toMap()
        intent.removeExtra("run")
        run(name, params)
    }

    companion object {
        private const val REQUEST_CAPTURE = 1
        const val EXTRA_RESUME = "resume_after_update"
        /** From the notification left when capture didn't come back after an update: ask for it now. */
        const val EXTRA_RESTORE_CAPTURE = "restore_capture"
        /** Open on this page: home, macros, stats or system. */
        const val EXTRA_PAGE = "page"
        /** With page stats: open this macro's statistics. */
        const val EXTRA_MACRO = "macro"
        private const val STATE_PAGE = "page"
        val REPO: String get() = GameProfile.current.repoUrl
        /** This app's screen is the one in front (resumed): the floating ⇄ then goes back to the game. */
        @Volatile
        var inFront = false
            private set
    }
}
