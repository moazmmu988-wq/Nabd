package com.moaz.nabd

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay

/**
 * Launch: 3s of motion on flat #08090C (no text), then the name نَبْض, then a hold until
 * the home screen underneath has actually drawn, then a short crossfade onto the resting
 * orb. The orb's geometry is the home screen's, so nothing jumps at the handover.
 */
@Composable
fun SplashOverlay(
    ready: Boolean,
    onFinished: () -> Unit,
    frozenAtMs: Long? = null
) {
    val clock = rememberOrbClock("splash", frozenAtMs)
    var showName by remember { mutableStateOf(frozenAtMs != null && frozenAtMs >= 3000L) }
    var finishing by remember { mutableStateOf(false) }

    val fade by animateFloatAsState(
        targetValue = if (finishing) 0f else 1f,
        animationSpec = tween(380),
        label = "splashFade",
        finishedListener = { if (finishing) onFinished() }
    )
    val nameAlpha by animateFloatAsState(
        targetValue = if (showName) 1f else 0f,
        animationSpec = tween(420),
        label = "splashName"
    )

    LaunchedEffect(frozenAtMs) {
        if (frozenAtMs == null) {
            delay(3000)
            showName = true
        }
    }
    LaunchedEffect(ready, frozenAtMs) {
        if (frozenAtMs != null) return@LaunchedEffect
        delay(3400)
        while (!ready) delay(40)
        delay(200)
        finishing = true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Obsidian)
            .graphicsLayer { alpha = fade }
            .semantics { contentDescription = "splash-stage" }
    ) {
        OrbStage(clock, ::splashFrame, Modifier.fillMaxSize(), drawBackdropLayer = false)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = OrbGeom.nameTop(maxWidth, maxHeight))
            ) {
                Text(
                    "نَبْض",
                    style = NameStyle,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .graphicsLayer { alpha = nameAlpha }
                        .semantics { contentDescription = "splash-name" }
                )
            }
        }
    }
}
