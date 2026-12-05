package macroforge

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * System: everything about the app itself, in tabs like the Macros page: Setup (taps, screen
 * capture), Claude (the phone connector: relay address, tokens, on/off, and its safety rules),
 * Settings, Updates and the Log.
 */
class SystemPage(private val a: MainActivity) {
    private fun dp(v: Int) = a.dp(v)

    private lateinit var tapsStatus: TextView
    private lateinit var captureStatus: TextView
    private lateinit var recordingStatus: TextView
    private lateinit var tapsButton: TextView
    private lateinit var captureButton: TextView
    private lateinit var connectorStatus: TextView
    private lateinit var connectorButton: TextView
    private lateinit var updateInfo: TextView
    private lateinit var updateButton: TextView
    private lateinit var updateBar: android.widget.ProgressBar
    private lateinit var updateProgress: TextView
    private val progressListener: (Updater.Progress) -> Unit = { showProgress(it) }
    private lateinit var log: TextView
    private var available: Updater.Release? = null
    /** Dev builds only: the CI builds the phone can follow (main and open pull requests). */
    private lateinit var buildsCard: LinearLayout
    private lateinit var buildsList: LinearLayout
    private lateinit var buildsInfo: TextView
    private var buildsFetched = 0L
    private var buildsBusy = false
    private val logListener: (String) -> Unit = { text -> if (::log.isInitialized) log.text = text }
    private val connectorListener: () -> Unit = { a.runOnUiThread { refreshConnector() } }
    val view: View
    private val tabsRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(16), dp(12), dp(16), dp(4)) }
    /** Settings → Daily schedule: which macro (or routine) runs, picked from the installed ones. */
    private lateinit var scheduleMacro: android.widget.Spinner
    // the Global parameters card on the Settings tab (drawGlobals)
    private val globalsSection = Ui.section(a, "Global parameters")
    private val globalsCard = Ui.card(a)

    /** Each tab's content, by tab id. */
    private val tabs = LinkedHashMap<String, LinearLayout>()
    private val tabTitles = mapOf("setup" to "Setup", "claude" to "Claude", "settings" to "Settings", "updates" to "Updates", "log" to "Log")
    private var tab = a.getSharedPreferences("system_page", android.content.Context.MODE_PRIVATE).getString("tab", "setup") ?: "setup"
    private lateinit var scroll: ScrollView

    private fun tab(id: String) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }.also { tabs[id] = it }

    init {
        val column = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(32))
        }
        var into = tab("setup")

        // --- setup: taps and screen capture ------------------------------------------------
        into.addView(Ui.section(a, "Setup"))
        into.addView(Ui.card(a).apply {
            tapsStatus = Ui.text(a, "", 15f, bold = true)
            addView(tapsStatus)
            addView(Ui.text(a, "In Accessibility open ${GameProfile.current.appName} (Samsung: \"Installed apps\") and switch it on. " +
                "Greyed out (\"Restricted setting\")? App info → ⋮ → Allow restricted settings.", 12.5f, Ui.MUTED))
            tapsButton = Ui.button(a, "Turn on taps", primary = true) { a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            addView(tapsButton)
            addView(Ui.button(a, "App info") {
                a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
            })
            addView(Ui.divider(a))
            captureStatus = Ui.text(a, "", 15f, bold = true)
            addView(captureStatus)
            addView(Ui.text(a, "Lets the macros see the game. Allow it with \"Start now\", again after every update.", 12.5f, Ui.MUTED))
            captureButton = Ui.button(a, "Allow screen capture", primary = true) { a.requestCapture() }
            addView(captureButton)
            addView(Ui.button(a, "Turn off screen capture", color = Ui.MUTED) { a.startService(MacroService.intent(a, MacroService.ACTION_SHUTDOWN)) })
        })
        // recording a run (⏺): needs the app's own ADB paired with Wireless debugging (Recorder.kt)
        into.addView(Ui.section(a, "Recording"))
        into.addView(Ui.card(a).apply {
            recordingStatus = Ui.text(a, "", 13f)
            addView(recordingStatus)
            addView(Ui.text(a, "Record a run you play by hand (⏺ on the floating buttons, or Claude's start_recording) so it can be turned into a fixed macro. " +
                "The app reads your touches through Android's Wireless debugging, paired once.", 12.5f, Ui.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            addView(Ui.button(a, "Set up recording") { a.startActivity(Intent(a, AdbSetupActivity::class.java)) })
        })

        // --- Claude: the phone connector ---------------------------------------------------
        into = tab("claude")
        into.addView(Ui.section(a, "Claude phone connector"))
        into.addView(Ui.card(a).apply {
            addView(Ui.text(a,
                "Chat with Claude in the Claude app or claude.ai, on your own plan, and let it see and control the game through this app. No API key is needed. It reaches the phone through your relay, a small free Cloudflare Worker on your account.", 13f, Ui.MUTED))
            connectorStatus = Ui.text(a, "", 13f).apply { setPadding(0, dp(6), 0, 0) }
            addView(connectorStatus)
            connectorButton = Ui.button(a, "Turn on", primary = true) { toggleConnector() }
            addView(connectorButton)
            addView(switchRow("Stay on until I turn it off",
                "Off: the connector turns itself off after 30 minutes without use. On: it stays on (and reconnects by itself) until you press Turn off.",
                ClaudeSettings.keepOn(a)) { ClaudeSettings.setKeepOn(a, it); refreshConnector() }.apply { setPadding(0, dp(8), 0, 0) })
            addView(Ui.text(a, "Relay address", 15f, bold = true).apply { setPadding(0, dp(10), 0, 0) })
            addView(field("https://<relay>.<you>.workers.dev").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                setText(ClaudeSettings.relayUrl(a))
                onChange { ClaudeSettings.setRelayUrl(a, it) }
            })
            addView(Ui.text(a,
                "Setup, once: 1) Make tokens. 2) Deploy the relay and paste the two tokens into it (guide below). 3) Paste the relay address above. 4) In claude.ai → Settings → Connectors → Add custom connector, paste the connector address.", 12.5f, Ui.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            addView(Ui.button(a, "Make new tokens") { newTokens() })
            addView(Ui.button(a, "Copy phone token (for the relay)") { copy("phone token", ClaudeSettings.phoneToken(a)) })
            addView(Ui.button(a, "Copy connector token (for the relay)") { copy("connector token", ClaudeSettings.connectorToken(a)) })
            addView(Ui.button(a, "Copy connector address (for claude.ai)") { copyConnectorAddress() })
            addView(Ui.button(a, "Relay setup guide") { a.openUrl(ClaudeSettings.RELAY_GUIDE) })
            addView(Ui.text(a,
                "The connector address holds the secret token: keep it private. Making new tokens cuts off the old ones once the relay has the new pair. The connector turns itself off after 30 minutes without use (unless \"Stay on until I turn it off\" is on), and the floating ■ stops what Claude is doing.", 12f, Ui.MUTED).apply { setPadding(0, dp(6), 0, 0) })
        })

        into.addView(Ui.section(a, "What Claude may do"))
        into.addView(Ui.card(a).apply {
            addView(Ui.text(a,
                "• Claude can only tap inside ${GameProfile.current.name}.\n" +
                    "• It never buys anything: purchase screens are refused by the app, not just by Claude.\n" +
                    "• Taps on things that can't be undone (sell, discard, release, exchange…) or that mention premium currency (${GameProfile.current.claude.premiumExamples}) ask you first, here on the phone.\n" +
                    "• The connector is off until you turn it on, and turns itself off after 30 minutes without use unless you chose to keep it on. The floating ■ stops what Claude is doing.\n" +
                    "• Screenshots go through your relay to your Claude chat only while Claude uses the phone, and aren't saved on the phone.", 13f))
        })

        // --- settings ----------------------------------------------------------------------
        into = tab("settings")
        into.addView(Ui.section(a, "Settings"))
        into.addView(Ui.card(a).apply {
            addView(switchRow("Live log", "A line at the bottom right saying what the macro is doing, while it runs.",
                LiveLog.enabled(a)) { on -> LiveLog.setEnabled(a, on) })
            addView(Ui.divider(a))
            addView(switchRow("Outcome message", "When a macro ends (after its last loop, or a routine's last step), a card over the game says how it went: what it got, or where it got stuck and why.",
                RunSummary.enabled(a)) { on -> RunSummary.setEnabled(a, on) })
            addView(Ui.divider(a))
            addView(switchRow("Notifications", "When a macro ends or a scheduled run can't start, a notification says so, for when you aren't looking at the game. Claude's Allow/Deny questions always show.",
                Alerts.enabled(a)) { on -> Alerts.setEnabled(a, on) })
            addView(Ui.divider(a))
            val nextRun = Ui.text(a, "", 12.5f, Ui.MUTED)
            fun showNext() {
                nextRun.text = if (DailySchedule.enabled(a)) "Next run: ${DailySchedule.describeNext(a)} (your time)." else "Off."
            }
            addView(switchRow("Daily schedule",
                "Runs a macro every day a few minutes after the game's daily reset, with its own saved options. Screen capture must be on; if it's off, a notification says the run was skipped.",
                DailySchedule.enabled(a)) { on -> DailySchedule.setEnabled(a, on); showNext() })
            addView(Ui.text(a, "Macro to run", 13.5f, bold = true).apply { setPadding(0, dp(8), 0, 0) })
            scheduleMacro = android.widget.Spinner(a, android.widget.Spinner.MODE_DROPDOWN).apply {
                background = Ui.rounded(Ui.CARD_ALT, dp(12).toFloat())
                setPopupBackgroundDrawable(Ui.rounded(Ui.CARD_ALT, dp(12).toFloat()))
                setPadding(dp(4), dp(2), dp(4), dp(2))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
            }
            addView(scheduleMacro)
            drawScheduleChoices()
            addView(Ui.text(a, "Daily reset (UTC)", 13.5f, bold = true).apply { setPadding(0, dp(8), 0, 0) })
            val gameReset = GameProfile.clock(DailySchedule.gameResetMin())
            addView(Ui.text(a, "When the game's day starts, as HH:MM in UTC. Leave it empty for the game's own time ($gameReset).", 12.5f, Ui.MUTED))
            addView(field(gameReset).apply {
                if (DailySchedule.resetIsCustom(a)) setText(GameProfile.clock(DailySchedule.resetMin(a)))
                onChange { v ->
                    if (v.isBlank()) { DailySchedule.setResetMin(a, null); showNext() }
                    else GameProfile.parseClock(v)?.let { DailySchedule.setResetMin(a, it); showNext() }
                }
            })
            addView(Ui.text(a, "Minutes after the reset", 13.5f, bold = true).apply { setPadding(0, dp(8), 0, 0) })
            addView(field(DailySchedule.DEFAULT_DELAY_MIN.toString()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(DailySchedule.delayMin(a).toString())
                onChange { v -> v.trim().toIntOrNull()?.let { DailySchedule.setDelayMin(a, it); showNext() } }
            })
            showNext()
            addView(nextRun.apply { setPadding(0, dp(6), 0, 0) })
            addView(Ui.divider(a))
            addView(Ui.text(a, "Floating buttons", 15f, bold = true))
            addView(Ui.text(a, "While screen capture is on: the selected macro (tap it to pick another), ▶ start, ❚❚ pause, ■ stop, ↻ restart. Drag the round AM badge on top to move them, tap it to fold them.", 12.5f, Ui.MUTED))
        })
        // the options many macros share (game.yaml globals:), drawn by drawGlobals
        into.addView(globalsSection)
        into.addView(globalsCard)
        drawGlobals()

        // --- updates -----------------------------------------------------------------------
        into = tab("updates")
        into.addView(Ui.section(a, "App updates"))
        into.addView(Ui.card(a).apply {
            updateInfo = Ui.text(a, "", 13f, Ui.MUTED)
            addView(updateInfo)
            // download / install progress (also in a notification and on the live log)
            updateBar = android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Ui.LINE)
                visibility = View.GONE
            }
            addView(updateBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(10) })
            updateProgress = Ui.text(a, "", 12.5f, Ui.TEXT).apply { visibility = View.GONE }
            addView(updateProgress)
            updateButton = Ui.button(a, "Check for updates") { onUpdateButton() }
            addView(updateButton)
        })

        // dev builds: pick main or a branch with an open pull request; the phone then follows it
        into.addView(Ui.card(a).apply {
            buildsCard = this
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(Ui.text(a, "Build to follow", 15f, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(Ui.text(a, "Refresh", 13f, Ui.ACCENT, bold = true).apply {
                    setPadding(dp(12), dp(4), 0, dp(4))
                    isClickable = true
                    setOnClickListener { loadBuilds(force = true) }
                })
            })
            buildsInfo = Ui.text(a, "Pick main or a test build of an open pull request. The app installs it (or only " +
                "loads its logic when that is all that changed) and from then on follows that branch: its newer builds " +
                "and its macros. Pick main again when the test is over.", 12.5f, Ui.MUTED).apply { setPadding(0, dp(4), 0, dp(4)) }
            addView(buildsInfo)
            buildsList = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            addView(buildsList)
            visibility = if (BuildConfig.VERSION_NAME.contains("-dev")) View.VISIBLE else View.GONE
        })

        into.addView(Ui.text(a, "Macros update by themselves, without an app update: Macros → Macro library.", 12.5f, Ui.MUTED).apply { setPadding(dp(6), dp(2), dp(6), 0) })

        // --- log -----------------------------------------------------------------------------
        into = tab("log")
        into.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.section(a, "Log"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.text(a, "Copy", 13f, Ui.ACCENT, bold = true).apply {
                setPadding(dp(12), dp(18), dp(6), dp(8))
                isClickable = true
                setOnClickListener { copy("log", MacroLog.text(), sensitive = false) }
            })
        })
        into.addView(Ui.card(a, Color.parseColor("#070A12")).apply {
            log = TextView(a).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setTextColor(Color.parseColor("#BAC6DC"))
                setTextIsSelectable(true)
            }
            addView(log)
        })

        for (t in tabs.values) column.addView(t)
        if (tab !in tabs) tab = "setup"
        drawTabs()
        scroll = ScrollView(a).apply {
            setBackgroundColor(Ui.BG)
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(tabsRow) })
                addView(column)
            })
        }
        view = scroll
    }

    /**
     * Global parameters ([Globals]): one row per global the game declares, saved as soon as it
     * changes. Every macro option set to "global" (the default of the ones that follow a global)
     * takes this value; a macro set to its own value keeps it.
     */
    private fun drawGlobals() {
        val defs = Globals.defs(a)
        globalsSection.visibility = if (defs.isEmpty()) View.GONE else View.VISIBLE
        globalsCard.visibility = globalsSection.visibility
        globalsCard.removeAllViews()
        if (defs.isEmpty()) return
        globalsCard.addView(Ui.text(a, "Options many macros share, set once here. Each macro's option starts as \"Global\" and follows this value; set it on the macro itself (Macros page) to give that macro its own.", 12.5f, Ui.MUTED)
            .apply { setPadding(0, 0, 0, dp(4)) })
        val saved = Globals.saved(a)
        val overrides = runCatching { Globals.overrides(a) }.getOrDefault(emptyList())
        fun drawOne(key: String, p: Param) {
            globalsCard.addView(Ui.divider(a))
            val value = saved[key] ?: p.default
            if (p.isBool) {
                globalsCard.addView(switchRow(Ui.title(key), p.help, FlowScenario.typed(value) == true) { on -> Globals.set(a, key, on.toString()) })
                return
            }
            globalsCard.addView(Ui.text(a, Ui.title(key), 15f, bold = true))
            if (p.help.isNotBlank()) globalsCard.addView(Ui.text(a, p.help, 12.5f, Ui.MUTED))
            if (p.choices.isEmpty()) {
                globalsCard.addView(field(p.default).apply {
                    setText(value)
                    if (p.isNumber) inputType = InputType.TYPE_CLASS_NUMBER
                    onChange { Globals.set(a, key, it) }
                })
                return
            }
            // choices as a row of pills: tap one to pick it
            var cur = value
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
            val pills = ArrayList<TextView>()
            fun paint() = pills.forEach { t ->
                val sel = t.tag == cur
                t.setTextColor(if (sel) Ui.ON_ACCENT else Ui.TEXT)
                t.background = if (sel) Ui.pressableBezel(a, 16) else Ui.pressable(a, Ui.CARD_ALT, 16)
            }
            for (o in if (value in p.choices) p.choices else p.choices + value) {
                val t = Ui.text(a, o, 14f).apply {
                    tag = o
                    Ui.centered(this)
                    minWidth = dp(44)
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
                    setOnClickListener { cur = o; paint(); Globals.set(a, key, o) }
                }
                pills += t; row.addView(t)
            }
            paint()
            globalsCard.addView(android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }
        for ((key, p) in defs) {
            drawOne(key, p)
            resetLine(key, Ui.title(key), overrides.filter { it.global == key })
        }
        resetLine(null, "every global", overrides)
    }

    /**
     * "N macros use their own <what> · Reset all to Global" (nothing when none do). It asks first,
     * listing the macros and their values, then puts every such option on "global" ([Globals.resetAll]).
     */
    private fun resetLine(key: String?, what: String, list: List<Globals.Override>) {
        if (list.isEmpty()) return
        val macros = list.map { it.macro }.toSet().size
        val label = if (key == null) "Reset every macro to Global" else "Reset all to Global"
        globalsCard.addView(Ui.text(a, "$macros macro${if (macros == 1) "" else "s"} use their own ${if (key == null) "values" else what.lowercase()}", 12.5f, Ui.MUTED).apply { setPadding(0, dp(8), 0, 0) })
        globalsCard.addView(Ui.button(a, label) {
            val body = list.groupBy { it.macro }.entries.joinToString("\n") { (m, l) ->
                "$m: " + l.joinToString(", ") { (if (key == null) "${it.option} " else "") + it.value }
            }
            android.app.AlertDialog.Builder(a).setTitle(label).setMessage("These macros would follow the Global parameters again. This can't be undone.\n\n$body")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ -> Globals.resetAll(a, key); drawGlobals() }
                .show()
        })
    }

    /** Show the tab [id] (setup, claude, settings, updates, log). */
    fun showTab(id: String) {
        if (id !in tabs) return
        tab = id
        a.getSharedPreferences("system_page", android.content.Context.MODE_PRIVATE).edit().putString("tab", id).apply()
        if (id == "updates") loadBuilds(force = false)
        drawTabs()
        scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun drawTabs() {
        for ((id, box) in tabs) box.visibility = if (id == tab) View.VISIBLE else View.GONE
        tabsRow.removeAllViews()
        for ((id, title) in tabTitles) {
            val sel = id == tab
            tabsRow.addView(Ui.text(a, title, 14f, if (sel) Ui.ON_ACCENT else Ui.TEXT, bold = true).apply {
                Ui.centered(this)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = if (sel) Ui.pressableBezel(a, 18) else Ui.pressable(a, Ui.CARD_ALT, 18)
                isClickable = true
                setOnClickListener { showTab(id) }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
            })
        }
    }

    fun onResume() {
        MacroLog.listen(logListener)
        PhoneConnector.listeners += connectorListener
        log.text = MacroLog.text()
        refreshConnector()
        drawGlobals() // a new macro pack may bring other globals
        drawScheduleChoices() // ... and other macros to schedule
        checkForUpdates(automatic = true)
        if (tab == "updates") loadBuilds(force = false)
        Updater.progressListeners += progressListener
        Updater.progress?.let { showProgress(it) }
    }

    fun onPause() {
        MacroLog.unlisten(logListener)
        PhoneConnector.listeners -= connectorListener
        Updater.progressListeners -= progressListener
    }

    /** The bar under the update text: how far the download is, then a moving bar while Android installs. */
    private fun showProgress(p: Updater.Progress) {
        updateProgress.visibility = View.VISIBLE
        updateProgress.text = if (p.percent >= 0 && p.active) "${p.text} · ${p.percent}%" else p.text
        updateProgress.setTextColor(if (p.active) Ui.TEXT else Ui.MUTED)
        updateBar.visibility = if (p.active) View.VISIBLE else View.GONE
        updateBar.isIndeterminate = p.percent < 0
        if (p.percent >= 0) updateBar.progress = p.percent
        updateButton.isEnabled = !p.active
    }

    fun refreshSetup(taps: Boolean, capture: Boolean) {
        recordingStatus.text = AppAdb.status(a)
        tapsStatus.text = if (taps) "✓  Taps are on" else "Taps are off"
        tapsStatus.setTextColor(if (taps) Ui.GOOD else Ui.TEXT)
        tapsButton.visibility = if (taps) View.GONE else View.VISIBLE
        captureStatus.text = if (capture) "✓  Screen capture is on" else "Screen capture is off"
        captureStatus.setTextColor(if (capture) Ui.GOOD else Ui.TEXT)
        captureButton.visibility = if (capture) View.GONE else View.VISIBLE
    }

    // --- connector ---------------------------------------------------------------------------

    private fun refreshConnector() {
        connectorStatus.text = when (PhoneConnector.state) {
            PhoneConnector.State.ONLINE -> "● On: ${PhoneConnector.detail}"
            PhoneConnector.State.CONNECTING -> "◌ Connecting: ${PhoneConnector.detail}"
            PhoneConnector.State.OFF -> "Off" + PhoneConnector.detail.let { if (it.isEmpty() || it == "off") "." else ": $it" }
        }
        connectorButton.text = if (PhoneConnector.isOn) "Turn off" else "Turn on"
    }

    private fun toggleConnector() {
        if (PhoneConnector.isOn) { PhoneConnector.stopConnector(); return }
        when {
            ClaudeSettings.phoneToken(a) == null -> a.toast("Make tokens first.")
            ClaudeSettings.relayUrl(a).isEmpty() -> a.toast("Paste your relay address first.")
            MacroService.capture == null -> a.toast("Allow screen capture first (the Setup tab).")
            InputService.instance == null -> a.toast("Turn on taps first (the Setup tab).")
            else -> PhoneConnector.start(a)
        }
        refreshConnector()
    }

    private fun newTokens() {
        if (PhoneConnector.isOn) { a.toast("Turn the connector off first."); return }
        ClaudeSettings.newTokens(a)
        a.toast("New tokens made. Put both in the relay, then update the connector address in claude.ai.")
    }

    private fun copyConnectorAddress() {
        val url = ClaudeSettings.relayUrl(a)
        val token = ClaudeSettings.connectorToken(a)
        if (url.isEmpty() || token == null) { a.toast("Paste the relay address and make tokens first."); return }
        copy("connector address", "$url/mcp/$token")
    }

    private fun copy(what: String, text: String?, sensitive: Boolean = true) {
        if (text == null) { a.toast("Make tokens first."); return }
        val cm = a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText(what, text)
        if (sensitive && android.os.Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        }
        cm.setPrimaryClip(clip)
        a.toast("Copied the $what.")
    }

    // --- updates -----------------------------------------------------------------------------

    private fun checkForUpdates(automatic: Boolean) {
        if (BuildConfig.VERSION_NAME.contains("-dev")) {
            // test builds from CI: a release would always look newer and replace them
            // so it follows its own branch's CI builds instead (also by itself while the connector is idle)
            val branch = Updater.channel(a)
            updateInfo.text = "Development build (${BuildConfig.VERSION_NAME}) of $branch: it follows that branch's test builds, " +
                "not releases. It installs newer ones by itself while the connector is on and idle, or now with the button. " +
                "A build that only changed the macro logic loads without an install. Now running: ${Logic.describe()}."
            updateButton.text = "Install the newest build"
            return
        }
        val prefs = a.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)
        if (automatic && System.currentTimeMillis() - prefs.getLong("last_check", 0) < 6 * 3600_000L) {
            if (updateInfo.text.isNullOrEmpty()) updateInfo.text = "Version ${BuildConfig.VERSION_NAME}."
            return
        }
        prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
        updateInfo.text = "Checking GitHub for updates…"
        Thread {
            val result = runCatching { Updater.checkNewer() }
            a.runOnUiThread {
                result.onSuccess { r ->
                    available = r
                    updateInfo.text = if (r == null) "Up to date (${BuildConfig.VERSION_NAME})."
                    else "Version ${r.version} is available (you have ${BuildConfig.VERSION_NAME}).\n${r.notes.take(400)}"
                    updateButton.text = if (r == null) "Check for updates" else "Update to ${r.version}"
                }.onFailure { updateInfo.text = "Could not check for updates: ${it.message}" }
            }
        }.start()
    }

    private fun onUpdateButton() {
        if (BuildConfig.VERSION_NAME.contains("-dev")) return updateDevBuild()
        val r = available ?: return checkForUpdates(automatic = false)
        if (!Updater.canInstall(a)) {
            updateInfo.text = "Allow ${GameProfile.current.appName} to install apps (\"Install unknown apps\"), come back and tap Update again."
            Updater.openInstallPermission(a)
            return
        }
        if (Runner.isRunning) {
            updateInfo.text = "Stop the running macro first."
            return
        }
        updateButton.isEnabled = false
        updateInfo.text = "Downloading ${r.version}…"
        Thread {
            val result = runCatching { Updater.downloadAndInstall(a, r) }
            a.runOnUiThread {
                updateButton.isEnabled = Updater.progress?.active != true
                result.onSuccess { updateInfo.text = "Installing ${r.version}: confirm with Update if Android asks." }
                    .onFailure { updateInfo.text = "Update failed: ${it.message}" }
            }
        }.start()
    }

    /** A dev build: install the newest CI build of the branch it follows, if newer. */
    private fun updateDevBuild() {
        if (!Updater.canInstall(a)) {
            updateInfo.text = "Allow ${GameProfile.current.appName} to install apps (\"Install unknown apps\"), come back and tap the button again."
            Updater.openInstallPermission(a)
            return
        }
        if (Runner.isRunning) {
            updateInfo.text = "Stop the running macro first."
            return
        }
        val branch = Updater.channel(a)
        updateButton.isEnabled = false
        updateInfo.text = "Checking the newest build of $branch…"
        Thread {
            val result = runCatching { Updater.update(a, branch, userStarted = true) }
            a.runOnUiThread {
                updateButton.isEnabled = Updater.progress?.active != true
                result.onSuccess { updateInfo.text = it.replaceFirstChar { c -> c.uppercase() } + "." }
                    .onFailure { updateInfo.text = "Update failed: ${it.message}" }
            }
        }.start()
    }

    // --- dev builds: the picker ------------------------------------------------------------

    /** Fetch the builds to offer (at most every 2 minutes unless [force]: GitHub allows 60 calls an hour). */
    private fun loadBuilds(force: Boolean) {
        if (!BuildConfig.VERSION_NAME.contains("-dev") || buildsBusy) return
        if (!force && System.currentTimeMillis() - buildsFetched < 2 * 60_000L) return
        buildsBusy = true
        if (buildsList.childCount == 0) buildsList.addView(Ui.text(a, "Looking for builds…", 13f, Ui.MUTED))
        val followed = Updater.channel(a)
        Thread {
            val result = runCatching { DevBuilds.fetch(followed) }
            a.runOnUiThread {
                buildsBusy = false
                result.onSuccess { buildsFetched = System.currentTimeMillis(); showBuilds(it) }
                    .onFailure {
                        buildsList.removeAllViews()
                        buildsList.addView(Ui.text(a, "Could not list the builds: ${it.message}", 13f, Ui.MUTED))
                    }
            }
        }.start()
    }

    private var shownBuilds: List<DevBuilds.Build> = emptyList()

    private fun showBuilds(builds: List<DevBuilds.Build>) {
        shownBuilds = builds
        buildsList.removeAllViews()
        if (builds.isEmpty()) { buildsList.addView(Ui.text(a, "No builds published yet.", 13f, Ui.MUTED)); return }
        Logic.init(a)
        val followed = Updater.channel(a)
        for (b in builds) {
            val sel = b.branch == followed
            val effect = DevBuilds.effect(b, BuildConfig.SHELL_ID, Logic.current().commit, Logic.code())
            buildsList.addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = Ui.pressable(a, Ui.CARD_ALT, 14, if (sel) Ui.ACCENT else null)
                isClickable = true
                setOnClickListener { pickBuild(b) }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
                addView(Ui.text(a, (if (sel) "●  " else "○  ") + b.label, 14f, if (sel) Ui.ACCENT else Ui.TEXT, bold = true).apply { maxLines = 2 })
                val where = if (b.branch == "main" || b.pr == null) "" else "${b.branch} · "
                val status = if (sel && effect != DevBuilds.Effect.IN_USE) "followed · " + DevBuilds.describe(effect) else DevBuilds.describe(effect)
                addView(Ui.text(a, "$where${b.version} · ${b.published.take(16).replace('T', ' ')} UTC · $status", 12f, Ui.MUTED))
            })
        }
    }

    /** Follow [b]'s branch and bring its newest build in, like Claude's update_app tool. */
    private fun pickBuild(b: DevBuilds.Build) {
        if (Runner.isRunning) { updateInfo.text = "Stop the running macro first."; return }
        if (Updater.progress?.active == true) { a.toast("An update is already running."); return }
        Logic.init(a)
        val effect = DevBuilds.effect(b, BuildConfig.SHELL_ID, Logic.current().commit, Logic.code())
        val followed = Updater.channel(a)
        if (effect == DevBuilds.Effect.IN_USE && b.branch == followed) { a.toast("That build is already in use."); return }
        if (effect == DevBuilds.Effect.INSTALL && !Updater.canInstall(a)) {
            updateInfo.text = "Allow ${GameProfile.current.appName} to install apps (\"Install unknown apps\"), come back and pick the build again."
            Updater.openInstallPermission(a)
            return
        }
        if (effect == DevBuilds.Effect.OLDER || effect == DevBuilds.Effect.IN_USE) {
            // nothing to load or install now: follow the branch (its macros, and its next newer build)
            Updater.setChannel(a, b.branch)
            MacroLog.i("updates: now following ${b.branch}")
            updateInfo.text = if (effect == DevBuilds.Effect.IN_USE) "Following ${b.label} now. Its build is already the one running."
                else "Following ${b.label} now. Its newest build is an older app than this one, which Android can't install " +
                    "over it, so this app stays until the branch has a newer build. Its macros load now."
            afterPick()
            return
        }
        updateButton.isEnabled = false
        updateInfo.text = "Switching to ${b.label}…"
        Thread {
            val result = runCatching { Updater.update(a, b.branch, userStarted = true) }
            a.runOnUiThread {
                updateButton.isEnabled = Updater.progress?.active != true
                result.onSuccess { updateInfo.text = "Following ${b.label}. " + it.replaceFirstChar { c -> c.uppercase() } + "." }
                    .onFailure { updateInfo.text = "Switching to ${b.label} failed: ${it.message}" }
                afterPick()
            }
        }.start()
    }

    /** The followed branch changed: its macros, and the picker's marks. */
    private fun afterPick() {
        MacroLibrary.updateAsync(a, force = true)
        showBuilds(shownBuilds)
    }

    /**
     * Fill the Daily schedule's macro list: every installed macro (routines too), grouped as on
     * the Macros page. A saved name that isn't installed (yet) stays first, marked, so opening
     * the page never changes what runs.
     */
    private fun drawScheduleChoices() {
        if (!::scheduleMacro.isInitialized) return
        val saved = DailySchedule.macro(a)
        val groups = Groups.sort(runCatching { Scenarios.all(a) }.getOrDefault(emptyList()))
        // (name, label shown, group heading shown in the open list)
        val rows = ArrayList<Triple<String, String, String?>>()
        if (groups.none { (_, list) -> list.any { it.name == saved } }) rows += Triple(saved, "$saved (not installed)", null)
        for ((group, list) in groups) list.forEachIndexed { i, sc -> rows += Triple(sc.name, sc.name, if (i == 0) group.title else null) }
        scheduleMacro.onItemSelectedListener = null
        scheduleMacro.adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(i: Int) = rows[i].first
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, convert: View?, parent: android.view.ViewGroup?): View =
                Ui.text(a, rows[i].second, 14.5f).apply { setPadding(dp(8), dp(10), dp(8), dp(10)); isSingleLine = true }
            override fun getDropDownView(i: Int, convert: View?, parent: android.view.ViewGroup?): View = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                rows[i].third?.let { addView(Ui.text(a, it, 11.5f, Ui.MUTED, bold = true).apply { setPadding(0, dp(10), 0, 0) }) }
                addView(Ui.text(a, rows[i].second, 14.5f, if (rows[i].first == DailySchedule.macro(a)) Ui.ACCENT else Ui.TEXT)
                    .apply { setPadding(dp(8), dp(10), 0, dp(10)); isSingleLine = true })
            }
        }
        scheduleMacro.setSelection(rows.indexOfFirst { it.first == saved }.coerceAtLeast(0), false)
        scheduleMacro.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, i: Int, id: Long) {
                if (rows[i].first != DailySchedule.macro(a)) DailySchedule.setMacro(a, rows[i].first)
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
    }

    // --- views -------------------------------------------------------------------------------

    private fun switchRow(title: String, help: String, on: Boolean, changed: (Boolean) -> Unit): View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.text(a, title, 15f, bold = true))
            if (help.isNotBlank()) addView(Ui.text(a, help, 12.5f, Ui.MUTED))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(android.widget.Switch(a).apply {
            isChecked = on
            thumbTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.ACCENT, Ui.MUTED))
            trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.ACCENT_DIM, Ui.LINE))
            setOnCheckedChangeListener { _, v -> changed(v) }
        })
    }

    private fun field(hint: String) = EditText(a).apply {
        this.hint = hint
        setHintTextColor(Ui.MUTED)
        setTextColor(Ui.TEXT)
        setSingleLine()
        background = Ui.rounded(Ui.CARD_ALT, dp(12).toFloat())
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
    }

    private fun EditText.onChange(f: (String) -> Unit) = addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) { f(s?.toString().orEmpty()) }
    })
}
