package macroforge

import android.content.Context
import android.content.res.ColorStateList
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One option as one line, shared by the Macros page and Settings → Global parameters: its name,
 * an (i) that shows and hides its help, and its control on the right (a drop-down, a switch or a
 * short text box; a long text box goes under the line).
 */
object OptionRows {
    /** A text value up to this long fits a box on the option's own line. */
    const val SHORT_TEXT = 14

    private val PLAIN_WORDS = Regex("[a-z]+(_[a-z]+)*")

    /** How a choice reads: "keep_going" → "Keep going"; names with other characters stay as they are. */
    fun choiceLabel(o: String): String = if (PLAIN_WORDS.matches(o)) o.replace('_', ' ').replaceFirstChar { it.uppercase() } else o

    /** Whether two option values mean the same ("3" and "3.0", "true" and "on"). */
    fun same(a: String, b: String): Boolean = FlowScenario.typed(a) == FlowScenario.typed(b)

    /** Whether a switch, or an on/off choice, counts as on ([global] = its global's value, used while set to "global"). */
    fun isOn(value: String, global: String?): Boolean =
        FlowScenario.typed(if (value.trim() == Globals.VALUE) global.orEmpty() else value) == true

    /**
     * The line for the option [title]: [control] sits on its right, [below] under it (full width),
     * and the help stays hidden until (i) is tapped (no (i) without help).
     */
    fun row(c: Context, title: String, help: String, control: View? = null, below: View? = null): LinearLayout {
        fun dp(v: Int) = Ui.dp(c, v)
        val helpText = Ui.text(c, help, 12.5f, Ui.MUTED).apply { visibility = View.GONE; setPadding(0, 0, 0, dp(4)) }
        val line = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                // the name gives way (wraps) so that the (i) stays beside it
                addView(Ui.text(c, title, 15f, bold = true),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 0f))
                if (help.isNotBlank()) addView(Ui.text(c, "ⓘ", 16f, Ui.MUTED).apply {
                    contentDescription = "Help for $title"
                    setPadding(dp(8), dp(8), dp(10), dp(8))
                    isClickable = true
                    setOnClickListener {
                        val show = helpText.visibility != View.VISIBLE
                        helpText.visibility = if (show) View.VISIBLE else View.GONE
                        setTextColor(if (show) Ui.ACCENT else Ui.MUTED)
                    }
                })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (control != null) addView(control)
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(line)
            addView(helpText)
            if (below != null) addView(below, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    fun switch(c: Context, on: Boolean, changed: (Boolean) -> Unit) = android.widget.Switch(c).apply {
        isChecked = on
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.ACCENT, Ui.MUTED))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.ACCENT_DIM, Ui.LINE))
        setOnCheckedChangeListener { _, v -> changed(v) }
    }

    /** A box showing [text] with a ▾: what a drop-down or a list to pick from looks like. */
    fun pickerField(c: Context, text: String): TextView = Ui.text(c, "$text  ▾", 14f).apply {
        fun dp(v: Int) = Ui.dp(c, v)
        background = Ui.pressable(c, Ui.CARD_ALT, 12)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        maxWidth = dp(200)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.MIDDLE
        isClickable = true
    }

    /**
     * A drop-down of [options]: tapping it opens the list over the page (under the box, or above
     * it near the bottom of the screen), so nothing below moves. The pick has a ✓; [pick] gets a
     * choice made. [current] says which one is picked now.
     */
    fun dropDown(c: Context, options: List<String>, label: (String) -> String, current: () -> String, pick: (String) -> Unit): TextView {
        val field = pickerField(c, label(current()))
        field.setOnClickListener {
            menu(c, field, options, label, current()) { o -> pick(o); field.text = "${label(o)}  ▾" }.show()
        }
        return field
    }

    /** The open list of a drop-down, hung from [anchor]. */
    fun menu(c: Context, anchor: View, options: List<String>, label: (String) -> String, current: String,
             pick: (String) -> Unit): android.widget.ListPopupWindow {
        fun dp(v: Int) = Ui.dp(c, v)
        val texts = options.map { (if (it == current) "✓  " else "     ") + label(it) }
        val adapter = object : android.widget.ArrayAdapter<String>(c, android.R.layout.simple_list_item_1, texts) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (convertView as? TextView ?: Ui.text(c, "", 15f)).apply {
                    text = getItem(position)
                    setTextColor(if (options[position] == current) Ui.ACCENT else Ui.TEXT)
                    setPadding(dp(14), dp(12), dp(18), dp(12))
                    setSingleLine()
                }
        }
        val paint = android.graphics.Paint().apply { textSize = 15f * c.resources.displayMetrics.scaledDensity }
        val widest = texts.maxOfOrNull { paint.measureText(it).toInt() } ?: 0
        return android.widget.ListPopupWindow(c).apply {
            anchorView = anchor
            setAdapter(adapter)
            isModal = true
            width = (widest + dp(40)).coerceIn(dp(140), c.resources.displayMetrics.widthPixels - dp(48))
            setDropDownGravity(Gravity.END)
            setBackgroundDrawable(Ui.rounded(Ui.CARD_ALT, dp(12).toFloat(), Ui.LINE, dp(1)))
            setOnItemClickListener { _, _, i, _ -> pick(options[i]); dismiss() }
        }
    }

    /** A text box for [value]; a number box takes digits only. */
    fun textBox(c: Context, value: String, number: Boolean, changed: (String) -> Unit) = EditText(c).apply {
        fun dp(v: Int) = Ui.dp(c, v)
        setText(value)
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        setSingleLine()
        textSize = 14f
        setTextColor(Ui.TEXT)
        background = Ui.rounded(Ui.CARD_ALT, dp(12).toFloat())
        setPadding(dp(12), dp(9), dp(12), dp(9))
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, st: Int, n: Int, after: Int) {}
            override fun onTextChanged(t: CharSequence?, st: Int, before: Int, n: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { changed(e?.toString().orEmpty()) }
        })
    }
}
