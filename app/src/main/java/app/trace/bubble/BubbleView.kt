package app.trace.bubble

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class BubbleMode { IDLE, LISTENING, PROCESSING, MESSAGE }

/**
 * The floating dictation bubble, drawn by hand so it stays light.
 *  IDLE        a round button with a mic glyph
 *  LISTENING   a pill: ✕ (cancel) · live waveform · ✓ (finish)
 *  PROCESSING  a pill with pulsing dots
 *  MESSAGE     a pill with a short status (e.g. "Copied — paste it")
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context, var diameterPx: Int) : View(context) {

    var mode = BubbleMode.IDLE
        set(v) { field = v; requestLayout(); invalidate(); syncAnim() }
    var message = ""
        set(v) { field = v; requestLayout(); invalidate() }
    /** Pill grows to the left when docked on the right edge. */
    var dockedRight = true

    private val density = resources.displayMetrics.density
    private val levels = FloatArray(BARS)
    private var levelIdx = 0
    private var phase = 0f

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DEFAULT_BG }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = Color.argb(70, 255, 255, 255) }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.2f * density }
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
    private val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 255, 255) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13 * density }

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; if (mode != BubbleMode.IDLE) invalidate() }
    }

    fun pushLevel(rms: Float) {
        // Map speech RMS (~0.005..0.2) to 0..1 on a log-ish curve.
        val v = min(1f, max(0f, (kotlin.math.ln(rms + 1e-4f) + 7.5f) / 5.5f))
        levels[levelIdx] = v
        levelIdx = (levelIdx + 1) % BARS
        if (mode == BubbleMode.LISTENING) invalidate()
    }

    fun clearLevels() { levels.fill(0f) }

    val pillWidthPx: Int get() = when (mode) {
        BubbleMode.IDLE -> diameterPx
        BubbleMode.MESSAGE -> min((text.measureText(message) + diameterPx * 1.2f).toInt(), (280 * density).toInt())
        else -> (diameterPx * 3.6f).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(pillWidthPx, diameterPx)

    /**
     * The looping animation (processing dots) runs only while processing. 0.3 ran it whenever the bubble
     * was on screen, waking Trace's main thread on every display frame (up to 120 Hz) even when idle.
     */
    private fun syncAnim() {
        val want = isAttachedToWindow && mode == BubbleMode.PROCESSING
        if (want && !anim.isStarted) anim.start() else if (!want && anim.isStarted) anim.cancel()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); syncAnim() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    /** Which control a tap at x hits while the pill is showing. */
    fun hitCancel(x: Float) = mode == BubbleMode.LISTENING && x < height * 1.1f

    private var bgAnim: android.animation.ValueAnimator? = null
    private var currentBg = DEFAULT_BG

    /**
     * Bubble colour (beta). [argb] null = the default dark bubble. Coloured bubbles use tone 40 of the
     * colour (white icon, ≥ 4.5:1), and the ✓ becomes a translucent white circle so it still stands out.
     * Fades over 200 ms so switching apps doesn't flash.
     */
    fun setColor(argb: Int?) {
        val target = argb?.let { (it and 0x00FFFFFF) or (0xF5 shl 24) } ?: DEFAULT_BG
        if (target == currentBg) return
        bgAnim?.cancel()
        val from = bg.color
        currentBg = target
        // Mic and marks: white, or near-black on light colours (Snapchat yellow, the light bubble for black brands).
        val fg = if (argb == null) Color.WHITE else app.trace.ui.Palette.onColor(argb)
        val dark = fg != Color.WHITE
        white.color = fg; stroke.color = fg; text.color = fg
        muted.color = if (dark) Color.argb(50, 0, 0, 0) else Color.argb(60, 255, 255, 255)
        ring.color = if (dark) Color.argb(90, 0, 0, 0) else Color.argb(70, 255, 255, 255)
        accent.color = if (argb == null) ACCENT else if (dark) Color.argb(60, 0, 0, 0) else Color.argb(90, 255, 255, 255)
        bgAnim = android.animation.ValueAnimator.ofArgb(from, target).apply {
            duration = 200
            addUpdateListener { bg.color = it.animatedValue as Int; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = h / 2
        val pill = RectF(0f, 0f, w, h)
        c.drawRoundRect(pill, r, r, bg)
        c.drawRoundRect(RectF(1f, 1f, w - 1, h - 1), r, r, ring)
        when (mode) {
            BubbleMode.IDLE -> drawMic(c, w / 2, h / 2, h * 0.36f)
            BubbleMode.LISTENING -> {
                // ✕ on the left
                val cx1 = r; val cy = r; val s = h * 0.13f
                c.drawCircle(cx1, cy, r * 0.72f, muted)
                c.drawLine(cx1 - s, cy - s, cx1 + s, cy + s, stroke)
                c.drawLine(cx1 - s, cy + s, cx1 + s, cy - s, stroke)
                // ✓ on the right
                val cx2 = w - r
                c.drawCircle(cx2, cy, r * 0.72f, accent)
                val p = Path().apply { moveTo(cx2 - s * 1.1f, cy); lineTo(cx2 - s * 0.25f, cy + s * 0.85f); lineTo(cx2 + s * 1.2f, cy - s * 0.8f) }
                c.drawPath(p, stroke)
                // waveform in between
                val left = h * 1.05f; val right = w - h * 1.05f
                val bw = (right - left) / BARS
                for (i in 0 until BARS) {
                    val v = levels[(levelIdx + i) % BARS]
                    val bh = max(h * 0.08f, v * h * 0.62f)
                    val x = left + i * bw + bw / 2
                    c.drawRoundRect(RectF(x - bw * 0.28f, cy - bh / 2, x + bw * 0.28f, cy + bh / 2), bw, bw, white)
                }
            }
            BubbleMode.PROCESSING -> {
                for (i in 0 until 3) {
                    val t = (phase * 2f * Math.PI.toFloat()) - i * 0.9f
                    val a = 0.35f + 0.65f * (0.5f + 0.5f * sin(t))
                    white.alpha = (a * 255).toInt()
                    c.drawCircle(w / 2 + (i - 1) * h * 0.38f, h / 2, h * 0.09f, white)
                }
                white.alpha = 255
            }
            BubbleMode.MESSAGE -> {
                drawMic(c, r, r, h * 0.28f)
                val tx = h * 0.95f
                val avail = w - tx - r * 0.6f
                var m = message
                while (text.measureText(m) > avail && m.length > 4) m = m.dropLast(2) + "…"
                c.drawText(m, tx, h / 2 + text.textSize * 0.35f, text)
            }
        }
    }

    private fun drawMic(c: Canvas, cx: Float, cy: Float, size: Float) {
        val bw = size * 0.42f
        c.drawRoundRect(RectF(cx - bw / 2, cy - size * 0.62f, cx + bw / 2, cy + size * 0.12f), bw, bw, white)
        val arc = RectF(cx - size * 0.42f, cy - size * 0.45f, cx + size * 0.42f, cy + size * 0.38f)
        stroke.strokeWidth = 1.8f * density
        c.drawArc(arc, 20f, 140f, false, stroke)
        c.drawLine(cx, cy + size * 0.38f, cx, cy + size * 0.62f, stroke)
        stroke.strokeWidth = 2.2f * density
    }

    companion object {
        const val BARS = 18
        val ACCENT = Color.parseColor("#6E56CF")
        val DEFAULT_BG = Color.argb(240, 24, 24, 28)
    }
}
