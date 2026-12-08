package app.trace.bubble

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * "Fix that" (double-tap the bubble): the last dictation as tappable words. Pick a word, type the
 * right spelling, then Fix (just here) or Fix & remember (also added to the Dictionary). Or add a
 * new word without a dictation. Plain views in an accessibility overlay that only takes the keyboard when you
 * choose to type, so the app's keyboard stays up otherwise.
 */
class FixPanel(
    private val c: Context,
    private val wm: WindowManager,
    private val lastText: String?,
    /** Words to pre-highlight as likely wrong (names, words the cleanup changed). */
    private val suspects: Set<String>,
    private val accent: Int,
    /** Likely right spellings for a word (dictionary words and names that sound like it), best first. */
    private val suggest: (String) -> List<String>,
    /** Show tokens from this index on (long field text: only the last ~40 words). */
    private val firstToken: Int = 0,
    /** (index of the word in [lastText] tokens, heard, corrected, remember) */
    private val onFix: (Int, String, String, Boolean) -> Unit,
    private val onAdd: (String, String) -> Unit,
    /** [typed] = the panel took the keyboard at some point, so the app's field should get focus back. */
    private val onClose: (typed: Boolean) -> Unit,
) {
    private val d = c.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val root = object : LinearLayout(c) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { android.util.Log.d("FixPanel", "outside touch"); close(); return true }
            return super.dispatchTouchEvent(e)
        }
    }
    private var shown = false
    private var remember = true
    /** Set once the panel has taken input focus (to type). Until then the app keeps its keyboard. */
    private var typed = false
    private lateinit var params: WindowManager.LayoutParams

    private val ink = Color.parseColor("#F2F1F6")
    private val dim = Color.parseColor("#A9A7B3")
    private val chipBg = Color.parseColor("#2A2933")

    private fun bg(color: Int, radius: Int, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); if (stroke > 0) setStroke(dp(stroke), strokeColor)
    }

    private fun text(s: String, size: Float = 15f, color: Int = ink, bold: Boolean = false) = TextView(c).apply {
        this.text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun button(s: String, filled: Boolean, onClick: () -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; setTextColor(if (filled) Color.WHITE else ink)
        background = if (filled) bg(accent, 20) else bg(Color.TRANSPARENT, 20, 1, Color.parseColor("#4A4856"))
        setPadding(dp(16), 0, dp(16), 0); minHeight = dp(40); minimumHeight = dp(40)
        setOnClickListener { onClick() }
    }

    private fun chip(s: String, selected: Boolean, outlined: Boolean, onClick: () -> Unit) =
        text(s, 15f, if (selected) Color.WHITE else ink).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = when {
                selected -> bg(accent, 14)
                outlined -> bg(chipBg, 14, 1, accent)
                else -> bg(chipBg, 14)
            }
            setOnClickListener { onClick() }
        }

    private fun field(hint: String, value: String) = EditText(c).apply {
        setText(value); this.hint = hint; setTextColor(ink); setHintTextColor(dim); setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_DONE
        background = bg(chipBg, 12); setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private val tokenRe = Regex("""[\p{L}][\p{L}'’-]*""")

    /** Debug builds: the n-th suggestion for the selected word, as if tapped. */
    private var debugPick: ((Int) -> Unit)? = null
    fun debugPickSuggestion(n: Int) = debugPick?.invoke(n)

    fun show(preselect: Int = -1, typing: Boolean = false) {
        if (shown) return
        root.orientation = LinearLayout.VERTICAL
        root.background = bg(Color.parseColor(if (app.trace.Settings.pureBlack(c)) "#0E0E10" else "#1C1B22"), 24, 1, Color.parseColor("#33313D"))
        root.setPadding(dp(18), dp(16), dp(18), dp(16))
        root.elevation = dp(12).toFloat()
        val w = minOf(c.resources.displayMetrics.widthPixels - dp(32), dp(420))
        // Not focusable: opening the panel must not take the keyboard away from the app (Nov 30 recording).
        params = WindowManager.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (c.resources.displayMetrics.heightPixels * 0.12f).toInt()
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            windowAnimations = 0
        }
        if (typing && preselect >= 0) takeKeyboard()
        render(preselect, typing = typing)
        runCatching { wm.addView(root, params); shown = true }
    }

    /** Only when you choose to type: the panel takes input focus (and the keyboard) from here on. */
    private fun takeKeyboard() {
        if (typed) return
        typed = true
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        if (shown) runCatching { wm.updateViewLayout(root, params) }
    }

    private fun render(selected: Int = -1, adding: Boolean = false, typing: Boolean = false) {
        root.removeAllViews()
        val header = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(text(if (adding) "Add a word" else "Fix a word", 18f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("✕", 18f, dim).apply { setPadding(dp(12), dp(4), dp(4), dp(4)); setOnClickListener { close() } })
        root.addView(header)

        val tokens = lastText?.let { tokenRe.findAll(it).toList() }.orEmpty()
        if (adding || tokens.isEmpty()) {
            if (!adding) root.addView(text("Nothing to fix here. You can still add a word.", 14f, dim).apply { setPadding(0, dp(6), 0, dp(10)) })
            takeKeyboard()
            val word = field("Word, as it should be written (e.g. Rae)", "")
            val sounds = field("Sounds like (optional, e.g. Ray)", "")
            root.addView(word, lp(top = 10)); root.addView(sounds, lp(top = 8))
            root.addView(row(button("Add to dictionary", true) {
                val w = word.text.toString().trim()
                if (w.isNotEmpty()) { onAdd(w, sounds.text.toString().trim()); close() }
            }), lp(top = 12))
            focus(word)
            return
        }
        root.addView(text(if (selected < 0) "Tap the word that's wrong." else "Pick the right word, or type it.", 14f, dim)
            .apply { setPadding(0, dp(4), 0, dp(10)) })

        // The text as word chips (wrapping), suspects outlined in the accent colour.
        val maxH = dp(if (selected >= 0) 140 else 220)
        val scroll = object : ScrollView(c) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
        }
        val flow = FlowLayout(c, dp(6))
        tokens.forEachIndexed { i, m ->
            if (i < firstToken) return@forEachIndexed
            flow.addView(chip(m.value, i == selected, m.value in suspects) { render(i) })
        }
        scroll.addView(flow)
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        if (selected < 0) {
            root.addView(row(button("Add a word…", false) { render(adding = true) }), lp(top = 12))
            return
        }
        val heard = tokens[selected].value
        fun go(fixed: String) {
            val f = fixed.trim()
            android.util.Log.d("FixPanel", "go remember=$remember fixed=${f.length} chars heard=${heard.length}")  // stripped in release
            if (f.isNotEmpty() && f != heard) onFix(selected, heard, f, remember)
            close()
        }
        if (!typing) {
            // One tap, no keyboard: words that sound like this one.
            val options = suggest(heard).filter { it != heard }.take(5)
            debugPick = { n -> options.getOrNull(n)?.let { go(it) } }
            if (options.isNotEmpty()) {
                root.addView(text("Did you mean", 13f, dim).apply { setPadding(0, dp(12), 0, dp(6)) })
                val sflow = FlowLayout(c, dp(6))
                options.forEach { o -> sflow.addView(chip(o, false, true) { go(o) }) }
                root.addView(sflow, LinearLayout.LayoutParams(-1, -2))
            }
        }
        val remRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cb = android.widget.CheckBox(c).apply {
            isChecked = remember; text = "Remember for next time"; setTextColor(ink)
            buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnCheckedChangeListener { _, v -> remember = v }
        }
        remRow.addView(cb)
        root.addView(remRow, lp(top = 8))
        if (typing) {
            val input = field("Right spelling", heard)
            root.addView(input, lp(top = 8))
            input.setOnEditorActionListener { _, _, _ -> go(input.text.toString()); true }
            root.addView(row(button("Fix", true) { go(input.text.toString()) }), lp(top = 12))
            focus(input, selectAll = true)
        } else {
            root.addView(row(button("Type it…", false) { takeKeyboard(); render(selected, typing = true) }), lp(top = 8))
        }
    }

    private fun row(vararg views: View) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
        views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(-2, dp(40)).apply { if (i > 0) marginStart = dp(8) }) }
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun focus(e: EditText, selectAll: Boolean = false) {
        e.post {
            e.requestFocus(); if (selectAll) e.selectAll()
            c.getSystemService(InputMethodManager::class.java)?.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun close() {
        if (!shown) return
        android.util.Log.d("FixPanel", "close typed=$typed")  // stripped in release
        shown = false
        if (typed) runCatching { c.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0) }
        runCatching { wm.removeViewImmediate(root) }
        onClose(typed)
    }

    val isShown get() = shown
}

/** Minimal wrapping row layout for the word chips. */
private class FlowLayout(c: Context, private val gap: Int) : ViewGroup(c) {
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec)
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); measureChild(v, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), hSpec)
            if (x > 0 && x + v.measuredWidth > maxW) { x = 0; y += rowH + gap; rowH = 0 }
            x += v.measuredWidth + gap; rowH = maxOf(rowH, v.measuredHeight)
        }
        setMeasuredDimension(maxW, y + rowH)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (x > 0 && x + v.measuredWidth > maxW) { x = 0; y += rowH + gap; rowH = 0 }
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            x += v.measuredWidth + gap; rowH = maxOf(rowH, v.measuredHeight)
        }
    }
}
