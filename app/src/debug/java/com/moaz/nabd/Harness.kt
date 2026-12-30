package com.moaz.nabd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Debug-only harness: the real splash and the real home orb, with the timeline optionally
 * frozen at an exact instant, so the instrumented tests can photograph every stage.
 *
 * extras: mode=splash|orb, freezeAtMs (long, -1 = live), loadMs (long, splash hold),
 *         phase=REST|LISTENING|THINKING|SPEAKING
 */
class Harness : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra("mode") ?: "orb"
        val freeze = intent.getLongExtra("freezeAtMs", -1L).takeIf { it >= 0L }
        val loadMs = intent.getLongExtra("loadMs", 0L)
        val phaseName = intent.getStringExtra("phase") ?: "LISTENING"
        setContent {
            if (mode == "splash") {
                var ready by remember { mutableStateOf(loadMs <= 0L) }
                LaunchedEffect(loadMs) {
                    if (loadMs > 0L) {
                        delay(loadMs)
                        ready = true
                    }
                }
                SplashOverlay(ready = ready, onFinished = {}, frozenAtMs = freeze)
            } else {
                HomeScreen(forcedPhase = Phase.valueOf(phaseName), frozenAtMs = freeze)
            }
        }
    }
}
