package smallthingz.ui.components

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup

/** A retained opaque height panel: actual content measures/clip, no alpha changes.
 * [topGapPx] is an existing caller-measured physical inset (0 by default).
 * [onHidden] runs only for a completed visible-to-GONE lifetime; a mid-flight
 * reversal keeps the exact child. A caller may use it to retire lazy content.
 * close() retires input/frames; the caller owns removing this view.
 */
class NativeRetainedHeightPanel(
    private val content: View,
    private val topGapPx: Int = 0,
    private val onHidden: () -> Unit = {},
) : ViewGroup(content.context), AutoCloseable {
    var expanded = false
        private set
    val acceptsActions get() = expanded && inputEnabled && !visibilityMotion && isShown && !closed
    private val motion = NativeRetainedHeightMotion(false).apply { measure(0, false) }
    private val choreographer = Choreographer.getInstance()
    private val durationScale = NativeViewAnimatorScale(context)
    private var bottomAligned = false
    private var framePosted = false
    private var frameGeometryChanged = false
    private var fullHeight: Int? = null
    private var animateRequested = false
    private var visibilityMotion = false
    private var needsExpansionMeasure = false
    private var inputEnabled = false
    private var closed = false
    private var measuringChildren = false
    private var nestedMotionInMeasure = false
    private var nestedTerminalPending = false
    private val frameCallback = Choreographer.FrameCallback { time ->
        framePosted = false
        if (!closed) {
            val before = motion.height
            if (mayAnimate()) motion.frame(time, durationScale.read()) else motion.settle()
            if (motion.height != before) {
                frameGeometryChanged = true
                requestLayout()
            }
            publish()
            schedule()
        }
    }

    init {
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        content.visibility = VISIBLE
        addView(content)
    }

    /** Opt-in bottom clipping for a retained section anchored at its lower edge. */
    fun setBottomAligned(value: Boolean) {
        if (bottomAligned == value) return
        bottomAligned = value
        requestLayout()
    }

    fun show(value: Boolean, animate: Boolean) {
        if (closed) return
        animateRequested = animate
        if (expanded != value) {
            expanded = value
            needsExpansionMeasure = value
            visibilityMotion = true
            allowInput(false)
            if (value) visibility = VISIBLE
            motion.measure(fullHeight ?: 0, value)
            if (animateRequested && motion.running) durationScale.target(motion.targetHeight.toFloat())
        } else if (!motion.running) {
            return
        }
        if (!mayAnimate()) settleMotion()
        publish()
        requestLayout()
        schedule()
    }

    private fun mayAnimate(): Boolean = animateRequested && isAttachedToWindow && isShown &&
        windowVisibility == VISIBLE && ValueAnimator.areAnimatorsEnabled()

    private fun schedule() {
        if (closed || framePosted || !motion.running) return
        if (!mayAnimate()) {
            settleMotion()
            publish()
            return
        }
        framePosted = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrame() {
        if (framePosted) {
            framePosted = false
            choreographer.removeFrameCallback(frameCallback)
        }
    }

    private fun settleMotion(request: Boolean = true) {
        stopFrame()
        val before = motion.height
        motion.settle()
        if (motion.height != before) {
            frameGeometryChanged = true
            if (request) requestLayout()
        }
    }

    private fun publish() {
        if (closed) return
        val wasPresent = visibility != GONE
        // Opening a previously unmeasured retained child must wait for the actual
        // first measure rather than admit its hidden controls at zero height.
        if (!motion.running && !needsExpansionMeasure) visibilityMotion = false
        allowInput(expanded && !visibilityMotion)
        val present = motion.present
        if (wasPresent && !present) markTerminalAncestor()
        if (present != wasPresent) visibility = if (present) VISIBLE else GONE
        if (wasPresent && !present) onHidden()
    }

    private fun allowInput(allowed: Boolean) {
        if (allowed == inputEnabled) return
        inputEnabled = allowed
        importantForAccessibility = if (allowed) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = if (allowed) FOCUS_AFTER_DESCENDANTS else FOCUS_BLOCK_DESCENDANTS
        if (!allowed) {
            val now = SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            cancelPendingInputEvents()
            findFocus()?.clearFocus()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = inputEnabled && super.dispatchTouchEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        inputEnabled && super.dispatchGenericMotionEvent(event)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        nestedMotionInMeasure = nestedTerminalPending
        nestedTerminalPending = false
        measuringChildren = true
        try {
            content.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        } finally {
            measuringChildren = false
        }
        // Animate only actual available layout geometry. The retained child is
        // still fully measured and clipped by this owner.
        val full = resolveSize(topGapPx + content.measuredHeight, heightMeasureSpec)
        val wasMoving = motion.running
        val previousTarget = motion.targetHeight
        fullHeight = full
        needsExpansionMeasure = false
        motion.measure(full, expanded)
        if (animateRequested && motion.running && motion.targetHeight != previousTarget) {
            durationScale.target(motion.targetHeight.toFloat())
        }
        if (!mayAnimate() || (nestedMotionInMeasure && !wasMoving && !visibilityMotion)) {
            // A settled ancestor follows its child's already animated size. An
            // ancestor in its own visibility/reflow move instead retargets from
            // its own presented position/velocity, never jumps or restarts.
            settleMotion(request = false)
        }
        setMeasuredDimension(width, resolveSize(motion.height, heightMeasureSpec))
        if (motion.running || wasMoving || nestedMotionInMeasure || frameGeometryChanged) {
            notifyMeasuringAncestor()
        }
        frameGeometryChanged = false
        publish()
        schedule()
    }

    private fun markTerminalAncestor() {
        // A terminal collapse becomes GONE before the parent traversal. Android
        // will skip measuring that child, so its last ordinary onMeasure cannot
        // carry the hidden frame to the retained ancestor. Mark that one next
        // real traversal, or the currently active traversal if already inside it.
        var ancestor = parent as? View
        while (ancestor != null) {
            if (ancestor is NativeRetainedHeightPanel) {
                if (ancestor.measuringChildren) ancestor.nestedMotionInMeasure = true
                else ancestor.nestedTerminalPending = true
                return
            }
            ancestor = ancestor.parent as? View
        }
    }

    private fun notifyMeasuringAncestor() {
        // The ordinary measurement traversal already identifies the nearest
        // retained ancestor; no descendant scan, extra observer, or per-frame
        // collection. Include the child's last frame even after spring settles.
        var ancestor = parent as? View
        while (ancestor != null) {
            if (ancestor is NativeRetainedHeightPanel && ancestor.measuringChildren) {
                ancestor.nestedMotionInMeasure = true
                return
            }
            ancestor = ancestor.parent as? View
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val y = if (bottomAligned) height - content.measuredHeight else topGapPx
        content.layout(0, y, width, y + content.measuredHeight)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val save = canvas.save()
        try {
            canvas.clipRect(0, 0, width, height)
            super.dispatchDraw(canvas)
        } finally { canvas.restoreToCount(save) }
    }

    private fun settleWhenHidden() {
        if (!closed && (motion.running || framePosted)) {
            settleMotion()
            publish()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView !== this && visibility != VISIBLE && isAttachedToWindow) settleWhenHidden()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE && isAttachedToWindow) settleWhenHidden()
    }

    override fun onDetachedFromWindow() {
        settleWhenHidden()
        stopFrame()
        super.onDetachedFromWindow()
    }

    override fun close() {
        if (closed) return
        closed = true
        stopFrame()
        allowInput(false)
    }
}
