package com.moaz.nabd

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.rememberLottieComposition
import kotlinx.coroutines.delay

/**
 * Plays a dropped-in custom animation. MP4 fills the frame silently; JSON runs through Lottie.
 * Both are optional: nothing here is required for the built-in effect.
 */
@Composable
fun AssetAnimation(asset: MotionAsset, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    when (asset) {
        is MotionAsset.Mp4 -> {
            var started by remember(asset.id) { mutableStateOf(false) }
            AndroidView(
                modifier = modifier,
                factory = { c ->
                    VideoView(c).apply {
                        setVideoURI(Uri.parse("android.resource://${c.packageName}/${asset.id}"))
                        setOnPreparedListener { mp ->
                            mp.isLooping = false
                            mp.setVolume(0f, 0f)
                            start()
                            started = true
                        }
                        setOnCompletionListener { onDone?.invoke() }
                    }
                }
            )
            LaunchedEffect(asset.id) {
                if (!started) {
                    delay(4000)
                    onDone?.invoke()
                }
            }
        }

        is MotionAsset.Json -> {
            val composition by rememberLottieComposition(LottieCompositionSpec.RawRes(asset.id))
            LottieAnimation(
                composition = composition,
                modifier = modifier.fillMaxSize(),
                iterations = 1
            )
            LaunchedEffect(composition) {
                val d = composition?.duration?.toLong() ?: 3000L
                delay(d)
                onDone?.invoke()
            }
        }
    }
}
