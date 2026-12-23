package macroforge

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Macros: a search box, tabs ("In use", then one per group), the tab's macros with a switch to
 * choose the ones you use, and the macro library (downloaded from the GitHub project). Tapping a
 * macro opens it: what it does (as a diagram), its options and "Select this macro". Macros are
 * started, paused and stopped from the floating buttons over the game, not from here.
 */
class MacrosPage(private val a: MainActivity) {
    private fun dp(v: Int) = a.dp(v)

    private var macros: List<Scenario> = emptyList()
    /** The tab shown: [IN_USE] or a group's id. */
    private var tab: String = a.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString("tab", IN_USE) ?: IN_USE
    private var query = ""

    private val search: EditText
    private val tabsRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(16), dp(6), dp(16), dp(4)) }
    private val tabsScroll = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(tabsRow) }
    private val listBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val listScreen: LinearLayout
    private val detailScreen: LinearLayout
    private val scroll: ScrollView
    private val libraryInfo = Ui.text(a, "", 13f, Ui.MUTED)
    private val libraryButton: TextView

    // the open macro, and the ones opened before it (a macro's diagram opens the macros it runs)
    private var scenario: Scenario? = null
    private val opened = ArrayList<String>()
    /** Each param's current value, read from its text box, drop-down or switch. */
    private val paramFields = LinkedHashMap<String, () -> String>()
    /** The options shown only while another one is on: their views, by that one. */
    private val dependents = HashMap<String, MutableList<View>>()
    /** Each folded section's "N changed" label, with the options it counts. */
    private val changedCounts = LinkedHashMap<TextView, List<String>>()
    private val detailTitle = Ui.text(a, "", 20f, bold = true)
    private val detailIcon: ImageView = Ui.icon(a, R.drawable.ic_puzzle, 32)
    private val detailGroup = Ui.text(a, "", 12f, Ui.MUTED)
    private val detailDescription = Ui.text(a, "", 13.5f, Ui.MUTED).apply { setPadding(0, dp(8), 0, dp(6)) }
    private val detailUses = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val paramsBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val selectButton: TextView
    private val customCard: LinearLayout
    private val customNote = Ui.text(a, "", 13f, Ui.MUTED)
    private val exportButton = Ui.button(a, "Export the file") { exportCustom() }
    private val renameButton = Ui.button(a, "Rename this recording") { renameRecording() }
    private val deleteButton = Ui.button(a, "Delete this macro") { deleteCustom() }
    private val selectHint = Ui.text(a, "", 12.5f, Ui.MUTED).apply { setPadding(dp(6), dp(6), dp(6), 0) }
    private val diagramBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val diagramCard: LinearLayout
    private val diagramButton: TextView
    private val detailUse: android.widget.Switch
    /** "Statistics: N runs ›": opens the open macro's own page on Statistics. */
    private val detailStats = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        background = Ui.pressable(a, Ui.CARD, 12)
        setPadding(0, dp(4), 0, dp(4))
        setOnClickListener { scenario?.let { s -> a.show(MainActivity.Page.STATS); a.stats.open(s.name) } }
    }
    /** The lists the open macro saved ([SavedLists]): how much there is, and a button to search them. */
    private val listsCard = Ui.card(a).apply { visibility = View.GONE }
    private val libraryListener: () -> Unit = { a.runOnUiThread { reload() } }

    val view: View

    init {
        // --- list: search, tabs, the tab's macros, the library --------------------------------
        search = EditText(a).apply {
            hint = "Search macros"
            setHintTextColor(Ui.MUTED)
            setTextColor(Ui.TEXT)
            textSize = 15f
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = null
            setPadding(dp(4), dp(10), dp(4), dp(10))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    query = s?.toString()?.trim().orEmpty()
                    tabsScroll.visibility = if (query.isEmpty()) View.VISIBLE else View.GONE
                    drawList()
                }
            })
        }
        val searchBar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(Ui.CARD, dp(24).toFloat())
            setPadding(dp(14), 0, dp(8), 0)
            addView(Ui.icon(a, R.drawable.ic_search, 20))
            addView(search, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.text(a, "✕", 15f, Ui.MUTED).apply {
                setPadding(dp(10), dp(8), dp(10), dp(8))
                isClickable = true
                setOnClickListener { search.setText("") }
            })
        }
        libraryButton = Ui.button(a, "Check for macro updates") { updateLibrary(force = true) }
        listScreen = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(searchBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(16); rightMargin = dp(16); topMargin = dp(12)
            })
            addView(tabsScroll)
            addView(listBox.apply { setPadding(dp(16), dp(6), dp(16), 0) })
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), 0, dp(16), dp(32))
                addView(Ui.section(a, "Macro library"))
                addView(Ui.card(a).apply {
                    addView(Ui.text(a, "The macros come from the GitHub project and update by themselves, without updating the app.", 13f, Ui.MUTED))
                    addView(libraryInfo.apply { setPadding(0, dp(6), 0, 0) })
                    addView(libraryButton)
                })
            })
        }

        // --- detail: what the open macro does, its options, Select ---------------------------
        selectButton = Ui.button(a, "Select this macro", primary = true) { select() }
        detailUse = switch(false) { on -> scenario?.let { MacroChoice.setUsed(a, it.name, on) } }
        diagramButton = Ui.text(a, "Show", 13.5f, Ui.ACCENT, bold = true).apply {
            setPadding(dp(12), dp(18), dp(6), dp(8))
            isClickable = true
            setOnClickListener { toggleDiagram() }
        }
        diagramCard = Ui.card(a).apply { addView(diagramBox); visibility = View.GONE }
        customCard = Ui.card(a).apply {
            visibility = View.GONE
            addView(customNote)
            addView(exportButton)
            addView(renameButton)
            addView(deleteButton)
        }
        detailScreen = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(32))
            visibility = View.GONE
            addView(Ui.text(a, "‹  Back", 15f, Ui.ACCENT, bold = true).apply {
                setPadding(dp(4), dp(10), dp(12), dp(10))
                isClickable = true
                setOnClickListener { back() }
            })
            addView(Ui.card(a).apply {
                addView(LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(detailIcon)
                    addView(LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(detailTitle); addView(detailGroup)
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                })
                addView(detailDescription)
                addView(detailUses)
                addView(Ui.divider(a))
                addView(LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(Ui.text(a, "In use", 15f, bold = true))
                        addView(Ui.text(a, "Show it in the \"In use\" tab (here and on the floating buttons).", 12.5f, Ui.MUTED))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(detailUse)
                })
                addView(Ui.divider(a))
                addView(detailStats)
            })
            addView(listsCard)
            addView(Ui.section(a, "Options"))
            addView(Ui.card(a).apply { addView(paramsBox) })
            addView(selectButton)
            addView(selectHint)
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(Ui.section(a, "How it works"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(diagramButton)
            })
            addView(diagramCard)
            addView(Ui.section(a, "Custom macro"))
            addView(customCard)
        }

        scroll = ScrollView(a).apply {
            setBackgroundColor(Ui.BG)
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(listScreen); addView(detailScreen)
            })
        }
        view = scroll
        reload()
    }

    /** Load the macros again (after a library update) and redraw the tabs and list. */
    fun reload() {
        macros = Scenarios.all(a)
        if (tab != IN_USE && Groups.tabs(macros).none { it.id == tab }) tab = IN_USE
        drawTabs()
        drawList()
        refreshLibrary()
        // the open macro may have changed (or gone)
        scenario?.let { s -> if (detailScreen.visibility == View.VISIBLE) macros.firstOrNull { it.name == s.name }?.let { showMacro(it) } ?: back() }
    }

    fun onResume() {
        MacroLibrary.listeners += libraryListener
        if (detailScreen.visibility != View.VISIBLE) drawList()
        // a run may have saved a list while the app was in the background
        else scenario?.let { drawSavedLists(it) }
        updateLibrary(force = !MacroLibrary.isInstalled(a))
    }

    fun onPause() { MacroLibrary.listeners -= libraryListener }

    /** Back to the macro opened before, or to the list; false when the list is already shown. */
    fun back(): Boolean {
        if (detailScreen.visibility != View.VISIBLE) return false
        opened.removeLastOrNull()
        val prev = opened.removeLastOrNull()?.let { n -> macros.firstOrNull { it.name == n } }
        if (prev != null) { showMacro(prev); return true }
        scenario = null
        detailScreen.visibility = View.GONE
        listScreen.visibility = View.VISIBLE
        drawList()
        scroll.post { scroll.scrollTo(0, 0) }
        return true
    }

    /** Open the macro named [name], if there is one. */
    fun open(name: String) { macros.firstOrNull { it.name == name }?.let { showMacro(it) } }

    // --- the library ------------------------------------------------------------------------

    private fun updateLibrary(force: Boolean) {
        MacroLibrary.updateAsync(a, force) { msg -> a.runOnUiThread { refreshLibrary(msg) } }
        refreshLibrary()
    }

    private fun refreshLibrary(last: String = "") {
        val inst = MacroLibrary.installed(a)
        libraryInfo.text = listOf(
            if (inst == null) "No macros downloaded yet: the phone needs internet once."
            else "Installed: ${macros.count { !(it is FlowScenario && it.custom) }} macros from ${inst.branch}@${inst.commit.take(7)}, ${inst.built}.",
            MacroLibrary.state, last, brokenFiles(),
        ).filter { it.isNotBlank() }.distinct().joinToString("\n")
    }

    /** Files that couldn't be loaded: each is skipped on its own, the rest works. */
    private fun brokenFiles(): String {
        MacroLibrary.checkOnce(a)
        val bad = LoadProblems.broken()
        return if (bad.isEmpty()) "" else "${bad.size} file(s) couldn't be loaded and were skipped (the rest works): " +
            bad.joinToString { it.file.substringAfterLast('/') }
    }

    // --- the list ---------------------------------------------------------------------------

    private fun drawTabs() {
        tabsRow.removeAllViews()
        val tabs = listOf(IN_USE to "In use") + Groups.tabs(macros).map { it.id to it.title }
        for ((id, title) in tabs) {
            val sel = id == tab
            tabsRow.addView(Ui.text(a, title, 14f, if (sel) Ui.ON_ACCENT else Ui.TEXT, bold = true).apply {
                Ui.centered(this)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = if (sel) Ui.pressableBezel(a, 18) else Ui.pressable(a, Ui.CARD_ALT, 18)
                isClickable = true
                setOnClickListener {
                    tab = id
                    a.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString("tab", id).apply()
                    drawTabs(); drawList()
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
            })
        }
    }

    private fun drawList() {
        listBox.removeAllViews()
        val notUsed = MacroChoice.notUsed(a)
        if (macros.isEmpty() && (tab != Groups.CUSTOM || query.isNotEmpty())) {
            listBox.addView(Ui.card(a).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
                addView(Ui.text(a, if (MacroLibrary.isInstalled(a)) "No macros." else "Downloading the macros…", 14f))
            })
            return
        }
        val sections: List<Pair<Groups.Group, List<Scenario>>> = when {
            query.isNotEmpty() -> Groups.sort(macros.filter { matches(it, query) })
            tab == IN_USE -> Groups.sort(macros.filter { it.name !in notUsed })
            tab == Groups.CUSTOM -> listOf(Groups.custom to Groups.inTab(macros, Groups.CUSTOM)).filter { it.second.isNotEmpty() }
            else -> Groups.sort(macros).filter { it.first.id == tab }
        }
        if (query.isNotEmpty() && sections.isEmpty()) listBox.addView(Ui.card(a).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            addView(Ui.text(a, "No macro matches \"$query\".", 14f))
        })
        if (query.isEmpty() && tab == IN_USE) {
            listBox.addView(Ui.text(a, "The macros you use. Pick them in the other tabs with the switches.", 13f, Ui.MUTED).apply { setPadding(dp(4), dp(8), 0, 0) })
            if (sections.isEmpty()) listBox.addView(Ui.card(a).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
                addView(Ui.text(a, "None yet: open a tab and switch on the macros you use.", 14f))
            })
        }
        if (query.isEmpty() && tab == Groups.CUSTOM) {
            listBox.addView(Ui.text(a, "Your own macros and recorded runs, kept on this phone. Select one and press ▶ to run it.", 13f, Ui.MUTED).apply { setPadding(dp(4), dp(8), 0, 0) })
            if (sections.isEmpty()) listBox.addView(Ui.card(a).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
                addView(Ui.text(a, "Nothing here yet. To add a macro, ask Claude: it builds the macro and saves it on this phone. " +
                    "To add a recorded run, press the camera button on the floating buttons, play the run by hand and press stop.", 14f))
            })
        }
        for ((group, list) in sections) {
            listBox.addView(Ui.withIcon(a, group.iconRes, Ui.section(a, group.title).apply { setPadding(0, dp(14), 0, dp(8)) }, 18).apply { setPadding(dp(6), 0, 0, 0) })
            val card = Ui.card(a).apply { setPadding(dp(6), dp(6), dp(6), dp(6)) }
            for ((i, m) in list.withIndex()) {
                if (i > 0) card.addView(View(a).apply {
                    setBackgroundColor(Ui.LINE)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { leftMargin = dp(12); rightMargin = dp(12) }
                })
                card.addView(macroRow(m, m.name !in notUsed))
            }
            listBox.addView(card)
        }
    }

    /** One macro: icon, name and description (tap to open it), and its "in use" switch. */
    private fun macroRow(m: Scenario, used: Boolean): View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(10), dp(8), dp(10))
        background = Ui.pressable(a, Ui.CARD, 12)
        isClickable = true
        val selected = LastRun.load(a)?.first
        addView(Ui.icon(a, Groups.icon(m), 30).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(14) })
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.text(a, if (m.name == selected) "${m.name}  ·  selected" else m.name, 15f, bold = true))
            if (m.description.isNotBlank()) addView(Ui.text(a, m.description, 12.5f, Ui.MUTED).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(switch(used) { on ->
            MacroChoice.setUsed(a, m.name, on)
            // in the "In use" tab a switched-off macro leaves the list
            if (tab == IN_USE && query.isEmpty() && !on) post { drawList() }
        })
        setOnClickListener { opened.clear(); showMacro(m) }
    }

    private fun switch(on: Boolean, changed: (Boolean) -> Unit) = OptionRows.switch(a, on, changed)

    // --- custom macros: export, delete ---------------------------------------------------------

    private fun customFile(): java.io.File? {
        val s = scenario as? FlowScenario ?: return null
        return java.io.File(Scenarios.userDir(a), s.source).takeIf { s.custom && it.isFile }
    }

    /** Save the open custom macro's YAML to Downloads (the app's folder), then offer to share it. */
    private fun exportCustom() {
        val f = customFile() ?: return a.toast("This macro has no file on the phone.")
        val text = f.readText()
        val saved = runCatching { exportToDownloads(f.name, text) }
        saved.onSuccess { a.toast("Saved to Downloads/${GameProfile.current.appName}/${f.name}.") }
            .onFailure { MacroLog.e("export of ${f.name} failed: ${it.message}") }
        a.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, f.name)
            putExtra(android.content.Intent.EXTRA_TEXT, text)
        }, if (saved.isSuccess) "Saved to Downloads. Also share ${f.name}" else "Share ${f.name}"))
    }

    private fun exportToDownloads(name: String, text: String) {
        if (android.os.Build.VERSION.SDK_INT < 29) throw IllegalStateException("Downloads export needs Android 10+")
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/x-yaml")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/${GameProfile.current.appName}")
        }
        val resolver = a.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("could not create the file")
        resolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } ?: throw IllegalStateException("could not write the file")
    }

    /** Delete the open custom macro, after asking. Library macros can't be deleted here. */
    private fun deleteCustom() {
        val s = scenario ?: return
        (s as? FlowScenario)?.recorded?.let { return deleteRecording(s, it) }
        val f = customFile() ?: return a.toast("This macro has no file on the phone.")
        if (Runner.isRunning) { a.toast("Stop the running macro first (■ on the floating buttons)."); return }
        android.app.AlertDialog.Builder(a)
            .setTitle("Delete ${s.name}?")
            .setMessage("This removes your custom macro from the phone. Export it first if you want to keep a copy.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (!f.delete()) { a.toast("Could not delete ${f.name}."); return@setPositiveButton }
                MacroStore.delete(s.name)
                MacroChoice.setUsed(a, s.name, false)
                MacroLog.i("deleted custom macro '${s.name}'")
                a.toast("Deleted ${s.name}.")
                Runner.changed()
                reload()
            }.show()
    }

    /** Delete the open recorded run (its recording and frames), after asking. */
    private fun deleteRecording(s: Scenario, recording: String) {
        if (Runner.isRunning) { a.toast("Stop the running macro first (■ on the floating buttons)."); return }
        android.app.AlertDialog.Builder(a)
            .setTitle("Delete the recording $recording?")
            .setMessage("This removes the recorded run and its screen frames from the phone, for good.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (!Recorder.delete(a, recording)) { a.toast("Could not delete the recording $recording."); return@setPositiveButton }
                MacroStore.delete(s.name)
                MacroChoice.setUsed(a, s.name, true)
                MacroLog.i("deleted the recording '$recording'")
                a.toast("Deleted the recording $recording.")
                Runner.changed()
                reload()
            }.show()
    }

    /** Give the open recorded run another name (the recording's folder is renamed with it). */
    private fun renameRecording() {
        val s = scenario as? FlowScenario ?: return
        val old = s.recorded ?: return
        if (Runner.isRunning) { a.toast("Stop the running macro first (■ on the floating buttons)."); return }
        val input = android.widget.EditText(a).apply {
            setText(old)
            setSingleLine()
            setSelectAllOnFocus(true)
        }
        android.app.AlertDialog.Builder(a)
            .setTitle("Rename the recording")
            .setMessage("Lowercase letters, digits, - and _ (e.g. dungeon-map-1).")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Rename") { _, _ ->
                val to = Recorder.suggestName(input.text.toString())
                val problem = Recorder.rename(a, old, to)
                if (problem != null) { a.toast("Not renamed: $problem."); return@setPositiveButton }
                MacroStore.delete(s.name)
                MacroChoice.setUsed(a, RecordedRuns.macroName(to), MacroChoice.isUsed(a, s.name))
                Runner.changed()
                macros = Scenarios.all(a)
                opened.clear()
                reload()
                open(RecordedRuns.macroName(to))
            }.show()
    }

    // --- the open macro ---------------------------------------------------------------------

    /**
     * Make [s] what the floating ▶ starts. Its options aren't saved here: each one saves as soon
     * as it changes ([optionChanged]), and every start reads them as saved.
     */
    private fun select() {
        val s = scenario ?: return
        if (Runner.isRunning) { a.toast("Stop the running macro first (■ on the floating buttons)."); return }
        LastRun.save(a, s.name, MacroParams.load(a, s.name))
        MacroChoice.setUsed(a, s.name, true)
        detailUse.isChecked = true
        Runner.changed() // the floating buttons show the new name
        MacroLog.i("selected macro: ${s.name}")
        a.toast("${s.name} selected: start it with ▶ on the floating buttons.")
        showSelected(s)
    }

    private fun showSelected(s: Scenario) {
        val sel = LastRun.load(a)?.first == s.name
        selectButton.text = if (sel) "✓  Selected" else "Select this macro"
        selectHint.text = if (sel) "This is the macro the floating ▶ starts. Start, pause and stop it there, over the game. Its options save as you change them."
        else "The floating buttons over the game then start, pause and stop it. Its options save as you change them."
    }

    private fun drawStatsLink(s: Scenario) {
        RunStats.init(a)
        val runs = RunStats.all().filter { it.macro == s.name }
        detailStats.removeAllViews()
        detailStats.addView(Ui.icon(a, R.drawable.ic_chart, 22))
        detailStats.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.text(a, "Statistics", 15f, bold = true))
            addView(Ui.text(a, if (runs.isEmpty()) "No runs yet" else
                "${runs.size} run(s) · ${RunStats.duration(runs.sumOf { it.ms })} · last ${java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(runs.maxOf { it.start }))}",
                12.5f, Ui.MUTED))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        detailStats.addView(Ui.text(a, "›", 22f, Ui.MUTED).apply { setPadding(dp(8), 0, dp(4), 0) })
    }

    private fun savedWhen(ms: Long) = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

    private fun drawSavedLists(s: Scenario) {
        listsCard.removeAllViews()
        val lists = SavedLists.all(MacroStore.of(s.name))
        listsCard.visibility = if (lists.isEmpty()) View.GONE else View.VISIBLE
        if (lists.isEmpty()) return
        listsCard.addView(Ui.text(a, "Saved list", 15f, bold = true))
        listsCard.addView(Ui.text(a, "${lists.sumOf { it.items.size }} entries in ${lists.size} list(s) · read ${savedWhen(lists.maxOf { it.updated })}", 12.5f, Ui.MUTED))
        listsCard.addView(Ui.button(a, "Show and search") { showSavedLists(s.name) })
    }

    /** Every entry of [macro]'s saved lists, under their titles, with a box that filters them as you type. */
    private fun showSavedLists(macro: String) {
        val lists = SavedLists.all(MacroStore.of(macro))
        fun rows(query: String): List<CharSequence> = SavedLists.search(lists, query).flatMap { list ->
            listOf<CharSequence>("${list.title.uppercase()} · read ${savedWhen(list.updated)}") + list.items.map { SavedLists.line(it) }
        }
        val adapter = object : android.widget.ArrayAdapter<CharSequence>(a, android.R.layout.simple_list_item_1, ArrayList(rows(""))) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                super.getView(position, convertView, parent).also { (it as? TextView)?.setTextColor(Ui.TEXT) }
        }
        val filter = EditText(a).apply {
            hint = "Search"
            setSingleLine()
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            background = Ui.rounded(Ui.CARD_ALT, dp(12).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        filter.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, st: Int, c: Int, after: Int) {}
            override fun onTextChanged(t: CharSequence?, st: Int, before: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                adapter.clear(); adapter.addAll(rows(e?.toString().orEmpty()))
            }
        })
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(filter)
            addView(android.widget.ListView(a).apply { this.adapter = adapter }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(420)))
        }
        android.app.AlertDialog.Builder(a).setTitle(Ui.title(macro)).setView(body).setNegativeButton("Close", null).create().show()
    }

    private fun toggleDiagram() {
        val show = diagramCard.visibility != View.VISIBLE
        diagramCard.visibility = if (show) View.VISIBLE else View.GONE
        diagramButton.text = if (show) "Hide" else "Show"
        if (show) drawDiagram()
    }

    /**
     * The option [key] of the open macro changed on the page: save it now (only the options the
     * user changed are saved, so the others keep following their defaults, the macro they come
     * from and the global parameters), and redraw "How it works" (its steps follow the options as set).
     */
    private fun optionChanged(key: String) {
        val s = scenario
        val value = paramFields[key]?.invoke()
        // (a run that is going on keeps the options it started with)
        if (s != null && value != null) MacroParams.save(a, s.name, MacroParams.load(a, s.name) + (key to value))
        if (s != null) countChanged(s)
        if (diagramCard.visibility == View.VISIBLE) diagramCard.post { drawDiagram() }
    }

    /** The open macro's options as set now on the page (else as saved, else their defaults). */
    private fun currentOptions(s: Scenario): Map<String, String> {
        val last = MacroParams.load(a, s.name)
        return Globals.fill(s.params, s.params.entries.associate { (k, p) ->
            k to (paramFields[k]?.invoke() ?: last[k] ?: if (p.from != null) InnerParams.effective(k, p) { MacroParams.load(a, it) } else p.default)
        })
    }

    /**
     * "How it works": the macro's steps in order with the options as set ([MacroSteps]), then,
     * folded, what its file does on each screen ([MacroDiagram]).
     */
    private fun drawDiagram() {
        val s = scenario as? FlowScenario ?: return
        val openMacro = { name: String -> if (macros.any { it.name == name }) open(name) else a.toast("No macro named $name.") }
        diagramBox.removeAllViews()
        val files = MacroLibrary.files(a)
        val steps = runCatching {
            MacroSteps.build(s, currentOptions(s), find = { n -> macros.firstOrNull { it.name == n } as? FlowScenario },
                saved = { MacroParams.load(a, it) },
                file = { path -> runCatching { files.open(path).bufferedReader().use { it.readText() } }.getOrNull() },
                explain = { action, arg, env -> Logic.current().entry.explain(action, arg, env) })
        }.getOrElse { MacroLog.e("how it works: ${it.message}"); emptyList() }
        if (steps.isNotEmpty()) {
            diagramBox.addView(Ui.text(a, "Step by step", 14.5f, Ui.TEXT, bold = true))
            diagramBox.addView(Ui.text(a, "What it does, in order, with the options as set above. Tap a step that runs another macro to open it.", 12f, Ui.MUTED)
                .apply { setPadding(0, 0, 0, dp(6)) })
            diagramBox.addView(MacroDiagram.renderSteps(a, steps, openMacro))
        }
        val rules = MacroDiagram.render(a, MacroDiagram.build(s.spec), openMacro)
        if (steps.isEmpty()) { diagramBox.addView(rules); return }
        rules.visibility = View.GONE
        diagramBox.addView(Ui.text(a, "▸ Screen by screen (the macro file's rules)", 13.5f, Ui.ACCENT, bold = true).apply {
            setPadding(0, dp(16), 0, dp(8))
            isClickable = true
            setOnClickListener {
                val show = rules.visibility != View.VISIBLE
                rules.visibility = if (show) View.VISIBLE else View.GONE
                text = (if (show) "▾" else "▸") + " Screen by screen (the macro file's rules)"
            }
        })
        diagramBox.addView(rules)
    }

    /** Open [s]: its description, what it runs, its options (as last chosen) and its diagram. */
    private fun showMacro(s: Scenario) {
        scenario = s
        if (opened.lastOrNull() != s.name) opened += s.name
        listScreen.visibility = View.GONE
        detailScreen.visibility = View.VISIBLE
        scroll.post { scroll.scrollTo(0, 0) }
        detailTitle.text = s.name
        detailIcon.setImageResource(Groups.icon(s))
        detailGroup.text = (s as? FlowScenario)?.takeIf { it.custom }?.let { c ->
            if (c.recorded != null) "Recorded run"
            else if (c.declaredGroup in setOf("custom", "other")) "Custom" else "Custom (draft for ${Groups.of(c.declaredGroup).title}: to be published to the library)"
        } ?: Groups.of(s.group).title
        val custom = (s as? FlowScenario)?.custom == true
        customCard.visibility = if (custom) View.VISIBLE else View.GONE
        val recorded = (s as? FlowScenario)?.recorded != null
        customNote.text = if (recorded) "A run you played by hand and recorded, kept only on this phone." else "Your own macro, kept only on this phone."
        exportButton.visibility = if (recorded) View.GONE else View.VISIBLE
        renameButton.visibility = if (recorded) View.VISIBLE else View.GONE
        deleteButton.text = if (recorded) "Delete this recording" else "Delete this macro"
        (customCard.parent as? ViewGroup)?.let { p -> p.getChildAt(p.indexOfChild(customCard) - 1)?.visibility = customCard.visibility }
        detailDescription.text = s.description
        detailDescription.visibility = if (s.description.isBlank()) View.GONE else View.VISIBLE
        detailUses.removeAllViews()
        (s as? FlowScenario)?.uses?.takeIf { it.isNotEmpty() }?.let { uses ->
            detailUses.addView(Ui.text(a, "Runs these macros:", 12.5f, Ui.MUTED).apply { setPadding(0, dp(4), 0, dp(2)) })
            detailUses.addView(HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                addView(LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    for (u in uses) addView(Ui.text(a, "▶ $u", 13f, Ui.ACCENT, bold = true).apply {
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        background = Ui.pressable(a, Ui.CARD_ALT, 14)
                        isClickable = true
                        setOnClickListener { open(u) }
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
                    })
                })
            })
        }
        detailUse.setOnCheckedChangeListener(null)
        detailUse.isChecked = MacroChoice.isUsed(a, s.name)
        detailUse.setOnCheckedChangeListener { _, on -> MacroChoice.setUsed(a, s.name, on) }
        showSelected(s)
        drawStatsLink(s)
        drawSavedLists(s)
        // after the options below are drawn: the steps read them
        if (diagramCard.visibility == View.VISIBLE) diagramCard.post { drawDiagram() }
        drawOptions(s)
    }

    /**
     * The options of [s]: its own ones that are always shown, then its folded sections
     * (`section:`), then one folded section per macro it takes options over from.
     */
    private fun drawOptions(s: Scenario) {
        paramsBox.removeAllViews()
        paramFields.clear()
        changedCounts.clear()
        dependents.clear()
        if (s.params.isEmpty()) paramsBox.addView(Ui.text(a, "This macro has no options.", 13f, Ui.MUTED))
        val last = MacroParams.load(a, s.name)
        fun saved(key: String, p: Param) = last[key]
            ?: if (p.from != null) InnerParams.effective(key, p) { MacroParams.load(a, it) } else p.default
        // switches drawn on the side of another option's box (all_keys beside runs), by that option
        val besides = s.params.filter { (_, p) -> p.isBool && p.beside != null && p.beside in s.params }.entries.associateBy { it.value.beside!! }
        val entries = s.params.entries.filterNot { (key, p) -> p.isBool && besides[p.beside]?.key == key }
        val (own, inner) = entries.partition { it.value.from == null }
        val (shown, folded) = own.partition { it.value.section == null }
        val containers = LinkedHashMap<Pair<String?, String?>, LinearLayout>()
        for ((key, p) in shown + folded.groupBy { it.value.section }.values.flatten() + inner) {
            val container = containers.getOrPut(p.from to if (p.from == null) p.section else null) {
                when {
                    p.from != null -> innerSection(p.from, containers.isEmpty())
                    p.section != null -> ownSection(p.section, folded.filter { it.value.section == p.section }
                        .flatMap { e -> listOfNotNull(e.key, besides[e.key]?.key) }, s, containers.isEmpty())
                    else -> LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; paramsBox.addView(this) }
                }
            }
            val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            if (container.childCount > 0) box.addView(Ui.divider(a))
            container.addView(box)
            p.showIf?.let { on -> dependents.getOrPut(on) { ArrayList() } += box }
            box.addView(optionRow(key, p, saved(key, p), besides[key]?.let { it.key to it.value }, last))
        }
        // show_if: an option shows only while the switch (or on/off choice) it names is on
        for (key in dependents.keys) s.params[key]?.let { p -> showDependents(key, p, paramFields[key]?.invoke() ?: saved(key, p)) }
        countChanged(s)
    }

    private fun showDependents(key: String, p: Param, value: String) {
        val on = OptionRows.isOn(value, p.global?.let { Globals.value(a, it) })
        dependents[key]?.forEach { it.visibility = if (on) View.VISIBLE else View.GONE }
    }

    /** One option's line (see [OptionRows]); [side] = the switch drawn beside its box. */
    private fun optionRow(key: String, p: Param, value: String, side: Pair<String, Param>?, last: Map<String, String>): View {
        val title = Ui.title(p.innerKey(key))
        if (p.isBool) {
            var cur = FlowScenario.typed(value) == true
            paramFields[key] = { cur.toString() }
            return OptionRows.row(a, title, p.help, OptionRows.switch(a, cur) { on ->
                cur = on
                showDependents(key, p, on.toString())
                optionChanged(key)
            })
        }
        if (p.choices.isNotEmpty()) {
            // an option that follows a global parameter: "global" first, shown with the global's value
            val choices = if (p.global != null && Globals.VALUE !in p.choices) listOf(Globals.VALUE) + p.choices else p.choices
            val options = if (value in choices) choices else choices + value
            fun label(o: String) = if (o == Globals.VALUE && p.global != null) Globals.label(a, p) else OptionRows.choiceLabel(o)
            var picked = value
            paramFields[key] = { picked }
            fun pick(o: String) { picked = o; showDependents(key, p, o); optionChanged(key) }
            val field = if (p.isSearch) {
                // a long list: tapping the box opens the list with a filter
                OptionRows.pickerField(a, label(picked)).apply {
                    setOnClickListener { searchList(title, options, ::label) { o -> text = label(o) + "  ▾"; pick(o) } }
                }
            } else OptionRows.dropDown(a, options, ::label, { picked }, ::pick)
            return OptionRows.row(a, title, p.help, field)
        }
        // a number box keeps only a number (an old saved "all" becomes the side switch, below)
        val text = if (p.isNumber && value.trim().removeSuffix(".0").toIntOrNull() == null) p.default else value
        var typed = text
        paramFields[key] = { typed }
        val field = OptionRows.textBox(a, text, p.isNumber) { typed = it; optionChanged(key) }
        if (side == null) {
            val short = p.isNumber || maxOf(text.length, p.default.length) <= OptionRows.SHORT_TEXT
            if (!short) return OptionRows.row(a, title, p.help, below = field)
            field.layoutParams = LinearLayout.LayoutParams(dp(if (p.isNumber) 80 else 150), LinearLayout.LayoutParams.WRAP_CONTENT)
            return OptionRows.row(a, title, p.help, field)
        }
        // the box and, on its side, a switch (all_keys beside runs) that greys the box out while on
        val (sideKey, sideParam) = side
        var on = FlowScenario.typed(last[sideKey] ?: sideParam.default) == true || value.trim().lowercase() == "all"
        fun grey() { field.isEnabled = !on; field.alpha = if (on) 0.4f else 1f }
        grey()
        paramFields[sideKey] = { on.toString() }
        val controls = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(field, LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(Ui.text(a, Ui.title(sideKey), 14f).apply { setPadding(dp(12), 0, dp(4), 0) })
            addView(OptionRows.switch(a, on) { v -> on = v; grey(); optionChanged(sideKey) })
        }
        val help = listOf(p.help, sideParam.help.takeIf { it.isNotBlank() }?.let { "${Ui.title(sideKey)}: $it" }.orEmpty())
        return OptionRows.row(a, title, help.filter { it.isNotBlank() }.joinToString("\n"), controls)
    }

    /** "N changed" on each folded section: how many of its options are not at their default. */
    private fun countChanged(s: Scenario) {
        for ((label, keys) in changedCounts) {
            val n = keys.count { k ->
                val p = s.params[k]
                val v = paramFields[k]?.invoke()
                p != null && v != null && !OptionRows.same(v, p.default)
            }
            label.text = if (n == 0) "" else "$n changed"
        }
    }

    /** A list of [options] to pick one from, with a box that filters it as you type; [pick] gets the choice. */
    private fun searchList(title: String, options: List<String>, label: (String) -> String, pick: (String) -> Unit) {
        val shown = ArrayList(options)
        val adapter = object : android.widget.ArrayAdapter<String>(a, android.R.layout.simple_list_item_1, ArrayList(shown.map(label))) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                super.getView(position, convertView, parent).also { (it as? TextView)?.setTextColor(Ui.TEXT) }
        }
        val filter = EditText(a).apply {
            hint = "Filter"
            setSingleLine()
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            background = Ui.rounded(Ui.CARD_ALT, dp(12).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val list = android.widget.ListView(a).apply { this.adapter = adapter }
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(filter)
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(320)))
        }
        val dialog = android.app.AlertDialog.Builder(a).setTitle(title).setView(body).setNegativeButton("Cancel", null).create()
        // every word typed must be in the choice (case and -/_ ignored): "sea ice" finds sea-of-ice
        fun norm(t: String) = t.lowercase().replace('-', ' ').replace('_', ' ')
        filter.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, st: Int, c: Int, after: Int) {}
            override fun onTextChanged(t: CharSequence?, st: Int, before: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val words = norm(e?.toString().orEmpty()).split(' ').filter { it.isNotBlank() }
                shown.clear(); shown += options.filter { o -> norm(label(o) + " " + o).let { t -> words.all { it in t } } }
                adapter.clear(); adapter.addAll(shown.map(label))
            }
        })
        list.setOnItemClickListener { _, _, i, _ -> pick(shown[i]); dialog.dismiss() }
        dialog.show()
    }

    /** A folded section of the macro's own options (`section:`), closed at first. */
    private fun ownSection(title: String, keys: List<String>, s: Scenario, firstOfAll: Boolean): LinearLayout {
        val count = Ui.text(a, "", 12.5f, Ui.WARN)
        changedCounts[count] = keys
        return foldedSection(title, count, firstOfAll)
    }

    /** A folded section for the options taken over from the macro [inner], with a link that opens that macro. */
    private fun innerSection(inner: String, firstOfAll: Boolean): LinearLayout =
        foldedSection("${Ui.title(inner)} options", Ui.text(a, "Open", 13f, Ui.ACCENT).apply {
            setPadding(dp(10), dp(6), dp(4), dp(6))
            isClickable = true
            setOnClickListener { open(inner) }
        }, firstOfAll)

    /** A header ([title], [end] on its right) that unfolds a tinted card; the rows go in the returned box. */
    private fun foldedSection(title: String, end: View, firstOfAll: Boolean): LinearLayout {
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            // the section's options on their own tinted card, apart from the ones always shown
            background = Ui.rounded(Ui.INNER_SECTION, dp(14).toFloat(), Ui.ACCENT_DIM, dp(1))
            setPadding(dp(12), dp(4), dp(12), dp(8))
        }
        val arrow = Ui.text(a, "▸", 16f, Ui.ACCENT, bold = true).apply { setPadding(0, 0, dp(10), 0) }
        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            addView(arrow)
            addView(Ui.text(a, title, 15f, Ui.ACCENT, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(end)
            setOnClickListener {
                val show = body.visibility != View.VISIBLE
                body.visibility = if (show) View.VISIBLE else View.GONE
                arrow.text = if (show) "▾" else "▸"
            }
        }
        if (!firstOfAll) paramsBox.addView(Ui.divider(a))
        paramsBox.addView(header)
        paramsBox.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
        return body
    }

    companion object {
        private const val PREFS = "macros_page"
        private const val IN_USE = "in_use"

        /** Search: every word of [q] in the macro's name, description or group. */
        fun matches(m: Scenario, q: String): Boolean {
            val hay = "${m.name} ${m.description} ${Groups.of(m.group).title}".lowercase()
            return q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { it in hay }
        }
    }
}
