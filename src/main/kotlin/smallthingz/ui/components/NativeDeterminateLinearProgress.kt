/*
 * Default determinate LinearProgressIndicator rendering from AndroidX Material3 1.4.0.
 * Copyright 2024 The Android Open Source Project. Apache-2.0:
 * https://www.apache.org/licenses/LICENSE-2.0
 */
package smallthingz.ui.components

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Choreographer
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.core.view.accessibility.AccessibilityEventCompat
import smallthingz.ui.interaction.view.readCachedAnimatorDurationScale
import kotlin.math.min
import kotlin.math.roundToInt

/** Determinate progress keeps authoritative semantics separate from its smooth visual fill. */
open class NativeDeterminateLinearProgress(
    context: Context,
    indicatorColor: Int,
    trackColor: Int,
    density: Float,
) : NativeLinearProgressView(context, indicatorColor, trackColor, density), Choreographer.FrameCallback {
    private var progress = 0f
    override val accessibilityProgress: Float get() = progress
    private val motion=ClearProgressMotion()
    private val choreographer=Choreographer.getInstance()
    private var motionPosted=false
    // View may dispatch visibility callbacks during construction. Only the
    // owned attached lifetime can access motion or enqueue work.
    private var attached=false
    private var windowVisible=false
    private var scaleReadDenied=false
    private val manager=context.getSystemService(AccessibilityManager::class.java)
    private var lastSemanticsProgress=0f
    private var semanticsPosted=false
    private val semanticsChanged=Runnable {
        semanticsPosted=false
        val next=progress
        val previous=lastSemanticsProgress
        lastSemanticsProgress=next
        if(next!=previous && presented() && manager?.isEnabled==true && sourceNode()?.present!=false) {
            sourceContentEvent(AccessibilityEventCompat.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION)
            // Pinned delegate2643–2658 refreshes its accessibility-focused node with a second event.
            sourceContentEvent(AccessibilityEventCompat.CONTENT_CHANGE_TYPE_UNDEFINED)
        }
    }

    fun bind(value: Float, indicatorColor: Int, trackColor: Int, density: Float,
        operationId: Long, terminal: Boolean) {
        val changedProgress = calibrationProgressValue(value)
        val progressChanged = progress != changedProgress
        if (progressChanged) scaleReadDenied = false
        val densityChanged = bindAppearance(indicatorColor, trackColor, density)
        progress=changedProgress
        val presented = presented()
        val fillChanged = motion.bind(operationId,progress,terminal,if(presented)frameScale() else 0f)
        scheduleMotion()
        if(densityChanged)requestLayout()
        // Color motion and surface grain own their own invalidation. A
        // new progress target may still have the same presented fraction.
        if(densityChanged || fillChanged)invalidate()
        if(progressChanged && presented && manager?.isEnabled==true && !semanticsPosted) {
            semanticsPosted=true
            post(semanticsChanged)
        } else if(!presented || manager?.isEnabled!=true) retireSemantics()
    }

    /** Material stop marker for consumers that need a visible target at the end of the track. */
    var showStopIndicator: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onDraw(canvas:Canvas) {
        val visibleProgress=motion.value
        val stroke=height.toFloat()
        val adjustedGap=if(height>width)4f else 4f+stroke/density
        val gapFraction=adjustedGap/(width/density)
        val trackStart=visibleProgress+min(visibleProgress,gapFraction)
        if(trackStart<=1f)drawProgressLine(canvas,trackStart,1f,colors.color(1))
        drawProgressLine(canvas,0f,visibleProgress,colors.color(0))
        if (!showStopIndicator) return
        val size=min(4f*density,stroke)
        val offset=min((stroke-size)/2f,6f*density)
        paint.style=Paint.Style.FILL;paint.color=colors.color(0)
        val save=canvas.save()
        try {
            if(layoutDirection==LAYOUT_DIRECTION_RTL) {
                canvas.translate(width/2f,height/2f);canvas.scale(-1f,1f);canvas.translate(-width/2f,-height/2f)
            }
            drawProgressDot(canvas,width-size/2f-offset,height/2f,size/2f)
        }finally {canvas.restoreToCount(save)}
    }
    private fun sourceContentEvent(change:Int) {
        @Suppress("DEPRECATION")
        val event=AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
            className="android.view.View";isEnabled=true;packageName=context.packageName
            contentChangeTypes=change;setSource(this@NativeDeterminateLinearProgress)
        }
        parent?.requestSendAccessibilityEvent(this,event)
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        windowVisible=windowVisibility==VISIBLE
        attached=true
        lastSemanticsProgress=progress
    }
    override fun onDetachedFromWindow() {
        attached=false;windowVisible=false
        retireHiddenWork()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if(attached && !presented())retireHiddenWork()
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if(!attached)return
        // Unlike isShown, this is the visibility of the hosting window.
        windowVisible=visibility==VISIBLE
        if(!presented())retireHiddenWork()
    }

    private fun presented() = nativeIndeterminateProgressFramesAdmitted(
        true, attached, isShown, windowVisible)

    private fun retireSemantics() {
        if(semanticsPosted)removeCallbacks(semanticsChanged)
        semanticsPosted=false
        lastSemanticsProgress=progress
    }
    private fun retireHiddenWork() {
        motion.snap();scheduleMotion()
        retireSemantics()
    }

    override fun doFrame(frameTimeNanos:Long) {
        motionPosted=false
        if(!presented()) {
            retireHiddenWork()
            return
        }
        if(motion.frame(frameTimeNanos,frameScale()))invalidate()
        scheduleMotion()
    }
    private fun scheduleMotion() {
        if(motion.running&&!motionPosted) {
            motionPosted=true;choreographer.postFrameCallback(this)
        } else if(!motion.running&&motionPosted) {
            choreographer.removeFrameCallback(this);motionPosted=false
        }
    }
    private fun frameScale():Float {
        if(!ValueAnimator.areAnimatorsEnabled())return 0f
        if(scaleReadDenied)return 1f
        val scale=try {readCachedAnimatorDurationScale(context)} catch(_:SecurityException) {
            scaleReadDenied=true;1f
        }
        return if(scale.isFinite()&&scale>=0f)scale else 1f
    }
}

/** Released caller rejects non-finite samples before M3's coercedProgress lambda. */
internal fun calibrationProgressValue(value:Float)=if(value.isFinite())value.coerceIn(0f,1f)else 0f

/** Pinned accessibility delegate exposes endpoints only for exact endpoint values. */
internal fun calibrationProgressPercent(value:Float):Int=when(value) {
    0f->0
    1f->100
    else->(value*100).roundToInt().coerceIn(1,99)
}
