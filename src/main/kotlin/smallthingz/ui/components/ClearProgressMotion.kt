package smallthingz.ui.components

import smallthingz.ui.animation.smoothProgressSpring

/** Presentation only: operation identity and the reported fraction always remain authoritative. */
internal class ClearProgressMotion {
    private val fill = smoothProgressSpring()
    private var operationId = 0L
    private var hasOperation = false
    var progress = 0f
        private set
    val value: Float get() = fill.value.coerceIn(0f, progress)
    val running: Boolean get() = fill.isRunning

    /** True only if the fraction actually used for painting changed. */
    fun bind(operation: Long, fraction: Float, terminal: Boolean, scale: Float): Boolean {
        val before = value
        val next = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
        val reset = !hasOperation || operationId != operation || next < progress
        hasOperation = true
        operationId = operation
        progress = next
        if (reset || terminal || scale <= 0f) snapIfNeeded(next)
        else fill.retarget(next, scale)
        return before != value
    }

    fun frame(time: Long, scale: Float): Boolean {
        if (!fill.isRunning) return false
        val before = value
        fill.frame(time, scale)
        return before != value
    }

    // A settled snap used to reset the spring and allocate a zero velocity
    // vector for every identical terminal or hidden sample.
    private fun snapIfNeeded(next: Float) {
        if (fill.isRunning || fill.value != next || fill.targetValue != next) fill.snapTo(next)
    }

    fun snap() = snapIfNeeded(progress)
}
