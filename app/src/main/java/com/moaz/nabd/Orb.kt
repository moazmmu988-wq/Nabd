package com.moaz.nabd

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** The six states the preview exposes. */
enum class OrbState(val label: String) {
    IDLE("اضغط على النَبْض وتكلم أو جرّب أمر"),
    LISTENING("أسمعك الآن…"),
    THINKING("جاري فهم الأمر…"),
    SPEAKING("نَبْض يرد عليك"),
    SUCCESS("تم التنفيذ بنجاح"),
    ERROR("لم أفهم الأمر بدقة");

    val accent: Color
        get() = when (this) {
            IDLE -> Gold
            LISTENING -> GoldLight
            THINKING -> Amber
            SPEAKING -> Cream
            SUCCESS -> Success
            ERROR -> Danger
        }

    val labelColor: Color
        get() = when (this) {
            LISTENING -> GoldLight
            SUCCESS -> Success
            ERROR -> Danger
            else -> Muted
        }
}

/**
 * The approved animation, ported from the preview's own code (app.js / styles.css) and not
 * from a description of it: every number below is the number the preview uses.
 */
private enum class Beat { CALM, HEART, BREATH, VOICE, NONE }

private class Mode(
    val arcSpeed: Float,
    val arcOp: Float,
    val beat: Beat,
    val glow: Float,
    val rib: Float,
    val ribdur: Float,
    val tint: Color?,
    val shake: Boolean = false
)

private fun modeOf(s: OrbState): Mode = when (s) {
    OrbState.IDLE -> Mode(45f, 0.55f, Beat.CALM, 0.16f, 0.42f, 40f, null)
    OrbState.LISTENING -> Mode(138f, 0.95f, Beat.HEART, 0.50f, 0.75f, 18f, null)
    OrbState.THINKING -> Mode(300f, 1.00f, Beat.BREATH, 0.30f, 0.60f, 9f, null)
    OrbState.SPEAKING -> Mode(106f, 0.90f, Beat.VOICE, 0.45f, 0.85f, 12f, null)
    OrbState.SUCCESS -> Mode(0f, 0.90f, Beat.NONE, 0.80f, 0.55f, 30f, Color(0x8C, 0xD6, 0x96, 0x33))
    OrbState.ERROR -> Mode(14f, 0.85f, Beat.NONE, 0.70f, 0.35f, 46f, Color(0xE8, 0x70, 0x50, 0x38), shake = true)
}

/**
 * The motion, frame for frame: the phase, the beat, the travelling gold arc and the two ribbon
 * groups all advance exactly as the preview's requestAnimationFrame loop does.
 */
class OrbMotion {
    var pressed = false

    /** Milliseconds since the motion started, the same clock the preview reads. */
    var clock = 0f
        private set

    var arcAngle = 0f
        private set

    private var state = OrbState.IDLE

    fun tap() { /* the tap itself is drawn by the cursor in the preview */ }

    fun step(dtMs: Float, s: OrbState) {
        state = s
        clock += dtMs
        val m = modeOf(s)
        arcAngle = (arcAngle + m.arcSpeed * dtMs / 1000f) % 360f
    }

    fun frame(s: OrbState = state): OrbFrame {
        val m = modeOf(s)
        val b = beat(clock, m.beat)
        val amp = when (m.beat) {
            Beat.HEART -> 0.052f * b
            Beat.CALM -> 0.016f * b
            Beat.BREATH -> 0.024f * b
            Beat.VOICE -> 0.030f * b
            Beat.NONE -> 0f
        }
        val glowAdd = when (m.beat) {
            Beat.HEART -> 0.38f * b
            Beat.VOICE -> 0.22f * b
            else -> 0.05f * b
        }
        val extra = if (m.shake) sin(clock / 55f) * 3.2f else 0f
        val ribA = (clock / (m.ribdur * 1000f) * 360f) % 360f
        val ribB = -(clock / (m.ribdur * 1000f * 1.55f) * 360f) % 360f
        return OrbFrame(
            state = s,
            beat = b,
            scale = if (pressed) 0.92f else 1f + amp,
            glow = min(1f, m.glow + glowAdd),
            arcAngle = arcAngle + extra,
            arcOp = m.arcOp,
            rib = m.rib,
            ribA = ribA,
            ribB = ribB,
            tint = m.tint,
            clock = clock
        )
    }

    companion object {
        const val BEAT_MS = 1100f

        private fun easeOutQuad(t: Float) = 1f - (1f - t) * (1f - t)

        /** One strike of the heart: attack over [atk], decay over [dec], from [start]. */
        private fun pulse(p: Float, start: Float, atk: Float, dec: Float, amp: Float): Float {
            val x = p - start
            if (x < 0f) return 0f
            if (x < atk) return amp * easeOutQuad(x / atk)
            val y = (x - atk) / dec
            if (y >= 1f) return 0f
            return amp * (1f - y).pow(2.2f)
        }

        /** The beat envelope the preview draws, at [ms] since the motion started. */
        private fun beat(ms: Float, kind: Beat): Float = when (kind) {
            Beat.CALM -> 0.5f - 0.5f * cos(((ms % 2600f) / 2600f) * 2f * PI.toFloat())
            Beat.BREATH -> 0.5f - 0.5f * cos(((ms % 2400f) / 2400f) * 2f * PI.toFloat())
            Beat.VOICE -> {
                val s = sin(ms / 137f) * 0.42f + sin(ms / 61f + 1.7f) * 0.3f +
                    sin(ms / 233f + 0.6f) * 0.22f + sin(ms / 33f) * 0.08f
                (0.55f + s).coerceIn(0f, 1f)
            }
            Beat.HEART -> {
                val p = ms % BEAT_MS
                min(1.15f, pulse(p, 0f, 88f, 300f, 1f) + pulse(p, 232f, 66f, 205f, 0.44f))
            }
            Beat.NONE -> 0f
        }

        /** Deterministic snapshot: the orb exactly [tMs] after it started, for the tests. */
        fun at(state: OrbState, tMs: Long, pressed: Boolean = false): OrbFrame {
            val m = OrbMotion()
            m.pressed = pressed
            var left = tMs.toFloat()
            while (left > 0f) {
                val dt = min(left, 1000f)
                m.step(dt, state)
                left -= dt
            }
            return m.frame(state)
        }
    }
}

data class OrbFrame(
    val state: OrbState,
    val beat: Float,
    val scale: Float,
    val glow: Float,
    val arcAngle: Float,
    val arcOp: Float,
    val rib: Float,
    val ribA: Float,
    val ribB: Float,
    val tint: Color?,
    val clock: Float
)

/** The preview draws the orb in a 70px box; every length below is in those pixels. */
private const val PREVIEW_R = 35f

private val SPHERE_STOPS = listOf(
    0f to Color(0xFF12161D),
    0.52f to Color(0xFF080A0F),
    1f to Color(0xFF020306)
)

fun DrawScope.drawOrb(f: OrbFrame, c: Offset, r: Float) {
    val k = r / PREVIEW_R
    scale(f.scale, pivot = c) {
        // Halo: inset -46%, radial to 64%, blurred
        val halo = r * 1.92f
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color(0xFF, 0xDE, 0x9E).copy(alpha = 0.8f * f.glow),
                0.34f to Color(0xFF, 0xC9, 0x6E).copy(alpha = 0.26f * f.glow),
                0.64f to Color.Transparent,
                1f to Color.Transparent,
                center = c,
                radius = halo
            ),
            radius = halo,
            center = c
        )

        // The shadow it floats on
        drawOval(
            brush = Brush.radialGradient(
                0f to Color.Black.copy(alpha = 0.62f),
                0.45f to Color.Black.copy(alpha = 0.28f),
                0.72f to Color.Transparent,
                center = Offset(c.x, c.y + r * 1.03f),
                radius = r * 0.88f
            ),
            topLeft = Offset(c.x - r * 0.88f, c.y + r * 0.83f),
            size = Size(r * 1.76f, r * 0.4f)
        )

        // Obsidian glass
        drawCircle(
            brush = Brush.radialGradient(
                *SPHERE_STOPS.toTypedArray(),
                center = Offset(c.x, c.y - r * 0.12f),
                radius = r * 1.41f
            ),
            radius = r,
            center = c
        )

        // Gold ribbons inside the glass, two groups turning against each other. The glass clips
        // them, the way the preview's overflow:hidden does, and they are drawn 24% wider than it.
        val glass = Path().apply {
            addOval(Rect(c.x - r, c.y - r, c.x + r, c.y + r))
        }
        clipPath(glass) {
            drawRibbons(f, c, r, k, f.ribA, first = true)
            drawRibbons(f, c, r, k, f.ribB, first = false)
        }

        // Bottom warmth and the inner shadow of the glass
        drawOval(
            brush = Brush.radialGradient(
                0f to Color(0xE8, 0xC9, 0x8A).copy(alpha = 0.20f),
                0.62f to Color(0xB8, 0x89, 0x4A).copy(alpha = 0f),
                1f to Color.Transparent,
                center = Offset(c.x + r * 0.48f, c.y + r * 0.8f),
                radius = r * 0.9f
            ),
            topLeft = Offset(c.x - r * 0.5f, c.y + r * 0.1f),
            size = Size(r * 1.96f, r * 1.0f)
        )
        drawCircle(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.62f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.9f),
                startY = c.y - r,
                endY = c.y + r
            ),
            radius = r,
            center = c
        )

        // A success or an error tints the whole glass
        f.tint?.let { t ->
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.Transparent,
                    0.55f to Color.Transparent,
                    1f to t,
                    center = c,
                    radius = r
                ),
                radius = r,
                center = c
            )
        }

        // The specular highlight, fixed to the upper left of the glass
        drawOval(
            brush = Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.22f),
                0.34f to Color.White.copy(alpha = 0.06f),
                0.62f to Color.Transparent,
                1f to Color.Transparent,
                center = Offset(c.x - r * 0.38f, c.y - r * 0.66f),
                radius = r * 0.92f
            ),
            topLeft = Offset(c.x - r * 0.92f, c.y - r * 1.06f),
            size = Size(r * 1.84f, r * 1.28f)
        )

        // 36 ticks round the rim, every third one longer
        for (i in 0 until 36) {
            val a = (i * 10f - 90f) * PI.toFloat() / 180f
            val major = i % 3 == 0
            val r1 = r * ((if (major) 40.5f else 42.5f) / 50f)
            val r2 = r * (46.5f / 50f)
            drawLine(
                color = if (major) Color(0xFF, 0xF3, 0xD6).copy(alpha = 0.85f * 0.42f)
                else Color(0xE8, 0xC9, 0x8A).copy(alpha = 0.5f * 0.42f),
                start = Offset(c.x + cos(a) * r1, c.y + sin(a) * r1),
                end = Offset(c.x + cos(a) * r2, c.y + sin(a) * r2),
                strokeWidth = (if (major) 1.1f else 0.8f) * k,
                cap = StrokeCap.Round
            )
        }

        // The gold arc: a 110 degree comet that never stops, faster in every busier state
        drawArcComet(f, c, r, k)

        // The champagne bezel, fixed
        rotate(110f, pivot = c) {
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(
                        Color(0xFF5A4520), Color(0xFFC79A55), Color(0xFFE8C98A), Color(0xFFFFF6E0),
                        Color(0xFFD9B25A), Color(0xFF6B5024), Color(0xFFA9843F), Color(0xFFF3DFB0),
                        Color(0xFF5A4520)
                    ),
                    center = c
                ),
                radius = r - 0.9f * k,
                center = c,
                style = Stroke(width = 1.8f * k)
            )
        }

        // The state's own mark inside the glass
        drawMark(f, c, r, k)
    }
}

/** One gold ribbon: a cubic curve, then a second one continuing it, in the preview's 100x100 box. */
private class Ribbon(val pts: FloatArray, val w: Float, val a: Float)

private val RIBBONS_A = listOf(
    Ribbon(
        floatArrayOf(6f, 64f, 24f, 46f, 38f, 72f, 56f, 50f, 80f, 24f, 96f, 40f),
        4.4f, 0.95f
    ),
    Ribbon(
        floatArrayOf(10f, 33f, 28f, 53f, 44f, 24f, 62f, 43f, 84f, 63f, 97f, 55f),
        2.8f, 0.62f
    )
)

private val RIBBONS_B = listOf(
    Ribbon(
        floatArrayOf(18f, 82f, 33f, 58f, 50f, 78f, 64f, 56f, 79f, 42f, 92f, 48f),
        2.6f, 0.55f
    ),
    Ribbon(
        floatArrayOf(4f, 52f, 22f, 66f, 40f, 40f, 58f, 62f, 78f, 74f, 95f, 64f),
        1.8f, 0.38f
    )
)

private fun DrawScope.drawRibbons(f: OrbFrame, c: Offset, r: Float, k: Float, angle: Float, first: Boolean) {
    val alpha = 0.55f * f.rib
    if (alpha <= 0.01f) return
    rotate(angle, pivot = c) {
        for (rib in if (first) RIBBONS_A else RIBBONS_B) {
            val p = rib.pts
            val path = Path()
            path.moveTo(px(p[0], c, r), py(p[1], c, r))
            path.cubicTo(px(p[2], c, r), py(p[3], c, r), px(p[4], c, r), py(p[5], c, r), px(p[6], c, r), py(p[7], c, r))
            // The preview's S command: the first control point mirrors the one before it.
            val rx = 2f * p[6] - p[4]
            val ry = 2f * p[7] - p[5]
            path.cubicTo(px(rx, c, r), py(ry, c, r), px(p[8], c, r), py(p[9], c, r), px(p[10], c, r), py(p[11], c, r))
            val w = rib.w * 2f * r * RIB_BOX / 100f * 0.72f
            val a = alpha * rib.a
            val brush = Brush.linearGradient(
                0f to Color.Transparent,
                0.34f to Color(0xFF, 0xEF, 0xC6).copy(alpha = a),
                0.62f to Color(0xF0, 0xCE, 0x84).copy(alpha = a * 0.85f),
                1f to Color(0xC9, 0xA2, 0x27).copy(alpha = 0f),
                start = Offset(px(0f, c, r), py(20f, c, r)),
                end = Offset(px(100f, c, r), py(80f, c, r))
            )
            // The preview blurs these by 0.9px: a wider, fainter pass underneath does the same.
            drawPath(path, brush, alpha = 0.18f, style = Stroke(width = w * 1.6f, cap = StrokeCap.Round))
            drawPath(path, brush, alpha = 1f, style = Stroke(width = w, cap = StrokeCap.Round))
        }
    }
}

private const val RIB_BOX = 1.24f

private fun px(x: Float, c: Offset, r: Float) = c.x - r * RIB_BOX + x / 100f * 2f * r * RIB_BOX
private fun py(y: Float, c: Offset, r: Float) = c.y - r * RIB_BOX + y / 100f * 2f * r * RIB_BOX

/** The comet: transparent for 250 degrees, then it fades up to a solid white-gold tip. */
private fun DrawScope.drawArcComet(f: OrbFrame, c: Offset, r: Float, k: Float) {
    // The preview draws this on the sphere and clips it, so only the inside half shows.
    val radius = r - 1.15f * k
    val width = 2.3f * k
    val start = f.arcAngle
    val segments = 44
    for (i in 0 until segments) {
        val t0 = i / segments.toFloat()
        val t1 = (i + 1) / segments.toFloat()
        val deg = 250f + t0 * 110f
        val a = when {
            deg < 300f -> (deg - 250f) / 50f * 0.5f
            deg < 350f -> 0.5f + (deg - 300f) / 50f * 0.45f
            else -> 0.95f + (deg - 350f) / 10f * 0.05f
        }
        val color = if (deg < 300f) Color(0xE8, 0xC9, 0x8A) else Color(0xFF, 0xF3, 0xD6)
        drawArc(
            color = color.copy(alpha = a * f.arcOp),
            startAngle = start + deg,
            sweepAngle = (t1 - t0) * 110f + 1.2f,
            useCenter = false,
            topLeft = Offset(c.x - radius, c.y - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = width, cap = StrokeCap.Butt)
        )
    }
    // Its soft glow
    drawArc(
        color = Color(0xFF, 0xE6, 0xAF).copy(alpha = 0.18f * f.arcOp),
        startAngle = start + 250f,
        sweepAngle = 110f,
        useCenter = false,
        topLeft = Offset(c.x - radius, c.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = width * 3.4f)
    )
}

/**
 * The mark inside the glass, drawn from the preview's own icon paths (24x24, 42% of the orb,
 * 2.1 stroke). Nothing here is approximated: the mic, the wave, the tick and the bang are the
 * reference's own coordinates.
 */
private fun DrawScope.drawMark(f: OrbFrame, c: Offset, r: Float, k: Float) {
    val box = 0.42f * 2f * r
    val unit = box / 24f
    val w = 2.1f * unit
    val color = Color(0xFF, 0xF3, 0xD6).copy(alpha = 0.92f)
    fun i(v: Float) = c.x + (v - 12f) * unit
    fun j(v: Float) = c.y + (v - 12f) * unit

    when (f.state) {
        OrbState.IDLE, OrbState.THINKING -> {
            // Three dots; while it thinks they rise and fade in turn, 1.05s apart by .18s.
            val dotR = 4.5f / 70f * 2f * r / 2f
            val gap = 3.5f / 70f * 2f * r + dotR * 2f
            val base = floatArrayOf(0.85f, 1f, 0.6f)
            for (idx in 0 until 3) {
                val off = idx - 1
                var a = base[idx]
                var dy = 0f
                if (f.state == OrbState.THINKING) {
                    val phase = ((f.clock / 1050f) - idx * 0.18f) % 1f
                    val p = if (phase < 0f) phase + 1f else phase
                    // 0% and 100% dim and low, 45% bright and lifted by 2px.
                    val lift = if (p < 0.45f) p / 0.45f else 1f - (p - 0.45f) / 0.55f
                    a = 0.25f + 0.75f * lift
                    dy = -(2f / 70f * 2f * r) * lift
                }
                drawCircle(
                    color = color.copy(alpha = a),
                    radius = dotR,
                    center = Offset(c.x + off * gap, c.y + dy)
                )
            }
        }
        OrbState.LISTENING -> {
            // The mic: capsule, cradle, stand.
            val hw = 3.4f * unit
            drawRoundRect(
                color = color,
                topLeft = Offset(i(8.6f), j(3.2f)),
                size = Size(hw * 2f, 10f * unit),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(hw, hw),
                style = Stroke(width = w)
            )
            drawArc(
                color = color,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(i(12f) - 6.4f * unit, j(11.4f) - 6.4f * unit),
                size = Size(12.8f * unit, 12.8f * unit),
                style = Stroke(width = w, cap = StrokeCap.Round)
            )
            drawLine(
                color = color,
                start = Offset(i(12f), j(17.8f)),
                end = Offset(i(12f), j(20.8f)),
                strokeWidth = w,
                cap = StrokeCap.Round
            )
        }
        OrbState.SPEAKING -> {
            // Five bars of a voice, the tallest in the middle.
            val bars = floatArrayOf(4f, 8f, 12f, 16f, 20f)
            val tops = floatArrayOf(10.5f, 7.5f, 4.5f, 8.5f, 11f)
            val ends = floatArrayOf(13.5f, 16.5f, 19.5f, 15.5f, 13f)
            for (b in bars.indices) {
                drawLine(
                    color = color,
                    start = Offset(i(bars[b]), j(tops[b])),
                    end = Offset(i(bars[b]), j(ends[b])),
                    strokeWidth = w,
                    cap = StrokeCap.Round
                )
            }
        }
        OrbState.SUCCESS -> {
            val path = Path()
            path.moveTo(i(5f), j(12.8f))
            path.lineTo(i(9.6f), j(17.2f))
            path.lineTo(i(19f), j(6.8f))
            drawPath(path, color, style = Stroke(width = w, cap = StrokeCap.Round))
        }
        OrbState.ERROR -> {
            drawLine(
                color = color,
                start = Offset(i(12f), j(4.4f)),
                end = Offset(i(12f), j(13.6f)),
                strokeWidth = w,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset(i(12f), j(18.4f)),
                end = Offset(i(12f), j(19f)),
                strokeWidth = w,
                cap = StrokeCap.Round
            )
        }
    }
}

/** Live orb: advances the motion every frame and repaints. */
@Composable
fun NabdOrb(
    state: OrbState,
    pressed: Boolean,
    modifier: Modifier = Modifier,
    frozenAtMs: Long? = null,
    motion: OrbMotion = remember { OrbMotion() }
) {
    val frame: MutableState<OrbFrame> = remember {
        mutableStateOf(if (frozenAtMs != null) OrbMotion.at(state, frozenAtMs, pressed) else OrbMotion.at(state, 0))
    }
    LaunchedEffect(state, frozenAtMs) {
        if (frozenAtMs != null) {
            frame.value = OrbMotion.at(state, frozenAtMs, pressed)
            return@LaunchedEffect
        }
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (last == 0L) last = now
            val dt = ((now - last) / 1_000_000f).coerceIn(0f, 200f)
            last = now
            motion.pressed = pressed
            motion.step(dt, state)
            frame.value = motion.frame(state)
        }
    }
    Canvas(modifier) {
        // The halo reaches 1.92 of the radius, so the sphere keeps room for it inside the box.
        val r = min(size.width, size.height) * 0.26f
        drawOrb(frame.value, Offset(size.width / 2f, size.height / 2f), r)
    }
}
