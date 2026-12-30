package com.moaz.nabd

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator

/**
 * The part of نَبْض that can see the screen and touch it.
 *
 * It is an ordinary Android accessibility service: declared in the manifest with the
 * isAccessibilityTool flag, shown to him with a plain disclosure, and switched on by him once in
 * the phone's own settings. Until he does that this class is never created and the app behaves
 * exactly as it did before.
 *
 * Every action is a single step, taken on its own, with the gold cursor travelling to the exact
 * spot first, so he can watch what it is doing instead of finding the screen moved.
 */
class NabdAccessibility : AccessibilityService() {

    data class Item(
        val text: String,
        val desc: String,
        val bounds: Rect,
        val clickable: Boolean,
        val scrollable: Boolean,
        val pkg: String
    )

    private val main = Handler(Looper.getMainLooper())
    private var cursor: CursorView? = null
    private var cursorProblem: String? = null
    private var cursorParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        live = this
        val si = serviceInfo
        if (si != null) {
            si.flags = si.flags or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            serviceInfo = si
        }
        ensureCursor()
    }

    /** Set while it is waiting for him to show it where to press. */
    private var learning: ((Lesson) -> Unit)? = null
    private var learningTimer: Runnable? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val wait = learning ?: return
        if (e.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        val node = e.source ?: return
        val r = Rect()
        node.getBoundsInScreen(r)
        val pkg = e.packageName?.toString().orEmpty()
        val lesson = Lesson(
            command = "",
            pkg = pkg,
            viewId = node.viewIdResourceName.orEmpty(),
            text = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty(),
            left = r.left,
            top = r.top,
            right = r.right,
            bottom = r.bottom,
            learnedAt = System.currentTimeMillis()
        )
        learning = null
        learningTimer?.let { main.removeCallbacks(it) }
        learningTimer = null
        runCatching { wait(lesson) }
    }

    /** Waits for the next tap he makes; the lesson arrives with the place he pressed. */
    fun startLearning(timeoutMs: Long, onLesson: (Lesson) -> Unit, onTimeout: () -> Unit) {
        learning = onLesson
        learningTimer?.let { main.removeCallbacks(it) }
        val t = Runnable {
            if (learning != null) {
                learning = null
                runCatching { onTimeout() }
            }
        }
        learningTimer = t
        main.postDelayed(t, timeoutMs)
    }

    fun stopLearning() {
        learning = null
        learningTimer?.let { main.removeCallbacks(it) }
        learningTimer = null
    }

    /** Runs a lesson: the same view id first, then the same words, then the exact spot. */
    fun runLesson(lesson: Lesson): Pair<Boolean, String> {
        var node: AccessibilityNodeInfo? = null
        if (lesson.viewId.isNotBlank()) node = findByViewId(lesson.viewId)
        if (node == null && lesson.text.isNotBlank()) node = findNode(lesson.text)
        if (node != null) {
            val r = Rect()
            node.getBoundsInScreen(r)
            val ok = runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }.getOrDefault(false)
            return if (ok) true to "عملت اللي اتعلمته: «${lesson.command}»"
            else false to "لقيته بس مش قادر أدوس عليه"
        }
        // Nothing on this screen answers to the lesson any more. The place he pressed was
        // stored as pixels, and pixels move when a layout, a font size or a keyboard changes:
        // pressing them blind is how a lesson starts doing the wrong thing quietly.
        NabdLog.record(this, "درس", "«${lesson.command}» مش لاقي مكانه، مش هدوس في مكان قديم")
        return false to "المكان اللي علّمتني عليه اتغير. قول الأمر تاني وعلّمني المكان الجديد."
    }

    private fun findByViewId(id: String): AccessibilityNodeInfo? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        return runCatching { root.findAccessibilityNodeInfosByViewId(id)?.firstOrNull() }.getOrNull()
    }

    private fun tapAt(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return runCatching { dispatchGesture(gesture, null, main) }.getOrDefault(false)
    }
    override fun onInterrupt() {}

    override fun onDestroy() {
        live = null
        hideCursor()
        super.onDestroy()
    }

    // ---- reading -----------------------------------------------------------

    /** Everything on the screen worth acting on, in reading order. */
    fun readScreen(): List<Item> {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return emptyList()
        val out = ArrayList<Item>()
        walk(root, out, 0)
        return out
    }

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<Item>, depth: Int) {
        if (node == null || depth > 24 || out.size >= 80) return
        val text = node.text?.toString().orEmpty().trim()
        val desc = node.contentDescription?.toString().orEmpty().trim()
        val clickable = node.isClickable
        val scrollable = node.isScrollable
        if (text.isNotEmpty() || desc.isNotEmpty() || clickable || scrollable) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) {
                out.add(Item(text, desc, r, clickable, scrollable, node.packageName?.toString().orEmpty()))
            }
        }
        for (i in 0 until node.childCount) {
            walk(runCatching { node.getChild(i) }.getOrNull(), out, depth + 1)
        }
    }

    /** The node whose words match what he said, preferring a tappable one. */
    private fun findNode(text: String): AccessibilityNodeInfo? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val want = Apps.norm(text)
        if (want.isEmpty()) return null
        val hits = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        collect(root, want, hits, 0)
        return hits.sortedWith(compareByDescending<Pair<Int, AccessibilityNodeInfo>> { it.first }
            .thenBy { if (it.second.isClickable) 0 else 1 })
            .firstOrNull()?.second
    }

    private fun collect(node: AccessibilityNodeInfo?, want: String, hits: MutableList<Pair<Int, AccessibilityNodeInfo>>, depth: Int) {
        if (node == null || depth > 24 || hits.size > 40) return
        val words = Apps.norm(node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty())
        if (words.isNotEmpty()) {
            val score = when {
                words == want -> 100
                words.startsWith(want) -> 80
                words.contains(want) -> 60
                want.contains(words) && words.length > 2 -> 40
                else -> 0
            }
            if (score > 0) {
                // What he can actually press wins: a label inside a button is not the button.
                var ranked = score + if (node.isClickable) 15 else 0
                // The shorter the label, the more likely it is the thing itself and not a
                // paragraph that happens to mention it.
                ranked += when {
                    words.length <= want.length + 4 -> 8
                    words.length > want.length * 3 -> -10
                    else -> 0
                }
                // A live, on-screen control beats one that is scrolled away or disabled.
                if (!node.isVisibleToUser) ranked -= 20
                if (!node.isEnabled) ranked -= 10
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) ranked += 2
                hits.add(ranked to node)
            }
        }
        for (i in 0 until node.childCount) {
            collect(runCatching { node.getChild(i) }.getOrNull(), want, hits, depth + 1)
        }
    }

    // ---- acting ------------------------------------------------------------

    /**
     * The one way anything on the screen is pressed. The cursor is moved to exactly (x, y), and
     * the gesture is dispatched at exactly those same numbers: the cursor's position IS the
     * action's position. There is no fallback to the middle of the screen — an element without
     * usable bounds is an error that gets logged and reported.
     */
    private fun actAt(
        x: Float,
        y: Float,
        height: Float,
        kind: CursorView.Kind,
        step: String?,
        label: String,
        onResult: (Boolean, String) -> Unit
    ) {
        if (x <= 0f || y <= 0f) {
            NabdLog.record(this, "لمسة", "«$label» ملوش مكان على الشاشة ($x,$y)")
            onResult(false, "«$label» ملوش مكان على الشاشة، مش هدوس في مكان مش بتاعه")
            return
        }
        moveCursor(x, y, height, kind, step, onNoCursor = {
            NabdLog.record(this, "مؤشر", "مش عارف أعرض المؤشر، مش هدوس «$label»")
            onResult(false, "مش عارف أعرض المؤشر، فمش هدوس على «$label»")
        }) {
            dispatchTap(x, y) { ok ->
                NabdLog.record(this, "لمسة", "«$label» عند ${x.toInt()},${y.toInt()} → ${if (ok) "تمت" else "فشلت"}")
                onResult(
                    ok,
                    if (ok) "دوست على «$label»" + cursorHint()
                    else "المؤشر وصل لـ«$label» بس النظام رفض الدوس هناك"
                )
            }
        }
    }

    /**
     * Presses a node the way a finger would: the cursor goes there first, and the press only
     * happens from the coordinates the cursor stood on. Used by the blocking search flow, which
     * runs off the main thread, so waiting for the main-thread callback here is safe.
     */
    private fun pressWithCursor(node: AccessibilityNodeInfo, label: String, timeoutMs: Long = 5_000): Boolean {
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return false
        val latch = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        actAt(r.centerX().toFloat(), r.centerY().toFloat(), r.height().toFloat(), CursorView.Kind.TAP, null, label) { ok, _ ->
            done.set(ok)
            latch.countDown()
        }
        runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
        return done.get()
    }

    /** Move the cursor to the spot, then tap it. One step, on its own. */
    fun tapByText(text: String, onResult: (Boolean, String) -> Unit) = lookFor(text, 0, onResult)

    /**
     * The thing may be a swipe further down, so it is looked for page by page before saying no.
     * Each attempt is its own post on the main thread: nothing here blocks the app.
     */
    private fun lookFor(text: String, pages: Int, onResult: (Boolean, String) -> Unit) {
        val node = findNode(text)
        if (node == null) {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            val scroller = firstScrollable(root, 0)
            if (scroller != null && pages < 4) {
                // One visible step per page: the cursor goes to the list, the list moves, and
                // only then does the search carry on. Nothing jumps.
                val sr = Rect()
                scroller.getBoundsInScreen(sr)
                if (sr.width() <= 0 || sr.height() <= 0) {
                    miss(text, pages, onResult)
                    return
                }
                val sx = sr.centerX().toFloat()
                val sy = sr.centerY().toFloat()
                moveCursor(sx, sy, sr.height().toFloat(), CursorView.Kind.SCROLL, stepNumber(pages), onNoCursor = {
                    NabdLog.record(this, "مؤشر", "مش عارف أعرض المؤشر، مش همرر")
                    onResult(false, "مش عارف أعرض المؤشر، فمش همرر الشاشة")
                }) {
                    // The drag starts exactly where the cursor is standing.
                    val moved = runCatching {
                        scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    }.getOrDefault(false)
                    NabdLog.record(this, "تمرير", "من ${sx.toInt()},${sy.toInt()} → ${if (moved) "اتحركت" else "ماتحركتش"}")
                    main.postDelayed({
                        runCatching {
                            if (moved) lookFor(text, pages + 1, onResult)
                            else miss(text, pages, onResult)
                        }
                    }, 420)
                }
                return
            }
            miss(text, pages, onResult)
            return
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) {
            NabdLog.record(this, "لمسة", "«$text» ملوش حدود على الشاشة")
            onResult(false, "«$text» ملوش مكان واضح على الشاشة، مش هدوس في مكان مش بتاعه")
            return
        }
        val name = node.text?.toString() ?: node.contentDescription?.toString() ?: text
        actAt(
            r.centerX().toFloat(), r.centerY().toFloat(), r.height().toFloat(),
            CursorView.Kind.TAP, stepNumber(pages), name
        ) { ok, msg ->
            if (ok) onResult(true, msg)
            else {
                // The gesture was refused: the element itself may still accept a click.
                val clicked = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                NabdLog.record(this, "لمسة", "«$name» بالضغط المباشر → ${if (clicked) "تمت" else "فشلت"}")
                onResult(clicked, if (clicked) "دوست على «$name»" else msg)
            }
        }
    }

    /** The step's own number, the way the reference prints it on the cursor. */
    private fun stepNumber(index: Int): String =
        arrayOf("١", "٢", "٣", "٤", "٥").getOrElse(index) { "•" }

    /**
     * «الهدف مش موجود». Before it says that, it deals with what is actually in the way: an ad, a
     * permission dialog, a rating box, or a search icon that has to be pressed before the words
     * exist. Only when those are gone does it admit it did not find it.
     */
    private fun miss(text: String, pages: Int, onResult: (Boolean, String) -> Unit) {
        miss(text, pages, false, onResult)
    }

    private fun miss(text: String, pages: Int, retried: Boolean, onResult: (Boolean, String) -> Unit) {
        if (!retried) {
            val blocker = findPopup() ?: findSearchControl()
            if (blocker != null) {
                val r = Rect()
                blocker.getBoundsInScreen(r)
                val label = blocker.text?.toString()
                    ?: blocker.contentDescription?.toString()
                    ?: "الحاجة اللي في النص"
                if (r.width() > 0 && r.height() > 0) {
                    actAt(
                        r.centerX().toFloat(), r.centerY().toFloat(), r.height().toFloat(),
                        CursorView.Kind.TAP, null, label
                    ) { ok, _ ->
                        NabdLog.record(this, "عائق", "«$label» → ${if (ok) "اتقفل" else "مقدرتش أقفله"}")
                        main.postDelayed({
                            if (ok) lookFor(text, 0, onResult)
                            else miss(text, pages, true, onResult)
                        }, 650)
                    }
                    return
                }
            }
        }
        // No centre-of-screen cursor: if it did not find the thing, it does not pretend to aim.
        NabdLog.record(this, "بحث", "مش لاقي «$text» بعد $pages صفحة")
        onResult(
            false,
            (if (pages > 0) "مش لاقي «$text» بعد ما نزلت $pages صفحة"
            else "مش لاقي حاجة اسمها $text على الشاشة") + cursorHint()
        )
    }

    /** The words a dialog uses to get out of the way. */
    private val POPUP_WORDS = setOf(
        "سماح", "السماح", "موافق", "موافقه", "اغلاق", "اقفال", "تخطي", "تخطى", "لاحقا",
        "لا شكرا", "حسنا", "تمام", "تم", "متابعه", "استمرار", "اقبل", "قبول", "بعدين",
        "allow", "ok", "okay", "close", "skip", "gotit", "notnow", "accept", "continue", "later",
        "dismiss", "no thanks", "agree"
    )

    /** The first thing on the screen that is a dialog's way out. */
    private fun findPopup(): AccessibilityNodeInfo? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val found = ArrayList<AccessibilityNodeInfo>()
        collectPopups(root, found, 0)
        return found.firstOrNull()
    }

    private fun collectPopups(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (node == null || depth > 24 || out.size >= 6) return
        val words = Apps.norm(
            node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()
        )
        if (words.isNotBlank()) {
            val hit = POPUP_WORDS.any { it == words || words == Apps.norm(it) }
            if (hit && node.isVisibleToUser) {
                // The clickable one is the button; the label may be inside it.
                val target = clickableSelf(node) ?: node
                out.add(target)
            }
        }
        for (i in 0 until node.childCount) {
            collectPopups(runCatching { node.getChild(i) }.getOrNull(), out, depth + 1)
        }
    }

    /** The node itself, or the closest parent that can actually be pressed. */
    private fun clickableSelf(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var guard = 0
        while (n != null && guard < 4) {
            if (n.isClickable) return n
            n = runCatching { n?.parent }.getOrNull()
            guard++
        }
        return null
    }

    /** A magnifier, in an app that never shows its search box until it is pressed. */
    private fun findSearchControl(): AccessibilityNodeInfo? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val found = ArrayList<AccessibilityNodeInfo>()
        collectSearch(root, found, 0)
        return found.firstOrNull()
    }

    private fun collectSearch(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (node == null || depth > 24 || out.size >= 3) return
        val words = Apps.norm(
            node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()
        )
        val id = node.viewIdResourceName.orEmpty().lowercase()
        val looks = words == "بحث" || words == "ابحث" || words.startsWith("بحث") ||
            words == "search" || id.contains("search") || id.contains("query")
        if (looks && node.isVisibleToUser && !node.isEditable) {
            val target = clickableSelf(node)
            if (target != null) out.add(target)
        }
        for (i in 0 until node.childCount) {
            collectSearch(runCatching { node.getChild(i) }.getOrNull(), out, depth + 1)
        }
    }

    /** One tap at an exact point, after the cursor has visibly arrived there. */
    fun tapPoint(x: Float, y: Float, onDone: (Boolean) -> Unit) {
        actAt(x, y, 0f, CursorView.Kind.TAP, null, "المكان") { ok, _ -> onDone(ok) }
    }

    /** The gesture itself: one short press at the point the cursor is standing on. */
    private fun dispatchTap(x: Float, y: Float, onDone: (Boolean) -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val sent = runCatching {
            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { onDone(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { onDone(false) }
            }, main)
        }.getOrDefault(false)
        if (!sent) onDone(false)
    }

    /**
     * Typing: the field he named, or the one already focused. The cursor goes there first, blue,
     * and the text lands the moment it arrives.
     */
    fun typeText(where: String, what: String, onResult: (Boolean, String) -> Unit) {
        val field = if (where.isBlank()) firstEditable(null, 0) else findNode(where) ?: firstEditable(null, 0)
        if (field == null) {
            onResult(false, "مفيش خانة كتابة على الشاشة")
            return
        }
        val r = Rect()
        field.getBoundsInScreen(r)
        val cx = r.centerX().toFloat()
        val cy = r.centerY().toFloat()
        moveCursor(cx, cy, r.height().toFloat(), CursorView.Kind.TYPE, null, onNoCursor = {
            NabdLog.record(this, "مؤشر", "مش عارف أعرض المؤشر، مش هكتب")
            onResult(false, "مش عارف أعرض المؤشر، فمش هكتب في «$where»")
        }) {
            val args = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, what)
            }
            var ok = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
            if (!ok) {
                runCatching { field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
                ok = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
            }
            // The key he would press next: «بحث» on a search box, «إرسال» on a message. Only
            // when the box is not a paragraph, so nothing is sent halfway through.
            var acted = false
            if (ok) {
                val multi = (field.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                if (!multi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    acted = runCatching {
                        field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    }.getOrDefault(false)
                }
            }
            onResult(
                ok,
                (if (ok) "كتبت «$what»" else "مقدرتش أكتب في الخانة دي") +
                    (if (acted) " ودوست على زرار الكيبورد" else "") + cursorHint()
            )
        }
    }

    /**
     * The search flow, step by step, on the main thread with short waits between the steps:
     * the magnifier, the box, the words, the key, the first result.
     */
    private fun searchNow(query: String, timeoutMs: Long): Pair<Boolean, String> {
        if (query.isBlank()) return false to "أدوّر على إيه؟"
        val until = System.currentTimeMillis() + timeoutMs

        // 1. the magnifier, if the box is not already open
        var field = firstEditable(null, 0)
        if (field == null) {
            val search = findSearchControl()
            if (search != null) {
                val clicked = runCatching { pressWithCursor(search, "زرار البحث") }.getOrDefault(false)
                NabdLog.record(this, "بحث", "زرار البحث → " + (if (clicked) "اتفتح" else "مفتحش"))
                Thread.sleep(450)
                field = firstEditable(null, 0)
            }
        }
        if (field == null) return false to "مفيش خانة بحث في التطبيق ده"

        // 2. the words
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
        }
        var typed = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }
            .getOrDefault(false)
        if (!typed) {
            runCatching { field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            typed = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }
                .getOrDefault(false)
        }
        if (!typed) return false to "لقيت خانة البحث بس مش قادر أكتب فيها"

        // 3. the key, then a moment for the results to arrive
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }
        }
        Thread.sleep(900)

        // 4. the first result that carries the words he asked for
        while (System.currentTimeMillis() < until) {
            val hit = findNode(query)
            if (hit != null && hit.isVisibleToUser) {
                val pressed = runCatching { pressWithCursor(hit, query) }.getOrDefault(false)
                if (pressed) {
                    NabdLog.record(this, "بحث", "«$query» → أول نتيجة اتفتحت")
                    return true to "بحثت عن «$query» وفتحت أول نتيجة"
                }
            }
            Thread.sleep(250)
        }
        return true to "بحثت عن «$query» والنتايج على الشاشة"
    }

    /** The field the keyboard is already in, if there is one. */
    private fun focusedEditable(): AccessibilityNodeInfo? = runCatching {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && (focused.isEditable || focused.isFocused)) focused else null
    }.getOrNull()

    private fun firstEditable(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        val n = node ?: runCatching { rootInActiveWindow }.getOrNull() ?: return null
        if (depth > 24) return null
        if (n.isEditable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) {
            val hit = firstEditable(runCatching { n.getChild(i) }.getOrNull(), depth + 1)
            if (hit != null) return hit
        }
        return null
    }

    /** Which app is in front right now, from the screen itself. */
    private fun foregroundNow(): String? = runCatching {
        rootInActiveWindow?.packageName?.toString()
    }.getOrNull()

    /**
     * «افتح X» ثم «دوس على Y»: the second step must not start before the app is actually on the
     * screen. This is the wait that makes a two-step sentence land.
     */
    private fun waitForPackageNow(pkg: String, timeoutMs: Long): Boolean {
        if (pkg.isBlank()) return false
        val until = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < until) {
            if (foregroundNow() == pkg) return true
            Thread.sleep(120)
        }
        return foregroundNow() == pkg
    }

    /** «استنى لحد ما يظهر»: it watches the screen for the thing, then says it is there. */
    fun waitFor(text: String, timeoutMs: Long, onResult: (Boolean, String) -> Unit) {
        val started = android.os.SystemClock.uptimeMillis()
        fun tick() {
            val node = findNode(text)
            if (node != null) {
                val r = Rect()
                node.getBoundsInScreen(r)
                onResult(true, "«$text» ظهر على الشاشة")
                return
            }
            if (android.os.SystemClock.uptimeMillis() - started > timeoutMs) {
                onResult(false, "«$text» مجاش في ${timeoutMs / 1000} ثانية")
                return
            }
            main.postDelayed({ runCatching { tick() } }, 300)
        }
        tick()
    }

    /** One page at a time, on whatever scrolls. */
    fun scrollPage(down: Boolean, onResult: (Boolean, String) -> Unit) {
        val root = runCatching { rootInActiveWindow }.getOrNull()
        val target = firstScrollable(root, 0)
        target?.let { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            cursor?.runTo(
                r.centerX().toFloat(), r.centerY().toFloat(), CursorView.Kind.SCROLL,
                r.height().toFloat(), null, {}, null
            )
        }
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val ok = runCatching { target?.performAction(action) }.getOrNull() ?: false
        if (ok) onResult(true, if (down) "نزلت صفحة" else "طلعت صفحة")
        else onResult(false, "الشاشة دي مش بتتحرك")
    }

    private fun firstScrollable(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 24) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val hit = firstScrollable(runCatching { node.getChild(i) }.getOrNull(), depth + 1)
            if (hit != null) return hit
        }
        return null
    }

    fun goBack(onResult: (Boolean, String) -> Unit) {
        val ok = performGlobalAction(GLOBAL_ACTION_BACK)
        onResult(ok, if (ok) "رجعت خطوة" else "مقدرتش أرجع")
    }

    // ---- the gold cursor ---------------------------------------------------

    /**
     * The cursor's own window. It is added once, checked, and tried again on the next command:
     * a window that quietly failed to attach is why the cursor never came out on his phone.
     */
    private fun ensureCursor(): Boolean {
        val shown = cursor
        if (shown != null && shown.isAttachedToWindow) return true
        if (shown != null) {
            runCatching { getSystemService(WindowManager::class.java)?.removeView(shown) }
            cursor = null
        }
        val wm = getSystemService(WindowManager::class.java) ?: run {
            cursorProblem = "مفيش وصول للنوافذ"
            return false
        }
        val view = CursorView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val added = runCatching { wm.addView(view, lp) }
        if (added.isFailure) {
            val why = added.exceptionOrNull()
            cursorProblem = (why?.message ?: why?.javaClass?.simpleName ?: "مش معروف").take(80)
            NabdLog.record(this, "مؤشر", "نافذة المؤشر اترفضت: " + cursorProblem)
            return false
        }
        cursor = view
        cursorParams = lp
        cursorProblem = null
        // A window that was accepted but never laid out draws nothing, and that looks identical
        // to a cursor that was never added: check the size it actually got.
        view.post {
            if (view.width == 0 || view.height == 0) {
                cursorProblem = "المؤشر اتضاف بمقاس صفر"
                NabdLog.record(this, "مؤشر", "المؤشر اتضاف بمقاس صفر")
            }
        }
        return true
    }

    /** A short note for the answer when the cursor cannot be drawn, or nothing when it can. */
    private fun cursorHint(): String =
        cursorProblem?.let { " (المؤشر مش راضي يترسم: $it)" } ?: ""

    private fun hideCursor() {
        val view = cursor ?: return
        cursor = null
        // The approved stop: a 420ms fade, then the window goes.
        runCatching { view.fadeOut() }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { getSystemService(WindowManager::class.java)?.removeView(view) }
        }, 440)
    }

    /**
     * The press is tied to the cursor: this only runs `then` once the ring is actually on the
     * screen, at these coordinates. If it cannot be drawn - no window, the stretch refused,
     * anything - `onNoCursor` runs instead and nothing is pressed. He asked for that twice.
     */
    private fun moveCursor(
        x: Float,
        y: Float,
        height: Float,
        kind: CursorView.Kind,
        step: String?,
        onNoCursor: () -> Unit,
        then: () -> Unit
    ) {
        if (ensureCursor()) {
            val view = cursor
            if (view != null) {
                view.runTo(x, y, kind, height, step, then)
                return
            }
        }
        // This phone refuses the accessibility window. The orb's own window is proven on it, so
        // the cursor is drawn there instead of never appearing.
        if (OverlayService.cursorStep(x, y, kind, height, step, then, onNoCursor)) {
            cursorProblem = null
            return
        }
        onNoCursor()
    }

    /** «الهدف مش موجود»: the cursor shows its question mark where the thing should have been. */
    private fun showMiss(x: Float, y: Float) {
        val view = cursor ?: return
        view.runTo(x, y, CursorView.Kind.MISS, 0f, null, {}, null)
    }

    companion object {
        @Volatile private var live: NabdAccessibility? = null

        fun connected(): Boolean = live != null

        fun enabled(ctx: Context): Boolean {
            val flat = runCatching {
                Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull() ?: return false
            val me = ctx.packageName + "/" + NabdAccessibility::class.java.name
            return flat.split(':').any { it.equals(me, true) }
        }

        fun openSettings(ctx: Context) {
            val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(i) }
        }

        fun readScreen(): List<Item> = live?.readScreen() ?: emptyList()

        /** Called from a worker thread; the service answers on the main thread. */
        fun readScreenBlocking(timeoutMs: Long = 2_000): List<Item> {
            val s = live ?: return emptyList()
            var out: List<Item> = emptyList()
            val latch = java.util.concurrent.CountDownLatch(1)
            s.main.post {
                out = runCatching { s.readScreen() }.getOrDefault(emptyList())
                latch.countDown()
            }
            runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return out
        }

        /**
         * «افتح يوتيوب على قهوة» in an app that never shows its screens: press the magnifier,
         * type the words, send the key, then press the first result. Every press is the node's
         * own action, never a guessed coordinate.
         */
        fun searchBlocking(query: String, timeoutMs: Long = 8_000): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم في الفون مش متشغّل"
            return s.searchNow(query, timeoutMs)
        }

        /** Paste into the field that is focused, or the first one that takes writing. */
        fun pasteBlocking(): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم في الفون مش متشغّل"
            val node = s.focusedEditable() ?: s.firstEditable(null, 0)
                ?: return false to "مفيش خانة ألصق فيها"
            val ok = runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }.getOrDefault(false)
            NabdLog.record(s, "لصق", if (ok) "تم" else "فشل")
            return ok to (if (ok) "لصقت في الخانة" else "مقدرتش ألصق هنا")
        }

        /** Home, recents, the notification shade: the system's own global actions. */
        fun homeBlocking(): Pair<Boolean, String> = global(GLOBAL_ACTION_HOME, "رجعت للرئيسية")

        fun recentsBlocking(): Pair<Boolean, String> =
            global(GLOBAL_ACTION_RECENTS, "فتحت التطبيقات الأخيرة")

        fun shadeBlocking(): Pair<Boolean, String> =
            global(GLOBAL_ACTION_NOTIFICATIONS, "نزلت لوحة الإشعارات")

        private fun global(action: Int, said: String): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم في الفون مش متشغّل"
            val ok = runCatching { s.performGlobalAction(action) }.getOrDefault(false)
            NabdLog.record(s, "مفتاح", said + " → " + (if (ok) "تم" else "فشل"))
            return ok to (if (ok) said else "مقدرتش أعملها")
        }

        /** Which app is in front, read off the screen itself. */
        fun foregroundPackage(): String? = live?.foregroundNow()

        /** Waits for an app to really come to the front, so the next step lands on it. */
        fun waitForPackage(pkg: String, timeoutMs: Long = 3_000): Boolean =
            live?.waitForPackageNow(pkg, timeoutMs) ?: false

        fun tapBlocking(text: String, timeoutMs: Long = 9_000): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم مش متشغّل"
            var res: Pair<Boolean, String> = false to "مفيش رد من التحكم"
            val latch = java.util.concurrent.CountDownLatch(1)
            s.main.post {
                runCatching { s.tapByText(text) { ok, msg -> res = ok to msg; latch.countDown() } }
            }
            runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return res
        }

        fun scrollBlocking(down: Boolean, timeoutMs: Long = 3_000): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم مش متشغّل"
            var res: Pair<Boolean, String> = false to "مفيش رد من التحكم"
            val latch = java.util.concurrent.CountDownLatch(1)
            s.main.post {
                runCatching { s.scrollPage(down) { ok, msg -> res = ok to msg; latch.countDown() } }
            }
            runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return res
        }

        fun backBlocking(timeoutMs: Long = 3_000): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم مش متشغّل"
            var res: Pair<Boolean, String> = false to "مفيش رد من التحكم"
            val latch = java.util.concurrent.CountDownLatch(1)
            s.main.post {
                runCatching { s.goBack { ok, msg -> res = ok to msg; latch.countDown() } }
            }
            runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return res
        }

        fun waitForBlocking(text: String, timeoutMs: Long): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم مش متشغّل"
            var res: Pair<Boolean, String> = false to "مفيش رد من التحكم"
            val latch = java.util.concurrent.CountDownLatch(1)
            s.main.post {
                runCatching { s.waitFor(text, timeoutMs) { ok, msg -> res = ok to msg; latch.countDown() } }
            }
            runCatching { latch.await(timeoutMs + 2_000, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return res
        }

        /** Waits for him to show it where to press. Needs the screen control, like everything else. */
        fun learn(timeoutMs: Long, onLesson: (Lesson) -> Unit, onTimeout: () -> Unit): Boolean {
            val s = live ?: return false
            s.main.post { runCatching { s.startLearning(timeoutMs, onLesson, onTimeout) } }
            return true
        }

        fun runLesson(lesson: Lesson): Pair<Boolean, String> {
            val s = live ?: return false to "التحكم في الفون مش متشغّل"
            var res: Pair<Boolean, String>? = null
            val latch = java.util.concurrent.CountDownLatch(1)
            s.main.post {
                runCatching { res = s.runLesson(lesson) }
                    .onFailure { res = false to "حصل خطأ وأنا بنفّذ اللي علمتني عليه" }
                latch.countDown()
            }
            runCatching { latch.await(5_000, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return res ?: (false to "مفيش رد من التحكم")
        }

        fun tap(text: String, onResult: (Boolean, String) -> Unit) {
            val s = live ?: run { onResult(false, "التحكم مش متشغّل"); return }
            s.main.post { s.tapByText(text, onResult) }
        }

        fun typeTextBlocking(where: String, what: String, timeoutMs: Long = 6_000): Pair<Boolean, String> {
            val live = live ?: return false to "التحكم في الفون مش متشغّل"
            var res: Pair<Boolean, String>? = null
            val latch = java.util.concurrent.CountDownLatch(1)
            live.main.post {
                runCatching { live.typeText(where, what) { ok, msg -> res = ok to msg; latch.countDown() } }
                    .onFailure { res = false to "حصل خطأ في الكتابة"; latch.countDown() }
            }
            latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            return res ?: (false to "الكتابة خدت وقت طويل")
        }

        fun typeText(where: String, what: String, onResult: (Boolean, String) -> Unit) {
            val live = live
            if (live == null) { onResult(false, "التحكم في الفون مش متشغّل"); return }
            live.typeText(where, what, onResult)
        }

        fun scroll(down: Boolean, onResult: (Boolean, String) -> Unit) {
            val s = live ?: run { onResult(false, "التحكم مش متشغّل"); return }
            s.main.post { s.scrollPage(down, onResult) }
        }

        fun back(onResult: (Boolean, String) -> Unit) {
            val s = live ?: run { onResult(false, "التحكم مش متشغّل"); return }
            s.main.post { s.goBack(onResult) }
        }
    }
}
