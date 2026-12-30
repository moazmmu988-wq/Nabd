package com.moaz.nabd

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The whole orb is a pure function of elapsed time: [splashFrame] for the launch,
 * [restFrame] / [listeningFrame] / [thinkingFrame] / [speakingFrame] for the home orb.
 * Nothing here reads a clock, so any instant can be rendered exactly (the instrumented
 * tests pin frames that way).
 */
data class OrbFrame(
    val scale: Float = 1f,
    val sphereAlpha: Float = 1f,
    val ringSweep: Float = 360f,
    val ringAlpha: Float = 1f,
    val ringRotation: Float = 0f,
    val ringGlow: Float = 0.35f,
    val filamentAmp: Float = 1f,
    val filamentPhase: Float = 0f,
    val haloAlpha: Float = 1f,
    val particleIn: Float = -1f,
    val b0: Float = -1f,
    val b1: Float = -1f,
    val b2: Float = -1f,
    val sparkAge: Float = -1f,
    val warmth: Float = 0f
)

// ---- easing ---------------------------------------------------------------

private fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

private fun easeOutCubic(p: Float): Float {
    val q = 1f - clamp01(p)
    return 1f - q * q * q
}

private fun easeInOutCubic(p: Float): Float {
    val x = clamp01(p)
    return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).let { it * it * it } / 2f
}

/** Value that ramps v0 -> v1 across [t0,t1], then holds v1. */
private fun ramp(t: Float, t0: Float, t1: Float, v0: Float, v1: Float): Float {
    if (t <= t0) return v0
    if (t >= t1) return v1
    return v0 + (v1 - v0) * ((t - t0) / (t1 - t0))
}

private fun rampEase(t: Float, t0: Float, t1: Float, v0: Float, v1: Float): Float =
    v0 + (v1 - v0) * easeOutCubic(clamp01((t - t0) / (t1 - t0)))

// ---- timelines ------------------------------------------------------------

/**
 * Launch motion, 0..3000ms, ending exactly on [restFrame] so the splash hands over
 * to the home screen without a cut. 0-900 the sphere awakens from shadow, 350-1650
 * the gold ring traces a full 360, 400-2900 the filaments ripple, 1300-2700 the
 * micro-particles drift inward and dissolve into the halo.
 */
fun splashFrame(t: Long): OrbFrame {
    val ms = t.toFloat()
    if (ms >= 3000f) return restFrame(t)
    return OrbFrame(
        scale = rampEase(ms, 150f, 1400f, 0.94f, 1f),
        sphereAlpha = easeOutCubic(clamp01((ms - 150f) / 900f)),
        ringSweep = 360f * easeInOutCubic(clamp01((ms - 350f) / 1300f)),
        ringAlpha = clamp01((ms - 300f) / 450f),
        ringGlow = rampEase(ms, 900f, 1650f, 0.2f, 0.85f) - 0.5f * clamp01((ms - 1900f) / 1000f),
        filamentAmp = rampEase(ms, 400f, 1600f, 0.15f, 1.55f) - 0.55f * easeInOutCubic(clamp01((ms - 1700f) / 1200f)),
        filamentPhase = ms * 0.0011f,
        haloAlpha = easeInOutCubic(clamp01((ms - 1200f) / 1600f)),
        particleIn = clamp01((ms - 1300f) / 1400f),
        sparkAge = -1f
    )
}

/** Resting orb: calm filaments, slow breathing halo. */
fun restFrame(t: Long): OrbFrame {
    val ms = t.toFloat()
    return OrbFrame(
        filamentAmp = 0.9f + 0.12f * sin(ms / 2300f),
        filamentPhase = ms * 0.00075f,
        haloAlpha = 0.82f + 0.14f * sin(ms / 3100f),
        ringGlow = 0.35f + 0.09f * sin(ms / 3600f)
    )
}

/**
 * Activation: the sphere compresses with spring tension (0-340ms), bursts into
 * three concentric ripple rings (from 180ms, staggered 120ms), gold micro-sparks
 * drift out, and from 2000ms the burst repeats every 2200ms as the listening loop.
 */
fun listeningFrame(t: Long): OrbFrame {
    val ms = t.toFloat()
    val scale = when {
        ms < 90f -> 1f - 0.075f * easeOutCubic(ms / 90f)
        ms < 220f -> 0.925f + 0.105f * easeOutCubic((ms - 90f) / 130f)
        ms < 340f -> 1.03f - 0.03f * easeInOutCubic((ms - 220f) / 120f)
        else -> 1f
    }
    val cycle = 2200L
    val base = if (ms < 180f) 180f else 180f + ((ms - 180f) / cycle) * cycle
    val pulse = 0.5f + 0.5f * sin(ms / 240f)
    return OrbFrame(
        scale = scale,
        filamentAmp = 1.35f + 0.45f * pulse,
        filamentPhase = ms * 0.0024f,
        haloAlpha = 1f + 0.18f * pulse,
        ringGlow = 0.7f + 0.3f * pulse,
        b0 = ms - base,
        b1 = ms - base - 120f,
        b2 = ms - base - 240f,
        sparkAge = ms - 240f,
        warmth = 0.35f + 0.35f * pulse
    )
}

/** Thinking: filaments swirl faster, the ring turns slowly, no ripples. */
fun thinkingFrame(t: Long): OrbFrame {
    val ms = t.toFloat()
    return OrbFrame(
        filamentAmp = 1.1f + 0.25f * sin(ms / 320f),
        filamentPhase = ms * 0.0032f,
        haloAlpha = 0.9f,
        ringRotation = ms * 0.045f,
        ringGlow = 0.45f + 0.15f * sin(ms / 420f)
    )
}

/** Speaking: filaments pulse with the voice, halo breathes with it. */
fun speakingFrame(t: Long): OrbFrame {
    val ms = t.toFloat()
    val v = 0.5f + 0.5f * sin(ms / 170f) * sin(ms / 610f)
    return OrbFrame(
        scale = 1f + 0.006f * v,
        filamentAmp = 1.2f + 0.7f * v,
        filamentPhase = ms * 0.0028f,
        haloAlpha = 0.95f + 0.25f * v,
        ringGlow = 0.6f + 0.3f * v,
        warmth = 0.4f * v
    )
}

// ---- drawing --------------------------------------------------------------

/** Screen backdrop: radial-gradient(circle at 50% 24%, #1e1912, #0e0f14 48%, #08090c). */
fun DrawScope.drawBackdrop() {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.radialGradient(
            0f to InkTop,
            0.48f to InkMid,
            1f to Obsidian,
            center = Offset(w * 0.5f, h * 0.24f),
            radius = hypot(w * 0.5f, h * 0.24f)
        )
    )
}

/** Gradients that do not depend on the animation, built once per canvas size. */
class OrbBrushes(
    val sphere: Brush,
    val spec: Brush,
    val specCore: Brush,
    val vignette: Brush,
    val ring: Brush
)

fun orbBrushes(c: Offset, r: Float): OrbBrushes {
    val sphere = Brush.radialGradient(
        0f to Color(0xFF3A2E1C),
        0.30f to Color(0xFF1D1811),
        0.62f to Color(0xFF101014),
        0.88f to Color(0xFF0A0A0E),
        1f to Color(0xFF06060A),
        center = Offset(c.x - r * 0.30f, c.y - r * 0.34f),
        radius = r * 1.55f
    )
    val spec = Brush.radialGradient(
        0f to Color(0x24FFFFFF),
        0.45f to Color(0x0AFFFFFF),
        1f to Color(0x00FFFFFF),
        center = Offset(c.x - r * 0.36f, c.y - r * 0.40f),
        radius = r * 0.60f
    )
    val specCore = Brush.radialGradient(
        0f to Color(0x30FFF3D8),
        1f to Color(0x00FFF3D8),
        center = Offset(c.x - r * 0.40f, c.y - r * 0.44f),
        radius = r * 0.17f
    )
    val vignette = Brush.radialGradient(
        0.52f to Color(0x00000000),
        0.80f to Color(0x70000000),
        1f to Color(0xE608090C),
        center = c,
        radius = r
    )
    val ring = Brush.sweepGradient(
        0.00f to GoldDeep.copy(alpha = 0.50f),
        0.10f to Gold,
        0.20f to GoldLight,
        0.33f to GoldMid.copy(alpha = 0.85f),
        0.50f to GoldDeep.copy(alpha = 0.42f),
        0.66f to GoldMid,
        0.79f to GoldLight,
        0.90f to GoldDeep.copy(alpha = 0.55f),
        1.00f to GoldDeep.copy(alpha = 0.50f),
        center = c
    )
    return OrbBrushes(sphere, spec, specCore, vignette, ring)
}

private val SPARK_ANGLES = floatArrayOf(
    -90f, -70f, -50f, -30f, -10f, 10f, 30f, 50f, 70f, 110f, 130f, 150f, 170f, 190f, 210f, 230f, 250f, 270f
)

private val PARTICLE_ANGLE = FloatArray(20) { i -> -90f + i * 18f }
private val PARTICLE_JIT = FloatArray(20) { i -> ((i * 37) % 11) / 11f }

fun DrawScope.drawOrb(frame: OrbFrame, c: Offset, r: Float, b: OrbBrushes) {
    // Halo: a calm steady bloom around the whole piece.
    if (frame.haloAlpha > 0.01f) {
        val hr = r * 2.15f
        drawCircle(
            brush = Brush.radialGradient(
                0.28f to Gold.copy(alpha = 0.13f * frame.haloAlpha),
                0.44f to Gold.copy(alpha = 0.055f * frame.haloAlpha),
                0.62f to Gold.copy(alpha = 0.02f * frame.haloAlpha),
                1f to Color.Transparent,
                center = c,
                radius = hr
            ),
            radius = hr,
            center = c
        )
    }

    // Ripples sit behind the glass.
    burst(frame.b0, c, r)
    burst(frame.b1, c, r)
    burst(frame.b2, c, r)

    scale(frame.scale, pivot = c) {
        if (frame.sphereAlpha > 0.01f) {
            val a = frame.sphereAlpha
            drawCircle(brush = b.sphere, radius = r, center = c, alpha = a)

            clipPath(Path().apply { addOval(Rect(c, r)) }) {
                filaments(frame, c, r, a)
                if (frame.warmth > 0.01f) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Gold.copy(alpha = 0.20f * frame.warmth),
                            0.55f to Gold.copy(alpha = 0.06f * frame.warmth),
                            1f to Color.Transparent,
                            center = c,
                            radius = r * 0.95f
                        ),
                        radius = r * 0.95f,
                        center = c
                    )
                }
                drawCircle(brush = b.vignette, radius = r, center = c, alpha = a)
            }

            drawCircle(brush = b.spec, radius = r, center = c, alpha = a)
            drawCircle(brush = b.specCore, radius = r, center = c, alpha = a)

            // Bottom rim reflection where the glass picks up the gold ring.
            drawArc(
                color = Gold.copy(alpha = 0.14f * a),
                startAngle = 24f,
                sweepAngle = 132f,
                useCenter = false,
                topLeft = Offset(c.x - r * 0.96f, c.y - r * 0.96f),
                size = Size(r * 1.92f, r * 1.92f),
                style = Stroke(width = r * 0.030f, cap = StrokeCap.Round)
            )
            // Glass edge.
            drawCircle(
                color = Gold.copy(alpha = 0.10f * a),
                radius = r,
                center = c,
                style = Stroke(width = r * 0.006f)
            )
        }

        if (frame.ringAlpha > 0.01f) {
            val rr = r * 1.09f
            val w = (r * 0.009f).coerceAtLeast(1.2f)
            rotate(frame.ringRotation, pivot = c) {
                drawArc(
                    brush = b.ring,
                    startAngle = -90f,
                    sweepAngle = frame.ringSweep,
                    useCenter = false,
                    topLeft = Offset(c.x - rr, c.y - rr),
                    size = Size(rr * 2f, rr * 2f),
                    alpha = frame.ringAlpha,
                    style = Stroke(width = w, cap = StrokeCap.Round)
                )
                if (frame.ringGlow > 0.01f) {
                    drawArc(
                        brush = b.ring,
                        startAngle = -90f,
                        sweepAngle = frame.ringSweep,
                        useCenter = false,
                        topLeft = Offset(c.x - rr, c.y - rr),
                        size = Size(rr * 2f, rr * 2f),
                        alpha = 0.12f * frame.ringGlow * frame.ringAlpha,
                        style = Stroke(width = w * 6f, cap = StrokeCap.Round)
                    )
                }
                if (frame.ringSweep >= 359f) {
                    // Anisotropic specular: one hot arc at the upper left, one softer below right.
                    drawArc(
                        color = GoldLight.copy(alpha = 0.80f * frame.ringAlpha),
                        startAngle = 196f,
                        sweepAngle = 44f,
                        useCenter = false,
                        topLeft = Offset(c.x - rr, c.y - rr),
                        size = Size(rr * 2f, rr * 2f),
                        style = Stroke(width = w * 1.15f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = GoldLight.copy(alpha = 0.16f * frame.ringAlpha),
                        startAngle = 190f,
                        sweepAngle = 56f,
                        useCenter = false,
                        topLeft = Offset(c.x - rr, c.y - rr),
                        size = Size(rr * 2f, rr * 2f),
                        style = Stroke(width = w * 3.6f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = GoldLight.copy(alpha = 0.34f * frame.ringAlpha),
                        startAngle = 18f,
                        sweepAngle = 26f,
                        useCenter = false,
                        topLeft = Offset(c.x - rr, c.y - rr),
                        size = Size(rr * 2f, rr * 2f),
                        style = Stroke(width = w * 1.1f, cap = StrokeCap.Round)
                    )
                }
            }
        }
    }

    sparks(frame.sparkAge, c, r)
    particles(frame.particleIn, c, r, frame.haloAlpha)
}

/** One ripple: radius R*1.09 -> R*1.81 over 1000ms, stroke thinning, alpha falling. */
private fun DrawScope.burst(age: Float, c: Offset, r: Float) {
    if (age < 0f || age > 1000f) return
    val p = age / 1000f
    val e = easeOutCubic(p)
    val rr = r * (1.09f + 0.72f * e)
    val a = (1f - p) * (1f - p)
    val w = (r * (0.016f * (1f - p) + 0.0035f)).coerceAtLeast(1f)
    drawCircle(color = Gold.copy(alpha = a * 0.30f), radius = rr, center = c, style = Stroke(width = w * 3.2f))
    drawCircle(color = GoldLight.copy(alpha = a * 0.60f), radius = rr, center = c, style = Stroke(width = w))
}

/** Gold micro-sparks drifting symmetrically out of the core for 1400ms. */
private fun DrawScope.sparks(age: Float, c: Offset, r: Float) {
    if (age < 0f || age > 1400f) return
    val p = age / 1400f
    val e = 1f - (1f - p) * (1f - p)
    val a = (1f - p)
    for (k in SPARK_ANGLES.indices) {
        val rad = SPARK_ANGLES[k] * PI.toFloat() / 180f
        val d = r * (1.02f + 0.55f * e) + r * 0.012f * sin(age * 0.006f + k * 1.7f)
        val x = c.x + d * cos(rad)
        val y = c.y + d * sin(rad)
        val sz = r * (0.006f + 0.007f * (1f - p))
        drawCircle(color = GoldLight.copy(alpha = a * 0.55f), radius = sz, center = Offset(x, y))
        drawCircle(color = Gold.copy(alpha = a * 0.16f), radius = sz * 2.8f, center = Offset(x, y))
    }
}

/** Splash micro-particles: drift inward from R*2.1 and dissolve into the halo. */
private fun DrawScope.particles(p: Float, c: Offset, r: Float, halo: Float) {
    if (p < 0f) return
    val fade = sin(clamp01(p) * PI.toFloat()) * 0.9f
    if (fade <= 0.01f) return
    for (k in PARTICLE_ANGLE.indices) {
        val rad = PARTICLE_ANGLE[k] * PI.toFloat() / 180f
        val start = r * (2.05f + 0.30f * PARTICLE_JIT[k])
        val d = start + (r * 1.14f - start) * easeInOutCubic(clamp01(p))
        val x = c.x + d * cos(rad)
        val y = c.y + d * sin(rad)
        val sz = r * (0.004f + 0.006f * PARTICLE_JIT[k])
        drawCircle(color = GoldLight.copy(alpha = 0.55f * fade * halo), radius = sz, center = Offset(x, y))
        drawCircle(color = Gold.copy(alpha = 0.14f * fade * halo), radius = sz * 3f, center = Offset(x, y))
    }
}

/** The gold acoustic filaments rippling inside the glass, faded at the rim by the vignette. */
private fun DrawScope.filaments(frame: OrbFrame, c: Offset, r: Float, alpha: Float) {
    val n = 5
    for (i in 0 until n) {
        val off = (i - (n - 1) / 2f) * r * 0.255f
        val baseY = c.y + off
        val dy = baseY - c.y
        val lim = r * 0.90f
        if (abs(dy) > lim) continue
        val half = sqrt(lim * lim - dy * dy)
        val amp = r * (0.030f + 0.011f * i) * frame.filamentAmp
        val path = Path()
        val steps = 24
        for (s in 0..steps) {
            val t = s / steps.toFloat()
            val x = c.x - half + 2f * half * t
            val bell = sin(PI * t.toDouble()).toFloat()
            val y = baseY + amp * sin(t * 6.4f + frame.filamentPhase + i * 1.9f) * bell
            if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val a = (0.26f - i * 0.028f) * alpha
        drawPath(path, color = Gold.copy(alpha = a), style = Stroke(width = r * 0.014f, cap = StrokeCap.Round))
        drawPath(path, color = GoldLight.copy(alpha = a * 0.55f), style = Stroke(width = r * 0.005f, cap = StrokeCap.Round))
    }
}

/** The one geometry the splash and the home screen share, in fractions of the screen. */
object OrbGeom {
    /** Radius is capped horizontally (so the widest ripple never clips) and vertically. */
    const val RADIUS_FRAC = 0.265f
    const val VERT_FRAC = 0.165f
    const val CENTER_FRAC = 0.40f

    fun radius(w: Dp, h: Dp): Dp = minOf(w * RADIUS_FRAC, h * VERT_FRAC)
    fun centerY(h: Dp): Dp = h * CENTER_FRAC
    /** Top of the name: just under the orb, the same spot in the splash and on the home screen. */
    fun nameTop(w: Dp, h: Dp): Dp = centerY(h) + radius(w, h) * 1.36f
}

// ---- the composable stage -------------------------------------------------

/** Holds the animation clock. Read [ms] inside a draw scope so only the draw invalidates. */
class OrbClock {
    val ms: MutableLongState = mutableLongStateOf(0L)
}

@Composable
fun rememberOrbClock(key: Any?, frozenAtMs: Long? = null): OrbClock {
    val ctx = LocalContext.current
    val clock = remember { OrbClock() }
    val reduced = remember {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    LaunchedEffect(key, frozenAtMs) {
        clock.ms.longValue = 0L
        if (frozenAtMs != null) {
            clock.ms.longValue = frozenAtMs
            return@LaunchedEffect
        }
        if (reduced) return@LaunchedEffect
        val t0 = withFrameNanos { it }
        while (true) {
            val n = withFrameNanos { it }
            clock.ms.longValue = (n - t0) / 1_000_000L
        }
    }
    return clock
}

/** Backdrop + orb at the one geometry the splash and the home screen share. */
@Composable
fun OrbStage(
    clock: OrbClock,
    frameFor: (Long) -> OrbFrame,
    modifier: Modifier = Modifier,
    drawBackdropLayer: Boolean = true
) {
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val r = min(w * OrbGeom.RADIUS_FRAC, h * OrbGeom.VERT_FRAC)
        val c = Offset(w / 2f, h * OrbGeom.CENTER_FRAC)
        val brushes = remember(r, c) { orbBrushes(c, r) }
        Canvas(Modifier.fillMaxSize()) {
            val f = frameFor(clock.ms.longValue)
            if (drawBackdropLayer) drawBackdrop()
            drawOrb(f, c, r, brushes)
        }
    }
}
