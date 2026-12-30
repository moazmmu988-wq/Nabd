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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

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
    content: @Composable () -> Unit
) {
    Box(modifier.clip(shape).background(GlassFill).border(1.dp, borderColor, shape)) {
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

@Composable
fun TimerBanner(timer: TimerController, onPause: () -> Unit, onCancel: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    GlassCard(Modifier.fillMaxWidth().padding(top = 8.dp), shape, Gold.copy(alpha = 0.4f)) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(timer.label, style = LabelStyle.copy(color = Cream))
                    Text(
                        String.format(java.util.Locale.US, "%02d:%02d", timer.remaining / 60, timer.remaining % 60),
                        style = GoldNumStyle,
                        modifier = Modifier.semantics { contentDescription = "timer-clock" }
                    )
                }
                Row {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                            .clickable { onPause() }.semantics { contentDescription = "timer-pause" },
                        contentAlignment = Alignment.Center
                    ) { Text(if (timer.paused) "▶" else "❚❚", style = SmallStyle.copy(color = Cream)) }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(Danger.copy(alpha = 0.2f))
                            .clickable { onCancel() }.semantics { contentDescription = "timer-cancel" },
                        contentAlignment = Alignment.Center
                    ) { Text("✕", style = SmallStyle.copy(color = Danger)) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.10f))) {
                Box(
                    Modifier
                        .fillMaxWidth(if (timer.total == 0) 0f else (timer.remaining.toFloat() / timer.total).coerceIn(0f, 1f))
                        .height(3.dp)
                        .background(Gold)
                )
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
                    Text("اكتب أمرك بالمصري… (مصروف / تذكير / تايمر)", style = BodyStyle.copy(color = Placeholder))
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
        GlassCard(Modifier.fillMaxWidth()) {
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

@Composable
fun ChipRow(onChip: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (c in CHIPS) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(CardDark)
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                    .clickable { onChip(c) }.padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { contentDescription = "chip:" + c }
            ) { Text(c, style = ChipStyle) }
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
            Text(label, style = KpiLabelStyle)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = KpiValueStyle)
                Spacer(Modifier.width(3.dp))
                Text(unit, style = SmallStyle.copy(color = unitColor))
            }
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
    frozenOrbMs: Long? = null
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("نَبْض", style = TitleStyle)
                Text(todayLabel(), style = SubStyle)
            }
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(CardDark.copy(alpha = 0.8f))
                    .border(1.dp, Gold.copy(alpha = 0.4f), RoundedCornerShape(50))
                    .clickable { onReplay() }.padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { contentDescription = "replay-intro" }
            ) { Text("✦ عرض الدخول", style = GoldTextStyle) }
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

        if (timer.running) TimerBanner(timer, { timer.togglePause() }, { timer.cancel() })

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
                    frozenAtMs = frozenOrbMs
                )
            }
        }
        Text(
            status,
            style = LabelStyle.copy(color = orbState.labelColor),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "status:$status" },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(12.dp))
        // Nothing from the last command stays on screen while a new one is running: the card is
        // the answer to what he just asked, so it appears when there is an answer again.
        if (result != null && !orbState.inFlight) ResultCard(result, onUndo)
        CommandPill(onCommand)
        ChipRow(onCommand)
        KpiRow(store)
        Spacer(Modifier.height(110.dp))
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
            Text(
                "مفيش مصاريف لسه. اكتب «دفعت ٥٠ جنيه بنزين» أو قولها لنَبْض.",
                style = SmallStyle,
                modifier = Modifier.padding(vertical = 14.dp)
            )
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
                    Text("-${t.amount} ج.م", style = LabelStyle.copy(color = Cream))
                }
            }
        }
        Spacer(Modifier.height(110.dp))
    }
}

@Composable
fun AgendaTab(store: Store) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Text("الأجندة اليومية", style = ScreenTitleStyle)
        Text("مهامك وتذكيراتك الدقيقة وملاحظاتك", style = SubStyle)
        Spacer(Modifier.height(14.dp))
        Text("المهام", style = GoldLabelStyle)
        Spacer(Modifier.height(8.dp))
        if (store.tasks.isEmpty()) Text("مفيش مهام لسه.", style = SmallStyle, modifier = Modifier.padding(bottom = 8.dp))
        for (t in store.tasks) {
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable { store.toggleTask(t.id) }.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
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
                    if (t.high) Text("عاجل", style = LabelStyle.copy(color = Danger))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("التذكيرات الدقيقة", style = AmberLabelStyle)
        Spacer(Modifier.height(8.dp))
        if (store.rems.isEmpty()) Text("مفيش تذكيرات لسه.", style = SmallStyle, modifier = Modifier.padding(bottom = 8.dp))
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
        Spacer(Modifier.height(110.dp))
    }
}

@Composable
fun Dock(tab: Int, onTab: (Int) -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()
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
