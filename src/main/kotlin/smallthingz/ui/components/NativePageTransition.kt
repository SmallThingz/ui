package smallthingz.ui.components

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import smallthingz.ui.common.NativeSurfaceInputAdmission
import smallthingz.ui.animation.predictiveBackCommitDurationMillis
import android.transition.Slide
import android.transition.Transition
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.transition.Visibility
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import android.widget.FrameLayout

/** Retained Android scenes use Reverb Main's 220ms panel timing and vertical reveal direction. */
object NativePageTransition {
    internal const val DURATION_MILLIS = 220L
    internal fun panelInterpolator() = PathInterpolator(.4f, 0f, .2f, 1f)

    /**
     * Complete window-content input owner, including toolbars outside a page's animation viewport.
     * Token leases gate View dispatch and the existing native surface-admission contract. System
     * Back remains with the Activity dispatcher; this owner never intercepts Back/key events.
     */
    class InputRoot(context: Context) : FrameLayout(context), NativeSurfaceInputAdmission {
        private val blocks = mutableSetOf<Any>()
        override fun admitsSurfaceInput(descendant: View): Boolean = blocks.isEmpty()
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            if (blocks.isNotEmpty()) true else super.dispatchTouchEvent(event)
        override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
            if (blocks.isNotEmpty()) true else super.dispatchGenericMotionEvent(event)

        private fun block(): AutoCloseable {
            if (blocks.isEmpty()) {
                // Retire a press admitted before the gesture acquired this root, including a
                // queued native/Android click. No new touch can interleave on the UI thread.
                val now = SystemClock.uptimeMillis()
                val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                cancelPendingInputEvents()
            }
            val token = Any()
            blocks += token
            return AutoCloseable { blocks.remove(token) }
        }

        companion object {
            fun blockFrom(view: View): AutoCloseable? {
                var ancestor: View? = view
                while (ancestor != null) {
                    if (ancestor is InputRoot) return ancestor.block()
                    ancestor = ancestor.parent as? View
                }
                return null
            }
        }
    }

    /** A child panel enters over its stationary predecessor; Back lowers that same foreground. */
    enum class Direction { FORWARD, BACK }

    /** Ordinary navigation remains 220ms; retained predictive owners can opt into Reverb's policy. */
    enum class PredictiveSettlement {
        FULL_DURATION,
        /** Commit uses remaining gesture progress; cancellation returns in 160ms. */
        REMAINING_PROGRESS;

        internal fun commitDuration(progress: Float): Long = when (this) {
            FULL_DURATION -> DURATION_MILLIS
            REMAINING_PROGRESS -> predictiveBackCommitDurationMillis(progress).toLong()
        }
        internal val cancelDuration: Long get() = when (this) {
            FULL_DURATION -> DURATION_MILLIS
            REMAINING_PROGRESS -> 160L
        }
    }

    /**
     * Retained, opaque route roots in a dedicated FrameLayout. The caller binds the destination
     * before show(), and removes transient outgoing roots in onFinished. No pixels are captured
     * and neither root's alpha is changed. Use a full-viewport background on each route.
     *
     * Reverb Main's Library is the model: (1-progress)*height above stationary Home, tween(220).
     * Reversing the same live pair rebases the foreground's presented translation. Its superseded
     * onFinished callback is retired: that callback must not remove the now-incoming root.
     * Explicit cancellation, unrelated replacement and detach commit ordinary navigation. Resize
     * and logical END direction changes rebase the same retained owner/phase without early cleanup.
     * An uncommitted predictive preview restores its outgoing route without delivering Back.
     * The caller owns gesture events and calls seekPreview/commitPreview or reverses show().
     */
    class Panels(
        private val container: FrameLayout,
        private val edge: Int = Gravity.BOTTOM,
        private val pager: Boolean = false,
        private val renderOffset: ((View, Float) -> Unit)? = null,
    ) : AutoCloseable {
        /** Preserve the original JVM entry point and its bottom-edge defaults. */
        constructor(container: FrameLayout) : this(container, Gravity.BOTTOM, false, null)

        init { require(edge == Gravity.BOTTOM || edge == Gravity.TOP || edge == Gravity.END || edge == Gravity.RIGHT) }
        private val renderedOffsets = java.util.WeakHashMap<View, Float>()
        private val horizontal get() = edge == Gravity.END || edge == Gravity.RIGHT
        private var View.offset: Float
            get() = if (renderOffset != null) renderedOffsets[this] ?: 0f
                else if (horizontal) translationX else translationY
            set(value) {
                if (renderOffset != null) { renderedOffsets[this] = value; renderOffset.invoke(this, value) }
                else if (horizontal) translationX = value else translationY = value
            }
        private val distance: Float get() = when (edge) {
            Gravity.TOP -> -container.height.toFloat()
            Gravity.RIGHT -> container.width.toFloat()
            Gravity.END -> container.width.toFloat() * if (container.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
            else -> container.height.toFloat()
        }
        private var animator: ValueAnimator? = null
        private class Run(
            val incoming: View,
            val outgoing: View,
            val direction: Direction,
            val moving: View,
            val baseline: Float,
            var start: Float,
            var end: Float,
            val otherBaseline: Float,
            var extent: Float,
            val release: (settle: Boolean) -> Unit,
        )
        /** Mutable mapping of one real Animator's eased playhead onto the current geometry.
         * Retargeting never starts a second animator or retires the transition owner. */
        private class Phase(var start: Float, var target: Float, val terminal: Boolean) {
            var progress = 0f
            var origin = 0f
            fun value(): Float {
                val local = if (origin >= 1f) 1f else ((progress - origin) / (1f - origin)).coerceIn(0f, 1f)
                return start + (target - start) * local
            }
        }
        private var phase: Phase? = null
        private var active: Run? = null
        private var prepareGeneration = 0L
        private var closed = false
        private var previewing = false
        private var previewProgress = 0f
        val isRunning: Boolean get() = active != null
        fun isOutgoing(view: View): Boolean = active?.outgoing === view

        /** Model rebinding must not hide either root while presentation owns the retained pair. */
        fun owns(view: View): Boolean = active?.let { it.incoming === view || it.outgoing === view } == true
        fun bindIdleVisibility(view: View, visible: Boolean) {
            if (!owns(view)) view.visibility = if (visible) View.VISIBLE else View.GONE
        }

        /** A caller may reuse this still-owned root after verifying its destination's route key. */
        fun reversalTarget(outgoing: View, direction: Direction): View? = active?.takeIf {
            it.incoming === outgoing && it.direction != direction && it.outgoing.parent === container
        }?.outgoing
        private val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) = cancel()
        }
        private val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncGeometry() }
        // A same-size RTL change may not change the layout bounds. Observe only while a
        // retained owner is active, and rebase before the next actual viewport paint.
        private var geometryObserver: ViewTreeObserver? = null
        private val preDraw = ViewTreeObserver.OnPreDrawListener { syncGeometry(); true }

        private fun observeGeometry() {
            val observer = container.viewTreeObserver
            if (geometryObserver === observer) return
            stopObservingGeometry()
            if (observer.isAlive) {
                geometryObserver = observer
                observer.addOnPreDrawListener(preDraw)
            }
        }

        private fun stopObservingGeometry() {
            val old = geometryObserver ?: return
            geometryObserver = null
            if (old.isAlive) old.removeOnPreDrawListener(preDraw)
            val actual = container.viewTreeObserver
            if (actual !== old && actual.isAlive) actual.removeOnPreDrawListener(preDraw)
        }

        private fun syncGeometry() {
            val run = active ?: return
            val next = distance
            val prior = run.extent
            // A transient zero-sized viewport has no presentable seam. Keep the last
            // valid geometry; a subsequent real extent rebases from the same owner.
            if (next == prior || next == 0f) return
            if (prior == 0f) {
                // The initially zero-sized ordinary viewport has never presented a seam.
                // Preserve its original retained owner until a real layout arrives, then
                // settle exactly once before exposing that first drawable viewport.
                if (!previewing) { cancel(); return }
                // An initially zero-sized predictive gesture still owns logical progress.
                // Establish its first real seam without releasing either retained page.
                run.start = run.baseline + if (run.direction == Direction.FORWARD) next else 0f
                run.end = run.baseline + if (run.direction == Direction.FORWARD) 0f else next
                run.extent = next
                position(run, run.start + (run.end - run.start) * previewProgress)
                return
            }
            fun scaled(value: Float) = run.baseline + (value - run.baseline) / prior * next
            val presented = run.moving.offset
            run.start = scaled(run.start)
            run.end = run.baseline + if (run.direction == Direction.FORWARD) 0f else next
            run.extent = next
            if (previewing) {
                // A predictive gesture owns logical progress, including an interrupted
                // entry start; changing extent/sign must not wait for a new gesture event.
                position(run, run.start + (run.end - run.start) * previewProgress)
                return
            }
            // Horizontal viewports share a seam and retain their normalized logical pose.
            // A vertical ordinary panel stays at the exact currently presented pixel.
            val value = if (horizontal || pager) scaled(presented) else presented
            phase?.let { current ->
                current.start = value
                current.target = if (current.terminal) run.end else scaled(current.target)
                current.origin = current.progress
            }
            position(run, value)
        }

        init {
            container.addOnAttachStateChangeListener(attach)
            container.addOnLayoutChangeListener(resize)
        }

        fun show(incoming: View, outgoing: View, direction: Direction, onFinished: () -> Unit = {}) {
            prepare(incoming, outgoing, direction, preview = false, onFinished)
        }

        /** A predictive reverse owns the same retained pair; only commit delivers onFinished. */
        fun preview(incoming: View, outgoing: View, direction: Direction, onFinished: () -> Unit = {}): Boolean =
            prepare(incoming, outgoing, direction, preview = true, onFinished)

        fun seekPreview(progress: Float) {
            syncGeometry()
            val run = active ?: return
            if (!previewing || !ValueAnimator.areAnimatorsEnabled()) return
            previewProgress = progress.coerceIn(0f, 1f)
            position(run, run.start + (run.end - run.start) * previewProgress)
        }

        /** Preserve the original JVM entry point with full-duration settlement. */
        fun commitPreview() = commitPreview(PredictiveSettlement.FULL_DURATION)

        fun commitPreview(policy: PredictiveSettlement = PredictiveSettlement.FULL_DURATION) {
            syncGeometry()
            if (!previewing) return
            previewing = false
            animate(policy.commitDuration(previewProgress))
        }

        /** Reverse only an uncommitted preview, preserving its currently presented pose. */
        fun cancelPreview(policy: PredictiveSettlement = PredictiveSettlement.FULL_DURATION,
                          onFinished: () -> Unit = {}) {
            syncGeometry()
            val run = active ?: return
            if (!previewing) return
            val direction = if (run.direction == Direction.FORWARD) Direction.BACK else Direction.FORWARD
            // Incident cancellation first restores the pose at gesture start. If entry was
            // interrupted, resume its ordinary path only after that return phase completes.
            val returnOffset = if (policy == PredictiveSettlement.REMAINING_PROGRESS) run.start else null
            prepare(run.outgoing, run.incoming, direction, preview = false,
                onFinished = onFinished, durationMillis = policy.cancelDuration,
                cancelReturnOffset = returnOffset)
        }

        private fun prepare(incoming: View, outgoing: View, direction: Direction,
                            preview: Boolean, onFinished: () -> Unit,
                            durationMillis: Long = DURATION_MILLIS,
                            cancelReturnOffset: Float? = null): Boolean {
            require(incoming !== outgoing && incoming.parent === container && outgoing.parent === container)
            val generation = ++prepareGeneration
            syncGeometry()
            if (generation != prepareGeneration) return false
            val previous = active
            val reverse = previous != null && previous.direction != direction &&
                previous.incoming === outgoing && previous.outgoing === incoming
            val presented = if (reverse) previous!!.moving.offset else null
            // Restore old interaction ownership without settling or delivering obsolete exit cleanup.
            if (reverse) release(settle = false) else cancel()
            // Settling the prior route can synchronously start a newer route in onFinished.
            if (generation != prepareGeneration) return false
            require(incoming.parent === container && outgoing.parent === container)
            val moving = if (direction == Direction.FORWARD) incoming else outgoing
            val baseline = if (reverse) previous!!.baseline else moving.offset
            val other = if (moving === incoming) outgoing else incoming
            val otherBaseline = if (reverse) previous!!.otherBaseline else other.offset
            val extent = distance
            val start = presented ?: (baseline + if (direction == Direction.FORWARD) extent else 0f)
            val end = baseline + if (direction == Direction.FORWARD) 0f else extent
            incoming.visibility = View.VISIBLE
            if (closed || !container.isLaidOut || container.height <= 0 || !container.isAttachedToWindow ||
                !container.isShown || container.windowVisibility != View.VISIBLE ||
                (!preview && !ValueAnimator.areAnimatorsEnabled())) {
                outgoing.visibility = View.GONE
                moving.offset = baseline
                if (pager) other.offset = otherBaseline
                if (!preview) onFinished() else {
                    incoming.visibility = View.GONE
                    outgoing.visibility = View.VISIBLE
                }
                return false
            }
            // The outgoing root remains presented until settlement. A temporary GONE here
            // needlessly invalidates layout and tells its retained descendants they were hidden.
            val oldAccessibility = outgoing.importantForAccessibility
            val oldFocusability = (outgoing as? ViewGroup)?.descendantFocusability
            outgoing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            (outgoing as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            outgoing.clearFocus()
            outgoing.visibility = View.VISIBLE
            container.bringChildToFront(moving)
            // The uncovered predecessor remains visual only until the destination settles.
            val shield = View(container.context).apply {
                isClickable = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            container.addView(shield, FrameLayout.LayoutParams(-1, -1))
            previewing = preview
            previewProgress = 0f
            active = Run(incoming, outgoing, direction, moving, baseline, start, end, otherBaseline, extent) { settle ->
                val cancelledPreview = previewing
                previewing = false
                if (settle) {
                    moving.offset = baseline
                    if (pager) other.offset = otherBaseline
                    outgoing.visibility = if (cancelledPreview) View.VISIBLE else View.GONE
                    incoming.visibility = if (cancelledPreview) View.GONE else View.VISIBLE
                }
                outgoing.importantForAccessibility = oldAccessibility
                if (oldFocusability != null) (outgoing as ViewGroup).descendantFocusability = oldFocusability
                container.removeView(shield)
                if (settle) {
                    container.bringChildToFront(if (cancelledPreview) outgoing else incoming)
                    if (!cancelledPreview) onFinished()
                }
            }
            val run = checkNotNull(active)
            observeGeometry()
            position(run, start)
            if (!preview && active === run) animate(durationMillis, cancelReturnOffset)
            return preview && generation == prepareGeneration && active != null && previewing
        }

        private fun position(run: Run, value: Float) {
            run.moving.offset = value
            if (pager && active === run) {
                val other = if (run.moving === run.incoming) run.outgoing else run.incoming
                other.offset = run.otherBaseline + value - run.baseline - run.extent
            }
        }

        private fun animate(durationMillis: Long = DURATION_MILLIS, targetOffset: Float? = null) {
            val run = active ?: return
            val target = targetOffset ?: run.end
            val terminal = target == run.end
            if (!ValueAnimator.areAnimatorsEnabled() || !container.isShown ||
                container.windowVisibility != View.VISIBLE) { cancel(); return }
            // A completed gesture releases ownership synchronously, with no equal-endpoint animator.
            if (durationMillis == 0L) {
                position(run, target)
                if (active === run) {
                    if (terminal) cancel() else animate()
                }
                return
            }
            val current = Phase(run.moving.offset, target, terminal)
            phase = current
            val motion = ValueAnimator.ofFloat(0f, 1f)
            animator = motion
            motion.duration = durationMillis
            motion.interpolator = panelInterpolator()
            motion.addUpdateListener {
                if (animator !== motion) return@addUpdateListener
                if (!ValueAnimator.areAnimatorsEnabled() || !container.isShown ||
                    container.windowVisibility != View.VISIBLE) { cancel(); return@addUpdateListener }
                syncGeometry()
                if (animator !== motion || active !== run || phase !== current) return@addUpdateListener
                current.progress = it.animatedValue as Float
                position(run, current.value())
            }
            motion.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator !== animation) return
                    if (current.terminal) cancel() else {
                        // Keep the same retained roots, input shield and completion owner across
                        // phases. Superseded animators cannot resume entry or release a new run.
                        animator = null
                        phase = null
                        animate()
                    }
                }
            })
            motion.start()
        }

        /** Retire callbacks before cancellation so an older route cannot settle a newer one. */
        fun cancel() = release(settle = true)

        private fun release(settle: Boolean) {
            val previous = animator
            val run = active
            animator = null
            phase = null
            active = null
            stopObservingGeometry()
            previous?.cancel()
            run?.release?.invoke(settle)
        }

        override fun close() {
            if (closed) return
            closed = true
            container.removeOnAttachStateChangeListener(attach)
            container.removeOnLayoutChangeListener(resize)
            cancel()
        }
    }

    // Compatibility: existing consumers retain their original same-edge Android scene policy.
    fun begin(container: ViewGroup, edge: Int = Gravity.BOTTOM) =
        beginScene(container, Slide(edge).apply { configureScene(this) })

    /** A replaced complete child enters from below; reverse only lowers the outgoing child. */
    fun beginVertical(container: ViewGroup, direction: Direction) =
        beginScene(container, Slide(Gravity.BOTTOM).apply {
            mode = if (direction == Direction.FORWARD) Visibility.MODE_IN else Visibility.MODE_OUT
            configureScene(this)
        })

    /** Advancing pages enter at END while their predecessors leave at START; Back reverses both. */
    fun beginHorizontal(container: ViewGroup, direction: Direction) =
        beginScene(container, horizontalSceneTransition(direction))

    internal fun horizontalSceneTransition(direction: Direction) = TransitionSet().apply {
        val forward = direction == Direction.FORWARD
        ordering = TransitionSet.ORDERING_TOGETHER
        addTransition(Slide(if (forward) Gravity.END else Gravity.START).apply { mode = Visibility.MODE_IN })
        addTransition(Slide(if (forward) Gravity.START else Gravity.END).apply { mode = Visibility.MODE_OUT })
        configureScene(this)
    }

    private fun configureScene(transition: Transition) {
        transition.duration = DURATION_MILLIS
        transition.interpolator = panelInterpolator()
        transition.setMatchOrder(Transition.MATCH_INSTANCE)
    }

    private fun beginScene(container: ViewGroup, transition: Transition) {
        if (!container.isLaidOut || !container.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return
        TransitionManager.endTransitions(container)
        TransitionManager.beginDelayedTransition(container, transition)
    }
}
