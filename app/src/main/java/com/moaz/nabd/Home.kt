package com.moaz.nabd

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase { REST, LISTENING, THINKING, SPEAKING, ERROR }

private const val IDLE_HINT = "اضغط على النبض واتكلم. نبض بيسمعك وبيرد عليك بصوته."

/**
 * Owns the voice session: record -> Gemini -> speak. The orb's look is driven by [phase].
 */
class NabdController(private val ctx: Context, private val scope: CoroutineScope) {

    var phase by mutableStateOf(Phase.REST)
        private set
    var status by mutableStateOf("اضغط على النبض واتكلم")
        private set
    var replyText by mutableStateOf("")
        private set
    var errorText by mutableStateOf<String?>(null)
        private set

    private val recorder = Recorder()
    private val speaker = Speaker(ctx)
    private var autoStop: Job? = null
    private var debugAudio: ByteArray? = null

    val keyPresent: Boolean get() = BuildConfig.GEMINI_API_KEY.isNotBlank()

    fun setDebugAudio(bytes: ByteArray?) {
        debugAudio = bytes
    }

    fun forcePhase(p: Phase, text: String = "") {
        phase = p
        if (text.isNotEmpty()) replyText = text
    }

    fun onOrbTap() {
        when (phase) {
            Phase.REST, Phase.ERROR -> begin()
            Phase.LISTENING -> finish()
            Phase.THINKING -> Unit
            Phase.SPEAKING -> {
                speaker.stop()
                toRest()
            }
        }
    }

    private fun begin() {
        if (!keyPresent) {
            errorText = "المفتاح مش مضبوط في النسخة دي، فنبض مش هيعرف يرد."
            phase = Phase.ERROR
            status = "المفتاح ناقص"
            return
        }
        errorText = null
        replyText = ""
        if (debugAudio == null && !recorder.start()) {
            errorText = recorder.error
            phase = Phase.ERROR
            status = "الميكروفون مش متاح"
            return
        }
        phase = Phase.LISTENING
        status = "بسمعك… اضغط تاني لما تخلص"
        autoStop = scope.launch {
            delay(20_000)
            if (phase == Phase.LISTENING) finish()
        }
    }

    private fun finish() {
        autoStop?.cancel()
        autoStop = null
        val wav = debugAudio ?: recorder.stop()
        if (wav == null || wav.size < 2000) {
            phase = Phase.REST
            status = "مسمعتش حاجة، جرّب تاني"
            return
        }
        phase = Phase.THINKING
        status = "بفكر…"
        scope.launch {
            try {
                val model = withContext(Dispatchers.IO) {
                    ModelChoice.resolve(ctx, BuildConfig.GEMINI_API_KEY)
                }
                val text = withContext(Dispatchers.IO) {
                    Gemini.reply(BuildConfig.GEMINI_API_KEY, model, wav)
                }
                replyText = text
                phase = Phase.SPEAKING
                status = "بيكلمك…"
                speaker.speak(text) {
                    if (phase == Phase.SPEAKING) toRest()
                }
            } catch (e: Gemini.ApiError) {
                fail(e.userMessage)
            } catch (e: Throwable) {
                fail("مفيش اتصال بالإنترنت. اتأكد من الشبكة.")
            }
        }
    }

    private fun fail(msg: String) {
        errorText = msg
        phase = Phase.ERROR
        status = "حصلت مشكلة"
    }

    private fun toRest() {
        phase = Phase.REST
        status = "اضغط على النبض واتكلم"
    }

    fun clearConversation() {
        replyText = ""
        errorText = null
        toRest()
    }

    fun shutdown() {
        autoStop?.cancel()
        recorder.cancel()
        speaker.shutdown()
    }
}

/** Picks a model once, then remembers it. Google retires model ids, so it asks the live list. */
object ModelChoice {
    private const val PREFS = "nabd"
    private const val KEY = "model"

    fun resolve(ctx: Context, key: String): String {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY, null)
        if (!saved.isNullOrBlank()) return saved
        val models = Gemini.listModels(key)
        val chosen = Gemini.chooseModel(models)
        prefs.edit().putString(KEY, chosen).apply()
        return chosen
    }
}

@Composable
fun HomeScreen(
    forcedPhase: Phase? = null,
    frozenAtMs: Long? = null,
    debugAudio: ByteArray? = null
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { NabdController(ctx, scope) }
    DisposableEffect(Unit) { onDispose { controller.shutdown() } }
    LaunchedEffect(forcedPhase, debugAudio) {
        controller.setDebugAudio(debugAudio)
        forcedPhase?.let { controller.forcePhase(it, "ده رد تجريبي على الرسالة اللي سمعتها.") }
    }

    val phase = forcedPhase ?: controller.phase
    val hasPermission = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.onOrbTap() else controller.forcePhase(Phase.ERROR)
    }

    val onTap: () -> Unit = {
        if (forcedPhase == null) {
            if (phase == Phase.REST && !hasPermission && debugAudio == null) {
                permission.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                controller.onOrbTap()
            }
        }
    }

    var menuOpen by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        val r = OrbGeom.radius(w, h)
        val clock = rememberOrbClock(phase, frozenAtMs)

        OrbStage(clock, { t ->
            when (phase) {
                Phase.LISTENING -> listeningFrame(t)
                Phase.THINKING -> thinkingFrame(t)
                Phase.SPEAKING -> speakingFrame(t)
                else -> restFrame(t)
            }
        }, Modifier.fillMaxSize())

        // Touch target over the orb, with generous margin so it is easy to hit.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = OrbGeom.centerY(h) - r * 1.3f)
                .size(r * 2.6f)
                .clip(CircleShape)
                .clickable { onTap() }
                .semantics {
                    contentDescription = "orb"
                    stateDescription = phase.name
                }
        )

        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Row(
                Modifier.fillMaxWidth().height(46.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable { menuOpen = true }
                            .semantics { contentDescription = "menu" },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("⋮", style = TextStyle(fontSize = 22.sp, color = Gold))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (controller.keyPresent) "مفتاح Gemini: مضبوط" else "مفتاح Gemini: مش مضبوط",
                                    style = TextStyle(fontFamily = Tajawal, fontSize = 14.sp, color = Cream)
                                )
                            },
                            onClick = { menuOpen = false }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "مسح المحادثة",
                                    style = TextStyle(fontFamily = Tajawal, fontSize = 14.sp, color = Cream)
                                )
                            },
                            onClick = {
                                menuOpen = false
                                controller.clearConversation()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "عن نَبْض",
                                    style = TextStyle(fontFamily = Tajawal, fontSize = 14.sp, color = Cream)
                                )
                            },
                            onClick = { menuOpen = false }
                        )
                    }
                }
            }

            Spacer(Modifier.height((OrbGeom.nameTop(w, h) - 46.dp).coerceAtLeast(0.dp)))

            Text(
                "نَبْض",
                style = NameStyle,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .semantics { contentDescription = "app-name" }
            )
            Spacer(Modifier.height(4.dp))
            Text(
                controller.status,
                style = SmallStyle,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .semantics { contentDescription = "status:${controller.status}" }
            )
            Spacer(Modifier.height(14.dp))

            GlassCard(Modifier.fillMaxWidth().weight(1f)) {
                val reply = controller.replyText
                val error = controller.errorText
                Text(
                    if (reply.isNotBlank()) reply else if (error != null) error else IDLE_HINT,
                    style = if (error != null && reply.isBlank()) BodyStyle.copy(color = WarmError) else BodyStyle,
                    modifier = Modifier.semantics {
                        contentDescription = "reply:" + (reply.ifBlank { error ?: IDLE_HINT })
                    }
                )
            }

            Spacer(Modifier.height(12.dp))
            GoldButton(
                label = when (phase) {
                    Phase.LISTENING -> "وقف واستمع للرد"
                    Phase.THINKING -> "بيفكر…"
                    Phase.SPEAKING -> "وقف الكلام"
                    else -> "اضغط واتكلم"
                },
                onClick = onTap
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.clip(shape).background(GlassFill).border(1.dp, GlassBorder, shape)) {
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(0f to GlassTopLight, 0.45f to Color.Transparent)
                )
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            content()
        }
    }
}

@Composable
fun GoldButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .shadow(16.dp, shape, ambientColor = GoldMid, spotColor = GoldMid)
            .clip(shape)
            .background(goldButtonBrush)
            .clickable { onClick() }
            .semantics { contentDescription = "primary-button" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = TextStyle(
                fontFamily = Tajawal,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = Obsidian
            )
        )
    }
}
