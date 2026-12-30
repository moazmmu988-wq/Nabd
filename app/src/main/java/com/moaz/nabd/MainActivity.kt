package com.moaz.nabd

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars, and pad the content back in, so the
        // notification bar never sits on top of the header.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        Notify.ensure(this)
        setContent { NabdRoot() }
    }
}

/**
 * Calling someone by name needs two permissions the app never had: reading the contact to find
 * the number, and placing the call without a second tap. They are asked for once, the first time
 * he asks for a call by name, from the app or from the floating orb, and never again.
 *
 * Saying no is a normal answer, not an error: nothing here throws, the command still runs, the
 * command layer keeps asking «مين؟» for a name it cannot resolve, and the phone's own dialer
 * opens with the number in it instead of a call being placed behind his back.
 */
private object CallPermissions {
    private const val PREFS = "nabd_call"
    private const val ASKED = "asked"
    private val NEEDED = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)

    fun missing(ctx: android.content.Context): List<String> = NEEDED.filter {
        ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
    }

    fun alreadyAsked(ctx: android.content.Context): Boolean = runCatching {
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean(ASKED, false)
    }.getOrDefault(false)

    fun markAsked(ctx: android.content.Context) {
        runCatching {
            ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(ASKED, true).apply()
        }
    }

    /** The verbs the command layer reads as "call this person", so the ask lands on the same moment. */
    fun isCallByName(text: String): Boolean =
        Regex("اتصل|اتصلي|كلم|كلمي|رن|اكلم").containsMatchIn(text)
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
        // The reply stops before the mic opens: the recogniser and the voice must not share the
        // audio path, which is what used to cut a sentence in half.
        speaker.stop()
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
        listener.destroy()
        orbState = OrbState.THINKING
        status = OrbState.THINKING.label
        scope.launch {
            delay(280)
            val res = withContext(Dispatchers.IO) { runCatching { brain.run(text) }.getOrElse { CommandResult(false, "حصلت مشكلة", "مقدرتش أنفّذ الأمر", Danger) } }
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
    var overlayOn by remember { mutableStateOf(OverlayService.isRunning()) }
    var voiceOn by remember { mutableStateOf(VoicePrefs.enabled(ctx)) }
    var controlOn by remember { mutableStateOf(NabdAccessibility.enabled(ctx)) }
    var notifyOn by remember { mutableStateOf(NabdNotifications.enabled(ctx)) }
    var askControl by remember { mutableStateOf(false) }

    // Asked once, on the first call-by-name, and never again whatever he answers.
    val callPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }
    val askCallPermissionsOnce: () -> Unit = {
        val missing = CallPermissions.missing(ctx)
        if (missing.isNotEmpty() && !CallPermissions.alreadyAsked(ctx)) {
            CallPermissions.markAsked(ctx)
            callPermLauncher.launch(missing.toTypedArray())
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        ready = true
        while (true) {
            timer.tick()
            delay(1000)
        }
    }

    // Coming back from another app: pick up anything the floating orb wrote while it was away.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                store.reload()
                overlayOn = OverlayService.isRunning()
                controlOn = NabdAccessibility.enabled(ctx)
                notifyOn = NabdNotifications.enabled(ctx)
                // The floating orb can take a call command while this screen is away; the command
                // log is where that shows up, so the one ask still lands the first time he tries.
                if (CallPermissions.missing(ctx).isNotEmpty() &&
                    NabdLog.recent(ctx).any { CallPermissions.isCallByName(it) }
                ) askCallPermissionsOnce()
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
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

    val overlayPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(ctx)) {
            OverlayService.start(ctx)
            overlayOn = true
        }
    }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    val onOrbTap: () -> Unit = {
        when {
            session.orbState == OrbState.LISTENING -> session.stopListening()
            !hasMic -> permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            else -> session.startListening()
        }
    }

    val onToggleOverlay: () -> Unit = {
        if (overlayOn || OverlayService.isRunning()) {
            OverlayService.stop(ctx)
            overlayOn = false
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            if (!hasMic) permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            if (!Settings.canDrawOverlays(ctx)) {
                overlayPermLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))
                )
            } else {
                OverlayService.start(ctx)
                overlayOn = true
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            when (session.tab) {
                0 -> HomeTab(
                    store = store,
                    timer = timer,
                    orbState = session.orbState,
                    status = session.status,
                    result = session.result,
                    overlayOn = overlayOn,
                    voiceOn = voiceOn,
                    controlOn = controlOn,
                    notifyOn = notifyOn,
                    onOrbTap = onOrbTap,
                    onCommand = { text ->
                        if (CallPermissions.isCallByName(text)) askCallPermissionsOnce()
                        session.handle(text)
                    },
                    onUndo = { session.undo() },
                    onReplay = {
                        splashDone = false
                        replay++
                    },
                    onToggleOverlay = onToggleOverlay,
                    onToggleVoice = {
                        voiceOn = !voiceOn
                        VoicePrefs.set(ctx, voiceOn)
                        if (!voiceOn) speaker.stop()
                    },
                    onToggleNotify = { NabdNotifications.openSettings(ctx) },
                    onToggleControl = {
                        // Never enabled from inside the app: he turns it on in the phone's own
                        // settings after reading what it does.
                        if (controlOn) NabdAccessibility.openSettings(ctx) else askControl = true
                    }
                )
                1 -> ExpensesTab(store)
                else -> AgendaTab(store)
            }
            Dock(session.tab) { session.tab = it }
        }
        if (!splashDone) {
            SplashOverlay(ready = ready, onFinished = { splashDone = true }, replayKey = replay)
        }
        if (askControl) {
            ControlDisclosure(
                onEnable = { askControl = false; NabdAccessibility.openSettings(ctx) },
                onClose = { askControl = false }
            )
        }
    }
}
