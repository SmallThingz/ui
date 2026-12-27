/*
 * Default indeterminate LinearProgressIndicator from AndroidX Material3 1.4.0.
 * Copyright The Android Open Source Project. Apache-2.0.
 */
package smallthingz.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.annotation.RequiresApi
import smallthingz.ui.animation.core.withInfiniteAnimationFrameNanos
import smallthingz.ui.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Indeterminate linear progress driven by the supplied window clock and animation scope.
 * Attachment and visibility gate frame work. For retained offscreen panels that do not
 * change visibility, the host can set presentation active; clipping and alpha alone
 * leave admission to the host.
 */
open class NativeIndeterminateLinearProgress(
    context: Context,
    indicatorColor: Int,
    trackColor: Int,
    density: Float,
    private val frames: MonotonicFrameClock,
    private val scope: CoroutineScope,
    private val durationScale: () -> Float,
) : NativeLinearProgressView(context, indicatorColor, trackColor, density) {
    private val motion = NativeIndeterminateLinearMotion()
    private var frameJob: Job? = null
    private var presentationActive = true
    private var scaleChanges: Channel<Unit>? = null
    private var scaleListener: AutoCloseable? = null
    override val accessibilityProgress: Float? get() = null

    init {
        isFocusable = false
    }

    fun bindColors(indicatorColor: Int, trackColor: Int, density: Float) {
        if (bindAppearance(indicatorColor, trackColor, density)) requestLayout()
        invalidate()
    }

    /** Required wake-up for a caller-supplied duration-scale change not backed by ValueAnimator. */
    fun motionScaleChanged() { scaleChanges?.trySend(Unit) }

    /** Retained offscreen panels keep their last pose without requesting frames. */
    fun setPresentationActive(active: Boolean) {
        if (presentationActive == active) return
        presentationActive = active
        updateScheduling()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        motion.reset()
        val wake = Channel<Unit>(Channel.CONFLATED)
        scaleChanges = wake
        try {
            scaleListener = if (Build.VERSION.SDK_INT >= 33) {
                LinearDurationScaleListenerApi33.register { wake.trySend(Unit) }
            } else {
                val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) { wake.trySend(Unit) }
                }
                context.contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
                AutoCloseable { context.contentResolver.unregisterContentObserver(observer) }
            }
            updateScheduling()
        } catch (failure: Throwable) {
            try { releaseAnimation() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    override fun onDetachedFromWindow() {
        try { releaseAnimation() } finally { super.onDetachedFromWindow() }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateScheduling()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateScheduling()
    }

    private fun framesAdmitted(): Boolean =
        scaleChanges != null && nativeIndeterminateProgressFramesAdmitted(
            presentationActive, isAttachedToWindow, isShown, windowVisibility == VISIBLE)

    private fun updateScheduling() {
        // The attachment channel is also the initialization guard for View callbacks.
        val wake = scaleChanges ?: return
        if (!framesAdmitted()) {
            stopFrames()
            return
        }
        if (frameJob?.isActive == true) return
        frameJob = scope.launch(frames) {
            while (isActive && framesAdmitted()) {
                var sampledScale = 1f
                // Preserve the inherited frame clock and infinite-animation policy.
                withInfiniteAnimationFrameNanos { time ->
                    if (isActive && framesAdmitted()) {
                        sampledScale = durationScale()
                        motion.frame(time, sampledScale)
                        invalidate()
                    }
                }
                if (sampledScale == 0f) {
                    // Preserve the static all-track pose and suspend until motion scale changes.
                    while (isActive && framesAdmitted() && durationScale() == 0f) wake.receive()
                }
            }
        }
    }

    private fun stopFrames() {
        frameJob?.cancel()
        frameJob = null
        motion.pause()
    }

    private fun releaseAnimation() {
        stopFrames()
        scaleChanges?.close()
        scaleChanges = null
        val listener = scaleListener
        scaleListener = null
        motion.reset()
        listener?.close()
    }

    override fun onDraw(canvas: Canvas) {
        nativeIndeterminateLinearSegments(width.toFloat(), height.toFloat(), density,
            motion.firstHead, motion.firstTail, motion.secondHead, motion.secondTail) { start, end, active ->
            drawProgressLine(canvas, start, end, colors.color(if (active) 0 else 1))
        }
    }
}

@RequiresApi(33)
private object LinearDurationScaleListenerApi33 {
    fun register(wake: () -> Unit): AutoCloseable {
        val listener = ValueAnimator.DurationScaleChangeListener { wake() }
        ValueAnimator.registerDurationScaleChangeListener(listener)
        return AutoCloseable { ValueAnimator.unregisterDurationScaleChangeListener(listener) }
    }
}
