package macroforge

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.File

/**
 * After ⏹: name the recording (e.g. dungeon-map-1) and save it, or discard it. A saved recording
 * stays on the phone; Claude reads it with the connector's read_recording (docs/recording.md).
 */
class RecordingActivity : Activity() {

    private lateinit var dir: File
    private lateinit var name: EditText
    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dir = intent.getStringExtra(EXTRA_DIR)?.let { File(it) }?.takeIf { File(it, "recording.json").isFile } ?: return finish()
        val pad = (12 * resources.displayMetrics.density).toInt()
        val data = runCatching { JSONObject(File(dir, "recording.json").readText()) }.getOrNull() ?: return finish()
        val moves = data.getJSONArray("gestures")
        val labels = (0 until moves.length()).mapNotNull { moves.getJSONObject(it).optString("label").takeIf { l -> l.isNotBlank() } }
        val lines = data.optJSONArray("lines")?.length() ?: 0
        val maps = data.optJSONArray("map_views")?.length() ?: 0

        result = TextView(this).apply {
            setTextColor(Color.WHITE)
            text = buildString {
                append("Recorded ${moves.length()} moves in ${data.optLong("end_ms") / 1000}s, $lines text lines, $maps map views.")
                if (labels.isNotEmpty()) append("\nTapped: ${labels.take(12).joinToString(" › ")}")
                append("\n\nName it, e.g. <dungeon>-map-1. Claude reads it from the phone by that name.")
            }
        }
        name = EditText(this).apply {
            hint = "name, e.g. dungeon-map-1"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        val save = Button(this).apply { text = "Save"; setOnClickListener { save() } }
        val discard = Button(this).apply {
            text = "Discard"
            setOnClickListener { dir.deleteRecursively(); MacroLog.i("recording discarded"); finish() }
        }
        val saved = TextView(this).apply {
            setTextColor(Color.parseColor("#B0BEC5"))
            textSize = 12f
            val list = Recorder.list(this@RecordingActivity)
            text = if (list.isEmpty()) "" else "\nSaved recordings (a name used again is replaced): ${list.joinToString()}"
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#1E272C"))
            addView(LinearLayout(this@RecordingActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                addView(result)
                addView(name)
                addView(LinearLayout(this@RecordingActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(save)
                    addView(discard)
                })
                addView(saved)
            })
        })
    }

    // the floating buttons would sit on top of this screen's buttons
    override fun onResume() {
        super.onResume()
        InputService.instance?.showControls(false)
    }

    override fun onPause() {
        if (MacroService.capture != null) InputService.instance?.showControls(true)
        super.onPause()
    }

    private fun save() {
        val n = Recorder.suggestName(name.text.toString())
        if (!Recorder.validName(n)) {
            result.text = "Name: lowercase letters, digits, - and _ (e.g. dungeon-map-1)."
            return
        }
        try {
            Recorder.save(this, dir, n)
            finish()
        } catch (e: Exception) {
            result.text = "Could not save: ${e.message}"
        }
    }

    companion object {
        const val EXTRA_DIR = "dir"
    }
}
