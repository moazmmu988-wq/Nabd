package com.moaz.nabd

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.drawable.GradientDrawable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * The orb that lives outside the app: a small animated نَبْض floating over whatever he is doing,
 * listening for «يا نبض». Once it hears the phrase it takes the command that follows, runs it
 * through the same rules and the same brain as the app, says the answer, and goes back to waiting.
 *
 * It stops only when he stops it: the control in the app, the notification, or a long press.
 */
class OverlayService : Service() {

    enum class Phase { WAKE, COMMAND, WORK }

    companion object {
        @Volatile private var running = false
        @Volatile private var active: OverlayService? = null
        /** Debug builds only: the emulator has no microphone, so the window can be proven without it. */
        @Volatile var listenForWakeWord = true

        /** The microphone's gate, shared by every instance this process ever creates. */
        private val mic = MicGate()

        /** Only so the debug bridge can write a log line when no service is running. */
        @Volatile private var lastCtx: android.content.Context? = null

        const val ACTION_STOP = "com.moaz.nabd.OVERLAY_STOP"

        /** The gap between two listening sessions, and the ceiling the backoff may reach. */
        /** How long a queued command waits for the voice before it runs anyway. */
        private const val BURST_MAX_WAIT_MS = 5_000L
        private const val GAP_MS = 700L
        private const val MAX_GAP_MS = 8_000L
        private const val PAUSE_AFTER = 8
        private const val PAUSE_MS = 20_000L
        private const val BUBBLE_MS = 7_000L
        private const val NOTIF_ID = 79
        private const val CHANNEL = "nabd_orb"

        fun isRunning(): Boolean = running

        fun setListening(on: Boolean) { listenForWakeWord = on }

        /** Debug builds only: feeds recognised text in, exactly as the recogniser would. */
        fun inject(text: String): Boolean {
            val s = active
            if (s == null) {
                // Debug bridge only. If this line is ever in the log, the words were fed in
                // while no overlay was running, and nothing else would have said so.
                lastCtx?.let { NabdLog.record(it, "دايرة", "كلام جه والدايرة مش شغالة: " + text) }
                return false
            }
            s.injectHeard(text)
            return true
        }

        fun start(ctx: Context) {
            val i = Intent(ctx, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, OverlayService::class.java))
        }

        /**
         * A step of the cursor, drawn in the orb's own overlay window. That window is proven on
         * his phone, so the cursor shows even where the accessibility window is refused.
         * @return false when the orb is not running, so the caller can carry on without it.
         */
        fun cursorStep(
            x: Float,
            y: Float,
            kind: CursorView.Kind,
            height: Float,
            step: String?,
            onTap: () -> Unit,
            onNoCursor: () -> Unit
        ): Boolean {
            val s = active ?: return false
            s.main.post { s.cursorStepNow(x, y, kind, height, step, onTap, onNoCursor) }
            return true
        }

        /** Longer than any answer should take: a guard, not a schedule. */
        const val WORK_MAX_MS = 30_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private lateinit var store: Store
    private lateinit var timer: TimerController
    private lateinit var brain: NabdBrain
    private lateinit var speaker: Speaker

    private var wm: WindowManager? = null
    private var orb: OrbView? = null
    private var say: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    private var rec: SpeechRecognizer? = null
    private var phase = Phase.WAKE

    // ---- the microphone opens through one gate ------------------------------------------
    // It lives in the companion, not on the instance: a service that is being recreated in a
    // loop started every new instance with a fresh gate, no memory of the failures before it,
    // and opened the microphone again - twenty restarts is twenty opens in an instant, with the
    // gate working perfectly the whole time.
    private var armSeq = 0

    /** Commands he said while a turn was running, in the order he said them. */
    private val burst = CommandQueue()
    private var drainTask: Runnable? = null
    private var workToken = 0
    private var watchdog: Runnable? = null
    private var misses = 0
    private var pending: Runnable? = null
    private var lastNotified = ""
    /** The answer the orb is allowed to show. Nothing else writes the bubble. */
    private var answer: String? = null
    private var lastUndo: (() -> Unit)? = null
    private var stopping = false
    private var orbState = OrbState.IDLE

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        active = this
        lastCtx = applicationContext
        store = Store(applicationContext)
        timer = TimerController(applicationContext, store)
        brain = NabdBrain(applicationContext, store, timer)
        speaker = Speaker(applicationContext)
        channel()
        if (!goForeground()) {
            running = false
            stopSelf()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            main.post { stopSelf() }
            return
        }
        appInFront = appIsInFrontNow()
        startedInFront = appInFront
        showOrb()
        runCatching { application.registerActivityLifecycleCallbacks(appLifecycle) }
        // A new service is a deliberate start: whatever the gate decided in a previous life, it
        // does not carry its give-up into this one. The floor does carry over, so a service being
        // recreated in a loop still cannot open the microphone repeatedly.
        mic.onFreshStart()
        // Through the gate like every other path: a restart must not start the recogniser
        // without waiting out the floor the previous instance left behind.
        if (listenForWakeWord) scheduleListen(0L)
    }

    /**
     * Not sticky on purpose. If the system restarted a sticky service it would come back with no
     * overlay and no business being awake, and on Android 14 a microphone foreground service
     * started from the background is refused, which with START_STICKY becomes a restart loop.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        stopping = true
        running = false
        active = null
        pending?.let { main.removeCallbacks(it) }
        pending = null
        runCatching { rec?.cancel() }
        runCatching { rec?.destroy() }
        rec = null
        runCatching { speaker.shutdown() }
        runCatching { application.unregisterActivityLifecycleCallbacks(appLifecycle) }
        runCatching { root?.let { frame -> wm?.removeView(frame) } }
        root = null
        orbRow = null
        cursorView = null
        orb = null
        burst.clear()
        drainTask?.let { main.removeCallbacks(it) }
        drainTask = null
        dropCursor()
        OrbPos.clear()
        say = null
        scope.cancel()
        super.onDestroy()
    }

    // ---- when our own screen is in front ------------------------------------

    /**
     * The app draws its own orb. While that screen is in front, the floating one is duplicate
     * furniture sitting on top of the header and covering the buttons - so it goes away, and
     * comes back the moment he leaves the app. The cursor is a separate window and is not
     * affected: pressing things inside نَبْض still works.
     */
    private var appInFront = false

    /**
     * Our own activities that are resumed right now, as a set rather than a count.
     *
     * A count drifts: an activity that is destroyed without a pause (the splash, which finishes
     * itself) leaves the count one too high for ever, and the orb then stays hidden while another
     * app is on the screen - which is exactly the "the floating orb is not drawn over the
     * launcher" failure. A set cannot drift: each activity is in it or it is not, and being
     * destroyed takes it out.
     */
    private val resumed = java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<Activity, Boolean>()
    )

    /**
     * True until a real lifecycle callback arrives. The service is usually started from inside
     * the app, so its activity is already resumed and never sends a "resumed" we can see; this
     * covers that first moment so the orb does not sit on the header, and it is cleared by the
     * first callback so it can never outlive it.
     */
    private var startedInFront = false

    private val appLifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            startedInFront = false
            if (activity.packageName == packageName) {
                resumed.add(activity)
                setAppInFront(true)
            }
        }
        override fun onActivityPaused(activity: Activity) {
            startedInFront = false
            if (activity.packageName == packageName) {
                resumed.remove(activity)
                setAppInFront(resumed.isNotEmpty())
            }
        }
        override fun onActivityCreated(activity: Activity, saved: android.os.Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, out: android.os.Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {
            startedInFront = false
            // The splash finishes itself; if it never paused, a count would stay one too high and
            // the orb would never come back.
            if (activity.packageName == packageName && resumed.remove(activity)) {
                setAppInFront(resumed.isNotEmpty())
            }
        }
    }

    private fun setAppInFront(on: Boolean) {
        if (on == appInFront) return
        appInFront = on
        main.post { applyOrbVisibility() }
    }

    private fun applyOrbVisibility() {
        val row = orb?.parent as? View ?: return
        val hide = appInFront && (resumed.isNotEmpty() || startedInFront)
        if (hide != (row.visibility == View.GONE)) {
            // Written down every time it changes: if the orb ever vanishes over another app, the
            // log says which decision hid it and on what count.
            NabdLog.record(
                this, "دايرة",
                if (hide) "الدوارة اتخفت: تطبيقنا في المقدمة (resumed=${resumed.size})"
                else "الدوارة ظاهرة (resumed=${resumed.size})"
            )
        }
        row.visibility = if (hide) View.GONE else View.VISIBLE
    }

    /** The activity may already be in front before this service registers, so ask once. */
    private fun appIsInFrontNow(): Boolean = runCatching {
        val am = getSystemService(ActivityManager::class.java) ?: return@runCatching false
        am.runningAppProcesses?.firstOrNull { it.processName == packageName }?.importance ==
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(false)

    // ---- the cursor, in the orb's own window --------------------------------

    /**
     * There is one window, not two. On his phone the cursor's separate control window was
     * refused and the cursor never appeared at all, while the orb's own window has been on his
     * screen all night. So the cursor is a child of that window: same permission, same window,
     * one way to fail. While a step is running the window stretches to the whole screen and
     * stops taking touches; when the step is over it goes back to being the little orb.
     */
    private var cursorView: CursorView? = null
    private var orbRow: LinearLayout? = null
    private var root: FrameLayout? = null
    private var orbX = 0
    private var orbY = 0
    private var acting = false

    private fun stretchForCursor(): Boolean {
        if (acting) return true
        val manager = wm ?: return false
        val frame = root ?: return false
        val lp = params ?: return false
        lp.width = WindowManager.LayoutParams.MATCH_PARENT
        lp.height = WindowManager.LayoutParams.MATCH_PARENT
        lp.x = 0
        lp.y = 0
        // Full screen and untouchable: every press belongs to the app underneath, as before.
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        // The orb keeps the place it had, by margin instead of by window offset.
        orbRow?.let { row ->
            (row.layoutParams as? FrameLayout.LayoutParams)?.let { f ->
                f.leftMargin = orbX
                f.topMargin = orbY
                f.width = FrameLayout.LayoutParams.WRAP_CONTENT
                f.height = FrameLayout.LayoutParams.WRAP_CONTENT
                row.layoutParams = f
            }
        }
        cursorView?.let { c ->
            c.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            c.visibility = View.VISIBLE
        }
        val stretched = runCatching { manager.updateViewLayout(frame, lp) }.isSuccess
        if (!stretched) {
            // Put everything back the way it was: a half-stretched window is worse than none.
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            lp.x = orbX
            lp.y = orbY
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            orbRow?.let { row ->
                (row.layoutParams as? FrameLayout.LayoutParams)?.let { f ->
                    f.leftMargin = 0
                    f.topMargin = 0
                    row.layoutParams = f
                }
            }
            cursorView?.let { c ->
                c.visibility = View.INVISIBLE
                c.layoutParams = FrameLayout.LayoutParams(0, 0)
            }
            runCatching { manager.updateViewLayout(frame, lp) }
            return false
        }
        acting = true
        applyOrbVisibility()
        return true
    }

    private fun shrinkAfterCursor() {
        if (!acting) return
        val manager = wm ?: return
        val frame = root ?: return
        val lp = params ?: return
        acting = false
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT
        lp.x = orbX
        lp.y = orbY
        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        orbRow?.let { row ->
            (row.layoutParams as? FrameLayout.LayoutParams)?.let { f ->
                f.leftMargin = 0
                f.topMargin = 0
                row.layoutParams = f
            }
        }
        cursorView?.let { c ->
            c.visibility = View.INVISIBLE
            c.layoutParams = FrameLayout.LayoutParams(0, 0)
        }
        runCatching { manager.updateViewLayout(frame, lp) }
        applyOrbVisibility()
    }

    private fun cursorStepNow(
        x: Float,
        y: Float,
        kind: CursorView.Kind,
        height: Float,
        step: String?,
        onTap: () -> Unit,
        onNoCursor: () -> Unit
    ) {
        val manager = wm ?: getSystemService(WindowManager::class.java)
        if (manager == null) { noCursor("مفيش نافذة على الشاشة", onNoCursor); return }
        wm = manager
        val frame = root
        val view = cursorView
        if (frame == null || view == null) {
            noCursor("مفيش نافذة للدايرة", onNoCursor)
            return
        }
        // Executing on the screen is a state of its own: the orb must not look idle while a
        // finger it does not have is pressing things for him.
        setOrb(OrbState.ACTING)
        if (!stretchForCursor()) {
            noCursor("مقدرتش أعرض المؤشر", onNoCursor)
            return
        }
        // One frame later, so the view has the full-screen size the travel is measured against.
        view.post {
            view.runTo(x, y, kind, height, step, onTap = {
                onTap()
                if (!stopping && phase == Phase.WORK) setOrb(OrbState.THINKING)
            }, onDone = { shrinkAfterCursor() })
        }
    }

    /**
     * The step is over. The cursor fades where it stands and the window goes back to being the
     * little orb; the view itself stays, because it is the same window's child now and a second
     * window is exactly what his phone refused.
     */
    /**
     * He said it twice: the press is tied to the cursor. So when the cursor cannot be shown the
     * step stops and says so - a command that fails in the open is better than an app pressing a
     * screen he cannot see.
     */
    private fun noCursor(why: String, onNoCursor: () -> Unit) {
        NabdLog.record(this, "مؤشر", "$why، مش هدوس")
        answerWith("مش عارف أعرض المؤشر")
        setOrb(OrbState.ERROR)
        shrinkAfterCursor()
        onNoCursor()
    }

    private fun dropCursor() {
        val v = cursorView ?: return
        runCatching { v.fadeOut() }
        main.postDelayed({ runCatching { shrinkAfterCursor() } }, 460)
    }

    // ---- the window ---------------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Tells the cursor where the orb's centre is, so it returns into it at the end. */
    private fun publishOrb() {
        val size = dp(124)
        OrbPos.set(orbX + size / 2f, orbY + size / 2f, size / 2f)
    }

    private fun showOrb() {
        val manager = getSystemService(WindowManager::class.java) ?: return
        wm = manager
        val size = dp(124)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            // The plain flags an overlay needs: no focus, and touches outside it pass through.
            // LAYOUT_IN_SCREEN is not decoration: without it this window's coordinates start
            // below the status bar, so the orb sat lower than asked for and the cursor, which
            // works in screen coordinates from the screen service, would have been drawn one
            // status bar too low and pressed the wrong thing.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            // TRANSPARENT, not TRANSLUCENT: a translucent surface is composited with the window
            // background behind it, and that background is what was drawing a light rectangle
            // with a rounded-corner shadow under a round orb.
            PixelFormat.TRANSPARENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        orbX = dp(10)
        // Below the notification bar, which is the space he asked for.
        orbY = statusBarHeight() + dp(18)
        lp.x = orbX
        lp.y = orbY
        params = lp

        val row = LinearLayout(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }

        val view = OrbView(this)
        view.onTap = { if (phase == Phase.WAKE) wakeUp() }
        view.onLongPress = { stopSelf() }
        view.onDrag = { dx, dy ->
            orbX += dx.toInt()
            orbY += dy.toInt()
            if (acting) {
                // Stretched for a cursor: the orb moves by margin, the window stays full screen.
                (row.layoutParams as? FrameLayout.LayoutParams)?.let { f ->
                    f.leftMargin = orbX
                    f.topMargin = orbY
                    row.layoutParams = f
                }
                runCatching { manager.updateViewLayout(root ?: row, lp) }
            } else {
                lp.x = orbX
                lp.y = orbY
                runCatching { manager.updateViewLayout(row, lp) }
            }
            publishOrb()
        }
        view.contentDescription = "overlay-orb:" + orbState.name
        row.addView(view, LinearLayout.LayoutParams(size, size))

        val bubble = TextView(this).apply {
            visibility = View.GONE
            alpha = 0f
            setTextColor(0xFFF5F1E8.toInt())
            textSize = 13f
            maxWidth = dp(210)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xF214161EU.toInt())
                setStroke(dp(1), 0x66E5C27AU.toInt())
            }
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.START
        }
        row.addView(bubble, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(2) })

        orb = view
        say = bubble
        orbRow = row

        // One window holds both: the orb and, behind it, the cursor. Two windows meant two
        // permissions and two ways to fail, and the cursor's own window is the one his phone
        // refused.
        val frame = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.TRANSPARENT) }
        frame.addView(row, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        val cursor = CursorView(this)
        cursor.visibility = View.INVISIBLE
        frame.addView(cursor, FrameLayout.LayoutParams(0, 0))
        root = frame
        cursorView = cursor

        runCatching { manager.addView(frame, lp) }
        applyOrbVisibility()
        // Where the orb is, so the cursor can come back inside it.
        publishOrb()
    }

    /** The answer, in words, beside the orb; it fades a few seconds after it appears. */
    private fun showBubble(text: String, keep: Boolean = false) {
        val b = say ?: return
        main.removeCallbacks(hideBubble)
        b.animate().cancel()
        b.text = text
        b.visibility = View.VISIBLE
        b.alpha = 0f
        b.animate().alpha(1f).setDuration(180).start()
        // An answer stays until the next command: it must not fade while the check mark is up.
        if (!keep) main.postDelayed(hideBubble, BUBBLE_MS)
    }

    /** A new turn starts clean: the last answer does not hang over it. */
    private fun hideBubbleNow() {
        main.removeCallbacks(hideBubble)
        val b = say ?: return
        b.animate().cancel()
        b.alpha = 0f
        b.visibility = View.GONE
    }

    private val hideBubble = Runnable {
        val b = say ?: return@Runnable
        b.animate().cancel()
        b.animate().alpha(0f).setDuration(400).withEndAction {
            if (b.alpha == 0f) b.visibility = View.GONE
        }.start()
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(28)
    }

    private fun setOrb(state: OrbState) {
        orbState = state
        orb?.setState(state)
        // One place decides what the bubble says, and it is the orb's own words for its own
        // state. This used to be a second copy of that table and the copy was missing WAITING,
        // so the orb asked him to press a place without saying a word. A new state can no
        // longer come out wordless.
        val line = state.bubble(
            answer,
            orb?.muted == true,
            // The learn prompt is a sentence, not a state name: he has to know what to press.
            waitingOn = if (state == OrbState.WAITING) answer else null
        )
        val keep = state == OrbState.SUCCESS || state == OrbState.ERROR || state == OrbState.SPEAKING
        when {
            !line.isNullOrBlank() -> showBubble(line, keep)
            // An answer already on screen stays there when the orb settles back to idle, on
            // purpose: the check mark and the voice reading it out must not be wiped by the
            // orb going quiet underneath them. The next command clears it, and runCommand does.
            state == OrbState.IDLE && !answer.isNullOrBlank() -> Unit
            else -> hideBubbleNow()
        }
    }

    /** Keeps the answer with the orb, so the state can show it without a second call. */
    private fun answerWith(text: String?) {
        answer = text
    }

    // ---- listening ----------------------------------------------------------

    /**
     * The one way the microphone is ever re-armed.
     *
     * He reported the phone opening the microphone about twenty times in one instant. Every
     * path used to post its own re-arm - the error callback, the results callback, the turn
     * ending, the wake word - so one failure could bounce between them with nothing holding the
     * floor. Now every path comes through here, and here there is a floor: no start within
     * [MicGate] of the last one, whatever was asked for, and only one pending arm at a
     * time. A failed session can re-arm itself exactly once, after a backoff, and never from
     * inside the callback that failed.
     */
    private fun scheduleListen(afterMs: Long) {
        if (stopping) return
        if (mic.gaveUp) return
        if (phase == Phase.WORK) {
            // A turn is running: the microphone is not re-armed until it ends, because every
            // session opened now hears nothing but نَبْض's own answer and comes back as an
            // error - which is how a burst of commands used to end with a deaf orb.
            // returnToListening always schedules the next session, so nothing is lost.
            return
        }
        pending?.let { main.removeCallbacks(it) }
        val wait = mic.waitBefore(afterMs, SystemClock.elapsedRealtime())
        if (wait > afterMs) {
            NabdLog.record(this, "ميكروفون", "تأجيل فتح المايك ${wait}ms (كان مطلوب $afterMs)")
        }
        val task = Runnable {
            pending = null
            listen()
        }
        pending = task
        main.postDelayed(task, wait)
    }

    private fun listen() {
        // The mic stays open through the answer too: what it hears while نَبْض is speaking is
        // ignored, but the moment the answer ends it is already listening again.
        if (stopping) return
        if (!listenForWakeWord) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            // He reads the bubble, not the notification: the orb says the same thing it does.
            answerWith("التعرف على الكلام مش متاح على الجهاز")
            setOrb(OrbState.ERROR)
            notify("التعرف على الكلام مش متاح على الجهاز")
            return
        }
        val now = SystemClock.elapsedRealtime()
        val floor = mic.waitBefore(0L, now)
        if (floor > 0L) {
            // Belt and braces: the gate above should have prevented this, and if it ever does
            // not, the microphone is not opened again - it is counted and written down.
            NabdLog.record(this, "ميكروفون", "فتح متكرر اتمنع (فاضل ${floor}ms)")
            scheduleListen(floor)
            return
        }
        mic.onArm(now)
        armSeq++
        NabdLog.record(this, "ميكروفون", "فتح المايك #$armSeq")
        orb?.setMuted(false)
        val r = rec ?: SpeechRecognizer.createSpeechRecognizer(this).also {
            rec = it
            it.setRecognitionListener(recognizerListener)
        }
        // Close the previous session before opening the next one; a busy recogniser is what
        // turned one error into a loop.
        runCatching { r.cancel() }
        runCatching { r.startListening(Listener.intent(this)) }
    }

    private val recognizerListener = object : RecognitionListener {
        override fun onReadyForSpeech(p: Bundle?) {
            misses = 0
            mic.onWorking()
        }
        override fun onBeginningOfSpeech() {
            // He is talking: the orb says it is hearing him, not that it is still waiting.
            if (phase == Phase.COMMAND) setOrb(OrbState.HEARING)
        }
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {
            // The words are in: back to the listening face while the recogniser settles.
            if (phase == Phase.COMMAND) setOrb(OrbState.LISTENING)
        }
        override fun onEvent(e: Int, p: Bundle?) {}

        override fun onPartialResults(p: Bundle?) {
            if (phase != Phase.WAKE) return
            val t = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            // It is still talking: the only thing worth hearing is «يا نبض», and that cuts it off.
            if (speaker.busy() && !WakeWord.matches(t)) return
            if (WakeWord.matches(t)) {
                if (speaker.busy()) runCatching { speaker.stop() }
                val cmd = WakeWord.command(t)
                if (cmd.isNotBlank()) runCommand(cmd) else wakeUp()
            }
        }

        override fun onResults(p: Bundle?) {
            misses = 0
            val t = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            // A guess is not a command: when the recogniser is unsure it asks instead of acting.
            val sure = p?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull() ?: -1f
            if (sure in 0f..0.55f && t.isNotBlank() && phase == Phase.COMMAND) {
                NabdLog.record(this@OverlayService, "سمع", "ثقة واطية ($sure): $t")
                phase = Phase.WORK
                answerWith("مش سامعك كويس. قول تاني.")
                setOrb(OrbState.SPEAKING)
                speakThen(answer.orEmpty())
                return
            }
            // While the answer is still being spoken, only the wake word means anything.
            if (speaker.busy() && !WakeWord.matches(t)) {
                scheduleListen(GAP_MS)
                return
            }
            if (speaker.busy() && WakeWord.matches(t)) {
                runCatching { speaker.stop() }
                phase = Phase.WAKE
            }
            when (phase) {
                Phase.WAKE -> {
                    if (WakeWord.matches(t)) {
                        val cmd = WakeWord.command(t)
                        if (cmd.isNotBlank()) runCommand(cmd) else wakeUp()
                    } else scheduleListen(GAP_MS)
                }
                // After the wake word the next thing said is the command, but a stray syllable
                // is not: it goes back to waiting instead of answering noise.
                Phase.COMMAND -> if (t.trim().length < 3) backToWaiting(GAP_MS) else runCommand(t)
                // While it is answering, what it hears is its own voice. Never a command.
                Phase.WORK -> scheduleListen(GAP_MS)
            }
        }

        override fun onError(error: Int) {
            if (stopping) return
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                // The bubble is what he reads; the notification is not where he looks first.
                answerWith("محتاج إذن الميكروفون للدايرة")
                setOrb(OrbState.ERROR)
                notify("محتاج إذن الميكروفون للدايرة")
                return
            }
            misses++
            val now = SystemClock.elapsedRealtime()
            if (mic.onError(now)) {
                // It has refused again and again. The gate has already shut itself; stop
                // opening it, he taps the circle when he wants to try again, and the app stops
                // burning the microphone in the meantime.
                pending?.let { main.removeCallbacks(it) }
                pending = null
                orb?.setMuted(true)
                answerWith("الميكروفون مش راضي يشتغل. دوس على الدايرة وأنا أحاول تاني")
                setOrb(OrbState.LISTENING)
                notify("الميكروفون مش راضي يشتغل. دوس على الدايرة")
                NabdLog.record(
                    this@OverlayService, "ميكروفون",
                    "وقف المحاولة بعد $armSeq محاولات (كود $error)"
                )
                return
            }
            if (misses >= PAUSE_AFTER) {
                // The recogniser keeps refusing: stop opening the microphone for a while instead
                // of hammering it, and let him tap the orb when he wants it.
                misses = 0
                // Deaf, but still trying to listen: that is LISTENING with the mute on, which
                // is the state whose words say it cannot hear him.
                orb?.setMuted(true)
                answerWith(null)
                setOrb(OrbState.LISTENING)
                notify("مش سامعك دلوقتي، دوس على الدايرة")
                scheduleListen(PAUSE_MS)
                return
            }
            val wait = when (error) {
                // A busy or broken session needs a new recogniser, not a faster retry.
                SpeechRecognizer.ERROR_CLIENT -> {
                    runCatching { rec?.destroy() }
                    rec = null
                    GAP_MS
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> GAP_MS * 2
                else -> (GAP_MS shl misses.coerceAtMost(4)).coerceAtMost(MAX_GAP_MS)
            }
            scheduleListen(wait)
        }
    }

    /**
     * He spoke while the last command is still running. Dropping it in silence is the worst
     * outcome - he says something, nothing happens, and nothing tells him why - so it says so,
     * in the bubble and in the log, and the turn he is already waiting for finishes.
     */
    private fun queueCommand(heard: String) {
        val waiting = burst.offer(heard)
        if (waiting == 0) return
        val line =
            if (waiting == 1) "سامعك، هستنى لما أخلص اللي قبله وأعمل ده"
            else "سامعك، عندي $waiting أوامر في السطر وهعملهم ورا بعض"
        answerWith(line)
        showBubble(line, keep = true)
        NabdLog.record(this, "دايرة", "أمر في السطر: $heard (في السطر: $waiting)")
    }

    /**
     * Runs what he said during the turn that just finished, one at a time, as soon as the voice
     * is done with the answer before it. Capped wait: a voice that never reports finishing must
     * not hold his commands hostage.
     */
    private fun drainBurst() {
        drainTask?.let { main.removeCallbacks(it) }
        drainTask = null
        if (burst.isEmpty()) return
        var waited = 0L
        val tick = object : Runnable {
            override fun run() {
                if (stopping) return
                if (burst.isEmpty()) return
                if (speaker.busy() && waited < BURST_MAX_WAIT_MS) {
                    waited += 250L
                    main.postDelayed(this, 250L)
                    return
                }
                val next = burst.next() ?: return
                NabdLog.record(this@OverlayService, "دايرة", "بنفّذ اللي في السطر: $next")
                runCommand(next)
            }
        }
        drainTask = tick
        main.postDelayed(tick, 250L)
    }

    private fun wakeUp() {
        // A tap or the wake word is a deliberate act: it clears a microphone that gave up, and
        // it is allowed to open immediately rather than wait out the floor.
        mic.onDeliberate()
        if (phase == Phase.WORK) {
            // A bare wake word is not a command: it does not go in the queue, it just says it
            // heard him and that it is still busy.
            val line = "ثانية، لسه بنفّذ اللي قبله"
            answerWith(line)
            showBubble(line, keep = true)
            return
        }
        // A new command always wins: whatever is being said stops, the mic opens.
        runCatching { speaker.stop() }
        hideBubbleNow()
        phase = Phase.COMMAND
        answerWith(null)
        setOrb(OrbState.LISTENING)
        notify("سامعك… قول أمرك")
        scheduleListen(GAP_MS)
    }

    private fun backToWaiting(afterMs: Long) = returnToListening(afterMs, keepSuccessMs = 0L)

    /**
     * The turn is over: the microphone is live again at once, and the orb shows the check mark
     * for a moment before it settles back to idle. The wait for the check mark never delays the
     * microphone: those are two different things and they used to be one.
     */
    private fun returnToListening(afterMs: Long, keepSuccessMs: Long) {
        watchdog?.let { main.removeCallbacks(it) }
        watchdog = null
        // Whatever happened to the step, the window must be the little orb again and the cursor
        // gone: a window left stretched is untouchable, and he would not be able to tap the orb.
        runCatching { cursorView?.fadeOut() }
        shrinkAfterCursor()
        NabdLog.record(this, "دايرة", "رجعت أسمع")
        phase = Phase.WAKE
        if (keepSuccessMs <= 0L) {
            setOrb(OrbState.IDLE)
        } else {
            main.postDelayed({
                if (!stopping && phase == Phase.WAKE) setOrb(OrbState.IDLE)
            }, keepSuccessMs)
        }
        notify("قول «يا نبض» أو دوس على الدائرة")
        scheduleListen(afterMs)
        // Whatever he said while this turn was running runs now, in order.
        drainBurst()
    }

    private fun runCommand(text: String) {
        if (phase == Phase.WORK) {
            // He talks in bursts. The command is kept and answered after the one in front of it,
            // never dropped in silence.
            queueCommand(text)
            return
        }
        hideBubbleNow()
        // «تراجع» from the orb itself, about the last thing it did.
        if (Regex("^(تراجع|الغ|الغي|ارجع عن|رجّع|رجع)$").containsMatchIn(text.trim())) {
            val undo = lastUndo
            if (undo == null) {
                phase = Phase.WORK
                answerWith("مفيش حاجة أتراجع عنها")
                setOrb(OrbState.ERROR)
                backToWaiting(0L)
                return
            }
            lastUndo = null
            runCatching { undo() }
            phase = Phase.WORK
            answerWith("تراجعت عن آخر حاجة")
            setOrb(OrbState.SUCCESS)
            speakThen("تراجعت عن آخر حاجة")
            return
        }
        // «قولها تاني» without asking the model again.
        if (Speech.isReplayRequest(text)) {
            val again = LastReply(this@OverlayService).fresh()
            if (again != null) {
                phase = Phase.WORK
                answerWith(again)
                setOrb(OrbState.SPEAKING)
                speakThen(again)
                return
            }
        }
        runCatching { speaker.stop() }
        phase = Phase.WORK
        // If the answer, the voice or the notification ever fails to come back, this turns the
        // mic on again anyway. Without it a single silent failure left the orb deaf until he
        // stopped the circle and started it again.
        val token = ++workToken
        watchdog?.let { main.removeCallbacks(it) }
        val guard = Runnable {
            if (!stopping && phase == Phase.WORK && token == workToken) {
                NabdLog.record(this, "استثناء", "الأمر طول، رجعت أسمع: " + text)
                // The turn died without an answer: whatever was on screen belongs to a turn that
                // never finished, so it goes, rather than sitting there as if it were the result.
                answerWith(null)
                hideBubbleNow()
                backToWaiting(GAP_MS)
            }
        }
        watchdog = guard
        main.postDelayed(guard, WORK_MAX_MS)
        // The mic goes quiet while the voice speaks, so it never hears نَبْض's own answer.
        pending?.let { main.removeCallbacks(it) }
        pending = null
        runCatching { rec?.cancel() }
        answerWith(null)
        setOrb(OrbState.THINKING)
        thinkTone()
        scheduleListen(GAP_MS)
        scope.launch {
            try {
            val res = withContext(Dispatchers.IO) { runCatching { brain.run(text) }.getOrElse { CommandResult(false, "حصلت مشكلة", "مقدرتش أنفّذ الأمر", Danger) } }
            var spoken = res.detail
            lastUndo = res.undo
            if (res.ok) {
                answerWith(res.title + "\n" + res.detail)
                setOrb(OrbState.SUCCESS)
                notify(res.title + ": " + res.detail)
            } else {
                val reply = withContext(Dispatchers.IO) { ask(text) }
                if (!reply.isNullOrBlank()) {
                    spoken = reply
                    answerWith(reply)
                    setOrb(OrbState.SUCCESS)
                    notify(reply)
                } else {
                    spoken = "مش فاهم الأمر ده يا معاذ"
                    answerWith(spoken)
                    setOrb(OrbState.ERROR)
                    notify(spoken)
                }
            }
            LastReply(this@OverlayService).remember(spoken)
            // The turn comes back the instant the answer exists, not when the voice finishes:
            // while it is speaking, everything it hears is ignored except «يا نبض», which cuts
            // the answer off and listens. Waiting for the voice was the hang he kept seeing.
            returnToListening(0L, keepSuccessMs = 900L)
            speaker.speak(spoken)
            res.learn?.let { startTeaching(it) }
            } catch (t: Throwable) {
                // The orb lives in this process: an answer that fails must still give the mic back.
                NabdLog.record(this@OverlayService, "خطأ", "الأمر وقع: " + (t.message ?: t.javaClass.simpleName))
                backToWaiting(GAP_MS)
            }
        }
    }

    /**
     * Teach by demonstration: it says it does not know, he presses the place himself, and the
     * next time he says the same thing it presses that place.
     */
    private fun startTeaching(command: String) {
        if (!NabdAccessibility.connected()) {
            answerWith("مش عارف أعمل «$command». شغّل «التحكم في الفون» وأنا أتعلم منك.")
            setOrb(OrbState.ERROR)
            return
        }
        answerWith("مش عارف أعمل «$command».\nدوس على المكان اللي تقصده وأنا هفتكره.")
        // It needs him: press the place. That is WAITING, not idle.
        setOrb(OrbState.WAITING)
        val asked = NabdAccessibility.learn(
            20_000,
            { lesson ->
                val saved = lesson.copy(command = command)
                Lessons.save(this, saved)
                answerWith("حفظت: «$command» → هدوس على المكان ده المرة الجاية.")
                setOrb(OrbState.SUCCESS)
                notify("حفظت أمر جديد: $command")
                NabdLog.record(this, "تعليم", Lessons.describe(saved))
            },
            {
                answerWith("مفيش حاجة اتحفظت. لما تحب، قول الأمر تاني ودوس على المكان.")
                setOrb(OrbState.IDLE)
            }
        )
        if (!asked) {
            answerWith("مش قادر أستنى الدوس دلوقتي. جرّب تاني.")
            setOrb(OrbState.ERROR)
        }
    }

    private fun online(): Boolean = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return@runCatching true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    /** Says one line and gives the turn straight back. */
    private fun speakThen(line: String) {
        backToWaiting(0L)
        speaker.speak(line)
    }

    /** A short, quiet tone while it works: he should not have to guess whether it heard him. */
    private fun thinkTone() {
        runCatching {
            val t = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 35)
            t.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 70)
            main.postDelayed({ runCatching { t.release() } }, 400)
        }
    }

    private fun ask(text: String): String? {
        val key = BuildConfig.GEMINI_API_KEY
        if (key.isBlank()) return null
        if (!online()) return Speech.noNetwork()
        return runCatching {
            val model = ModelChoice.resolve(applicationContext, key)
            Gemini.reply(key, model, null, text)
        }.getOrNull()
    }

    /** Debug builds inject recognised text here, so the emulator can prove the path end to end. */
    fun injectHeard(text: String) {
        // Debug bridge only: the log says which door the words came through, so a test that
        // fails on the next step can be read instead of guessed at.
        if (WakeWord.matches(text)) {
            val cmd = WakeWord.command(text)
            NabdLog.record(this, "سمع", "wake word: «$text» وأمره «$cmd» · phase=$phase")
            if (cmd.isNotBlank()) runCommand(cmd) else wakeUp()
        } else {
            NabdLog.record(this, "سمع", "أمر: «$text» · phase=$phase")
            runCommand(text)
        }
    }

    // ---- notification -------------------------------------------------------

    private fun channel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "دايرة نَبْض العائمة", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "الدائرة اللي بتشتغل برة التطبيق"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            this, 1, Intent(this, OverlayStopReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        @Suppress("DEPRECATION")
        val action = Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "إيقاف", stop).build()
        return b.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("نَبْض شغال برة التطبيق")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(action)
            .build()
    }

    private fun goForeground(): Boolean {
        val n = buildNotification("قول «يا نبض» أو دوس على الدائرة")
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, n)
            }
            true
        } catch (e: Exception) {
            // Refused (no microphone while in the background, or a missing permission): go quiet
            // rather than let the system restart us in a loop.
            runCatching { stopForeground(true) }
            false
        }
    }

    private fun notify(text: String) {
        if (text == lastNotified) return
        lastNotified = text
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(text))
        }
    }
}

/** The notification's own off switch. */
class OverlayStopReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        OverlayService.stop(ctx)
    }
}

/**
 * The floating orb itself: the same drawing code as the one in the app, on a plain view so it
 * can sit in a window of its own above other apps.
 */
class OrbView(ctx: Context) : View(ctx) {

    var onTap: (() -> Unit)? = null
    var onLongPress: (() -> Unit)? = null
    var onDrag: ((Float, Float) -> Unit)? = null

    private var state = OrbState.IDLE

    /**
     * Grey means it cannot hear him. Gold means it can. The orb must never look awake while the
     * microphone is closed.
     */
    var muted = false
        private set

    fun setMuted(on: Boolean) {
        if (on == muted) return
        muted = on
        applyDeaf()
        invalidate()
    }

    /**
     * Grey means deaf, and hearing is only the point in three states: idle, listening, hearing.
     * A deaf phone must never draw a grey orb with a green tick under it, so the muting is
     * re-decided whenever the state changes as well.
     */
    private fun deafNow(): Boolean =
        muted && (state == OrbState.IDLE || state == OrbState.LISTENING || state == OrbState.HEARING)

    private fun applyDeaf() {
        val deaf = deafNow()
        alpha = if (deaf) 0.45f else 1f
        // The orb's own drawing knows a muted face: let it grey the halo out as well.
        runCatching { motion.muted = deaf }
    }

    private val motion = OrbMotion()
    private val drawScope = CanvasDrawScope()
    private var last = 0L
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!moved) onTap?.invoke()
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            onLongPress?.invoke()
        }
    })

    fun setState(s: OrbState) {
        if (s != state) {
            state = s
            applyDeaf()
            invalidate()
        }
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        // Written from what is being drawn, not from what was asked for: a screenshot proof that
        // keys off "overlay-orb:" must never see a state the orb is not actually showing.
        val label = "overlay-orb:" + state.name
        if (contentDescription != label) contentDescription = label
        val now = System.nanoTime()
        val dt = if (last == 0L) 16f else ((now - last) / 1_000_000f).coerceIn(0f, 200f)
        last = now
        motion.step(dt, state)
        val frame = motion.frame(state)
        val w = width.toFloat()
        val h = height.toFloat()
        drawScope.draw(Density(1f), LayoutDirection.Rtl, ComposeCanvas(canvas), Size(w, h)) {
            drawOrb(frame, Offset(w / 2f, h / 2f), min(w, h) * 0.26f)
        }
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        gestures.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                moved = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (kotlin.math.abs(dx) > 6f || kotlin.math.abs(dy) > 6f) moved = true
                onDrag?.invoke(dx, dy)
                downX = e.rawX
                downY = e.rawY
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> moved = moved
        }
        return true
    }
}
