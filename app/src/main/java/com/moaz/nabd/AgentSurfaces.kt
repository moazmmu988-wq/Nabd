package com.moaz.nabd

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import kotlinx.coroutines.launch

/**
 * The four surfaces an agent core talks to its UI through, built to be handed over rather than
 * plugged in.
 *
 * Every one of them is plain data in and callbacks out: no state of its own that the core has to
 * know about, no reference to any agent module, no assumption about who is drawing them. They are
 * Compose because the rest of the app is, and they are painted with the same gold, the same ink
 * and the same type as the orb, so a borrowed loop can drive them without looking borrowed.
 *
 * Nothing here decides anything. The status strip shows the phase it is told; the ink goes where
 * it is told; the bubble says the words it is given; the panel hands back what was typed.
 */

// ---- 1. the status strip -------------------------------------------------------------------

/** What the agent is doing, in one of six phases, plus the step in its own words. */
enum class AgentPhase(val label: String, val tone: Color) {
    IDLE("جاهز", Muted),
    THINKING("بفهم الأمر", Gold),
    ACTING("بنفّذ على الشاشة", ActionBlue),
    WAITING("مستني منك", Amber),
    DONE("خلص", Success),
    FAILED("وقفت", Danger)
}

/**
 * @param detail the step, in the agent's words: «بفتح الإعدادات», «بدوس على البحث». Empty is
 *        fine; the strip then shows the phase alone.
 * @param canStop false while there is nothing to stop, so the control does not lie.
 */
data class AgentStatus(
    val phase: AgentPhase,
    val detail: String = "",
    val canStop: Boolean = true
) {
    /** The one line the strip publishes: the step if there is one, otherwise the phase. */
    fun step(): String = detail.ifBlank { phase.label }
}

/**
 * The strip that says what the agent is doing right now, and the one control that ends it.
 *
 * It sits at the top of the screen the agent is working on. The dot's colour is the phase, the
 * words are the phase and the step, and «وقّف» is only there when stopping means something.
 */
@Composable
fun AgentStatusStrip(
    status: AgentStatus,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(GlassFill)
            .border(1.dp, status.phase.tone.copy(alpha = 0.45f), shape)
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics { contentDescription = "agent-status:" + status.phase.name },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(8.dp).clip(CircleShape).background(status.phase.tone)
                .semantics { contentDescription = "agent-phase:" + status.phase.name }
        )
        Spacer(Modifier.width(8.dp))
        Column(
            Modifier.weight(1f)
                // The acceptance test looks for one node whose description starts with `step:`
                // for each step while it runs, so the step is the description and it changes
                // exactly when the step changes.
                .semantics { contentDescription = "step:" + status.step() }
        ) {
            Text(
                status.phase.label,
                style = LabelStyle.copy(color = status.phase.tone, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (status.detail.isNotBlank()) {
                Text(
                    status.detail,
                    style = SmallStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (status.canStop) {
            Box(
                Modifier.clip(shape).background(Danger.copy(alpha = 0.16f))
                    .border(1.dp, Danger.copy(alpha = 0.5f), shape)
                    .clickable { onStop() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { contentDescription = "agent-stop" },
                contentAlignment = Alignment.Center
            ) { Text("وقّف", style = LabelStyle.copy(color = Danger)) }
        }
    }
}

// ---- 2. the cursor: the handle the agent acts through, not a drawing beside it ------------

/** A point on the screen the agent is working on, in that screen's own pixels. */
data class InkPoint(val x: Float, val y: Float)

/**
 * What the pearl can report back.
 *
 * The overlay is the agent's hand, so it has to be able to say that the hand is not there. On a
 * screen Android hides application overlays over — Settings, a banking app, anything with
 * `SYSTEM_ALERT_WINDOW` filtered — there is no pearl to show and no ring to close. The caller must
 * be told that before it taps, because a tap with nothing drawn is the invisible press this whole
 * component exists to prevent.
 */
sealed interface InkOutcome {
    /** The pearl is on the point and the ring has closed: the caller may dispatch the tap now. */
    data object Arrived : InkOutcome

    /** Nothing was drawn and nothing may be pressed. [reason] is for the caller to say out loud. */
    data class CouldNotShow(val reason: String) : InkOutcome
}

/**
 * Drives the pearl, and is the only thing allowed to say a press may happen.
 *
 * @param canShow asked before every trip: the caller passes whether the overlay can actually be
 *        drawn on the screen in front right now. It is a lambda, not a value, because the answer
 *        changes with the screen and the check has to be at the moment of the press.
 */
class InkPlayer(private val canShow: () -> Boolean = { true }) {

    var head by mutableStateOf<InkPoint?>(null)
        private set
    var path by mutableStateOf<List<InkPoint>>(emptyList())
        private set
    var pressed by mutableStateOf(false)
        private set

    /** What it is about to press, in words, written beside the pearl. */
    var label by mutableStateOf("")
        private set

    /** The point the ring is closing on; null when it is only travelling. */
    var target by mutableStateOf<InkPoint?>(null)
        private set

    private val progress = Animatable(0f)

    /**
     * The contract, in one call: walk the pearl to [point], write [label] beside it, close the
     * ring, hold it long enough to be seen, and only then return [InkOutcome.Arrived]. Nothing is
     * pressed unless this returns Arrived.
     */
    suspend fun pressAt(
        point: InkPoint,
        label: String,
        msPerLeg: Int = 220,
        holdMs: Long = 200L
    ): InkOutcome {
        if (!canShow()) {
            clear()
            return InkOutcome.CouldNotShow("مش قادر أرسم المؤشر على الشاشة دي")
        }
        this.label = label
        this.target = point
        val route = routeTo(listOf(point))
        walk(route, msPerLeg)
        pressed = true
        kotlinx.coroutines.delay(holdMs)
        pressed = false
        return InkOutcome.Arrived
    }

    /** Travel without pressing: for showing where it is going before it goes. */
    suspend fun travelTo(points: List<InkPoint>, msPerLeg: Int = 220): InkOutcome {
        if (!canShow()) {
            clear()
            return InkOutcome.CouldNotShow("مش قادر أرسم المؤشر على الشاشة دي")
        }
        target = points.lastOrNull()
        walk(routeTo(points), msPerLeg)
        return InkOutcome.Arrived
    }

    fun clear() {
        head = null
        path = emptyList()
        pressed = false
        target = null
        label = ""
    }

    private fun routeTo(points: List<InkPoint>): List<InkPoint> {
        if (points.isEmpty()) return emptyList()
        val from = head
        return if (from == null) points else listOf(from) + points
    }

    private suspend fun walk(route: List<InkPoint>, msPerLeg: Int) {
        if (route.isEmpty()) return
        path = emptyList()
        head = route.first()
        for (i in 1 until route.size) {
            val a = route[i - 1]
            val b = route[i]
            progress.snapTo(0f)
            progress.animateTo(1f, tween(msPerLeg, easing = LinearEasing)) {
                val t = value
                head = InkPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
            path = path + b
        }
    }
}

@Composable
fun rememberInkPlayer(canShow: () -> Boolean = { true }): InkPlayer = remember { InkPlayer(canShow) }

/**
 * The pearl, its trail, the ring and the words.
 *
 * The press is bound to the pearl: the core moves it to the control first and taps second, so the
 * same surface has to be able to show three things at once — the path it took, where it is now,
 * and the control it is about to press. All three are drawn from what the caller passes, which
 * means a still frame of «about to press here» is just as valid as a moving one.
 *
 * @param path the trail, oldest first. It fades towards its start, so the newest stretch is the
 *        brightest and the screen behind stays readable.
 * @param head where the pearl is now; null hides it.
 * @param target the control it will press; a ring closes on it. Null draws no ring.
 * @param pressed true for the instant of the tap: the ring fills and a tick appears, so a
 *        screenshot of the press cannot be mistaken for a screenshot of the approach.
 * @param label what it is pressing, written beside the ring. Empty draws nothing.
 */
@Composable
fun CursorInkOverlay(
    path: List<InkPoint>,
    head: InkPoint?,
    target: InkPoint?,
    pressed: Boolean,
    modifier: Modifier = Modifier,
    label: String = "",
    pearlRadius: Dp = 9.dp,
    ringRadius: Dp = 22.dp
) {
    Canvas(modifier.fillMaxSize().semantics { contentDescription = "agent-ink" }) {
        drawInk(path, head, target, pressed, pearlRadius.toPx(), ringRadius.toPx(), label)
    }
}

/**
 * The drawing itself, on its own so the same ink can be drawn by anything that has a DrawScope,
 * including the floating overlay, without going through the composable above.
 */
fun DrawScope.drawInk(
    path: List<InkPoint>,
    head: InkPoint?,
    target: InkPoint?,
    pressed: Boolean,
    pearlPx: Float,
    ringPx: Float,
    label: String = ""
) {
    // The trail: a tapering gold line, brightest at the pearl. Straight segments, because the
    // core reports the points it actually visited and a curve through them would be a claim
    // about a path it did not take.
    if (path.size >= 2) {
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            val age = (i - 1).toFloat() / (path.size - 1).toFloat()   // 0 = oldest
            val alpha = 0.08f + 0.55f * age
            drawLine(
                color = Gold.copy(alpha = alpha),
                start = Offset(a.x, a.y),
                end = Offset(b.x, b.y),
                strokeWidth = (2f + 3f * age),
                cap = StrokeCap.Round
            )
        }
    }

    // The control it is going to press: a ring that closes as the pearl arrives.
    if (target != null) {
        val c = Offset(target.x, target.y)
        drawCircle(
            brush = Brush.radialGradient(
                0f to Gold.copy(alpha = if (pressed) 0.30f else 0.12f),
                1f to Color.Transparent,
                center = c,
                radius = ringPx * 1.8f
            ),
            radius = ringPx * 1.8f,
            center = c
        )
        drawCircle(
            color = Gold.copy(alpha = if (pressed) 0.95f else 0.65f),
            radius = if (pressed) ringPx * 0.72f else ringPx,
            center = c,
            style = Stroke(width = if (pressed) 4f else 2.5f)
        )
        if (pressed) {
            // The tap itself, in the same language as the orb's tick: it appears, it was not
            // always there.
            val tick = Path().apply {
                moveTo(c.x - ringPx * 0.28f, c.y)
                lineTo(c.x - ringPx * 0.05f, c.y + ringPx * 0.24f)
                lineTo(c.x + ringPx * 0.32f, c.y - ringPx * 0.22f)
            }
            drawPath(tick, Gold, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
        }
        if (label.isNotBlank()) {
            // What it is about to press, beside the ring: a pearl with no words is a mystery,
            // and the whole point of drawing the press is that he can see what it is pressing.
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.argb(235, 255, 243, 214)
                textSize = ringPx * 0.95f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            val w = paint.measureText(label)
            val x = (c.x - w / 2f).coerceAtLeast(ringPx)
            val y = (c.y - ringPx * 1.6f).coerceAtLeast(ringPx * 2f)
            drawContext.canvas.nativeCanvas.drawText(label, x, y, paint)
        }
    }

    // The pearl.
    if (head != null) {
        val h = Offset(head.x, head.y)
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.95f),
                0.45f to Gold.copy(alpha = 0.85f),
                1f to Gold.copy(alpha = 0f),
                center = h,
                radius = pearlPx * 2.2f
            ),
            radius = pearlPx * 2.2f,
            center = h
        )
        drawCircle(color = Cream, radius = pearlPx * 0.55f, center = h)
    }
}

// ---- 3. the reply bubble -------------------------------------------------------------------

/** Opaque, because a bubble over another app has another app's words behind it. */
private val AgentSheet = Color(0xFF0C0E13)

enum class ReplyTone(val accent: Color) {
    ANSWER(Gold),
    DONE(Success),
    FAILED(Danger),
    QUESTION(Amber)
}

/**
 * One reply, as the core produced it.
 *
 * @param canRepeat and @param canUndo are what the bubble offers; it never invents an action the
 *        core did not say it can do.
 */
data class AgentReply(
    val text: String,
    val tone: ReplyTone = ReplyTone.ANSWER,
    val canRepeat: Boolean = false,
    val canUndo: Boolean = false
)

/**
 * The answer, drawn over whatever app is in front.
 *
 * It is a bubble and not a dialog: it never takes the screen, it never blocks a tap that is not
 * on it, and it can be read while the agent is already doing the next thing. The text is capped
 * and ellipsised rather than allowed to grow the bubble past the screen.
 */
@Composable
fun AgentReplyBubble(
    reply: AgentReply?,
    onRepeat: () -> Unit = {},
    onUndo: () -> Unit = {},
    modifier: Modifier = Modifier,
    maxLines: Int = 6
) {
    if (reply == null || reply.text.isBlank()) return
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AgentSheet)
            .border(1.dp, reply.tone.accent.copy(alpha = 0.45f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics { contentDescription = "agent-reply:" + reply.tone.name }
    ) {
        Text(
            reply.text,
            style = BodyStyle.copy(color = Cream),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { contentDescription = "agent-reply-text" }
        )
        if (reply.canRepeat || reply.canUndo) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (reply.canRepeat) {
                    BubbleAction("كرر", "agent-repeat", Gold, onRepeat)
                }
                if (reply.canUndo) {
                    BubbleAction("تراجع", "agent-undo", Danger, onUndo)
                }
            }
        }
    }
}

@Composable
private fun BubbleAction(label: String, desc: String, tone: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape).background(tone.copy(alpha = 0.14f))
            .border(1.dp, tone.copy(alpha = 0.45f), shape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 5.dp)
            .semantics { contentDescription = desc }
    ) { Text(label, style = SmallStyle.copy(color = tone)) }
}

// ---- 4. the input panel --------------------------------------------------------------------

/**
 * Type instead of speak.
 *
 * The same three things as the orb's own pill — a field, a send, a way out — with nothing else
 * attached: no knowledge of who is listening, no state that outlives the panel, and no assumption
 * that the keyboard is already open. It hands the words back and clears itself; whether they go
 * to the borrowed loop or to ours is the caller's business.
 */
@Composable
fun AgentInputPanel(
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    hint: String = "اكتب الأمر بالمصري…"
) {
    var text by remember { mutableStateOf("") }
    val shape = RoundedCornerShape(50)
    val send = {
        if (text.isNotBlank()) {
            onSubmit(text)
            text = ""
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(GlassFill)
            .border(1.dp, GlassBorder, shape)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics { contentDescription = "agent-input" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) {
                Text(hint, style = BodyStyle.copy(color = Placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = BodyStyle,
                singleLine = true,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Gold),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "agent-input-field" }
            )
        }
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(CardDark).clickable { onCancel() }
                .semantics { contentDescription = "agent-input-close" },
            contentAlignment = Alignment.Center
        ) { Text("✕", style = TextStyle(fontFamily = Plex, fontSize = 12.sp, color = Muted)) }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(goldButtonBrush).clickable { send() }
                .semantics { contentDescription = "agent-input-send" },
            contentAlignment = Alignment.Center
        ) {
            Text("←", style = TextStyle(fontFamily = Plex, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Obsidian))
        }
    }
}

// ---- the four of them together, for a screenshot and for whoever wires them up --------------

/**
 * All four on one stage, over whatever is behind them.
 *
 * This is the shape the core will see: a strip at the top, the ink across the middle, a bubble
 * above the panel, and the panel at the bottom. It takes a background so it can be dropped over a
 * live screen — in a preview, in a test, or in the overlay once the core lands.
 */
@Composable
fun AgentSurfacesStage(
    status: AgentStatus,
    reply: AgentReply?,
    player: InkPlayer,
    target: InkPoint?,
    onStop: () -> Unit,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    onRepeat: () -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    showInput: Boolean = true
) {
    Box(modifier.fillMaxSize()) {
        CursorInkOverlay(player.path, player.head, target, player.pressed)
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            AgentStatusStrip(status, onStop)
            Spacer(Modifier.weight(1f))
            AgentReplyBubble(reply, onRepeat, onUndo)
            if (showInput) {
                Spacer(Modifier.height(10.dp))
                AgentInputPanel(onSubmit, onCancel)
            }
        }
    }
}

/** Walks the pearl to [target] and taps it, for a demo or a test that wants the whole gesture. */
@Composable
fun rememberInkDemo(player: InkPlayer, target: InkPoint?): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        val t = target ?: InkPoint(0f, 0f)
        scope.launch {
            player.travelTo(listOf(InkPoint(t.x - 220f, t.y - 160f), InkPoint(t.x - 90f, t.y - 40f)))
            // The whole gesture, through the one call that decides whether a tap may happen.
            player.pressAt(t, "")
        }
    }
}

// ---- a self-driving demo, for photographing them before the core exists ---------------------

/**
 * DEBUG ONLY. The four surfaces over whatever is behind them, moving through a whole turn on
 * their own: think, walk the pearl to a control, wait, press, done. It exists so the components
 * can be photographed on the emulator before any agent core is wired to them, and it is behind
 * [AgentDemo.on] so it never reaches a build he uses.
 */
object AgentDemo {
    /**
     * Off. It was on for one build so the four could be photographed over the home screen; the
     * flag stays here, off, because a debug stage that draws over the app is exactly the kind of
     * thing that reaches a build he uses if nobody is looking.
     */
    const val on = false
}

@Composable
fun AgentDemoStage() {
    val player = rememberInkPlayer()
    var phase by remember { mutableStateOf(AgentPhase.THINKING) }
    var detail by remember { mutableStateOf("بقرا الشاشة") }
    var reply by remember { mutableStateOf<AgentReply?>(null) }
    val target = remember { InkPoint(720f, 1180f) }

    LaunchedEffect(Unit) {
        while (true) {
            phase = AgentPhase.THINKING
            detail = "بفهم الأمر"
            reply = AgentReply("بفتح الإعدادات وأدوّر على الواي فاي.", ReplyTone.ANSWER)
            kotlinx.coroutines.delay(1200)

            phase = AgentPhase.ACTING
            detail = "بحَرّك المؤشر على الزرار"
            player.travelTo(listOf(InkPoint(300f, 820f), InkPoint(560f, 1000f)))
            phase = AgentPhase.WAITING
            detail = "مستني التأكيد"
            // The contract in one call: it arrives, or it says it could not be drawn and nothing
            // is pressed.
            player.pressAt(target, "الواي فاي")

            phase = AgentPhase.DONE
            detail = ""
            reply = AgentReply("تم. الواي فاي اتفعّل.", ReplyTone.DONE, canRepeat = true, canUndo = true)
            kotlinx.coroutines.delay(1600)
            player.clear()
        }
    }

    AgentSurfacesStage(
        status = AgentStatus(phase, detail),
        reply = reply,
        player = player,
        target = player.target,
        onStop = {},
        onSubmit = {},
        onCancel = {},
        onRepeat = {},
        onUndo = {}
    )
}
