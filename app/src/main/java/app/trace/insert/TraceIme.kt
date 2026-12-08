package app.trace.insert

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import app.trace.service.DictationHost
import app.trace.service.DictationState
import app.trace.service.UtteranceResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Bridge so the bubble can type through the Trace keyboard when it is active. */
object TraceImeBridge {
    @Volatile var active: TraceIme? = null
    fun commit(text: String): Boolean {
        val ime = active ?: return false
        val ic = ime.currentInputConnection ?: return false
        return ic.commitText(text, 1)
    }
}

/**
 * Last-resort insertion: a minimal voice keyboard. Tap the mic (or hold it),
 * speak, and the text is committed with InputConnection.commitText().
 */
class TraceIme : InputMethodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var status: TextView
    private lateinit var mic: Button
    private val onResult: (UtteranceResult) -> Unit = { r ->
        if (r.owner == "ime" && r.text.isNotEmpty()) {
            val ic = currentInputConnection
            val before = ic?.getTextBeforeCursor(1, 0)?.toString().orEmpty()
            ic?.commitText(TextInserter.spaced(before, before.length, r.text), 1)
        }
    }

    override fun onCreate() {
        super.onCreate()
        TraceImeBridge.active = this
        DictationHost.connect()
    }

    override fun onCreateInputView(): View {
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
            setBackgroundColor(Color.parseColor("#1C1C1E"))
        }
        status = TextView(this).apply { setTextColor(Color.LTGRAY); text = "Tap to dictate"; gravity = Gravity.CENTER }
        mic = Button(this).apply {
            text = "🎙"; textSize = 26f
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#1F6FEB")) }
            setOnClickListener {
                if (DictationHost.isListening) DictationHost.stopListening() else DictationHost.startListening("ime")
            }
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        val back = Button(this).apply {
            text = "⌨"; textSize = 18f; setBackgroundColor(Color.TRANSPARENT); setTextColor(Color.WHITE)
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= 28) switchToPreviousInputMethod()
            }
        }
        val del = Button(this).apply {
            text = "⌫"; textSize = 18f; setBackgroundColor(Color.TRANSPARENT); setTextColor(Color.WHITE)
            setOnClickListener { currentInputConnection?.deleteSurroundingText(1, 0) }
        }
        row.addView(back, LinearLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt()))
        row.addView(mic, LinearLayout.LayoutParams((84 * d).toInt(), (84 * d).toInt()).apply { setMargins((24 * d).toInt(), 0, (24 * d).toInt(), 0) })
        row.addView(del, LinearLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt()))
        root.addView(status)
        root.addView(row)
        scope.launch {
            DictationHost.state.collectLatest { s ->
                status.text = when (s) {
                    is DictationState.Listening -> "Listening… tap to finish"
                    is DictationState.Processing -> "…"
                    is DictationState.Ready -> "Tap to dictate"
                    is DictationState.Loading -> "Loading speech model…"
                    is DictationState.Error -> s.message
                    else -> "Starting…"
                }
            }
        }
        return root
    }

    override fun onStartInputView(info: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        DictationHost.addResultListener(onResult)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        DictationHost.removeResultListener(onResult)
        if (DictationHost.isListening) DictationHost.cancel()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        if (TraceImeBridge.active === this) TraceImeBridge.active = null
        scope.cancel()
        super.onDestroy()
    }
}
