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
        showCursor()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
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
            if (score > 0) hits.add((score + if (node.isClickable) 5 else 0) to node)
        }
        for (i in 0 until node.childCount) {
            collect(runCatching { node.getChild(i) }.getOrNull(), want, hits, depth + 1)
        }
    }

    // ---- acting ------------------------------------------------------------

    /** Move the cursor to the spot, then tap it. One step, on its own. */
    fun tapByText(text: String, onResult: (Boolean, String) -> Unit) {
        val node = findNode(text)
        if (node == null) {
            onResult(false, "مش لاقي حاجة اسمها $text على الشاشة")
            return
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        tapPoint(r.centerX().toFloat(), r.centerY().toFloat()) { ok ->
            if (ok) onResult(true, "دوست على " + (node.text?.toString() ?: node.contentDescription?.toString() ?: text))
            else {
                val clicked = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                onResult(clicked, if (clicked) "دوست على $text" else "مقدرتش أدوس على $text")
            }
        }
    }

    /** One tap at an exact point, after the cursor has visibly arrived there. */
    fun tapPoint(x: Float, y: Float, onDone: (Boolean) -> Unit) {
        moveCursor(x, y) {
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
    }

    /** One page at a time, on whatever scrolls. */
    fun scrollPage(down: Boolean, onResult: (Boolean, String) -> Unit) {
        val root = runCatching { rootInActiveWindow }.getOrNull()
        val target = firstScrollable(root, 0)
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

    private fun showCursor() {
        if (cursor != null) return
        val wm = getSystemService(WindowManager::class.java) ?: return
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
        runCatching { wm.addView(view, lp) }
        cursor = view
        cursorParams = lp
    }

    private fun hideCursor() {
        val view = cursor ?: return
        runCatching { getSystemService(WindowManager::class.java)?.removeView(view) }
        cursor = null
    }

    private fun moveCursor(x: Float, y: Float, then: () -> Unit) {
        val view = cursor
        if (view == null) {
            then()
            return
        }
        view.moveTo(x, y, then)
    }

    /** A small gold ring that glides to the point and pulses once, then hands over to the tap. */
    class CursorView(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.parseColor("#E5C27A")
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#33F3DCA4")
        }
        private var x = -100f
        private var y = -100f
        private var radius = 0f

        fun moveTo(tx: Float, ty: Float, then: () -> Unit) {
            if (x < 0f) {
                x = tx
                y = ty
            }
            val fromX = x
            val fromY = y
            val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    x = fromX + (tx - fromX) * t
                    y = fromY + (ty - fromY) * t
                    invalidate()
                }
            }
            radius = 0f
            postInvalidateOnAnimation()
            anim.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    // one visible pulse on the target, then the tap
                    val pulse = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 160
                        addUpdateListener {
                            val t = it.animatedValue as Float
                            radius = 18f * (1f - t) + 6f
                            invalidate()
                        }
                    }
                    pulse.addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            then()
                            radius = 0f
                            postInvalidateOnAnimation()
                        }
                    })
                    pulse.start()
                }
            })
            anim.start()
        }

        override fun onDraw(canvas: Canvas) {
            if (x < 0f) return
            if (radius > 0f) canvas.drawCircle(x, y, radius, fill)
            canvas.drawCircle(x, y, 14f, paint)
            canvas.drawCircle(x, y, 3f, paint)
        }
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

        fun tapBlocking(text: String, timeoutMs: Long = 4_000): Pair<Boolean, String> {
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

        fun tap(text: String, onResult: (Boolean, String) -> Unit) {
            val s = live ?: run { onResult(false, "التحكم مش متشغّل"); return }
            s.main.post { s.tapByText(text, onResult) }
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
