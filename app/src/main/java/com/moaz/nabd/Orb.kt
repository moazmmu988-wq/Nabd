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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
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
 * The preview's orb, frame for frame: phase, bezel, rms and shock advance exactly as the
 * preview's requestAnimationFrame loop does, at a fixed 60 Hz step, so a pinned instant
 * renders the same in the app and in the tests.
 */
class OrbMotion {
    var phase = 0f
    var bezel = 0f
    var rms = 0f
    var shock = 1f
    var pressed = false

    /** Real elapsed time since the motion started, for the pulse and the travelling arc. */
    var clock = 0f
    var beat = 0f

    fun tap() {
        shock = 0f
    }

    fun step(dtMs: Float, state: OrbState) {
        val steps = (dtMs / FRAME_MS).roundToInt().coerceIn(1, 12)
        repeat(steps) {
            phase += 0.032f
            clock += FRAME_MS
            bezel += if (state == OrbState.THINKING) 2.6f else 0.45f
            if (shock < 1f) shock = min(1f, shock + 0.025f)
            beat = heart(clock)
            val target = when (state) {
                // A pulse, not a wobble: the lub-dub of a resting heart drives the whole orb.
                OrbState.LISTENING -> beat
                OrbState.SPEAKING -> 0.35f + 0.25f * sin(phase * 3f)
                else -> 0f
            }
            rms += (target - rms) * (if (state == OrbState.LISTENING) 0.55f else 0.14f)
        }
    }

    fun frame(state: OrbState): OrbFrame {
        val s = when {
            pressed -> 0.91f
            state == OrbState.LISTENING -> 1.0f + beat * 0.095f
            else -> 1f
        }
        return OrbFrame(state, phase, bezel, rms, shock, s, clock, beat)
    }

    companion object {
        const val FRAME_MS = 16.667f

        /** One beat every 1.1s: a strong lub, a softer dub a third of a second later. */
        const val BEAT_MS = 1100f

        private fun bump(x: Float, centre: Float, width: Float): Float {
            val d = (x - centre) / width
            return kotlin.math.exp(-0.5f * d * d)
        }

        /** The heartbeat envelope at [tMs], 0..1, periodic and identical every cycle. */
        fun heart(tMs: Float): Float {
            val p = tMs % BEAT_MS
            val lub = bump(p, 0f, 95f)
            val dub = 0.62f * bump(p, 330f, 120f)
            return (lub + dub).coerceIn(0f, 1f)
        }

        /** Deterministic snapshot: the state of the motion exactly [tMs] after it started. */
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
    val phase: Float,
    val bezel: Float,
    val rms: Float,
    val shock: Float,
    val scale: Float,
    val clock: Float = 0f,
    val beat: Float = 0f
)

/** r in the preview is 160 on a 536px canvas; every width below is in those units. */
private const val PREVIEW_R = 160f

fun DrawScope.drawOrb(f: OrbFrame, c: Offset, r: Float) {
    val u = r / PREVIEW_R
    val accent = f.state.accent
    scale(f.scale, pivot = c) {
        // Ambient glow
        val glowR = r * (1.7f + f.rms * 0.4f)
        drawCircle(
            brush = Brush.radialGradient(
                0f to accent.copy(alpha = if (f.state == OrbState.LISTENING) 0x55 / 255f else 0x2A / 255f),
                0.55f to accent.copy(alpha = 0x12 / 255f),
                1f to Color.Transparent,
                center = c,
                radius = glowR
            ),
            radius = glowR,
            center = c
        )

        // Tap shockwave
        if (f.shock < 0.99f) {
            drawCircle(
                color = accent.copy(alpha = 0.65f * (1f - f.shock)),
                radius = r * (1.02f + f.shock * 0.58f),
                center = c,
                style = Stroke(width = 5f * u * (1f - f.shock * 0.6f))
            )
            if (f.shock > 0.18f) {
                val s2 = (f.shock - 0.18f) / 0.82f
                drawCircle(
                    color = accent.copy(alpha = 0.35f * (1f - s2)),
                    radius = r * (1.02f + s2 * 0.46f),
                    center = c,
                    style = Stroke(width = 2.5f * u)
                )
            }
        }

        // Acoustic rings while it listens or speaks
        if (f.state == OrbState.LISTENING || f.state == OrbState.SPEAKING) {
            for (i in 0 until 2) {
                val rp = ((f.phase * 0.22f + i * 0.5f) % 1f)
                drawCircle(
                    color = accent.copy(alpha = 0.32f * (1f - rp)),
                    radius = r * (1.06f + rp * (0.42f + f.rms * 0.2f)),
                    center = c,
                    style = Stroke(width = 2.2f * u)
                )
            }
        }

        // Horology tick ring
        drawCircle(
            color = Gold.copy(alpha = 0.16f),
            radius = r * 1.18f,
            center = c,
            style = Stroke(width = 1.5f * u)
        )
        for (t in 0 until 24) {
            val a = (t * 15f + f.bezel * 0.2f) * PI.toFloat() / 180f
            val major = t % 6 == 0
            val inner = r * (if (major) 1.11f else 1.145f)
            val outer = r * 1.19f
            drawLine(
                color = accent.copy(alpha = if (major) 0.45f else 0.18f),
                start = Offset(c.x + cos(a) * inner, c.y + sin(a) * inner),
                end = Offset(c.x + cos(a) * outer, c.y + sin(a) * outer),
                strokeWidth = (if (major) 2.5f else 1.4f) * u,
                cap = StrokeCap.Round
            )
        }

        // Dark obsidian glass core
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color(0xFF2B251D),
                0.45f to Color(0xFF15151C),
                0.85f to Color(0xFF0A0B0E),
                1f to Color(0xFF050608),
                center = Offset(c.x - r * 0.28f, c.y - r * 0.32f),
                radius = r * 1.25f
            ),
            radius = r,
            center = c
        )

        // Molten gold acoustic ribbons
        val amp = when (f.state) {
            OrbState.LISTENING -> 0.16f + f.rms * 0.34f
            OrbState.SPEAKING -> 0.24f
            OrbState.THINKING -> 0.12f
            else -> 0.06f
        }
        val rw = r * 1.48f
        val ribbons = arrayOf(
            floatArrayOf(1f, 0.9f, 4.5f),
            floatArrayOf(1.35f, 0.48f, 2.8f),
            floatArrayOf(0.75f, 0.28f, 2f)
        )
        for (idx in ribbons.indices) {
            val freq = ribbons[idx][0]
            val alpha = ribbons[idx][1]
            val lw = ribbons[idx][2]
            val path = Path()
            val segments = 52
            for (i in 0..segments) {
                val uu = i / segments.toFloat()
                val x = c.x - rw / 2f + uu * rw
                val env = sin(uu * PI.toFloat())
                val y = c.y + (sin(uu * 3.8f * freq * PI.toFloat() + f.phase * (1.2f + idx * 0.35f)) +
                    cos(uu * 2.1f * PI.toFloat() - f.phase) * 0.35f) * r * amp * env
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                brush = Brush.linearGradient(
                    0f to Color.Transparent,
                    0.3f to accent,
                    0.5f to GoldLight,
                    0.7f to accent,
                    1f to Color.Transparent,
                    start = Offset(c.x - rw / 2f, c.y),
                    end = Offset(c.x + rw / 2f, c.y)
                ),
                alpha = alpha,
                style = Stroke(width = lw * u, cap = StrokeCap.Round)
            )
        }

        // Rotating brushed gold bezel
        rotate(f.bezel, pivot = c) {
            drawCircle(
                brush = Brush.sweepGradient(
                    0f to GoldDeep,
                    0.25f to accent,
                    0.5f to GoldLight,
                    0.75f to GoldDeep,
                    1f to GoldDeep,
                    center = c
                ),
                radius = r,
                center = c,
                style = Stroke(width = 6f * u)
            )
        }

        // Heartbeat ring: one ring leaves the bezel on every beat while it listens
        if (f.state == OrbState.LISTENING && f.beat > 0.02f) {
            drawCircle(
                color = accent.copy(alpha = 0.34f * f.beat),
                radius = r * (1.04f + (1f - f.beat) * 0.16f),
                center = c,
                style = Stroke(width = 2.6f * u)
            )
        }

        // Studio specular highlight: it travels round the bezel always, and faster while it listens
        drawArc(
            color = Color.White.copy(alpha = 0.36f),
            startAngle = 200f + f.clock * (if (f.state == OrbState.LISTENING) 0.10f else 0.028f),
            sweepAngle = 60f,
            useCenter = false,
            topLeft = Offset(c.x - r * 0.82f, c.y - r * 0.82f),
            size = androidx.compose.ui.geometry.Size(r * 1.64f, r * 1.64f),
            style = Stroke(width = 5.5f * u, cap = StrokeCap.Round)
        )

        // Orbiting bead
        if (f.state == OrbState.THINKING || f.state == OrbState.LISTENING) {
            val ba = f.bezel * 2f * PI.toFloat() / 180f
            drawCircle(
                color = GoldLight,
                radius = 7f * u,
                center = Offset(c.x + cos(ba) * r, c.y + sin(ba) * r)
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
        val r = min(size.width, size.height) * (PREVIEW_R / 536f)
        drawOrb(frame.value, Offset(size.width / 2f, size.height / 2f), r)
    }
}
