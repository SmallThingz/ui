package smallthingz.ui.reverb

import android.graphics.Rect
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import smallthingz.ui.components.NativeAnchoredMenuPanel
import smallthingz.ui.components.NativeInputGate
import smallthingz.ui.components.acceptsNativeInput
import smallthingz.ui.util.closePreservingPrimaryFailure
import kotlin.math.roundToInt

/** One response can be claimed only after its requested dismissal. Cancellation is terminal. */
internal class ReverbBrowserChromeResponse {
    private var selected: String? = null
    private var retired = false
    private var dismissed = false
    fun choose(id: String): Boolean {
        if (retired || selected != null) return false
        selected = id
        return true
    }
    fun dismiss(deliberate: Boolean): Boolean {
        if (retired) return false
        if (!deliberate || selected == null) { cancel(); return false }
        dismissed = true
        return true
    }
    fun take(admitted: Boolean): String? {
        if (retired || !dismissed) return null
        val result = selected.takeIf { admitted }
        cancel()
        return result
    }
    fun cancel() { retired = true; selected = null }
    val answering get() = !retired && selected != null
}

/** Reveal the adjacent strip once after layout without requesting focus or
 * resetting the user's later scroll on popup reflow. */
internal fun revealInitialBottomNavigation(scroll: ScrollView, body: View, admitted: () -> Boolean) {
    scroll.doOnLayout {
        scroll.post {
            if (admitted()) scroll.scrollTo(0, (body.height - scroll.height).coerceAtLeast(0))
        }
    }
}

/**
 * Remember the ACTUAL previously laid-out range, not the next measured height.
 * A size callback and layout callback can both prepare the same reflow; only
 * its completed layout consumes the one-shot decision. No delayed reset.
 */
internal class ReverbBrowserChromeTrailingEdge {
    private var width = -1
    private var height = -1
    private var bodyHeight = -1
    private var prepared = false
    private var keep = false
    private var initial = true
    private var retired = false

    fun prepare(scrollY: Int, gestureActive: Boolean) {
        if (retired || prepared) return
        prepared = true
        keep = height >= 0 && !gestureActive &&
            scrollY == (bodyHeight - height).coerceAtLeast(0)
    }

    fun laidOut(width: Int, height: Int, bodyHeight: Int): Boolean {
        val changed = this.width != width || this.height != height || this.bodyHeight != bodyHeight
        val reveal = !retired && prepared && keep && changed
        this.width = width; this.height = height; this.bodyHeight = bodyHeight
        prepared = false; keep = false
        return reveal
    }

    fun takeInitial(): Boolean {
        val reveal = !retired && initial
        initial = false
        return reveal
    }

    // Cancel the prepared decision, not the next independently observed edge.
    fun input() { keep = false; initial = false }
    fun retire() { retired = true; input() }
}

/** Own the scroll decision at the real layout boundary, not a posted resize timer. */
internal open class ReverbBrowserChromeTrailingScroll(
    context: Context,
    private val scrollContent: View,
    private var trailing: Boolean,
    private val admitted: () -> Boolean,
) : ScrollView(context) {
    private var edge = ReverbBrowserChromeTrailingEdge()
    private var gesture = false

    fun positionTrailing(next: Boolean) {
        if (trailing == next) return
        edge.retire()
        edge = ReverbBrowserChromeTrailingEdge()
        trailing = next
    }
    fun revealInitially() {
        if (trailing) revealInitialBottomNavigation(this, scrollContent) { edge.takeInitial() && admitted() }
    }

    fun retireTrailingEdge() { edge.retire(); gesture = false }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // ScrollView can adjust its focus scroll in super.onSizeChanged.
        // Capture the previous range before that happens.
        if (trailing) edge.prepare(scrollY, gesture)
        super.onSizeChanged(w, h, oldw, oldh)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // Also covers width/content reflow without a viewport size change.
        if (trailing) edge.prepare(scrollY, gesture)
        super.onLayout(changed, l, t, r, b)
        if (trailing && edge.laidOut(width, height, scrollContent.height) && admitted()) {
            val target = (scrollContent.height - height).coerceAtLeast(0)
            if (scrollY != target) scrollTo(scrollX, target)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (trailing) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { gesture = true; edge.input() }
                MotionEvent.ACTION_MOVE -> edge.input()
            }
        }
        return try { super.dispatchTouchEvent(event) }
        finally {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL) gesture = false
        }
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (!focused) gesture = false
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (trailing && event.actionMasked == MotionEvent.ACTION_SCROLL) edge.input()
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (trailing && event.action == KeyEvent.ACTION_DOWN) edge.input()
        return super.dispatchKeyEvent(event)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (trailing && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ||
                action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ||
                action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id ||
                action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)) edge.input()
        return super.performAccessibilityAction(action, arguments)
    }
}

internal data class ReverbBrowserOverflowPlacement(val left: Int, val edge: Int,
    val width: Int, val maxHeight: Int, val above: Boolean) {
    fun top(height: Int) = if (above) edge - height else edge
}
/** Default follows the actual invoking toolbar edge; downward is an explicit browser policy. */
enum class ReverbBrowserOverflowPolicy { ADJACENT, DOWNWARD }

internal fun browserOverflowPlacement(frame: Rect, anchor: Rect, rtl: Boolean,
    margin: Int, maximumWidth: Int,
    policy: ReverbBrowserOverflowPolicy = ReverbBrowserOverflowPolicy.ADJACENT): ReverbBrowserOverflowPlacement? {
    if (frame.isEmpty || anchor.isEmpty) return null
    val l = frame.left + margin
    val r = frame.right - margin
    val t = frame.top + margin
    val b = frame.bottom - margin
    if (r <= l || b <= t) return null
    val width = minOf(maximumWidth, r - l)
    if (width <= 0) return null
    val above: Boolean
    val edge: Int
    if (policy == ReverbBrowserOverflowPolicy.DOWNWARD) {
        // Keep first actions at the top even with a bottom toolbar or a short window.
        // A top toolbar leaves room for the dropdown immediately below its button.
        val below = anchor.bottom + margin
        edge = if (anchor.centerY() < frame.centerY() && b - below >= (b - t) / 2)
            below.coerceAtLeast(t) else t
        above = false
    } else {
        above = anchor.centerY() >= frame.centerY()
        edge = anchor.top.coerceIn(t, b)
    }
    val height = if (above) edge - t else b - edge
    if (height <= 0) return null
    return ReverbBrowserOverflowPlacement(
        (if (rtl) anchor.left else anchor.right - width).coerceIn(l, r - width), edge, width, height, above)
}

/** A press has no toolbar edge. Center on the finger and leave space for it. */
internal fun browserPressPlacement(frame: Rect, x: Int, y: Int, margin: Int, maximumWidth: Int,
    gap: Int): ReverbBrowserOverflowPlacement? {
    val usable = Rect(frame).apply { inset(margin, margin) }
    if (usable.isEmpty || maximumWidth <= 0) return null
    val width = minOf(maximumWidth, usable.width())
    val above = y >= usable.centerY()
    val finger = y.coerceIn(usable.top, usable.bottom)
    val room = if (above) finger - usable.top else usable.bottom - finger
    val offset = minOf(gap, room / 4)
    if (room <= offset) return null
    return ReverbBrowserOverflowPlacement(
        (x - width / 2).coerceIn(usable.left, usable.right - width),
        if (above) finger - offset else finger + offset, width, room - offset, above)
}

/** The fixed strip stays beside the anchor without hiding the first scrolling row. */
internal class ReverbBrowserChromeMenuViewport(context: Context, private val scroll: ReverbBrowserChromeTrailingScroll,
    private val navigation: View?) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        addView(scroll, LayoutParams(-1, -2, if (navigation == null) 0f else 1f))
        navigation?.let { addView(it, LayoutParams(-1, -2)) }
    }
    fun position(bottom: Boolean) {
        val strip = navigation ?: return
        val last = if (bottom) strip else scroll
        if (getChildAt(childCount - 1) !== last) bringChildToFront(last)
        scroll.positionTrailing(bottom)
    }
}

/** Shared anchored browser menu. No application View or layout recipe is accepted. */
class ReverbBrowserChromePopup(
    private val anchor: View,
    private val theme: ReverbTheme,
    private val kind: ReverbBrowserChromeMenuKind,
    content: ReverbBrowserChromeMenuContent,
    canUse: () -> Boolean,
    onAction: (String) -> Unit,
    onRetired: () -> Unit,
) : AutoCloseable {
    private var admission: (() -> Boolean)? = canUse
    private var callback: ((String) -> Unit)? = onAction
    private var retiredCallback: (() -> Unit)? = onRetired
    private val response = ReverbBrowserChromeResponse()
    private var closed = false
    private var shown = false
    private var intentionalDismiss = false
    private var waitingForFocus = false
    private var observed: ViewTreeObserver? = null
    private val anchorBounds = Rect()
    private val visibleFrame = Rect()
    private var direction = anchor.layoutDirection
    private val wasFocused = anchor.hasFocus()
    private val actions = (content.navigation.map { it.id to it.enabled } + content.rows.mapNotNull { row ->
        row.id?.let { it to row.enabled }
    }).also { require(it.map { action -> action.first }.distinct().size == it.size) { "Menu action IDs must be unique" } }.toMap()
    private var overflowAbove = false
    private val body = ReverbBrowserChromeMenuBody(anchor.context, theme,
        content.copy(navigationAtBottom = false), ::choose)
    private val scroll: ReverbBrowserChromeTrailingScroll = ReverbBrowserChromeTrailingScroll(anchor.context, body, false,
        { !closed && !response.answering && window.isShowing &&
            panel.isAttachedToWindow && body.isAttachedToWindow && ownerAdmitted() }).apply {
        addView(body, FrameLayout.LayoutParams(-1, -2))
    }
    private val viewport: ReverbBrowserChromeMenuViewport = ReverbBrowserChromeMenuViewport(anchor.context, scroll,
        if (kind == ReverbBrowserChromeMenuKind.NAVIGATION) body.detachNavigationStrip() else null)
    private val input: FrameLayout = object : FrameLayout(anchor.context), NativeInputGate {
        private var blockedGesture = true
        private var dismissKey: Int? = null
        override val acceptsNativeInput get() = ownsInput()
        override fun onWindowFocusChanged(focused: Boolean) {
            super.onWindowFocusChanged(focused)
            blockedGesture = true; dismissKey = null; cancelBrowserPanelInput()
            if (!focused && !intentionalDismiss && response.answering) close()
        }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN && ownsInput()) blockedGesture = false
            val obscured = event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
            if (obscured || !ownsInput()) {
                blockedGesture = true
                cancelBrowserPanelInput()
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            }
            return blockedGesture || super.dispatchTouchEvent(event)
        }
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (!ownsInput()) { dismissKey = null; cancelBrowserPanelInput(); return true }
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE || event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)
                    dismissKey = event.keyCode.takeIf { event.hasNoModifiers() }
                if (event.action == KeyEvent.ACTION_UP) {
                    val dismiss = dismissKey == event.keyCode && !event.isCanceled && event.hasNoModifiers()
                    dismissKey = null
                    if (dismiss) close()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }.apply {
        addView(viewport, FrameLayout.LayoutParams(-1, -2))
        ViewCompat.setAccessibilityPaneTitle(this, content.title)
    }
    internal val panel: NativeAnchoredMenuPanel = ReverbDesign.appearance.modals.anchoredPanel.createPanel(input, theme.density, theme.palette)
    internal val window: PopupWindow = PopupWindow(panel, -2, -2, true).apply {
        panel.applyWindowStyle(this)
        isOutsideTouchable = true
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
    }
    private val detach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) = close()
    }
    private val focus = ViewTreeObserver.OnWindowFocusChangeListener { if (it && waitingForFocus) complete() }
    private val layout = ViewTreeObserver.OnGlobalLayoutListener {
        if (!closed) {
            if (!anchorVisible() || !anchor.acceptsNativeInput() || !anchor.isEnabled) close()
            else if (window.isShowing && (anchorBounds != bounds() || visibleFrame != frame() || direction != anchor.layoutDirection))
                if (!position()) close()
        }
    }
    init {
        window.setOnDismissListener {
            if (closed) return@setOnDismissListener
            closePreservingPrimaryFailure(null) { input.cancelBrowserPanelInput() }?.let(::closeAfterFailure)
            if (response.dismiss(intentionalDismiss)) {
                waitingForFocus = true
                complete()
            } else finish()
        }
    }
    private fun anchorVisible() = anchor.isAttachedToWindow && anchor.isShown && anchor.windowVisibility == View.VISIBLE &&
        anchor.width > 0 && anchor.height > 0
    private fun ownsInput() = !closed && !response.answering && window.isShowing && panel.isAttachedToWindow &&
        panel.isShown && panel.hasWindowFocus() && anchorVisible() && anchor.isEnabled && anchor.acceptsNativeInput()
    private fun ownerAdmitted(): Boolean = try {
        admission?.invoke() == true && !closed && anchorVisible() && anchor.isEnabled && anchor.acceptsNativeInput()
    } catch (failure: Throwable) { closeAfterFailure(failure) }
    private var press: android.graphics.Point? = null
    private var overflowPolicy = ReverbBrowserOverflowPolicy.ADJACENT

    fun showAtPress(screenX: Int, screenY: Int): Boolean {
        if (closed || shown || kind != ReverbBrowserChromeMenuKind.NAVIGATION) return false
        press = android.graphics.Point(screenX, screenY)
        return show()
    }

    fun show(policy: ReverbBrowserOverflowPolicy = ReverbBrowserOverflowPolicy.ADJACENT): Boolean {
        if (closed || shown) return false
        if (policy == ReverbBrowserOverflowPolicy.DOWNWARD && kind != ReverbBrowserChromeMenuKind.NAVIGATION) return false
        overflowPolicy = policy
        shown = true
        if (!anchorVisible() || !anchor.hasWindowFocus() || !ownerAdmitted()) { close(); return false }
        anchor.addOnAttachStateChangeListener(detach)
        observed = anchor.viewTreeObserver.also { it.addOnWindowFocusChangeListener(focus); it.addOnGlobalLayoutListener(layout) }
        return try {
            if (!position()) { close(); false } else {
                panel.expanded(true)
                true
            }
        } catch (failure: WindowManager.BadTokenException) {
            val cleanup = closePreservingPrimaryFailure(null, ::close)
            if (cleanup != null) {
                if (cleanup !== failure) failure.addSuppressed(cleanup)
                throw failure
            }
            false
        } catch (failure: Throwable) { closeAfterFailure(failure) }
    }
    private fun choose(id: String) {
        if (actions[id] != true || !ownsInput()) return
        if (!ownerAdmitted()) { close(); return }
        if (!ownsInput() || !response.choose(id)) return
        input.cancelBrowserPanelInput()
        panel.expanded(false) {
            if (closed) return@expanded
            // Focus lost during collapse cannot authorize a later dismissal response.
            if (!panel.hasWindowFocus() || !ownerAdmitted()) { close(); return@expanded }
            intentionalDismiss = true
            window.dismiss()
        }
    }
    private fun complete() {
        if (closed || !waitingForFocus || window.isShowing) return
        if (!anchorVisible() || !ownerAdmitted()) { close(); return }
        if (!anchor.hasWindowFocus()) return
        if (wasFocused) {
            try { anchor.requestFocus() } catch (failure: Throwable) { closeAfterFailure(failure) }
            if (!ownerAdmitted()) { close(); return }
            if (!anchor.hasWindowFocus()) return
        }
        val action = response.take(true)
        val deliver = callback
        // Retire all input before dispatch; the callback may synchronously open another menu.
        completeReverbBrowserChromeAction(
            retire = { finish(notify = false) },
            deliver = { if (action != null) deliver?.invoke(action) },
            notifyRetired = ::notifyRetired,
        )
    }
    private fun bounds() = Rect().also {
        val location = IntArray(2); anchor.getLocationOnScreen(location)
        it.set(location[0], location[1], location[0] + anchor.width, location[1] + anchor.height)
    }
    private fun frame() = Rect().also(anchor::getWindowVisibleDisplayFrame)
    private fun position(): Boolean {
        val frame = frame()
        if (frame.isEmpty) return false
        if (kind == ReverbBrowserChromeMenuKind.NAVIGATION) return positionOverflow(frame)
        val maximum = when (kind) {
            ReverbBrowserChromeMenuKind.NAVIGATION -> error("Overflow has explicit placement")
            ReverbBrowserChromeMenuKind.SITE -> 312
            else -> 344
        }
        val width = minOf((frame.width() - dp(16)).coerceAtLeast(1), dp(maximum))
        val height = window.getMaxAvailableHeight(anchor, dp(4)).coerceAtLeast(1)
        panel.layoutDirection = anchor.layoutDirection
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
        anchorBounds.set(bounds()); visibleFrame.set(frame); direction = anchor.layoutDirection
        val start = kind == ReverbBrowserChromeMenuKind.SITE
        val alignRight = (direction == View.LAYOUT_DIRECTION_RTL) == start
        val x = if (alignRight) -dp(8) else dp(8)
        if (window.isShowing) window.update(anchor, x, dp(4), width, panel.measuredHeight)
        else {
            window.width = width; window.height = panel.measuredHeight
            window.showAsDropDown(anchor, x, dp(4), if (start) Gravity.START else Gravity.END)
        }
        updatePivot()
        panel.doOnLayout { if (!closed && window.isShowing) updatePivot() }
        panel.post { if (!closed && window.isShowing) updatePivot() }
        return true
    }
    private fun positionOverflow(frame: Rect): Boolean {
        anchorBounds.set(bounds()); visibleFrame.set(frame); direction = anchor.layoutDirection
        val point = press
        val placement = if (point == null) browserOverflowPlacement(frame, anchorBounds,
            direction == View.LAYOUT_DIRECTION_RTL, dp(8), dp(280), overflowPolicy)
        else browserPressPlacement(frame, point.x, point.y, dp(8), dp(280), dp(18))
        if (placement == null) return false
        overflowAbove = placement.above
        viewport.position(placement.above)
        panel.layoutDirection = direction
        panel.measure(View.MeasureSpec.makeMeasureSpec(placement.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(placement.maxHeight, View.MeasureSpec.AT_MOST))
        val height = panel.measuredHeight
        if (height <= 0 || height > placement.maxHeight) return false
        // Popup coordinates use window origin; bounds and visible frame use screen origin.
        val inWindow = IntArray(2); anchor.getLocationInWindow(inWindow)
        val x = placement.left - anchorBounds.left + inWindow[0]
        val y = placement.top(height) - anchorBounds.top + inWindow[1]
        if (window.isShowing) window.update(x, y, placement.width, height)
        else {
            window.width = placement.width; window.height = height
            window.showAtLocation(anchor.rootView, Gravity.TOP or Gravity.LEFT, x, y)
        }
        updatePivot()
        panel.doOnLayout { if (!closed && window.isShowing) updatePivot() }
        panel.post { if (!closed && window.isShowing) updatePivot() }
        return true
    }
    private fun updatePivot() {
        val location = IntArray(2); panel.getLocationOnScreen(location)
        val width = panel.width.takeIf { it > 0 } ?: panel.measuredWidth
        val start = maxOf(anchorBounds.left, location[0]); val end = minOf(anchorBounds.right, location[0] + width)
        val x = if (width > 0) (((start + end) / 2f - location[0]) / width).coerceIn(0f, 1f) else .5f
        val pivot = press?.takeIf { width > 0 }?.let { ((it.x - location[0]).toFloat() / width).coerceIn(0f, 1f) } ?: x
        panel.setAnimationPivot(pivot, browserChromePopupPivotY(if (kind == ReverbBrowserChromeMenuKind.NAVIGATION) overflowAbove else window.isAboveAnchor))
    }
    override fun close() {
        // Retry the platform dismissal if an earlier attempt failed after logical retirement.
        if (closed) window.dismiss() else finish()
    }
    private fun finish(notify: Boolean = true) {
        if (closed) return
        closed = true; waitingForFocus = false
        scroll.retireTrailingEdge()
        response.cancel()
        admission = null; callback = null
        val observer = observed
        observed = null
        var failure = closePreservingPrimaryFailure(null) { input.cancelBrowserPanelInput() }
        failure = closePreservingPrimaryFailure(failure, body::close)
        failure = closePreservingPrimaryFailure(failure) { anchor.removeOnAttachStateChangeListener(detach) }
        failure = closePreservingPrimaryFailure(failure) { observer?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(focus) }
        failure = closePreservingPrimaryFailure(failure) { observer?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(layout) }
        failure = closePreservingPrimaryFailure(failure) { window.setOnDismissListener(null) }
        failure = closePreservingPrimaryFailure(failure, window::dismiss)
        if (notify) failure = closePreservingPrimaryFailure(failure, ::notifyRetired)
        failure?.let { throw it }
    }
    private fun closeAfterFailure(failure: Throwable): Nothing =
        throw checkNotNull(closePreservingPrimaryFailure(failure, ::close))
    private fun notifyRetired() { val notify = retiredCallback; retiredCallback = null; notify?.invoke() }
    private fun dp(value: Int) = (value * theme.density.density).roundToInt()
}

internal fun browserChromePopupPivotY(aboveAnchor: Boolean) = if (aboveAnchor) 1f else 0f

/** Retirement always completes; a later callback failure must never replace the action's failure. */
internal fun completeReverbBrowserChromeAction(retire: () -> Unit, deliver: () -> Unit, notifyRetired: () -> Unit) {
    var failure = closePreservingPrimaryFailure(null, retire)
    if (failure == null) failure = closePreservingPrimaryFailure(null, deliver)
    closePreservingPrimaryFailure(failure, notifyRetired)?.let { throw it }
}
