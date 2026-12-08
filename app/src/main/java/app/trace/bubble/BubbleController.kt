package app.trace.bubble

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import app.trace.Settings
import app.trace.insert.InsertMethod
import app.trace.insert.TextInserter
import app.trace.service.DictationHost
import app.trace.service.DictationState
import app.trace.service.UtteranceResult
import app.trace.text.TextPipeline
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owns the bubble overlay window (TYPE_ACCESSIBILITY_OVERLAY: no "draw over
 * other apps" permission needed) and all its gestures:
 *  - tap: start; tap again (or ✓) to finish, ✕ to cancel
 *  - press and hold: talk, release to finish
 *  - drag: move; snaps to the nearest edge and remembers its height
 *  - drag onto the ✕ target at the bottom: snooze for 10 minutes (shake to undo)
 */
class BubbleController(private val svc: TraceAccessibilityService) {

    private val wm = svc.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val density = svc.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(svc).scaledTouchSlop * 1.5f
    private val inserter = TextInserter(svc)

    private var diameter = (Settings.bubbleSize(svc).dp * density).toInt()
    private val view = BubbleView(svc, diameter)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; windowAnimations = 0 }
    private var shown = false
    private var shrunk = false

    private var snoozeTarget: View? = null
    /** Names visible on screen for the current dictation (in memory only, replaced each time). */
    @Volatile private var screenNames: Set<String> = emptySet()
    /** The last dictation, for the Fix panel. */
    private var lastIns: app.trace.insert.Insertion? = null
    private var lastText: String? = null
    private var lastRaw: String? = null
    private var fixPanel: FixPanel? = null
    private var chip: View? = null
    private var lastUpAt = 0L
    private var listenStartedAt = 0L
    private var swallowUntilUp = false
    private var target: AccessibilityNodeInfo? = null
    private var holdMode = false

    private val screenW get() = svc.resources.displayMetrics.widthPixels
    private val screenH get() = svc.resources.displayMetrics.heightPixels

    private val onResult: (UtteranceResult) -> Unit = { r -> if (r.owner == "bubble") deliver(r) }

    init {
        view.setOnTouchListener(::onTouch)
        DictationHost.addResultListener(onResult)
        AutoLearn.listener = { heard, corrected, auto -> main.post { showLearnChip(heard, corrected, auto) } }
        scope.launch { DictationHost.level.collect { view.pushLevel(it) } }
        scope.launch {
            DictationHost.state.collect { s ->
                when (s) {
                    is DictationState.Listening -> if (DictationHost.owner == "bubble") setMode(BubbleMode.LISTENING)
                    is DictationState.Processing -> if (DictationHost.owner == "bubble") setMode(BubbleMode.PROCESSING)
                    is DictationState.Error -> if (view.mode != BubbleMode.IDLE) flash(s.message.take(48))
                    else -> if (view.mode == BubbleMode.LISTENING || view.mode == BubbleMode.PROCESSING) setMode(BubbleMode.IDLE)
                }
                refresh()
            }
        }
    }

    // ------------------------------------------------------------ visibility

    fun onWindowEvent() {
        main.removeCallbacks(evaluate)
        main.postDelayed(evaluate, 120)
    }

    fun refresh() = onWindowEvent()
    val isShown get() = shown

    private val evaluate = Runnable {
        if (destroyed) return@Runnable
        val busy = view.mode != BubbleMode.IDLE || DictationHost.isListening
        val snoozed = Settings.isSnoozed(svc)
        if (snoozed && !shakeRegistered) startShakeListener()
        if (!snoozed && shakeRegistered) { stopShakeListener(); SnoozeNotifier.cancel(svc) }
        val mode = Settings.bubbleMode(svc)
        val field = svc.focusedEditable()
        val keyboard = svc.keyboardVisible()
        val password = svc.lastFocusWasPassword
        // Typing = a text field has focus, or the keyboard is up (the most
        // reliable signal on OEM builds where focus isn't reported).
        val typing = (field != null || keyboard) && !password
        val want = busy || (!snoozed && when (mode) {
            app.trace.BubbleMode.OFF -> false
            app.trace.BubbleMode.ALWAYS -> !password
            app.trace.BubbleMode.TYPING -> typing
        })
        BubbleLog.note("${TraceAccessibilityService.foregroundPackage ?: "?"} · field=${if (field != null) "yes" else "no"} " +
            "keyboard=${if (keyboard) "yes" else "no"}${if (password) " PASSWORD" else ""}${if (snoozed) " snoozed" else ""} " +
            "mode=${mode.name.lowercase()} → ${if (want) "SHOW" else "hide"}")
        if (want) {
            applyColor()
            main.removeCallbacks(hideRunnable)
            if (!shown) show() else if (!dragging) placeAvoidingKeyboard()  // never move it under the finger
        } else if (shown) {
            main.removeCallbacks(hideRunnable)
            main.postDelayed(hideRunnable, 350)
        }
    }

    private val hideRunnable = Runnable { hide() }

    /** Bubble colour for the app in front (beta setting; default is today's dark bubble). */
    private fun applyColor() {
        val pkg = TraceAccessibilityService.foregroundPackage
        view.setColor(runCatching { app.trace.ui.Palette.bubbleArgb(svc, pkg) }.getOrNull())
    }

    private fun show() {
        diameter = (Settings.bubbleSize(svc).dp * density).toInt()
        view.diameterPx = diameter
        view.dockedRight = Settings.bubbleRight(svc)
        params.y = (Settings.bubbleY(svc) * screenH).toInt().coerceIn(topInset(), screenH - diameter - topInset())
        shrunk = false
        layoutX()
        placeAvoidingKeyboard(apply = false)
        runCatching { wm.addView(view, params); shown = true }.onFailure { e ->
            // The accessibility connection is gone (service being rebound): this controller is dead.
            if (e is android.view.WindowManager.BadTokenException) { android.util.Log.w("Bubble", "window token gone; bubble retired"); destroy(); return }
        }
        view.alpha = 1f
        scheduleShrink()
    }

    private fun hide() {
        if (!shown) return
        view.animate().cancel()
        // removeViewImmediate + windowAnimations = 0: MagicOS otherwise played a ~3 s exit fade that
        // left a ghost of the bubble on screen after snoozing (recording, Nov 27).
        runCatching { wm.removeViewImmediate(view) }
        view.scaleX = 1f; view.scaleY = 1f; view.alpha = 1f
        shown = false
    }

    @Volatile private var destroyed = false

    fun destroy() {
        destroyed = true
        listOf(evaluate, hideRunnable, shrinkRunnable, clearMessage, delayedStart, ringTicker, chipTimeout).forEach { main.removeCallbacks(it) }
        hide(); removeSnoozeTarget()
        stopShakeListener()
        DictationHost.removeResultListener(onResult)
        if (AutoLearn.listener != null) AutoLearn.listener = null
        fixPanel?.close(); removeChip()
        scope.cancel()
    }

    /** Lifts the bubble above the keyboard if the keyboard would cover it. */
    private fun placeAvoidingKeyboard(apply: Boolean = true) {
        val kb = svc.keyboardTop() ?: return
        val margin = (12 * density).toInt()
        if (params.y + diameter + margin > kb) {
            params.y = (kb - diameter - margin).coerceAtLeast(topInset())
            if (apply && shown) runCatching { wm.updateViewLayout(view, params) }
        }
    }

    /** Status bar + camera cutout height, plus a margin. */
    private fun topInset(): Int {
        val id = svc.resources.getIdentifier("status_bar_height", "dimen", "android")
        val sb = if (id > 0) svc.resources.getDimensionPixelSize(id) else (32 * density).toInt()
        return sb + (16 * density).toInt()
    }

    private fun layoutX() {
        val w = view.pillWidthPx
        val edge = (6 * density).toInt()
        params.x = if (view.dockedRight) screenW - w - edge else edge
        if (shrunk && view.mode == BubbleMode.IDLE) {
            params.x += if (view.dockedRight) diameter / 2 else -diameter / 2
        }
    }

    private fun setMode(m: BubbleMode) {
        view.mode = m
        if (m == BubbleMode.IDLE) view.clearLevels()
        shrunk = false
        view.alpha = 1f
        layoutX()
        if (shown) runCatching { wm.updateViewLayout(view, params) }
        scheduleShrink()
    }

    private fun scheduleShrink() {
        main.removeCallbacks(shrinkRunnable)
        if (view.mode == BubbleMode.IDLE && Settings.shrinkWhenIdle(svc)) main.postDelayed(shrinkRunnable, 4000)
    }

    private val shrinkRunnable = Runnable {
        if (view.mode != BubbleMode.IDLE || !shown) return@Runnable
        shrunk = true
        view.alpha = 0.55f
        layoutX()
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun flash(msg: String) {
        view.message = msg
        setMode(BubbleMode.MESSAGE)
        main.removeCallbacks(clearMessage)
        main.postDelayed(clearMessage, 2600)
    }

    private val clearMessage = Runnable { if (view.mode == BubbleMode.MESSAGE) { setMode(BubbleMode.IDLE); refresh() } }

    // ------------------------------------------------------------ gestures

    private var downRawX = 0f; private var downRawY = 0f
    private var downX = 0; private var downY = 0
    private var downTime = 0L
    private var dragging = false
    private var startedOnDown = false

    private val delayedStart = Runnable {
        if (!dragging && view.mode == BubbleMode.IDLE) startedOnDown = beginListening()
    }

    private fun onTouch(v: View, e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_MOVE || !dragging) android.util.Log.d("Bubble", "touch ${e.actionMasked} mode=${view.mode} " +
            "d=${(e.rawX - downRawX).toInt()},${(e.rawY - downRawY).toInt()} t=${SystemClock.uptimeMillis() - downTime} startedOnDown=$startedOnDown dragging=$dragging") // stripped in release
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val now = SystemClock.uptimeMillis()
                // Double-tap: the first tap already started the mic (no delay for normal taps); a second
                // tap right after cancels that (< 0.5 s of audio, discarded) and opens the Fix panel.
                if (now - lastUpAt < DOUBLE_TAP_MS && now - listenStartedAt < DOUBLE_TAP_MS + 400 &&
                    (view.mode == BubbleMode.LISTENING || view.mode == BubbleMode.IDLE)) {
                    main.removeCallbacks(delayedStart)
                    if (view.mode == BubbleMode.LISTENING) { DictationHost.cancel(); setMode(BubbleMode.IDLE) }
                    swallowUntilUp = true
                    openFixPanel()
                    return true
                }
                swallowUntilUp = false
                downRawX = e.rawX; downRawY = e.rawY; downX = params.x; downY = params.y
                downTime = SystemClock.uptimeMillis(); dragging = false; startedOnDown = false
                main.removeCallbacks(shrinkRunnable)
                if (shrunk) { shrunk = false; view.alpha = 1f; layoutX(); runCatching { wm.updateViewLayout(view, params) } }
                // Start the mic ~100 ms after touch-down (unless it turns into a
                // drag) so the first word is never clipped.
                if (view.mode == BubbleMode.IDLE) main.postDelayed(delayedStart, 100)
            }
            MotionEvent.ACTION_MOVE -> {
                if (swallowUntilUp) return true
                val dx = e.rawX - downRawX; val dy = e.rawY - downRawY
                // A drag can begin while idle, or early in a touch that already started the mic
                // (it starts 100 ms after touch-down): the mic is then cancelled. Later movement
                // during press-and-hold dictation is ignored, so a wobbly finger can't cancel it.
                val earlyInTouch = startedOnDown && SystemClock.uptimeMillis() - downTime < DRAG_GRACE_MS
                if (!dragging && hypot(dx, dy) > slop && (view.mode != BubbleMode.LISTENING || earlyInTouch)) {
                    dragging = true
                    main.removeCallbacks(delayedStart)
                    if (startedOnDown) { DictationHost.cancel(); startedOnDown = false; setMode(BubbleMode.IDLE) }
                    showSnoozeTarget()
                }
                if (dragging) {
                    val over = overSnoozeTarget(e.rawX, e.rawY)
                    if (over) {
                        // Magnetic ✕: the bubble snaps onto it, so it's obvious what letting go will do.
                        params.x = (targetCx - view.width / 2f).toInt(); params.y = (targetCy - view.height / 2f).toInt()
                    } else {
                        params.x = (downX + dx).toInt(); params.y = (downY + dy).toInt()
                    }
                    runCatching { wm.updateViewLayout(view, params) }
                    if (over && snoozeArmStart == 0L) snoozeArmStart = SystemClock.uptimeMillis()
                    if (!over) snoozeArmStart = 0L
                    highlightSnooze(over)
                    (snoozeTarget as? SnoozeTargetView)?.progress =
                        if (over) ((SystemClock.uptimeMillis() - snoozeArmStart).toFloat() / SNOOZE_HOLD_MS).coerceIn(0f, 1f) else 0f
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (swallowUntilUp) { swallowUntilUp = false; lastUpAt = 0L; return true }
                lastUpAt = SystemClock.uptimeMillis()
                main.removeCallbacks(delayedStart)
                val held = SystemClock.uptimeMillis() - downTime
                if (dragging) {
                    // Only snooze if the bubble was held over the ✕ long enough (ring full).
                    val snooze = overSnoozeTarget(e.rawX, e.rawY) && snoozeArmStart != 0L &&
                        SystemClock.uptimeMillis() - snoozeArmStart >= SNOOZE_HOLD_MS
                    snoozeArmStart = 0L
                    if (snooze) snoozeWithExit() else { removeSnoozeTarget(); snapToEdge() }
                    return true
                }
                when (view.mode) {
                    BubbleMode.IDLE, BubbleMode.MESSAGE -> {
                        if (!startedOnDown) startedOnDown = beginListening()
                        // Held past the threshold = push-to-talk: release finishes.
                        holdMode = startedOnDown && held >= HOLD_MS
                        if (holdMode) finish()
                    }
                    BubbleMode.LISTENING -> {
                        if (startedOnDown && held >= HOLD_MS) finish() // started by this press, held
                        else if (startedOnDown) Unit                   // first tap: keep listening
                        else if (view.hitCancel(e.x)) cancel() else finish()
                    }
                    BubbleMode.PROCESSING -> Unit
                }
            }
        }
        return true
    }

    /** Debug builds only: run the bundled clip through the bubble's full path. */
    fun debugSpeak(pcm: FloatArray) {
        if (view.mode != BubbleMode.IDLE) return
        if (beginListening(pcm)) main.postDelayed({ finish() }, pcm.size * 1000L / 16000 + 600)
    }

    /** Debug builds only: open the Fix panel as a double-tap would. */
    fun debugOpenFix(word: Int = -1, typing: Boolean = false) = openFixPanel(word, typing)
    fun debugPickSuggestion(n: Int) = fixPanel?.debugPickSuggestion(n)

    /** Debug builds only: deliver [text] as if the engine had produced it. */
    fun debugDeliver(text: String) {
        target = svc.focusedEditable()
        deliver(UtteranceResult(text, "bubble", "debug", 0, 0, 1000, 0, 0))
    }

    private fun beginListening(injected: FloatArray? = null): Boolean {
        target = svc.focusedEditable()
        listenStartedAt = SystemClock.uptimeMillis()
        screenNames = emptySet()
        Thread({ screenNames = svc.screenNames() }, "trace-context").start()
        // Load the cleanup model while you talk (it's needed only once you stop). 0.3 loaded it whenever the
        // bubble appeared, so it kept reloading every time a text field got focus after a minute idle.
        app.trace.llm.LlmClient.prewarm()
        val ok = DictationHost.startListening("bubble", injected)
        if (ok) {
            haptic(HapticFeedbackConstants.VIRTUAL_KEY)
            setMode(BubbleMode.LISTENING)
        } else {
            flash(when (val s = DictationHost.state.value) {
                is DictationState.Loading -> "Loading speech model…"
                is DictationState.Error -> s.message
                else -> "Not ready yet"
            })
        }
        return ok
    }

    private fun finish() { haptic(HapticFeedbackConstants.CONFIRM); DictationHost.stopListening() }
    private fun cancel() { haptic(HapticFeedbackConstants.REJECT); DictationHost.cancel(); setMode(BubbleMode.IDLE) }

    private fun haptic(kind: Int) { if (Settings.haptics(svc)) view.performHapticFeedback(kind) }

    private fun deliver(r: UtteranceResult) {
        val field = target?.takeIf { it.refresh() } ?: svc.focusedEditable()
        val before = field?.let { if (it.isShowingHintText) "" else it.text?.toString().orEmpty() }.orEmpty()
        val cursor = field?.textSelectionStart?.takeIf { it in 0..before.length } ?: before.length
        val names = screenNames
        val text = TextPipeline.process(svc, r.text, before.substring(0, cursor), screenNames = names)
        android.util.Log.d("Bubble", "deliver: raw ${r.text.length} chars → ${text.length} chars, field=${field != null}") // stripped in release
        if (text.isBlank()) { flash("Didn't catch that"); return }
        app.trace.data.TraceData.get(svc).recordSpeech(r.audioMs)
        val ins = inserter.insert(field, text)
        target = null
        if (ins.method == InsertMethod.FAILED) {
            copyToClipboard(text)
            flash("Copied — long-press to paste")
            return
        }
        setMode(BubbleMode.IDLE); refresh()
        AutoLearn.arm(ins)
        app.trace.data.TrainingExamples.begin(svc, r.text, ins)
        lastIns = ins; lastText = text; lastRaw = r.text
        // Names that keep coming up (on screen and in what you said) are offered in Memory → Suggestions.
        if (Settings.memoryEnabled(svc)) for (n in names) if (Regex("""\b${Regex.escape(n)}\b""").containsMatchIn(text)) {
            val k = "name|$n"; app.trace.security.SecureStore.putLong(svc, k, app.trace.security.SecureStore.getLong(svc, k) + 1)
        }
        // Optional on-device cleanup: the text is already in place; if the cleanup model
        // returns an accepted improvement quickly and the field is untouched, swap it in.
        if (Settings.cleanupModel(svc) != null) {
            val data = app.trace.data.TraceData.get(svc)
            val ctx = app.trace.llm.CleanupPrompt.Context(
                names = (names + data.memoryNames()).toList(), notes = data.relevantNotes(text))
            // Each window gets CLEANUP_WINDOW_MS; long dictations finish later and are swapped in only if
            // the field is still exactly as Trace left it (TextInserter.replace checks).
            app.trace.llm.LlmClient.clean(text, CLEANUP_WINDOW_MS, ctx) { outcome ->
                lastCleanup = outcome
                if (outcome.accepted && outcome.text != text && inserter.replace(ins, outcome.text)) {
                    val newIns = ins.copy(inserted = ins.inserted.takeWhile { it == ' ' } + outcome.text.trim(),
                        fieldAfter = ins.fieldAfter.replaceRange(ins.start, ins.start + ins.inserted.length,
                            ins.inserted.takeWhile { it == ' ' } + outcome.text.trim()))
                    AutoLearn.arm(newIns)
                    app.trace.data.TrainingExamples.replaced(newIns)
                    if (lastIns === ins) { lastIns = newIns; lastText = outcome.text }
                    data.replaceLatestHistory(text, outcome.text)
                }
            }
        }
    }

    /** Last cleanup result (for Diagnostics): accepted?, why, how long. */
    @Volatile var lastCleanup: app.trace.llm.LlmClient.Outcome? = null

    fun onTextChanged(node: android.view.accessibility.AccessibilityNodeInfo?) {
        AutoLearn.onTextChanged(svc, node)
        app.trace.data.TrainingExamples.onTextChanged(node)
    }

    // ------------------------------------------------------------ Fix panel and learn chip

    /** What the open Fix panel edits: the last dictation, or (if the field no longer has it) the field itself. */
    private var panelIns: app.trace.insert.Insertion? = null
    private var panelText: String? = null
    private var panelField: AccessibilityNodeInfo? = null

    private fun openFixPanel(preselect: Int = -1, typing: Boolean = false) {
        fixPanel?.close()
        haptic(HapticFeedbackConstants.CONFIRM)
        val wordRe = Regex("""[\p{L}][\p{L}'’-]*""")
        val field = svc.focusedEditable()
        val fieldText = field?.takeIf { !it.isShowingHintText }?.text?.toString().orEmpty()
        val last = lastText; val ins = lastIns
        // Offer the last dictation only if it's still in the field; otherwise the field's own recent words
        // (Nov 30: the panel showed an older dictation while the field held other text).
        val useLast = last != null && ins != null && (field == null || fieldText.contains(last.trim()))
        val text: String?; val firstToken: Int
        if (useLast) {
            text = last; firstToken = 0; panelIns = ins
        } else if (field != null && fieldText.isNotBlank()) {
            text = fieldText
            firstToken = maxOf(0, wordRe.findAll(fieldText).count() - 40)
            val pkg = field.packageName?.toString()
            panelIns = app.trace.insert.Insertion(
                if (app.trace.insert.TextInserter.usesPaste(svc, pkg)) InsertMethod.PASTE else InsertMethod.SET_TEXT,
                pkg, field, 0, fieldText, fieldText)
        } else { text = null; firstToken = 0; panelIns = null }
        panelText = text; panelField = field
        val tokens = text?.let { wordRe.findAll(it).map { m -> m.value }.toList() }.orEmpty()
        // Likely-wrong words: capitalised mid-sentence (names), and words the cleanup or dictionary changed.
        val rawWords = if (useLast) lastRaw?.let { wordRe.findAll(it).map { m -> m.value.lowercase() }.toSet() }.orEmpty() else emptySet()
        val suspects = tokens.filterIndexed { i, w -> (i > 0 && w[0].isUpperCase() && w != "I" && !w.startsWith("I'")) || (rawWords.isNotEmpty() && w.lowercase() !in rawWords) }.toSet()
        val data = app.trace.data.TraceData.get(svc)
        val candidates = (data.dictionaryWords() + data.memoryNames() + screenNames).distinct()
        fixPanel = FixPanel(svc, wm, text, suspects, app.trace.ui.Palette.accentArgb(svc),
            suggest = { w -> app.trace.data.NameFixer.suggest(w, candidates) },
            firstToken = firstToken,
            onFix = { index, heard, fixed, remember -> applyFix(index, heard, fixed, remember) },
            onAdd = { word, sounds ->
                data.launch { app.trace.data.Learning.remember(svc, sounds, word, "panel") }
                flash("Added “$word”")
            },
            onClose = { typed -> fixPanel = null; if (typed) giveFocusBack(); refresh() },
        ).also { it.show(preselect, typing) }
    }

    /** After typing in the panel, put the cursor (and the keyboard) back in the app's field. */
    private fun giveFocusBack() {
        val f = panelField ?: return
        main.postDelayed({
            if (!f.refresh()) return@postDelayed
            f.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            main.postDelayed({ if (!svc.keyboardVisible()) f.performAction(AccessibilityNodeInfo.ACTION_CLICK) }, 250)
        }, 120)
    }

    private fun applyFix(index: Int, heard: String, fixed: String, remember: Boolean) {
        val ins = panelIns; val text = panelText
        if (remember) app.trace.data.TraceData.get(svc).launch { app.trace.data.Learning.remember(svc, heard, fixed, "panel") }
        if (ins == null || text == null) return
        val m = Regex("""[\p{L}][\p{L}'’-]*""").findAll(text).elementAtOrNull(index) ?: return
        val newText = text.replaceRange(m.range, fixed)
        val dictated = ins === lastIns
        // Let focus settle in the app's field before editing it.
        main.postDelayed({
            val ok = inserter.replace(ins, newText)
            android.util.Log.d("Bubble", "fix applied=$ok")  // stripped in release
            if (ok) {
                val lead = ins.inserted.takeWhile { it == ' ' }
                val newIns = ins.copy(inserted = lead + newText.trim(),
                    fieldAfter = ins.fieldAfter.replaceRange(ins.start, ins.start + ins.inserted.length, lead + newText.trim()))
                if (dictated) {
                    lastIns = newIns; lastText = newText
                    app.trace.data.TraceData.get(svc).replaceLatestHistory(text, newText)
                }
                flash(if (remember) "Fixed · remembered" else "Fixed")
            } else flash(if (remember) "Remembered (text changed, not edited)" else "Text changed: not edited")
        }, 250)
    }

    /** A small pill next to the bubble: "Ray → Rae? Remember" or "Learned Ray → Rae · Undo". */
    private fun showLearnChip(heard: String, corrected: String, auto: Boolean) {
        if (!shown) { if (!auto) SnoozeNotifier.offerWord(svc, heard, corrected); return }
        removeChip()
        val label = if (auto) "Learned $heard → $corrected · Undo" else "$heard → $corrected? Remember"
        val tv = TextView(svc).apply {
            text = label; setTextColor(android.graphics.Color.WHITE); textSize = 14f
            setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(app.trace.ui.Palette.accentArgb(svc)); cornerRadius = 20 * density
            }
            elevation = 8 * density
            setOnClickListener {
                val c = svc
                if (auto) app.trace.data.TraceData.get(c).launch { app.trace.data.Learning.forget(c, heard, corrected) }
                else app.trace.data.TraceData.get(c).launch { app.trace.data.Learning.remember(c, heard, corrected, "fix") }
                removeChip()
                flash(if (auto) "Forgot $corrected" else "Remembered $corrected")
            }
        }
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or (if (view.dockedRight) Gravity.END else Gravity.START)
            x = (12 * density).toInt(); y = (params.y - 52 * density).toInt().coerceAtLeast(topInset()); windowAnimations = 0
        }
        runCatching { wm.addView(tv, lp); chip = tv }
        main.removeCallbacks(chipTimeout); main.postDelayed(chipTimeout, CHIP_MS)
    }

    private val chipTimeout = Runnable { removeChip() }
    private fun removeChip() { chip?.let { runCatching { wm.removeViewImmediate(it) } }; chip = null }

    private fun copyToClipboard(text: String) {
        val cm = svc.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Trace dictation", text).apply {
            description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        })
    }

    // ------------------------------------------------------------ drag, snap, snooze

    private fun snapToEdge() {
        val center = params.x + view.width / 2
        view.dockedRight = center > screenW / 2
        params.y = params.y.coerceIn(topInset(), screenH - diameter - (24 * density).toInt())
        layoutX()
        runCatching { wm.updateViewLayout(view, params) }
        Settings.setBubblePos(svc, params.y / screenH.toFloat(), view.dockedRight)
        scheduleShrink()
    }

    /**
     * The snooze drop target: always a true circle (drawn by hand, so no OEM styling can reshape it).
     * Its window is larger than the circle so growing on hover never gets cropped into a rounded
     * square (the bug in the Nov 27 recording); the circle's size is animated in onDraw, not by scaling the view.
     */
    private class SnoozeTargetView(c: android.content.Context, private val baseRadius: Float) : View(c) {
        var hot = false
            set(v) {
                if (v == field) return
                field = v
                grow.cancel(); grow.setFloatValues(scale, if (v) HOT_SCALE else 1f); grow.start()
                invalidate()
            }
        /** 0..1: how long the bubble has been held over the target (snoozes at 1). */
        var progress = 0f
            set(v) { if (v != field) { field = v; invalidate() } }
        private var scale = 1f
        private val grow = android.animation.ValueAnimator().apply {
            duration = 120
            addUpdateListener { scale = it.animatedValue as Float; invalidate() }
        }
        private val d = c.resources.displayMetrics.density
        private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; style = android.graphics.Paint.Style.STROKE
            strokeWidth = 3.2f * d; strokeCap = android.graphics.Paint.Cap.ROUND
        }
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val x = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; style = android.graphics.Paint.Style.STROKE
            strokeWidth = 2.6f * d; strokeCap = android.graphics.Paint.Cap.ROUND
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val r = baseRadius * scale; val cx = width / 2f; val cy = height / 2f
            fill.color = if (hot) android.graphics.Color.parseColor("#E5484D") else android.graphics.Color.argb(215, 40, 40, 44)
            c.drawCircle(cx, cy, r, fill)
            val s = baseRadius * 0.32f
            c.drawLine(cx - s, cy - s, cx + s, cy + s, x)
            c.drawLine(cx - s, cy + s, cx + s, cy - s, x)
            if (progress > 0f) {
                val ri = r - ring.strokeWidth
                c.drawArc(cx - ri, cy - ri, cx + ri, cy + ri, -90f, 360f * progress, false, ring)
            }
        }
        companion object { const val HOT_SCALE = 1.18f }
    }

    private val targetCx get() = screenW / 2f
    private val targetCy get() = screenH - (96 + 32) * density

    private fun showSnoozeTarget() {
        if (snoozeTarget != null) return
        val radius = 32 * density
        val win = (radius * 2 * 1.5f).toInt()   // room for the hover growth and the ring
        val t = SnoozeTargetView(svc, radius)
        val lp = WindowManager.LayoutParams(win, win, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START; windowAnimations = 0
            x = (targetCx - win / 2f).toInt(); y = (targetCy - win / 2f).toInt()
        }
        runCatching { wm.addView(t, lp); snoozeTarget = t }
    }

    private fun overSnoozeTarget(rx: Float, ry: Float): Boolean = hypot(rx - targetCx, ry - targetCy) < 72 * density

    private var snoozeHotNow = false
    /** Fills the ring while the finger is held still over the ✕ (no MOVE events then). */
    private val ringTicker = object : Runnable {
        override fun run() {
            val t = snoozeTarget as? SnoozeTargetView ?: return
            if (!snoozeHotNow || snoozeArmStart == 0L) return
            t.progress = ((SystemClock.uptimeMillis() - snoozeArmStart).toFloat() / SNOOZE_HOLD_MS).coerceIn(0f, 1f)
            if (t.progress < 1f) main.postDelayed(this, 16)
        }
    }
    private fun highlightSnooze(on: Boolean) {
        val t = snoozeTarget as? SnoozeTargetView ?: return
        if (on == snoozeHotNow) return
        snoozeHotNow = on
        t.hot = on
        main.removeCallbacks(ringTicker)
        if (on) main.post(ringTicker)
        if (on) haptic(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE)
    }

    private fun removeSnoozeTarget() {
        snoozeTarget?.let { it.animate().cancel(); runCatching { wm.removeViewImmediate(it) } }
        snoozeTarget = null; snoozeHotNow = false
    }

    private var snoozeArmStart = 0L

    /** Our own short exit: the bubble shrinks into the ✕ (150 ms), the ✕ fades (150 ms), both gone. */
    private fun snoozeWithExit() {
        val t = snoozeTarget
        view.animate().cancel()
        view.animate().scaleX(0.3f).scaleY(0.3f).alpha(0f).setDuration(150).withEndAction {
            snooze()
            if (t != null) t.animate().alpha(0f).setDuration(150).withEndAction { removeSnoozeTarget() }.start()
            else removeSnoozeTarget()
        }.start()
        // Safety net if an animation never ends (view detached, animator disabled in developer options).
        main.postDelayed({ if (shown && Settings.isSnoozed(svc)) hide(); removeSnoozeTarget() }, 800)
    }

    private fun snooze() {
        val until = System.currentTimeMillis() + SNOOZE_MS
        Settings.setSnoozedUntil(svc, until)
        hide()
        startShakeListener()
        SnoozeNotifier.show(svc, until)
        main.postDelayed({ refresh() }, SNOOZE_MS + 500)
    }

    fun unsnooze() {
        Settings.setSnoozedUntil(svc, 0)
        stopShakeListener()
        SnoozeNotifier.cancel(svc)
        refresh()
    }

    private val sensors = svc.getSystemService(SensorManager::class.java)
    private var lastShake = 0L
    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
            if (g > 2.6f) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastShake in 120..800) unsnooze()
                lastShake = now
            }
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    private var shakeRegistered = false
    private fun startShakeListener() {
        if (shakeRegistered) return
        sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { shakeRegistered = sensors.registerListener(shakeListener, it, SensorManager.SENSOR_DELAY_UI) }
    }
    private fun stopShakeListener() { sensors?.unregisterListener(shakeListener); shakeRegistered = false }

    companion object {
        const val HOLD_MS = 400L
        const val SNOOZE_MS = 10 * 60 * 1000L
        const val DRAG_GRACE_MS = 1_000L
        const val DOUBLE_TAP_MS = 350L
        const val CHIP_MS = 8_000L
        const val SNOOZE_HOLD_MS = 600L
        /** How long the cleanup model may take before the inserted text is kept as is. */
        const val CLEANUP_WINDOW_MS = 3_000L
    }
}
