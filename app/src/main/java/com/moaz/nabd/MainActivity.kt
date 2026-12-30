package com.moaz.nabd

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notify.ensure(this)
        setContent { NabdRoot() }
    }
}

/** Everything the screens read and write lives here, so the UI stays a view of one session. */
class NabdSession(
    private val ctx: android.content.Context,
    val store: Store,
    val timer: TimerController,
    private val brain: NabdBrain,
    private val speaker: Speaker,
    private val scope: CoroutineScope
) {
    var orbState by mutableStateOf(OrbState.IDLE)
    var status by mutableStateOf(OrbState.IDLE.label)
    var result by mutableStateOf<CommandResult?>(null)
    var tab by mutableIntStateOf(0)

    private val listener = Listener(
        ctx,
        onPartial = { if (orbState == OrbState.LISTENING) status = it },
        onText = { handle(it) },
        onError = { msg ->
            orbState = OrbState.ERROR
            status = OrbState.ERROR.label
            result = CommandResult(false, "لم أفهم الأمر بدقة", msg, Danger)
            scope.launch {
                delay(1600)
                if (orbState == OrbState.ERROR) reset()
            }
        }
    )

    fun startListening() {
        result = null
        orbState = OrbState.LISTENING
        status = OrbState.LISTENING.label
        listener.start()
    }

    fun stopListening() {
        listener.stop()
        reset()
    }

    fun reset() {
        orbState = OrbState.IDLE
        status = OrbState.IDLE.label
    }

    /** A command from the pill or from speech: rules first, then Gemini for anything else. */
    fun handle(text: String) {
        if (text.isBlank()) return
        listener.stop()
        orbState = OrbState.THINKING
        status = OrbState.THINKING.label
        scope.launch {
            delay(280)
            val res = brain.run(text)
            if (res.ok) {
                result = res
                orbState = OrbState.SUCCESS
                status = OrbState.SUCCESS.label
                speaker.speak(res.detail)
            } else {
                val key = BuildConfig.GEMINI_API_KEY
                val reply = if (key.isBlank()) null else runCatching {
                    val model = withContext(Dispatchers.IO) { ModelChoice.resolve(ctx, key) }
                    withContext(Dispatchers.IO) { Gemini.reply(key, model, null, text) }
                }.getOrNull()
                if (!reply.isNullOrBlank()) {
                    result = CommandResult(true, "رد نَبْض", reply, GoldLight)
                    orbState = OrbState.SUCCESS
                    status = OrbState.SUCCESS.label
                    speaker.speak(reply)
                } else {
                    result = res
                    orbState = OrbState.ERROR
                    status = OrbState.ERROR.label
                }
            }
            delay(1500)
            if (orbState == OrbState.SUCCESS || orbState == OrbState.ERROR) reset()
        }
    }

    fun undo() {
        result?.undo?.invoke()
        result = null
    }

    fun shutdown() {
        listener.destroy()
        speaker.shutdown()
    }
}

@Composable
fun NabdRoot() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { Store(ctx) }
    val timer = remember { TimerController(ctx, store) }
    val brain = remember { NabdBrain(ctx, store, timer) }
    val speaker = remember { Speaker(ctx) }
    val session = remember { NabdSession(ctx, store, timer, brain, speaker, scope) }

    var splashDone by remember { mutableStateOf(false) }
    var replay by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        ready = true
        while (true) {
            timer.tick()
            delay(1000)
        }
    }

    val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) session.startListening()
        else {
            session.orbState = OrbState.ERROR
            session.status = OrbState.ERROR.label
            session.result = CommandResult(false, "لم أفهم الأمر بدقة", "محتاج إذن الميكروفون عشان أسمعك", Danger)
        }
    }

    val onOrbTap: () -> Unit = {
        when {
            session.orbState == OrbState.LISTENING -> session.stopListening()
            !hasMic -> permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            else -> session.startListening()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop()
        when (session.tab) {
            0 -> HomeTab(
                store = store,
                timer = timer,
                orbState = session.orbState,
                status = session.status,
                result = session.result,
                onOrbTap = onOrbTap,
                onCommand = { session.handle(it) },
                onUndo = { session.undo() },
                onReplay = {
                    splashDone = false
                    replay++
                }
            )
            1 -> ExpensesTab(store)
            else -> AgendaTab(store)
        }
        Dock(session.tab) { session.tab = it }
        if (!splashDone) {
            SplashOverlay(ready = ready, onFinished = { splashDone = true }, replayKey = replay)
        }
    }
}
