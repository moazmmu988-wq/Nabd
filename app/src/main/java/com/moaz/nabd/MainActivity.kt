package com.moaz.nabd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Debug builds only: lets the emulator tests feed a real recorded WAV through the
        // same pipeline a live recording takes (the CI emulator has no microphone input).
        var debugAudio: ByteArray? = null
        if (BuildConfig.DEBUG) {
            val path = intent.getStringExtra("audioFile")
            if (path != null) debugAudio = runCatching { File(path).readBytes() }.getOrNull()
        }
        setContent { NabdRoot(debugAudio) }
    }
}

@Composable
fun NabdRoot(debugAudio: ByteArray? = null) {
    var splashDone by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Obsidian)) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            ready = true
        }
        HomeScreen(debugAudio = debugAudio)
        if (!splashDone) {
            SplashOverlay(ready = ready, onFinished = { splashDone = true })
        }
    }
}
