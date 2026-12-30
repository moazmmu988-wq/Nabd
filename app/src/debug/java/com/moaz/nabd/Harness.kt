package com.moaz.nabd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay

/**
 * Debug-only harness: the real screens and the real orb, pinned to an exact instant and an
 * exact state so the instrumented tests can photograph every stage of the design.
 *
 * extras: mode=splash|orb|screen, state=IDLE|LISTENING|THINKING|SPEAKING|SUCCESS|ERROR,
 *         tab=home|expenses|agenda, freezeAtMs (long, -1 = live), loadMs
 */
class Harness : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra("mode") ?: "orb"
        val freeze = intent.getLongExtra("freezeAtMs", -1L).takeIf { it >= 0L }
        val loadMs = intent.getLongExtra("loadMs", 0L)
        val stateName = intent.getStringExtra("state") ?: "IDLE"
        val tabName = intent.getStringExtra("tab") ?: "home"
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
            } else {
                HarnessScreen(mode, OrbState.valueOf(stateName), tabName, freeze)
            }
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
