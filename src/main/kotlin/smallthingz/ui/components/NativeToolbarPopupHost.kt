package smallthingz.ui.components

import android.graphics.Rect
import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.PopupWindow
import smallthingz.ui.unit.Density

/**
 * Opt-in owner for arbitrary toolbar popup content. Reuses the native anchored surface and
 * underlying Android PopupWindow: no new menu row, screen, pointer recognizer or timer loop.
 * The caller owns the content and commands, and revalidates its exact route in [canUse].
 * All methods/callbacks are main-thread. One host is one popup lifetime.
 *
 * [onPlacement] lets a caller put an existing fixed action strip next to the trigger (above:
 * strip at bottom, below: strip at top) before measuring scroll content. The caller must make
 * the body respect AT_MOST height and reserve the fixed strip plus an accessible row in
 * [minimumPanelHeightPx]. Call [refreshPlacement] after an intentional content size change.
 */
class NativeToolbarPopupHost(
    private val anchor: View,
    content: View,
    density: Density,
    palette: NativeColorScheme,
    recipe: NativeAnchoredMenuRecipe,
    private val preferredSide: () -> NativeToolbarPopupSide,
    private val desiredWidthPx: () -> Int,
    private val minimumPanelHeightPx: () -> Int,
    private val gapPx: Int = 0,
    private val marginPx: Int = 0,
    private val canUse: () -> Boolean,
    private val onPlacement: (NativeToolbarPopupSide) -> Unit = {},
    /** Optional exact press ticket point; null return retires this popup, never reanchors. */
    private val placementPoint: (() -> NativeToolbarPopupPoint?)? = null,
    private val onRetired: () -> Unit,
) : AutoCloseable {
    private enum class State { NEW, OPEN, ACCEPTED, RETIRED }
    private var state = State.NEW
    private val gate = ToolbarPopupInputGate(anchor.context) {
        state == State.OPEN && validAnchor() && canUse()
    }.apply { addView(content, FrameLayout.LayoutParams(-1, -2)) }
    private val panel = recipe.createPanel(gate, density, palette)
    private val window = PopupWindow(panel, 1, 1, true).apply {
        isOutsideTouchable = true
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        panel.applyWindowStyle(this)
        setOnDismissListener(::dismissed)
    }
    private val frameRect = Rect()
    private val visiblyAttached = Rect()
    private val location = IntArray(2)
    private val rootLocation = IntArray(2)
    private data class Inputs(
        val anchor: NativeToolbarPopupBounds,
        val geometryAnchor: NativeToolbarPopupBounds,
        val frame: NativeToolbarPopupBounds,
        val desiredWidth: Int,
        val minimumHeight: Int,
        val side: NativeToolbarPopupSide,
        val rtl: Boolean,
    )
    private var lastInputs: Inputs? = null
    private var lastPosition: NativeToolbarPopupPosition? = null
    private var lastSide: NativeToolbarPopupSide? = null
    private var observer: ViewTreeObserver? = null
    private var panelObserver: ViewTreeObserver? = null
    private var panelHadFocus = false
    private var pending: (() -> Unit)? = null
    private var updating = false

    val isShowing: Boolean get() = state == State.OPEN && window.isShowing

    private val layout = ViewTreeObserver.OnGlobalLayoutListener { reposition(false) }
    private val scroll = ViewTreeObserver.OnScrollChangedListener { reposition(false) }
    private val ownerFocus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (focused && state == State.ACCEPTED) scheduleDelivery()
    }
    private val popupFocus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (focused) panelHadFocus = true
        else if (panelHadFocus && state == State.OPEN) { gate.cancelHeldInput(); close() }
    }
    private val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) = close()
    }
    private val panelAttachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            panelObserver = view.viewTreeObserver.also { it.addOnWindowFocusChangeListener(popupFocus) }
        }
        override fun onViewDetachedFromWindow(view: View) {
            removePanelObserver()
            if (state == State.OPEN) close()
        }
    }
    private val deliver = Runnable { deliverAccepted() }
    private val abandon = Runnable { if (state == State.ACCEPTED) close() }

    init {
        require(gapPx >= 0 && marginPx >= 0)
    }

    /** True only if this exact lifetime was admitted by PopupWindow. Attachment is asynchronous. */
    fun show(): Boolean {
        mainThread()
        if (state != State.NEW) return false
        try {
            if (!validAnchor() || !anchor.hasWindowFocus() || !canUse()) {
                retire(null)
                return false
            }
            state = State.OPEN
            anchor.addOnAttachStateChangeListener(attachment)
            observer = anchor.viewTreeObserver.also {
                it.addOnGlobalLayoutListener(layout)
                it.addOnScrollChangedListener(scroll)
                it.addOnWindowFocusChangeListener(ownerFocus)
            }
            panel.addOnAttachStateChangeListener(panelAttachment)
            panel.expanded(true)
            updatePlacement(true)
        } catch (failure: Throwable) {
            try { close() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            if (failure is WindowManager.BadTokenException) return false
            throw failure
        }
        return isShowing
    }

    /** Call only after an owner-driven content size change. Layout/scroll changes are observed. */
    fun refreshPlacement() {
        mainThread()
        reposition(true)
    }

    private fun reposition(force: Boolean) {
        try { updatePlacement(force) }
        catch (failure: Throwable) {
            try { close() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            if (failure !is WindowManager.BadTokenException) throw failure
        }
    }

    private fun validAnchor() = anchor.isAttachedToWindow && anchor.isShown && anchor.isLaidOut &&
        anchor.isEnabled && anchor.windowVisibility == View.VISIBLE && anchor.acceptsNativeInput() &&
        anchor.width > 0 && anchor.height > 0 && anchor.getGlobalVisibleRect(visiblyAttached)

    private fun inputs(): Inputs? {
        if (!validAnchor() || !canUse()) return null
        anchor.getLocationOnScreen(location)
        anchor.getWindowVisibleDisplayFrame(frameRect)
        if (frameRect.isEmpty) return null
        val owner = NativeToolbarPopupBounds(location[0], location[1], location[0] + anchor.width,
            location[1] + anchor.height)
        val frame = NativeToolbarPopupBounds(frameRect.left, frameRect.top, frameRect.right, frameRect.bottom)
        val geometryAnchor = if (placementPoint == null) owner else {
            val point = placementPoint.invoke() ?: return null
            if (point.x !in owner.left until owner.right || point.y !in owner.top until owner.bottom ||
                point.x !in frame.left until frame.right || point.y !in frame.top until frame.bottom) return null
            // getGlobalVisibleRect is relative to the actual root View; translate to screen
            // once to reject a point clipped by the owner's parent even if its full bounds fit.
            anchor.rootView.getLocationOnScreen(rootLocation)
            if (point.x.toLong() !in (rootLocation[0].toLong() + visiblyAttached.left) until
                (rootLocation[0].toLong() + visiblyAttached.right) ||
                point.y.toLong() !in (rootLocation[1].toLong() + visiblyAttached.top) until
                (rootLocation[1].toLong() + visiblyAttached.bottom)) return null
            val captured = NativeToolbarPopupBounds(point.x, point.y, point.x + 1, point.y + 1)
            // A still-live press must not migrate to a different physical owner location or point.
            val previous = lastInputs
            if (previous != null && (previous.anchor != owner || previous.geometryAnchor != captured)) return null
            captured
        }
        return Inputs(owner, geometryAnchor, frame, desiredWidthPx(), minimumPanelHeightPx(),
            preferredSide(), anchor.layoutDirection == View.LAYOUT_DIRECTION_RTL)
    }

    private fun updatePlacement(force: Boolean) {
        if (state != State.OPEN || updating) return
        updating = true
        try {
            val next = inputs() ?: run { close(); return }
            if (!force && next == lastInputs) return
            val plan = NativeToolbarPopupPlacement.plan(next.geometryAnchor, next.frame, next.desiredWidth,
                next.side, next.minimumHeight, gapPx, marginPx, next.rtl,
                if (placementPoint == null) NativeToolbarPopupHorizontalAlignment.TRAILING
                else NativeToolbarPopupHorizontalAlignment.ADJACENT_POINT) ?: run { close(); return }
            if (lastSide != plan.side) {
                lastSide = plan.side
                onPlacement(plan.side)
                if (state != State.OPEN || !validAnchor() || !canUse()) { close(); return }
            }
            panel.measure(exact(plan.width), atMost(plan.maxHeight))
            if (panel.measuredWidth != plan.width || panel.measuredHeight !in 1..plan.maxHeight) {
                close(); return
            }
            val position = plan.place(panel.measuredHeight)
            // The Android dropdown API offsets from the trigger's physical lower-left when
            // passed absolute LEFT. No logical START mirroring or mixed screen/window origins.
            val dx = position.bounds.left - next.anchor.left
            val dy = position.bounds.top - next.anchor.bottom
            val changed = lastInputs != next || lastPosition != position
            lastInputs = next
            lastPosition = position
            panel.setAnimationPivot(position.pivotX, position.pivotY)
            if (!window.isShowing) {
                window.width = position.bounds.width
                window.height = position.bounds.height
                window.showAsDropDown(anchor, dx, dy, Gravity.LEFT)
            } else if (changed) {
                window.update(anchor, dx, dy, position.bounds.width, position.bounds.height)
            }
        } finally { updating = false }
    }

    /**
     * Admit a single real action. Remove the popup immediately, then wait for the *actual*
     * original owner window to regain focus before rechecking and delivering its command.
     * A replacement route, detach or explicit close retires the pending action instead.
     */
    fun acceptAction(action: () -> Unit): Boolean {
        mainThread()
        if (!isShowing || !gate.acceptsNativeInput) return false
        if (placementPoint != null && inputs() == null) { close(); return false }
        state = State.ACCEPTED
        pending = action
        try {
            gate.cancelHeldInput()
            // One bounded fallback for the rare owner that never regains focus, never polling.
            anchor.postDelayed(abandon, 1500)
            window.dismiss()
            scheduleDelivery()
        } catch (failure: Throwable) {
            try { close() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
        return true
    }

    private fun dismissed() {
        when (state) {
            State.OPEN -> retire(null)
            State.ACCEPTED -> scheduleDelivery()
            else -> Unit
        }
    }

    private fun scheduleDelivery() {
        if (state != State.ACCEPTED || window.isShowing) return
        // Never dispatch inside PopupWindow's retirement callback or an old input stack.
        anchor.removeCallbacks(deliver)
        anchor.post(deliver)
    }

    private fun deliverAccepted() {
        if (state != State.ACCEPTED || window.isShowing) return
        if (!validAnchor() || !canUse() || (placementPoint != null && inputs() == null)) { close(); return }
        if (!anchor.hasWindowFocus()) return // ownerFocus or bounded abandon owns the next event
        retire(pending)
    }

    private fun removePanelObserver() {
        panelObserver?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(popupFocus)
        panelObserver = null
    }

    private fun retire(action: (() -> Unit)?) {
        if (state == State.RETIRED) return
        state = State.RETIRED
        pending = null
        var failure: Throwable? = null
        try { gate.cancelHeldInput() } catch (error: Throwable) { failure = error }
        anchor.removeCallbacks(deliver)
        anchor.removeCallbacks(abandon)
        anchor.removeOnAttachStateChangeListener(attachment)
        observer?.takeIf { it.isAlive }?.let {
            it.removeOnGlobalLayoutListener(layout)
            it.removeOnScrollChangedListener(scroll)
            it.removeOnWindowFocusChangeListener(ownerFocus)
        }
        observer = null
        panel.removeOnAttachStateChangeListener(panelAttachment)
        removePanelObserver()
        window.setOnDismissListener(null)
        try {
            if (window.isShowing) window.dismiss()
            // State/callbacks already retired; action may synchronously open a new host.
            if (failure != null) throw failure
            action?.invoke()
        } finally { onRetired() }
    }

    override fun close() {
        mainThread()
        retire(null)
    }

    private fun mainThread() = check(Looper.myLooper() == Looper.getMainLooper())
}

/** Retire physical gesture ownership before dismiss/rebind; shared child controls also see this gate. */
private class ToolbarPopupInputGate(context: Context, private val admitted: () -> Boolean) :
    FrameLayout(context), NativeInputGate {
    private var pointerDown = false
    private var downTime = 0L
    override val acceptsNativeInput: Boolean get() = isAttachedToWindow && isShown &&
        windowVisibility == View.VISIBLE && hasWindowFocus() && admitted()

    init {
        // Native focus and accessibility children remain the caller's exact views.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val obscured = event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or
            MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
        if (action == MotionEvent.ACTION_DOWN) cancelHeldInput()
        if (!acceptsNativeInput || obscured) {
            cancelHeldInput()
            return true // never pass a retired/obscured stream into an underlying control
        }
        if (action == MotionEvent.ACTION_OUTSIDE) return super.dispatchTouchEvent(event)
        if (action == MotionEvent.ACTION_DOWN) {
            pointerDown = true
            downTime = event.downTime
        } else if (!pointerDown) return true // no adoption after a blocked DOWN
        // A command accepted during UP must not reenter that terminal event with another CANCEL.
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) pointerDown = false
        return super.dispatchTouchEvent(event)
    }

    fun cancelHeldInput() {
        keyDispatcherState?.reset()
        if (!pointerDown) return
        pointerDown = false
        val now = SystemClock.uptimeMillis()
        val cancellation = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try { super.dispatchTouchEvent(cancellation) } finally { cancellation.recycle() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (acceptsNativeInput) super.dispatchKeyEvent(event) else true

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) cancelHeldInput()
    }
}
