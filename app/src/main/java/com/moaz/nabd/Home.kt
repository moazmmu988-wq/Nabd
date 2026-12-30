package com.moaz.nabd

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

val CHIPS = listOf(
    "دفعت 150 جنيه قهوة",
    "فكرني بكرة الساعة 9 الصبح أجيب دوا",
    "تايمر 3 دقايق للشاي",
    "ضيف مهمة أخلص التقرير عاجل",
    "صرفت ميتين بنزين"
)

@Composable
fun Backdrop() {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    0f to InkTop,
                    0.48f to InkMid,
                    1f to Obsidian,
                    center = androidx.compose.ui.geometry.Offset(540f, 560f),
                    radius = 1600f
                )
            )
    )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    borderColor: Color = GlassBorder,
    // A card that sits on the page can be glass, because the page behind it is its own. A sheet
    // over the page cannot: at 85% the words underneath showed through it and the two texts sat
    // on top of each other, which is what the disclosure and the log looked like.
    fill: Color = GlassFill,
    content: @Composable () -> Unit
) {
    Box(modifier.clip(shape).background(fill).border(1.dp, borderColor, shape)) {
        Box(
            Modifier
                .matchParentSize()
                .background(Brush.verticalGradient(0f to GlassTopLight, 0.5f to Color.Transparent))
        )
        content()
    }
}

@Composable
fun GoldButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) goldButtonBrush else Brush.linearGradient(listOf(Color(0xFF2A2620), Color(0xFF3A342A))))
            .clickable(enabled = enabled) { onClick() }
            .semantics { contentDescription = "gold-button" },
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = ButtonLabelStyle)
    }
}

/**
 * One card per timer, each with the name he gave it. A second timer used to cancel the first, so
 * the screen only ever had one to draw; the brain keeps them all now, and if the screen drew one
 * the others would exist only in the notification. Running timers come first, in the brain's own
 * order, then the paused ones.
 */
@Composable
fun TimerBanner(
    timers: List<NabdTimer>,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCancel: (Long) -> Unit
) {
    if (timers.isNotEmpty()) {
        Column(Modifier.fillMaxWidth()) {
            if (timers.size > 1) {
                Text(
                    "المؤقتات",
                    style = KpiLabelStyle,
                    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                )
            }
            for (t in timers) {
                val shape = RoundedCornerShape(16.dp)
                GlassCard(Modifier.fillMaxWidth().padding(top = 8.dp), shape, Gold.copy(alpha = 0.4f)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(t.label, style = LabelStyle.copy(color = Cream))
                                Text(
                                    String.format(java.util.Locale.US, "%02d:%02d", t.remaining / 60, t.remaining % 60),
                                    style = GoldNumStyle,
                                    modifier = Modifier.semantics { contentDescription = "timer-clock" }
                                )
                            }
                            Row {
                                Box(
                                    Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                                        .clickable { if (t.paused) onResume(t.id) else onPause(t.id) }
                                        .semantics { contentDescription = "timer-pause:" + t.label },
                                    contentAlignment = Alignment.Center
                                ) { Text(if (t.paused) "▶" else "❚❚", style = SmallStyle.copy(color = Cream)) }
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    Modifier.size(32.dp).clip(CircleShape).background(Danger.copy(alpha = 0.2f))
                                        .clickable { onCancel(t.id) }
                                        .semantics { contentDescription = "timer-cancel:" + t.label },
                                    contentAlignment = Alignment.Center
                                ) { Text("✕", style = SmallStyle.copy(color = Danger)) }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.10f))) {
                            Box(
                                Modifier
                                    .fillMaxWidth(if (t.total == 0) 0f else (t.remaining.toFloat() / t.total).coerceIn(0f, 1f))
                                    .height(3.dp)
                                    .background(if (t.paused) Gold.copy(alpha = 0.5f) else Gold)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ResultCard(result: CommandResult, onUndo: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(result.color))
                    Spacer(Modifier.width(8.dp))
                    Text(result.title, style = LabelStyle.copy(color = result.color))
                }
                if (result.undo != null) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.10f))
                            .clickable { onUndo() }.padding(horizontal = 10.dp, vertical = 4.dp)
                            .semantics { contentDescription = "undo" }
                    ) { Text("تراجع", style = SmallStyle.copy(color = Cream)) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                result.detail,
                style = BodyStyle,
                modifier = Modifier.semantics { contentDescription = "result:" + result.detail }
            )
        }
    }
}

// ---- the log, and the commands he just gave ---------------------------------

/**
 * One line of the on-phone log, split back into the three parts `NabdLog` wrote it from:
 * "dd/MM HH:mm:ss · kind · what happened". The brain writes a command as «the words → what came
 * of them», so the words he actually said can be read back and run again.
 */
data class LogLine(val time: String, val kind: String, val body: String) {

    /** The words of a command, when this line is one. Null for the screen and cursor lines. */
    val command: String?
        get() = if (kind in COMMAND_KINDS) body.substringBefore(" → ").trim().takeIf { it.isNotEmpty() } else null

    val tone: Color
        get() = when (kind) {
            "تم" -> Success
            "مرفوض", "خطأ" -> Danger
            "لمسة", "تمرير", "بحث" -> ActionBlue
            "مؤشر", "تعليم" -> Amber
            "صوت", "إشعارات" -> Gold
            else -> Muted
        }
}

private val COMMAND_KINDS = setOf("تم", "مرفوض", "خطأ")

/**
 * What a sheet is painted with. Not the glass the cards use: a sheet sits over the page, and at
 * 85% the page's own words showed through it, so «مش دلوقتي» was drawn on top of a sentence from
 * the screen behind. A sheet that covers the page has to be able to cover it.
 */
private val SheetFill = Color(0xFF0C0E13)

/** Newest first, the way `NabdLog` keeps them. Nothing here leaves the phone. */
fun readLog(ctx: android.content.Context, limit: Int = 60): List<LogLine> =
    NabdLog.recent(ctx).take(limit).map { line ->
        val parts = line.split(" · ", limit = 3)
        when (parts.size) {
            3 -> LogLine(parts[0], parts[1], parts[2])
            2 -> LogLine(parts[0], parts[1], "")
            else -> LogLine("", "", line)
        }
    }

/** The last commands he gave, so the thing he just said is one press away from being said again. */
fun recentCommands(ctx: android.content.Context, limit: Int = 3): List<LogLine> =
    readLog(ctx, 40).mapNotNull { l -> l.command?.let { l to it } }.take(limit).map { it.first }

/** The last three commands, each with the one button that matters: run it again. */
@Composable
fun RecentCommands(commands: List<LogLine>, onRepeat: (String) -> Unit) {
    val items = commands.mapNotNull { l -> l.command?.let { l to it } }
    if (items.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text("آخر الأوامر", style = KpiLabelStyle, modifier = Modifier.padding(bottom = 6.dp))
            for ((line, text) in items) {
                GlassCard(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(line.tone))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text,
                                style = BodyStyle.copy(color = Cream),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { contentDescription = "last:" + text }
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(Gold.copy(alpha = 0.16f))
                                .clickable { onRepeat(text) }.padding(horizontal = 10.dp, vertical = 4.dp)
                                .semantics { contentDescription = "repeat:" + text }
                        ) { Text("كرر", style = GoldTextStyle) }
                    }
                }
            }
        }
    }
}

/**
 * The log, on a screen. `NabdLog` has been writing it since the beginning and nothing showed it,
 * so a wrong action or a dead circle could only be guessed at. Every line is here, newest first,
 * with what kind it was, and it can be cleared.
 */
@Composable
fun LogSheet(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        GlassCard(Modifier.fillMaxWidth(), fill = SheetFill) { LogBody(onClose) }
    }
}

/**
 * The log's own content, with no window around it, so the same thing can be a sheet from the home
 * screen today and a tab of its own the day someone adds the fourth tab.
 */
@Composable
fun LogBody(onClose: (() -> Unit)? = null) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var bump by remember { mutableStateOf(0) }
    var askClear by remember { mutableStateOf(false) }
    val lines = remember(bump) { readLog(ctx) }
    Column(Modifier.padding(16.dp).heightIn(max = 560.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("السجل", style = ScreenTitleStyle)
            Row {
                MiniChip("تحديث", "log-refresh", Gold) { bump++ }
                Spacer(Modifier.width(6.dp))
                MiniChip(if (askClear) "متأكد؟" else "امسح", "log-clear", Danger) {
                    if (askClear) {
                        NabdLog.clear(ctx)
                        askClear = false
                        bump++
                    } else {
                        askClear = true
                    }
                }
            }
        }
        Text(
            if (lines.isEmpty()) "السجل فاضي."
            else "آخر ${lines.size} حاجة حصلت على التليفون. مفيش حاجة بتطلع من الجهاز.",
            style = SmallStyle
        )
        Spacer(Modifier.height(10.dp))
        if (lines.isEmpty()) {
            // An empty sheet used to be a title, a line of text and «اقفل» floating in the middle
            // of nothing. It says what it is and what fills it.
            Box(
                Modifier.fillMaxWidth().heightIn(min = 170.dp).weight(1f, fill = false),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "لسه مفيش حاجة في السجل.\nأول أمر تقوله هيتكتب هنا، ومنه بتشتغل «كررها».",
                    style = SmallStyle,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        } else {
            // The list takes the room that is left instead of a fixed 340dp, which at a larger
            // font pushed «اقفل» onto the last line. The fade says there is more below, so a
            // line cut at the edge reads as a scroll and not as a broken sheet.
            Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    for (l in lines) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Box(Modifier.padding(top = 5.dp).size(6.dp).clip(CircleShape).background(l.tone))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(l.kind + " · " + l.time, style = SmallStyle.copy(color = l.tone))
                                Text(l.body, style = BodyStyle)
                            }
                        }
                    }
                }
                Box(Modifier.matchParentSize()) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(26.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, SheetFill)))
                    )
                }
            }
        }
        if (onClose != null) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().clickable { onClose() }.padding(8.dp)
                    .semantics { contentDescription = "log-close" },
                contentAlignment = Alignment.Center
            ) { Text("اقفل", style = SmallStyle) }
        }
    }
}

@Composable
private fun MiniChip(label: String, desc: String, tone: Color, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(tone.copy(alpha = 0.16f))
            .border(1.dp, tone.copy(alpha = 0.5f), RoundedCornerShape(50))
            .clickable { onClick() }.padding(horizontal = 10.dp, vertical = 5.dp)
            .semantics { contentDescription = desc }
    ) { Text(label, style = SmallStyle.copy(color = tone)) }
}

@Composable
fun CommandPill(onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(shape).background(GlassFill)
            .border(1.dp, GlassBorder, shape).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (text.isEmpty()) {
                    // One line, always: at a larger font the placeholder used to wrap and its
                    // second line was cut by the pill, so he saw «تايمر)» and nothing else.
                    Text(
                        "اكتب أمرك بالمصري… (مصروف / تذكير / تايمر)",
                        style = BodyStyle.copy(color = Placeholder),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                val submit = {
                    if (text.isNotBlank()) {
                        onSubmit(text)
                        text = ""
                    }
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    textStyle = BodyStyle,
                    singleLine = true,
                    cursorBrush = SolidColor(Gold),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "cmd-input" }
                )
            }
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(goldButtonBrush)
                    .clickable {
                        if (text.isNotBlank()) {
                            onSubmit(text)
                            text = ""
                        }
                    }
                    .semantics { contentDescription = "cmd-send" },
                contentAlignment = Alignment.Center
            ) { Text("←", style = TextStyle(fontFamily = Plex, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Obsidian)) }
        }
    }
}

/**
 * The one-time disclosure for the accessibility service: what it can do, in his words, before
 * the phone's own settings page opens. Nothing is enabled from here; he turns it on himself.
 */
@Composable
fun ControlDisclosure(onEnable: () -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        GlassCard(Modifier.fillMaxWidth(), fill = SheetFill) {
            Column(Modifier.padding(18.dp)) {
                Text("نبض يقدر يتحكم في الفون", style = ScreenTitleStyle)
                Spacer(Modifier.height(10.dp))
                Text(
                    "عشان ينفّذ أوامرك على الشاشة، نبض محتاج يشوف اللي عليها، ويدوس وينزل ويرجع. " +
                        "كل خطوة بتحصل لوحدها وبتشوفها قدامك. مفيش حاجة بتتسجل ومفيش حاجة بتطلع من التليفون.",
                    style = BodyStyle
                )
                Spacer(Modifier.height(14.dp))
                GoldButton("افتح إعدادات الوصول", onClick = onEnable)
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().clickable { onClose() }.padding(10.dp)
                        .semantics { contentDescription = "control-not-now" },
                    contentAlignment = Alignment.Center
                ) { Text("مش دلوقتي", style = SmallStyle) }
            }
        }
    }
}

/** The little gold-outlined pill used for the intro replay and the outside-the-app orb. */
@Composable
fun ActionChip(label: String, desc: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (active) Gold.copy(alpha = 0.18f) else CardDark.copy(alpha = 0.8f))
            .border(1.dp, if (active) Gold.copy(alpha = 0.7f) else Gold.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { contentDescription = desc }
    ) { Text(label, style = if (active) GoldTextStyle else GoldTextStyle.copy(color = Gold.copy(alpha = 0.85f))) }
}

// ---- what it reads, what it sends, what stays ---------------------------------

/**
 * The plain answer to the question an always-open microphone raises. Every line here is what the
 * code does, not what it is meant to do. If a change alters what is read, what is sent, or what is
 * kept, this page moves in the same push, or it becomes a lie.
 */
@Composable
fun PrivacySheet(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        GlassCard(Modifier.fillMaxWidth(), fill = SheetFill) { PrivacyBody(onClose) }
    }
}

@Composable
fun PrivacyBody(onClose: (() -> Unit)? = null) {
    Column(Modifier.padding(16.dp).heightIn(max = 600.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("🔒 الخصوصية", style = ScreenTitleStyle)
            MiniChip("اقفل", "privacy-close", Gold) { onClose?.invoke() }
        }
        Text("نَبْض شغال على تليفونك، والكلام ده كله صريح.", style = SmallStyle)
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
        ) {
            PrivacyHeading("اللي بيقراه")
            PrivacyLine("الميكروفون: بيسمع طول ما الدايرة شغالة، أو لما تدوس على الدايرة في التطبيق، وبطّل أول ما تقفلها.")
            PrivacyLine("الشاشة: بيقرا اللي مكتوب عليها وقت ما ينفّذ أمر على تطبيق تاني، عشان يعرف يدوس فين. القراية دي على التليفون ومش بتتبعت.")
            PrivacyLine("الإشعارات الجديدة: بتتحفظ في الذاكرة بس لو فعّلت القراية بالصوت، وآخر ٨ بس، وبتتمسح أول ما تتقال أو تقفل التطبيق.")
            PrivacyLine("مفيش صور ولا تسجيل شاشة: مفيش سكرين شوت ولا فيديو بيتاخد من شاشتك.")
            PrivacyLine("جهات الاتصال: بس لما تقول «اتصل» أو «ابعت». بيقرا الاسم والرقم على التليفون عشان يعرف مين تقصد، والأسماء والأرقام مش بتتبعت لجوجل ولا بتتسجل.")
            PrivacyLine("المكالمة: لو أديت إذن الاتصال بيتصل لوحده؛ ولو رفضت الإذن، بيفتح شاشة الاتصال والرقم جواها ويسيب الدوسة عليك.")
            PrivacyHeading("اللي بيروح لجوجل")
            PrivacyLine("كلامك بعد ما يتحول لنص، أو الصوت نفسه لو حصل عن طريق التعرف على الكلام.")
            PrivacyLine("آخر ١٠ تبادلات بينكم: سؤالك وردّ نَبْض، عشان يفهم «طب وليه؟» و«كررها».")
            PrivacyLine("التفضيلات اللي قلتها عن نفسك، زي «خلي ردودك قصيرة» أو «خلي الصوت واطي»: بتتبعت زي ما قلتها.")
            PrivacyLine("الأوامر اللي علّمتهاله بإيدك: نص الأمر بس، لحد ٢٠ أمر. مكان الدوس على الشاشة ومعرّف العنصر واسم التطبيق مش بيتبعتوا.")
            PrivacyLine("التاريخ واليوم والساعة، عشان يعرف «بكرة» و«الجمعة الجاية».")
            PrivacyLine("الرد نفسه وقت ما بيتحول لصوت طبيعي. من غير نت بيتكلم بصوت التليفون.")
            PrivacyLine("تحويل كلامك لنص بيعمله التعرف على الكلام بتاع أندرويد، واللي في أغلب التليفونات بيبعت الصوت لجوجل. ده جزء من النظام مش من نَبْض.")
            PrivacyLine("مفتاح جوجل اللي شغال بيه مدسوس جوه ملف التطبيق، فأي حد يفك الملف يلاقيه ويستهلك حصتك.")
            PrivacyLine("ومش بيتبعت: قايمة تطبيقاتك، وعدد مرات فتحك ليها، ومصاريفك ومهامك، ونص الشاشة اللي طلبت تقراه لك.")
            PrivacyLine("بس خد بالك: أي حاجة نَبْض قالها لك، زي ملخص الشاشة أو الإشعارات، بتبقى جزء من آخر ١٠ تبادلات، فبتتبعت مع السؤال اللي بعده.")
            PrivacyHeading("اللي بيفضل على التليفون")
            PrivacyLine("مصاريفك ومهامك وتذكيراتك: قاعدة بيانات على التليفون.")
            PrivacyLine("السجل: آخر ٦٠ سطر، وتقدر تمسحه من شاشة «السجل».")
            PrivacyLine("الدروس اللي علّمتهاله، وأسماء التطبيقات اللي علّمتهالك: محفوظة على التليفون.")
            PrivacyLine("قايمة تطبيقاتك، والتطبيقات اللي بتفتحها وعدد المرات: بتتقري على التليفون عشان يقترحها، ومش بتتبعت.")
            PrivacyLine("آخر ٤٠ رد: في ذاكرة التطبيق بس، عشر دقايق، وبيتمسحوا لما يقفل.")
            PrivacyLine("مفيش حساب ومفيش سيرفر بتاعنا: مفيش حاجة بتروح لسيرفر خاص بنَبْض، لأنه مفيش سيرفر.")
            PrivacyHeading("إزاي توقفه")
            PrivacyLine("اقفل الدايرة من الإشعار أو من التطبيق: الميكروفون بيتقفل.")
            PrivacyLine("التحكم في الفون: بيتقفل من إعدادات الوصول في التليفون.")
            PrivacyLine("الإشعارات: من إعدادات الوصول للإشعارات.")
        }
        if (onClose != null) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().clickable { onClose() }.padding(8.dp)
                    .semantics { contentDescription = "privacy-close-bottom" },
                contentAlignment = Alignment.Center
            ) { Text("اقفل", style = SmallStyle) }
        }
    }
}

@Composable
private fun PrivacyHeading(text: String) {
    Text(text, style = GoldLabelStyle, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
private fun PrivacyLine(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Box(Modifier.padding(top = 6.dp).size(4.dp).clip(CircleShape).background(Gold.copy(alpha = 0.7f)))
        Spacer(Modifier.width(8.dp))
        Text(text, style = BodyStyle)
    }
}

/** The way in, on the home screen itself: a microphone he cannot switch off needs a page he can read. */
@Composable
fun PrivacyCard(onOpen: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { onOpen() }.padding(14.dp)
                .semantics { contentDescription = "open-privacy" },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("🔒 إيه اللي بيتقرا وبيتبعت؟", style = LabelStyle.copy(color = Cream))
                Text("الميكروفون، الشاشة، وجوجل، في صفحة واحدة.", style = SmallStyle)
            }
            Text("‹", style = GoldTextStyle)
        }
    }
}

/**
 * His most-used apps, in the order the brain counted them. The count and the ordering are the
 * brain's; this only shows them, and opens one when he presses it. An empty list draws nothing,
 * which is what happens until the brain exposes the count: a made-up order here would be worse
 * than no row at all.
 */
@Composable
fun FrequentApps(apps: List<String>, onOpen: (String) -> Unit) {
    if (apps.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            Text("أكتر تطبيقاتك", style = KpiLabelStyle, modifier = Modifier.padding(bottom = 6.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (a in apps) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(CardDark)
                            .border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .clickable { onOpen(a) }.padding(horizontal = 12.dp, vertical = 6.dp)
                            .semantics { contentDescription = "app:" + a }
                    ) { Text(a, style = ChipStyle) }
                }
            }
        }
    }
}

@Composable
fun ChipRow(onChip: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (c in CHIPS) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(CardDark)
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                        .clickable { onChip(c) }.padding(horizontal = 12.dp, vertical = 6.dp)
                        .semantics { contentDescription = "chip:" + c }
                ) { Text(c, style = ChipStyle, maxLines = 1) }
            }
        }
        // A chip cut in half at the screen edge reads as a broken row; fading it says the row
        // goes on, which is the truth.
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier.align(Alignment.CenterEnd).width(44.dp).fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, Obsidian)
                        )
                    )
            )
        }
    }
}

@Composable
fun KpiRow(store: Store) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Kpi("مصروف اليوم", fmt(store.spentToday), "ج.م", Gold, Modifier.weight(1f))
        Kpi("مهام معلّقة", store.openTasks.toString(), "مهمة", Success, Modifier.weight(1f))
        Kpi("تذكيرات", store.rems.size.toString(), "موعد", Amber, Modifier.weight(1f))
    }
}

@Composable
private fun Kpi(label: String, value: String, unit: String, unitColor: Color, modifier: Modifier) {
    GlassCard(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = KpiLabelStyle, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            // The number and its unit are one Text, not two in a Row. Two Texts wrap apart: the
            // number broke into «1,252,1» over «25» and the unit left the line entirely, and a
            // smaller unit aligned by its bottom sits under the number's baseline instead of on
            // it. One string cannot split, shares one baseline, and steps its size down as the
            // number grows, so the money is readable inside a third of the screen at any font.
            val size = when {
                value.length >= 11 -> 15.sp
                value.length >= 9 -> 17.sp
                value.length >= 7 -> 19.sp
                else -> 22.sp
            }
            Text(
                buildAnnotatedString {
                    append(value)
                    append(" ")
                    withStyle(SpanStyle(fontSize = (size.value * 0.60f).sp, color = unitColor)) { append(unit) }
                },
                style = KpiValueStyle.copy(fontSize = size),
                maxLines = 1,
                softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun HomeTab(
    store: Store,
    timer: TimerController,
    orbState: OrbState,
    status: String,
    result: CommandResult?,
    overlayOn: Boolean = false,
    voiceOn: Boolean = true,
    controlOn: Boolean = false,
    notifyOn: Boolean = false,
    onOrbTap: () -> Unit,
    onCommand: (String) -> Unit,
    onUndo: () -> Unit,
    onReplay: () -> Unit,
    onToggleOverlay: () -> Unit = {},
    onToggleVoice: () -> Unit = {},
    onToggleControl: () -> Unit = {},
    onToggleNotify: () -> Unit = {},
    frozenOrbMs: Long? = null,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // The in-app version of the floating circle's deaf window: without the microphone permission
    // the orb is on screen and cannot hear him, so it must not look like it can. It is re-checked
    // whenever the state changes, which is when he has just granted the permission and pressed it.
    val micReady = remember(orbState) {
        ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    // His most-used apps, counted and ordered by the brain, read off the main thread because the
    // usage query is the system's and it is not instant. An empty answer draws nothing at all.
    var frequentApps by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(Unit) {
        frequentApps = withContext(Dispatchers.IO) {
            runCatching { Apps.mostUsed(ctx, 5) }.getOrDefault(emptyList())
        }
    }
    var showLog by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("نَبْض", style = TitleStyle)
                Text(todayLabel(), style = SubStyle)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(CardDark.copy(alpha = 0.8f))
                        .border(1.dp, Gold.copy(alpha = 0.4f), RoundedCornerShape(50))
                        .clickable { showLog = true }.padding(horizontal = 12.dp, vertical = 6.dp)
                        .semantics { contentDescription = "open-log" }
                ) { Text("🗒 السجل", style = GoldTextStyle) }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(CardDark.copy(alpha = 0.8f))
                        .border(1.dp, Gold.copy(alpha = 0.4f), RoundedCornerShape(50))
                        .clickable { onReplay() }.padding(horizontal = 12.dp, vertical = 6.dp)
                        .semantics { contentDescription = "replay-intro" }
                ) { Text("✦ عرض الدخول", style = GoldTextStyle) }
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip(
                label = if (overlayOn) "◼ الدايرة شغالة — وقّفها" else "◎ شغّل الدايرة برة التطبيق",
                desc = "overlay-toggle",
                active = overlayOn,
                onClick = onToggleOverlay
            )
            ActionChip(
                label = if (voiceOn) "🔊 الرد بالصوت" else "🔇 الصوت مقفول",
                desc = "voice-toggle",
                active = voiceOn,
                onClick = onToggleVoice
            )
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip(
                label = if (controlOn) "⚙ التحكم شغّال" else "⚙ التحكم في الفون",
                desc = "control-toggle",
                active = controlOn,
                onClick = onToggleControl
            )
            ActionChip(
                label = if (notifyOn) "🔔 الإشعارات متاحة" else "🔔 إشعارات الفون",
                desc = "notify-toggle",
                active = notifyOn,
                onClick = onToggleNotify
            )
        }

        TimerBanner(
            timers = timer.timers,
            onPause = { timer.pause(it) },
            onResume = { timer.resume(it) },
            onCancel = { timer.cancel(it) }
        )

        Box(Modifier.fillMaxWidth().height(268.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(268.dp)
                    .clickable { onOrbTap() }
                    .semantics { contentDescription = "orb:" + orbState.name }
            ) {
                NabdOrb(
                    state = orbState,
                    pressed = false,
                    modifier = Modifier.fillMaxSize(),
                    frozenAtMs = frozenOrbMs,
                    muted = !micReady
                )
            }
        }
        // The words follow the drawing, not the other way round: the state's own line wins, and
        // only a live transcript may replace it. The status line can never lag behind the orb.
        val line = orbState.statusLine(status, muted = !micReady)
        Text(
            line,
            style = LabelStyle.copy(color = orbState.labelColor),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "status:$line" },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(12.dp))
        // Nothing from the last command stays on screen while a new one is running: the card is
        // the answer to what he just asked, so it appears when there is an answer again.
        if (result != null && !orbState.inFlight) ResultCard(result, onUndo)
        // The three numbers are what he opens the app for: today's spending, what is still open,
        // what is coming. They come before the history, and above the fold on the first screen.
        KpiRow(store)
        // History is a different thing from the answer: it says what he said, and it can be said
        // again with one press.
        //
        // It re-reads, because a command can land from the floating orb while this screen is not
        // the one running it: keying the read on the app's own orb state and result missed exactly
        // that case, and the strip went on answering «nothing» after the log had the line. So it
        // reads again on a slow beat while the screen is actually in front of him, and at once
        // when he comes back to the app. The read is off the main thread, and the list is only
        // replaced when it really changed, so an unchanged strip costs nothing to draw.
        var recent by remember { mutableStateOf(recentCommands(ctx)) }
        var resumed by remember { mutableStateOf(0) }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val obs = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) resumed++
            }
            lifecycleOwner.lifecycle.addObserver(obs)
            onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
        }
        LaunchedEffect(resumed, orbState, result) {
            while (true) {
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    val now = withContext(Dispatchers.IO) { recentCommands(ctx) }
                    if (now != recent) recent = now
                }
                delay(3000)
            }
        }
        RecentCommands(recent, onCommand)
        CommandPill(onCommand)
        FrequentApps(frequentApps) { onCommand("افتح " + it) }
        ChipRow(onCommand)
        PrivacyCard { showPrivacy = true }
        Spacer(Modifier.height(dockClearance()))
    }
    if (showLog) LogSheet(onClose = { showLog = false })
    if (showPrivacy) PrivacySheet(onClose = { showPrivacy = false })
}

/**
 * What a screen with nothing on it looks like. It used to be one line of text and then most of a
 * screen of black, with nothing to press and no hint of what to do next; the example is the hint,
 * and it is written the way he talks so it can be said or typed as it stands.
 */
@Composable
private fun EmptyState(title: String, line: String, example: String) {
    GlassCard(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = BodyStyle.copy(fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.height(6.dp))
            Text(line, style = SmallStyle)
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.clip(RoundedCornerShape(12.dp)).background(Gold.copy(alpha = 0.10f))
                    .border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) { Text(example, style = BodyStyle.copy(color = Gold)) }
        }
    }
}

@Composable
fun ExpensesTab(store: Store) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Text("الخزينة والمصاريف", style = ScreenTitleStyle)
        Text("ملخص الدخل والإنفاق اللحظي", style = SubStyle)
        Spacer(Modifier.height(12.dp))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(if (store.income > 0) "صافي الرصيد" else "إجمالي المصاريف", style = KpiLabelStyle)
                Text(
                    "${fmt(if (store.income > 0) store.balance else store.totalExpenses)} ج.م",
                    style = st(24f, FontWeight.Bold),
                    modifier = Modifier.semantics { contentDescription = "balance" }
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f)).padding(10.dp)) {
                        Column {
                            Text("الدخل", style = KpiLabelStyle)
                            Text("${fmt(store.income)} ج.م", style = LabelStyle.copy(color = Success))
                        }
                    }
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f)).padding(10.dp)) {
                        Column {
                            Text("المصاريف", style = KpiLabelStyle)
                            Text(
                                "${fmt(store.totalExpenses)} ج.م",
                                style = LabelStyle.copy(color = Danger),
                                modifier = Modifier.semantics { contentDescription = "exp-total" }
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (store.txs.isEmpty()) {
            EmptyState(
                "لسه مفيش مصاريف",
                "أول ما تقول مصروف هيتكتب هنا بالسعر والتصنيف، وتقدر ترجع تشوفه في أي وقت.",
                "«دفعت ٥٠ جنيه بنزين»"
            )
            Spacer(Modifier.height(12.dp))
        }
        for (t in store.txs) {
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            t.note,
                            style = BodyStyle.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.semantics { contentDescription = "note:" + t.note }
                        )
                        Text(t.cat, style = SmallStyle)
                    }
                    Text("-${fmt(t.amount)} ج.م", style = LabelStyle.copy(color = Cream))
                }
            }
        }
        Spacer(Modifier.height(dockClearance()))
    }
}

@Composable
fun AgendaTab(store: Store) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Text("الأجندة اليومية", style = ScreenTitleStyle)
        // It promised «وملاحظاتك» and there were no notes: a title is a promise, and this screen
        // keeps the two it has until there is a third thing to keep.
        Text("مهامك وتذكيراتك الدقيقة", style = SubStyle)
        Spacer(Modifier.height(14.dp))
        Text("المهام", style = GoldLabelStyle)
        Spacer(Modifier.height(8.dp))
        if (store.tasks.isEmpty()) {
            EmptyState(
                "مفيش مهام",
                "أي مهمة تقولها هتتحط هنا وتفضل قدامك لحد ما تقفلها بدوسة.",
                "«فكرني أدفع الكهربا بكرة»"
            )
            Spacer(Modifier.height(12.dp))
        }
        for (t in store.tasks) {
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable { store.toggleTask(t.id) }.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    // Top, not centre: a task that wraps to two lines used to leave «عاجل» in the
                    // middle of the card while its checkbox sat on the first line.
                    verticalAlignment = Alignment.Top
                ) {
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.weight(1f)) {
                        Box(
                            Modifier.size(16.dp).clip(CircleShape)
                                .background(if (t.done) Success.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                                .border(1.dp, if (t.done) Success else Color.White.copy(alpha = 0.25f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) { if (t.done) Text("✓", style = TextStyle(fontFamily = Plex, fontSize = 9.sp, color = Success)) }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            t.title,
                            style = BodyStyle.copy(color = if (t.done) Muted else Cream),
                            modifier = Modifier.semantics { contentDescription = "task:" + t.title }
                        )
                    }
                    if (t.high) {
                        Text(
                            "عاجل",
                            style = LabelStyle.copy(color = Danger),
                            maxLines = 1,
                            modifier = Modifier.padding(start = 6.dp, top = 1.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("التذكيرات الدقيقة", style = AmberLabelStyle)
        Spacer(Modifier.height(8.dp))
        if (store.rems.isEmpty()) {
            EmptyState(
                "مفيش تذكيرات",
                "التذكير بيضرب في وقته ويظهر على الشاشة، حتى لو التطبيق مقفول.",
                "«نبهني الساعة ٩ الصبح أروح الشغل»"
            )
            Spacer(Modifier.height(12.dp))
        }
        for (r in store.rems) {
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        r.title,
                        style = BodyStyle.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.semantics { contentDescription = "rem:" + r.title }
                    )
                    Text(r.timeLabel, style = SmallStyle.copy(color = Gold))
                }
            }
        }
        Spacer(Modifier.height(dockClearance()))
    }
}

/**
 * The room every scrolling page must leave at its bottom for the dock.
 *
 * It used to be a guess, 110dp, which was right at the normal font and too small at a larger one:
 * the dock grows with the font and the guess did not, so the last card ended up behind it and at
 * 1.3 the privacy card could not be reached at all. The dock now reports its own measured height
 * and every page leaves that much plus a margin. A number the dock measures cannot be out of date.
 */
private var dockHeightPx by mutableStateOf(0)

@Composable
fun dockClearance(): androidx.compose.ui.unit.Dp {
    val measured = with(LocalDensity.current) { dockHeightPx.toDp() }
    return maxOf(measured + 28.dp, 96.dp)
}

@Composable
fun Dock(tab: Int, onTab: (Int) -> Unit) {
    val shape = RoundedCornerShape(50)
    // While the keyboard is open the dock gets out of the way. It used to sit on top of the input
    // pill, so he could not see what he was typing or the arrow that sends it.
    if (WindowInsets.ime.getBottom(LocalDensity.current) > 0) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // The page scrolls under the dock, so its cards used to be visible in the gaps around the
        // pill and below it: a card sliced in half by the bar reads as a broken screen. The page
        // now fades into the background it came from before it gets there.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(104.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Obsidian)))
        )
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()
                .onSizeChanged { dockHeightPx = it.height }
                .clip(shape).background(DockFill)
                .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            DockItem("نَبْض", tab == 0, Modifier.weight(1f)) { onTab(0) }
            DockItem("المصاريف", tab == 1, Modifier.weight(1f)) { onTab(1) }
            DockItem("الأجندة", tab == 2, Modifier.weight(1f)) { onTab(2) }
        }
    }
}

@Composable
private fun DockItem(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(50))
            .background(if (active) Gold.copy(alpha = 0.15f) else Color.Transparent)
            .clickable { onClick() }.padding(vertical = 6.dp)
            .semantics { contentDescription = "dock:" + label },
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = if (active) st(12f, FontWeight.Bold, Gold) else st(12f, FontWeight.Normal, Muted))
    }
}

fun fmt(n: Int): String = java.text.NumberFormat.getIntegerInstance(java.util.Locale.US).format(n)

fun todayLabel(): String {
    val cal = java.util.Calendar.getInstance()
    val days = arrayOf("الأحد", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت")
    val months = arrayOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر")
    return "${days[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1]}، ${cal.get(java.util.Calendar.DAY_OF_MONTH)} ${months[cal.get(java.util.Calendar.MONTH)]}"
}
