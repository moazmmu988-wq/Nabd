package com.moaz.nabd

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Where the orb is right now, so the cursor can go back inside it when it is done. */
object OrbPos {
    @Volatile private var cx = -1f
    @Volatile private var cy = -1f
    @Volatile private var radius = 0f

    fun set(x: Float, y: Float, r: Float) {
        cx = x
        cy = y
        radius = r
    }

    fun clear() {
        cx = -1f
        cy = -1f
        radius = 0f
    }

    /** The orb's centre, or null when the orb is not on the screen. */
    fun get(): FloatArray? = if (cx < 0f) null else floatArrayOf(cx, cy, radius)
}

/**
 * The cursor, ported from the approved preview (cursor.js / styles.css): it leaves the orb along
 * a bowed path, waits on the target while its ring closes to the target's size, taps, and goes
 * back inside the orb. Every number here is the preview's number.
 */
class CursorView(ctx: Context) : View(ctx) {

    enum class Kind { TAP, TYPE, SCROLL, MISS }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val gold = Color.parseColor("#E8C98A")
    private val blue = Color.parseColor("#6FB4FF")
    private val grey = Color.parseColor("#9AA3AE")
    private val champagneHi = Color.parseColor("#FFF3D6")
    private val ink = Color.parseColor("#0D0F14")

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /** The soft light around the cursor, so it is never lost against a busy screen. */
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        maskFilter = android.graphics.BlurMaskFilter(dp(5f), android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(9f)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val trailPath = Path()
    private val fullPath = Path()
    private val measure = PathMeasure()

    private var running = false
    private var startedAt = 0L
    private var kind = Kind.TAP
    private var stepLabel: String? = null
    private var fit = 1f
    private var fromX = 0f
    private var fromY = 0f
    private var toX = 0f
    private var toY = 0f
    private var c1x = 0f
    private var c1y = 0f
    private var c2x = 0f
    private var c2y = 0f
    private var len = 0f
    private var travel = 0f
    private var hover = 300f
    private var tapd = 150f
    private var hold = 120f
    private var back = 0f
    private var total = 0f
    private var alpha = 0f
    private var done: (() -> Unit)? = null
    private var tapFired = false

    private val ticker = object : Runnable {
        override fun run() {
            invalidate()
            if (running) handler.postDelayed(this, 16)
        }
    }

    /** True while the cursor is on its way somewhere. */
    fun busy(): Boolean = running

    /**
     * One step: leave [startX]/[startY] (the orb), land on [tx]/[ty], tap, come back.
     * [onTap] runs at the moment of the tap, [onDone] when the cursor is back inside the orb.
     */
    fun runTo(
        tx: Float,
        ty: Float,
        k: Kind,
        nodeHeight: Float,
        step: String?,
        onTap: () -> Unit,
        onDone: (() -> Unit)? = null
    ) {
        val orb = OrbPos.get()
        val sx = orb?.get(0) ?: (width * 0.85f)
        val sy = orb?.get(1) ?: (height * 0.85f)
        begin(sx, sy, tx, ty, k, nodeHeight, step, onTap, onDone)
    }

    fun begin(
        sx: Float,
        sy: Float,
        tx: Float,
        ty: Float,
        k: Kind,
        nodeHeight: Float,
        step: String?,
        onTap: () -> Unit,
        onDone: (() -> Unit)? = null
    ) {
        handler.removeCallbacksAndMessages(null)
        fromX = sx
        fromY = sy
        toX = tx
        toY = ty
        kind = k
        stepLabel = step
        done = onDone
        tapFired = false
        fit = clamp(min(nodeHeight * 0.94f, dp(48f)) / dp(22f), 1f, 2.2f)

        // A curve that bows upward, the way the preview draws it.
        val dx = tx - sx
        val dy = ty - sy
        val dist = max(1f, hypot(dx, dy))
        val dirx = dx / dist
        val diry = dy / dist
        var perpx = -diry
        var perpy = dirx
        if (perpy > 0f) { perpx = -perpx; perpy = -perpy }
        val bow = dist * 0.13f
        c1x = sx + dirx * dist * 0.16f + perpx * bow
        c1y = sy + diry * dist * 0.16f + perpy * bow
        c2x = tx - dirx * dist * 0.20f + perpx * bow * 0.55f
        c2y = ty - diry * dist * 0.20f + perpy * bow * 0.55f

        travel = clamp(360f + dist * 0.42f, 430f, 720f)
        hover = 300f
        tapd = 150f
        hold = 120f
        back = clamp(travel * 0.78f, 340f, 560f)
        total = travel + hover + tapd + hold + back

        fullPath.reset()
        fullPath.moveTo(sx, sy)
        fullPath.cubicTo(c1x, c1y, c2x, c2y, tx, ty)
        measure.setPath(fullPath, false)
        len = measure.length

        alpha = 1f
        running = true
        startedAt = SystemClock.uptimeMillis()
        handler.postDelayed({ if (!tapFired) { tapFired = true; onTap() } }, travel.toLong() + hover.toLong())
        handler.postDelayed({
            running = false
            alpha = 0f
            invalidate()
            done?.invoke()
        }, total.toLong() + 40)
        handler.post(ticker)
        invalidate()
    }

    /** The stop: a 420ms fade instead of vanishing. */
    fun fadeOut() {
        if (alpha <= 0f) return
        val from = alpha
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            interpolator = LinearInterpolator()
            addUpdateListener {
                alpha = from * (1f - it.animatedFraction)
                invalidate()
            }
            start()
        }
    }

    private fun clamp(v: Float, a: Float, b: Float) = if (v < a) a else if (v > b) b else v
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun easeOutCubic(t: Float) = 1f - (1f - t).pow(3)
    private fun easeInOutCubic(t: Float) =
        if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
    private fun easeInOutQuart(t: Float) =
        if (t < 0.5f) 8f * t * t * t * t else 1f - (-2f * t + 2f).pow(4) / 2f

    private fun bez(t: Float): FloatArray {
        val u = 1f - t
        val x = u * u * u * fromX + 3f * u * u * t * c1x + 3f * u * t * t * c2x + t * t * t * toX
        val y = u * u * u * fromY + 3f * u * u * t * c1y + 3f * u * t * t * c2y + t * t * t * toY
        return floatArrayOf(x, y)
    }

    private fun colorOf(): Int = when (kind) {
        Kind.TYPE -> blue
        Kind.SCROLL, Kind.MISS -> grey
        Kind.TAP -> gold
    }

    override fun onDraw(canvas: Canvas) {
        if (alpha <= 0f) return
        val lt = if (running) (SystemClock.uptimeMillis() - startedAt).toFloat() else total
        val tapStart = travel + hover
        val backStart = tapStart + tapd + hold
        val tapT = lt - tapStart

        var x: Float
        var y: Float
        var scale = 1f
        var headF = 0f
        var ringScale = 1f
        var spinSpeed = 300f
        var trailOp = 0f
        var ghostOp = 0f
        var headOp = 0f
        var onTarget = false

        if (lt < travel) {
            val k = clamp(lt / travel, 0f, 1f)
            val e = easeInOutCubic(k)
            val p = bez(e)
            x = p[0]; y = p[1]
            headF = e
            val birth = clamp(lt / 110f, 0f, 1f)
            scale = lerp(0.22f, 1f, easeOutCubic(birth))
            trailOp = 0.42f * clamp((k - 0.06f) / 0.3f, 0f, 1f)
            headOp = 0.9f
            spinSpeed = 340f
        } else if (lt < tapStart) {
            val k = (lt - travel) / hover
            x = toX; y = toY
            headF = 1f
            scale = lerp(1f, fit, easeOutCubic(clamp(k / 0.7f, 0f, 1f)))
            ringScale = lerp(1.3f, 1f, easeOutCubic(k))
            trailOp = lerp(0.42f, 0.26f, easeOutCubic(k))
            ghostOp = 0.14f
            headOp = lerp(0.9f, 0.45f, easeOutCubic(k))
            spinSpeed = 190f
            onTarget = true
        } else if (lt < backStart) {
            x = toX; y = toY
            headF = 1f
            ghostOp = 0.14f
            onTarget = true
            scale = when {
                tapT < 46f -> lerp(fit, fit * 0.82f, easeOutCubic(tapT / 46f))
                tapT < 140f -> lerp(fit * 0.82f, fit * 1.05f, easeOutCubic((tapT - 46f) / 94f))
                else -> lerp(fit * 1.05f, fit, easeOutCubic(clamp((tapT - 140f) / 120f, 0f, 1f)))
            }
            ringScale = 0.94f + 0.06f * easeOutCubic(clamp(tapT / 160f, 0f, 1f))
            trailOp = lerp(0.26f, 0.1f, clamp(tapT / 220f, 0f, 1f))
            headOp = lerp(0.45f, 0f, clamp(tapT / 160f, 0f, 1f))
            spinSpeed = 540f
        } else {
            val k = clamp((lt - backStart) / back, 0f, 1f)
            val e = easeInOutQuart(k)
            // The same curve, walked backwards, so the path retracts behind it.
            val u = 1f - e
            val bx = u * u * u * fromX + 3f * u * u * e * c1x + 3f * u * e * e * c2x + e * e * e * toX
            val by = u * u * u * fromY + 3f * u * u * e * c1y + 3f * u * e * e * c2y + e * e * e * toY
            x = bx; y = by
            headF = 1f - e
            scale = lerp(fit, 0.28f, easeOutCubic(k))
            trailOp = 0.1f * (1f - easeOutCubic(k))
            headOp = 0.85f * (1f - clamp(k / 0.35f, 0f, 1f))
            spinSpeed = -430f
        }

        var pulseScale = 0.75f
        var pulseOp = 0f
        if (tapT >= 0f && tapT < 340f) {
            val p = tapT / 340f
            pulseScale = 0.75f + 1.5f * easeOutCubic(p)
            pulseOp = (1f - p).pow(1.5f) * 0.95f
        }

        val color = colorOf()
        val missing = kind == Kind.MISS
        val ringR = dp(15f) * scale * ringScale
        val shown = color
        val a = alpha

        // The path: a ghost of the whole curve, the travelled part, and a bright head.
        if (trailOp > 0.01f || ghostOp > 0.01f) {
            stroke.color = color
            if (ghostOp > 0.01f) {
                stroke.strokeWidth = dp(1.6f)
                stroke.alpha = (ghostOp * a * 255).toInt().coerceIn(0, 255)
                canvas.drawPath(fullPath, stroke)
            }
            if (trailOp > 0.01f) {
                trailPath.reset()
                measure.setPath(fullPath, false)
                measure.getSegment(0f, len * clamp(headF, 0f, 1f), trailPath, true)
                stroke.strokeWidth = dp(1.6f)
                stroke.alpha = (trailOp * a * 255).toInt().coerceIn(0, 255)
                canvas.drawPath(trailPath, stroke)
            }
            if (headOp > 0.01f) {
                val head = Path()
                measure.setPath(fullPath, false)
                val headLen = dp(30f)
                val startAt = max(0f, len * clamp(headF, 0f, 1f) - headLen)
                measure.getSegment(startAt, len * clamp(headF, 0f, 1f), head, true)
                stroke.strokeWidth = dp(2.4f)
                stroke.alpha = (headOp * a * 255).toInt().coerceIn(0, 255)
                canvas.drawPath(head, stroke)
            }
        }

        // The glow first, then a dark edge for contrast, then the bright ring itself.
        glow.color = shown
        glow.strokeWidth = dp(5f)
        glow.alpha = (0.55f * a * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(x, y, ringR, glow)

        stroke.color = Color.BLACK
        stroke.strokeWidth = dp(3.6f)
        stroke.alpha = (0.32f * a * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(x, y, ringR, stroke)

        stroke.color = shown
        stroke.strokeWidth = dp(2.2f)
        stroke.alpha = ((if (missing) 0.6f else 1f) * a * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(x, y, ringR, stroke)

        // The spinning arc inside it
        if (!missing) {
            val spin = (lt / 1000f) * spinSpeed
            stroke.strokeWidth = dp(2.2f)
            stroke.alpha = (0.95f * a * 255).toInt().coerceIn(0, 255)
            stroke.color = champagneHi
            canvas.drawArc(x - ringR, y - ringR, x + ringR, y + ringR, spin - 90f, 90f, false, stroke)
            stroke.color = Color.argb((0.28f * 255).toInt(), 255, 243, 214)
            canvas.drawArc(x - ringR, y - ringR, x + ringR, y + ringR, spin, 90f, false, stroke)
        }

        // The pulse of the tap
        if (pulseOp > 0.01f) {
            stroke.strokeWidth = dp(2.6f)
            stroke.color = shown
            stroke.alpha = (pulseOp * a * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, ringR * pulseScale, stroke)
        }

        // The 3px dot in the middle
        fill.color = shown
        fill.alpha = (a * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(x, y, dp(3.2f), fill)
        fill.color = Color.WHITE
        fill.alpha = (0.9f * a * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(x, y, dp(1.4f), fill)

        // The step number, and the question mark when the target is not there
        if (missing) {
            if (onTarget) {
                text.color = grey
                text.alpha = (a * 255).toInt().coerceIn(0, 255)
                canvas.drawText("؟", x, y + dp(4f), text)
            }
        } else {
            val label = stepLabel
            if (label != null && scale > 0.5f) {
                val w = dp(14f)
                val h = dp(14f)
                val left = x - dp(8f) - w / 2f
                val top = y - dp(8f) - h / 2f
                fill.color = ink
                fill.alpha = (a * 255).toInt().coerceIn(0, 255)
                canvas.drawRoundRect(RectF(left, top, left + w, top + h), h / 2f, h / 2f, fill)
                stroke.strokeWidth = dp(1f)
                stroke.color = Color.argb((0.5f * 255).toInt(), 232, 201, 138)
                stroke.alpha = (a * 255).toInt().coerceIn(0, 255)
                canvas.drawRoundRect(RectF(left, top, left + w, top + h), h / 2f, h / 2f, stroke)
                text.color = gold
                text.alpha = (clamp((scale - 0.5f) / 0.35f, 0f, 1f) * a * 255).toInt().coerceIn(0, 255)
                canvas.drawText(label, x - dp(8f), top + h * 0.72f, text)
            }
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        running = false
        super.onDetachedFromWindow()
    }

    private fun abs0(v: Float) = abs(v)
}
