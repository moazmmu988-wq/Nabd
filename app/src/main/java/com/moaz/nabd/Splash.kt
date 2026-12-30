package com.moaz.nabd

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** A custom animation dropped into res/raw, if one is there. */
sealed class MotionAsset {
    data class Mp4(val id: Int) : MotionAsset()
    data class Json(val id: Int) : MotionAsset()

    companion object {
        /** Looked up by name, so dropping the file in needs no code change and no rebuild of this. */
        fun find(ctx: Context, name: String): MotionAsset? {
            val mp4 = ctx.resources.getIdentifier(name, "raw", ctx.packageName)
            if (mp4 != 0) return Mp4(mp4)
            val json = ctx.resources.getIdentifier(name, "raw", ctx.packageName)
            if (json != 0) return Json(json)
            return null
        }
    }
}

/**
 * The preview's launch: 2200ms of motion on #08090c, then the wordmark, then a hold until the
 * app underneath is ready, then a 500ms fade. If res/raw/intro_animation.(mp4|json) exists it
 * plays that instead.
 */
@Composable
fun SplashOverlay(
    ready: Boolean,
    onFinished: () -> Unit,
    frozenAtMs: Long? = null,
    replayKey: Int = 0
) {
    var t by remember(replayKey) { mutableLongStateOf(0L) }
    var finishing by remember(replayKey) { mutableStateOf(false) }
    var showWord by remember(replayKey) { mutableStateOf(frozenAtMs != null && frozenAtMs >= 990L) }

    val fade by animateFloatAsState(
        targetValue = if (finishing) 0f else 1f,
        animationSpec = tween(500),
        label = "splashFade"
    )
    LaunchedEffect(finishing) {
        if (finishing) {
            delay(520)
            onFinished()
        }
    }
    val wordAlpha by animateFloatAsState(
        targetValue = if (showWord) 1f else 0f,
        animationSpec = tween(700),
        label = "splashWord"
    )

    LaunchedEffect(replayKey, frozenAtMs) {
        if (frozenAtMs != null) {
            t = frozenAtMs
            return@LaunchedEffect
        }
        t = 0L
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000L
            if (t >= SPLASH_MS) break
        }
        showWord = true
    }
    // `ready` arrives as a plain value, so it must be a key: a loop inside the old effect
    // captured the first value and spun forever, which is why the splash never handed over.
    var wordDone by remember(replayKey) { mutableStateOf(false) }
    LaunchedEffect(replayKey) {
        if (frozenAtMs != null) return@LaunchedEffect
        delay(SPLASH_MS + 420)
        showWord = true
        wordDone = true
    }
    LaunchedEffect(replayKey, ready, wordDone) {
        if (frozenAtMs != null) return@LaunchedEffect
        if (ready && wordDone) {
            delay(120)
            finishing = true
        }
    }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val asset = remember { MotionAsset.find(ctx, "intro_animation") }

    Box(
        Modifier
            .fillMaxSize()
            .background(Obsidian)
            .graphicsLayer { alpha = fade }
            .semantics { contentDescription = "splash-stage" }
    ) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (asset != null) {
                AssetAnimation(asset, Modifier.size(256.dp))
            } else {
                Canvas(Modifier.size(256.dp)) { drawSplash(t, size.width, size.height) }
            }
            Spacer(Modifier.height(6.dp))
            if (!showWord) return@Column
            Text(
                "نَبْض",
                style = SplashWordStyle,
                modifier = Modifier
                    .graphicsLayer {
                        alpha = wordAlpha
                        translationY = (1f - wordAlpha) * 16f
                    }
                    .semantics { contentDescription = "splash-name" }
            )
            Text(
                "مساعدك الصوتي الفاخر",
                style = SplashSubStyle,
                modifier = Modifier.graphicsLayer { alpha = wordAlpha }
            )
        }
    }
}

/** The preview's splash drawing, exactly: glow, core, 360 sweep, wave, all driven by p. */
fun DrawScope.drawSplash(tMs: Long, w: Float, h: Float) {
    val p = (tMs.toFloat() / SPLASH_MS).coerceIn(0f, 1f)
    val cx = w / 2f
    val cy = h / 2f
    val r = 135f * (minOf(w, h) / 520f)
    val sweep = ((p - 0.05f) / 0.55f).coerceIn(0f, 1f) * 2f * PI.toFloat()
    val coreA = ((p - 0.18f) / 0.35f).coerceIn(0f, 1f)
    val waveA = ((p - 0.36f) / 0.35f).coerceIn(0f, 1f)

    // Something is on screen from the very first frame. The arc and the sphere both began at
    // zero, so a cold start showed about a second of empty black before anything drew, which
    // reads as an app that did not open. The seed is gold, small, and gone by the time the
    // sphere has grown over it.
    val seedA = (1f - coreA).coerceIn(0f, 1f)
    if (seedA > 0.02f) {
        drawCircle(Gold.copy(alpha = 0.9f * seedA), radius = 7f, center = Offset(cx, cy))
    }

    drawCircle(
        brush = Brush.radialGradient(
            0f to Gold.copy(alpha = 0.25f * coreA),
            1f to Color.Transparent,
            center = Offset(cx, cy),
            radius = r * 2.1f
        ),
        radius = r * 2.1f,
        center = Offset(cx, cy)
    )

    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(0xFF2B251D),
            0.55f to Color(0xFF14141A),
            1f to Obsidian,
            center = Offset(cx - 35f, cy - 40f),
            radius = r * 1.15f
        ),
        radius = r * (0.85f + 0.15f * coreA),
        center = Offset(cx, cy),
        alpha = coreA
    )

    if (sweep > 0.02f) {
        drawArc(
            color = Gold,
            startAngle = -90f,
            sweepAngle = sweep * 180f / PI.toFloat(),
            useCenter = false,
            topLeft = Offset(cx - r, cy - r),
            size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
            style = Stroke(width = 4.5f, cap = StrokeCap.Round)
        )
    }

    if (waveA > 0.05f) {
        val ww = r * 1.25f
        val path = Path()
        for (i in 0..40) {
            val u = i / 40f
            val x = cx - ww / 2f + u * ww
            val y = cy + sin((u * 4.5f + p * 3f) * PI.toFloat()) * r * 0.28f * sin(u * PI.toFloat()) * waveA
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color = GoldLight.copy(alpha = waveA), style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
}

const val SPLASH_MS = 2200L
