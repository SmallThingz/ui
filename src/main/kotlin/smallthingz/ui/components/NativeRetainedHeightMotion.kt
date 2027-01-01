package smallthingz.ui.components

import smallthingz.ui.animation.TransitionValue
import smallthingz.ui.animation.core.AnimationVector1D
import smallthingz.ui.animation.core.Spring
import smallthingz.ui.animation.core.SpringSpec
import smallthingz.ui.animation.core.VectorConverter
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Shared geometry-only height owner. It never changes alpha or owns the child.
 *
 * Call [measure] with the actual fully measured content height and current
 * expanded intent. Retargeting starts from the most recently presented height
 * and velocity, including a nested content size change while moving or settled.
 * Initial measure is immediate; a later reversal/reflow is continuous.
 * The caller clips the retained child to [height], retires input while closing
 * and requests layout on [frame] changes. Width remains the actual parent width.
 */
class NativeRetainedHeightMotion(initiallyExpanded: Boolean) {
    private val spec = SpringSpec<Float>(dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 1f)
    private val transition = TransitionValue(0f, Float.VectorConverter, spec) { AnimationVector1D(0f) }
    private var initialized = false
    private var expanded = initiallyExpanded
    private var lastFrame: Long? = null
    private var playTime = 0L

    val height: Int get() = transition.value.coerceAtLeast(0f).roundToInt()
    val targetHeight: Int get() = transition.target.roundToInt()
    val running: Boolean get() = transition.running
    val present: Boolean get() = expanded || running || height > 0

    fun measure(fullHeight: Int, expanded: Boolean = this.expanded) {
        require(fullHeight >= 0)
        this.expanded = expanded
        val next = if (expanded) fullHeight.toFloat() else 0f
        if (!initialized) {
            initialized = true
            transition.snap(next)
            return
        }
        transition.target(next, spec, playTime)
    }

    /** Explicit owner cancellation, detach or reduced-motion route settlement. */
    fun settle() {
        transition.snap(transition.target)
        lastFrame = null
        playTime = 0L
    }

    /** Returns true only when the integer height presented to Android changed. */
    fun frame(timeNanos: Long, durationScale: Float): Boolean {
        require(durationScale.isFinite() && durationScale >= 0f)
        if (!running) return false
        val before = height
        val elapsed = (timeNanos - (lastFrame ?: timeNanos)).coerceAtLeast(0L)
        lastFrame = timeNanos
        if (durationScale != 0f) playTime += (elapsed / durationScale.toDouble()).roundToLong()
        transition.frame(playTime, durationScale == 0f)
        if (!running) settle()
        return height != before
    }
}
