package com.moaz.nabd

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Debug-only harness: the real screens and the real orb, pinned to an exact instant and an
 * exact state so the instrumented tests can photograph every stage of the design.
 *
 * extras:
 *   mode=splash|orb|screen|orbonly
 *   state=any OrbState name (IDLE, LISTENING, HEARING, THINKING, ACTING, SPEAKING, WAITING,
 *         SUCCESS, ERROR) — unknown names fall back to IDLE instead of taking the app down
 *   tab=home|expenses|agenda, freezeAtMs (long, -1 = live), loadMs
 *   muted=true draws the orb as a closed microphone
 *   seed=true puts a few real rows and log lines on the phone first, so a screen that would
 *         otherwise be empty is worth photographing
 */
class Harness : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra("mode") ?: "orb"
        val freeze = intent.getLongExtra("freezeAtMs", -1L).takeIf { it >= 0L }
        val loadMs = intent.getLongExtra("loadMs", 0L)
        val stateName = intent.getStringExtra("state") ?: "IDLE"
        val state = runCatching { OrbState.valueOf(stateName) }.getOrDefault(OrbState.IDLE)
        val muted = intent.getBooleanExtra("muted", false)
        val tabName = intent.getStringExtra("tab") ?: "home"
        if (intent.getBooleanExtra("seed", false)) seed(this)
        setContent {
            if (mode == "splash") {
                var ready by remember { mutableStateOf(loadMs <= 0L) }
                LaunchedEffect(loadMs) {
                    if (loadMs > 0L) {
                        delay(loadMs)
                        ready = true
                    }
                }
                var done by remember { mutableStateOf(false) }
                if (!done) {
                    SplashOverlay(ready = ready, onFinished = { done = true }, frozenAtMs = freeze)
                }
            } else if (mode == "orbonly") {
                OrbOnly(state, muted, freeze)
            } else {
                HarnessScreen(mode, state, tabName, freeze)
            }
        }
    }

    /**
     * A screen with nothing on it photographs as nothing: three log lines, two expenses and one
     * reminder make the home screen look like his phone instead of a fresh install. It only runs
     * when a test asks for it, and it never writes anything another test looks for.
     */
    private fun seed(ctx: Context) {
        runCatching {
            val store = Store(ctx)
            if (store.txs.isEmpty()) {
                store.addTx(150, "قهوة", "طعام ومشروبات")
                store.addTx(40, "تاكسي", "مواصلات")
                store.addTask("أراجع الحساب", false)
            }
            if (NabdLog.recent(ctx).isEmpty()) {
                NabdLog.record(ctx, "تم", "دفعت 150 جنيه قهوة → مصروف 150 ج.م — طعام ومشروبات")
                NabdLog.record(ctx, "تم", "افتح الإعدادات على الواي فاي → فتحت الواي فاي")
                NabdLog.record(ctx, "دايرة", "رجعت أسمع")
            }
        }
    }
}

/**
 * The orb alone, at one exact frame, on its own backdrop: the only way to photograph the drawing
 * without a screen's layout in the way, so a colour can be read off the pixels.
 */
@Composable
private fun OrbOnly(state: OrbState, muted: Boolean, freeze: Long?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Backdrop()
        Box(
            Modifier
                .size(300.dp)
                .semantics { contentDescription = "orb-box" },
            contentAlignment = Alignment.Center
        ) {
            NabdOrb(
                state = state,
                pressed = false,
                modifier = Modifier.fillMaxSize(),
                frozenAtMs = freeze,
                muted = muted
            )
        }
    }
}

@Composable
private fun HarnessScreen(mode: String, state: OrbState, tab: String, freeze: Long?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val store = remember { Store(ctx) }
    val timer = remember { TimerController(ctx, store) }
    val brain = remember { NabdBrain(ctx, store, timer) }
    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        when {
            mode == "screen" && tab == "expenses" -> ExpensesTab(store)
            mode == "screen" && tab == "agenda" -> AgendaTab(store)
            else -> HomeTab(
                store = store,
                timer = timer,
                orbState = state,
                status = state.label,
                result = if (state == OrbState.SUCCESS)
                    CommandResult(true, "تم التنفيذ • مصروف", "مصروف 150 ج.م — طعام ومشروبات", Danger)
                else if (state == OrbState.ERROR)
                    CommandResult(false, "لم أفهم الأمر بدقة", "جرّب: دفعت 150 جنيه قهوة", Danger)
                else null,
                onOrbTap = {},
                onCommand = {},
                onUndo = {},
                onReplay = {},
                frozenOrbMs = freeze
            )
        }
        Dock(if (tab == "expenses") 1 else if (tab == "agenda") 2 else 0) {}
        }
    }
}
