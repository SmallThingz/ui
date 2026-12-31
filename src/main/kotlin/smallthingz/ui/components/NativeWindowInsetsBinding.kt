/*
 * InsetsListener adapted from foundation-layout 1.11.2 WindowInsets.android.kt.
 * Copyright 2021 The Android Open Source Project. Apache License 2.0.
 */
package smallthingz.ui.components

import android.os.Build
import android.view.View
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat

/**
 * One actual native window root's dispatched inset stream. The caller derives its source policy
 * (safeDrawing versus top-bar systemBars); no raw global-inset read or duplicate padding occurs.
 * Consuming matches AndroidComposeView's default consumeWindowInsets=true.
 */
class NativeWindowInsetsBinding(
    private val root: View,
    private val consume: Boolean = true,
    private val changed: (WindowInsetsCompat) -> Unit,
) : WindowInsetsAnimationCompat.Callback(
    if (consume) DISPATCH_MODE_STOP else DISPATCH_MODE_CONTINUE_ON_SUBTREE
), OnApplyWindowInsetsListener, View.OnAttachStateChangeListener, Runnable, AutoCloseable {
    private var prepared = false
    private var running = false
    private var saved: WindowInsetsCompat? = null
    private var closed = false

    init {
        ViewCompat.setOnApplyWindowInsetsListener(root, this)
        ViewCompat.setWindowInsetsAnimationCallback(root, this)
        root.addOnAttachStateChangeListener(this)
        if (root.isAttachedToWindow) root.requestApplyInsets()
    }
    override fun onPrepare(animation: WindowInsetsAnimationCompat) {
        prepared = true
        running = true
        super.onPrepare(animation)
    }
    override fun onStart(animation: WindowInsetsAnimationCompat, bounds: WindowInsetsAnimationCompat.BoundsCompat):
        WindowInsetsAnimationCompat.BoundsCompat {
        prepared = false
        return super.onStart(animation, bounds)
    }
    override fun onProgress(insets: WindowInsetsCompat, runningAnimations: MutableList<WindowInsetsAnimationCompat>):
        WindowInsetsCompat {
        if (!closed) changed(insets)
        return if (consume) WindowInsetsCompat.CONSUMED else insets
    }
    override fun onEnd(animation: WindowInsetsAnimationCompat) {
        prepared = false
        running = false
        val last = saved
        if (!closed && animation.durationMillis > 0L && last != null) changed(last)
        saved = null
        super.onEnd(animation)
    }
    override fun onApplyWindowInsets(view: View, insets: WindowInsetsCompat): WindowInsetsCompat {
        if (!closed) {
            saved = insets
            if (prepared) {
                if (Build.VERSION.SDK_INT == 30) view.post(this)
            } else if (!running) changed(insets)
        }
        return if (consume) WindowInsetsCompat.CONSUMED else insets
    }
    override fun run() {
        if (!closed && prepared) {
            prepared = false
            running = false
            saved?.let(changed)
            saved = null
        }
    }
    override fun onViewAttachedToWindow(view: View) { view.requestApplyInsets() }
    override fun onViewDetachedFromWindow(view: View) = Unit

    override fun close() {
        if (closed) return
        closed = true
        root.removeCallbacks(this)
        root.removeOnAttachStateChangeListener(this)
        ViewCompat.setOnApplyWindowInsetsListener(root, null)
        ViewCompat.setWindowInsetsAnimationCallback(root, null)
        saved = null
    }
}

/**
 * A single native screen's safe-content padding. Set the screen's own padding
 * before binding; later inset dispatches add to that immutable baseline rather
 * than replacing it or stacking on the previous insets. Relative padding
 * remains relative when the window direction changes.
 *
 * The underlying binding owns system-inset delivery and IME animation. Keep
 * this handle for the screen lifetime; close it before installing a replacement.
 * No padding or layout request is repeated for an identical inset sample.
 */
class NativeContentInsetsPadding(
    private val root: View,
    private val types: Int = WindowInsetsCompat.Type.systemBars() or
        WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
    consume: Boolean = false,
) : AutoCloseable {
    private val relative = root.isPaddingRelative
    private fun currentStart() = if (relative) root.paddingStart else root.paddingLeft
    private fun currentEnd() = if (relative) root.paddingEnd else root.paddingRight
    private val baselineStart = currentStart()
    private val baselineTop = root.paddingTop
    private val baselineEnd = currentEnd()
    private val baselineBottom = root.paddingBottom
    private var lastStart = baselineStart
    private var lastTop = baselineTop
    private var lastEnd = baselineEnd
    private var lastBottom = baselineBottom
    private var closed = false

    private fun matches(start: Int, top: Int, end: Int, bottom: Int) =
        currentStart() == start && root.paddingTop == top &&
            currentEnd() == end && root.paddingBottom == bottom

    private fun apply(start: Int, top: Int, end: Int, bottom: Int) {
        if (!matches(start, top, end, bottom)) {
            if (relative) root.setPaddingRelative(start, top, end, bottom)
            else root.setPadding(start, top, end, bottom)
        }
        lastStart = start
        lastTop = top
        lastEnd = end
        lastBottom = bottom
    }

    private val binding = NativeWindowInsetsBinding(root, consume) { insets ->
        val edges = insets.getInsets(types)
        val rtl = relative && root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        apply(
            baselineStart + if (rtl) edges.right else edges.left,
            baselineTop + edges.top,
            baselineEnd + if (rtl) edges.left else edges.right,
            baselineBottom + edges.bottom,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        binding.close()
        // Another owner may have deliberately changed the padding during
        // this lifetime. Never overwrite that newer state on retirement.
        if (matches(lastStart, lastTop, lastEnd, lastBottom))
            apply(baselineStart, baselineTop, baselineEnd, baselineBottom)
    }
}
