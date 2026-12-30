package com.moaz.nabd

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug builds only. The emulator has no microphone to speak «يا نبض» into, so the recognised
 * text is fed in through this receiver: it goes into the same handler a real recognition result
 * would, which is what the overlay test proves.
 */
class DebugHeardReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_NO_MIC) {
            OverlayService.setListening(false)
            return
        }
        val text = intent.getStringExtra("text").orEmpty()
        if (text.isBlank()) return
        OverlayService.inject(text)
    }

    companion object {
        const val ACTION_NO_MIC = "com.moaz.nabd.DEBUG_NO_MIC"
    }
}
