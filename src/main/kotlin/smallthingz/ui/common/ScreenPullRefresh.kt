package smallthingz.ui.common

import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus
import smallthingz.ui.platform.AndroidUiFrameClock
import smallthingz.ui.components.NativePullRefreshArrowView
import smallthingz.ui.components.NativePullRefreshSurface
import kotlin.math.abs
import kotlin.math.roundToInt

/** The screen keeps its ordinary list scroll unless a pull starts at the top. */
class ScreenPullRefresh(
    private val list: View,
    controls: ScreenControls,
    scope: CoroutineScope,
    private val canStart: () -> Boolean,
    private val onRefresh: () -> Unit,
) : FrameLayout(list.context) {
    private val density = controls.theme.textDensity.density
    private fun atTop() = !list.canScrollVertically(-1)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val threshold = 64f * density
    private val style = controls.appearance.listDecorations.refresh
    private val arrow = NativePullRefreshArrowView(context, density, style, style.tint(controls.colors), 0f,
        scope + AndroidUiFrameClock(Choreographer.getInstance()))
    private val indicator = NativePullRefreshSurface(context, density, style, style.fill(controls.colors)).apply {
        visibility = View.INVISIBLE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(arrow)
    }
    init {
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val size = (style.diameterDp * density).roundToInt()
        addView(indicator, LayoutParams(size, size, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }

    private var pointer = -1
    private var startX = 0f
    private var startY = 0f
    private var eligible = false
    private var dragging = false
    private var fraction = 0f

    private fun begin(event: MotionEvent) {
        cancelPull()
        pointer = event.getPointerId(0)
        startX = event.x
        startY = event.y
        if (canStart() && atTop()) eligible = true
    }

    private fun cancelPull() {
        pointer = -1
        eligible = false
        dragging = false
        fraction = 0f
        indicator.visibility = View.INVISIBLE
        arrow.bindProgress(0f)
    }

    private fun update(event: MotionEvent): Boolean {
        if (!eligible || !canStart() || !atTop()) {
            cancelPull()
            return false
        }
        val index = event.findPointerIndex(pointer)
        if (index < 0 || event.pointerCount != 1) {
            cancelPull()
            return false
        }
        val dx = event.getX(index) - startX
        val dy = event.getY(index) - startY
        if (!dragging) {
            if (dy < -slop || (abs(dx) > slop && abs(dx) >= abs(dy))) {
                cancelPull()
                return false
            }
            if (dy <= slop || dy <= abs(dx) * 1.2f) return false
            dragging = true
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        fraction = ((dy - slop) / threshold).coerceIn(0f, 1.25f)
        indicator.visibility = if (fraction > 0f) View.VISIBLE else View.INVISIBLE
        indicator.translationY = ((56f * fraction - style.diameterDp) * density)
        indicator.elevation = if (fraction > 0f) style.elevationDp * density else 0f
        arrow.bindProgress(fraction)
        return true
    }

    // ListView can disallow interception before the first downward MOVE.
    // Keep observing until direction is known, then yield ordinary scrolling.
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (!disallowIntercept || !eligible || dragging)
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> { begin(event); false }
        MotionEvent.ACTION_MOVE -> update(event)
        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP,
        MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> { cancelPull(); false }
        else -> false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            // An empty folder may have no child accepting DOWN.
            if (pointer == -1) begin(event)
            eligible
        }
        MotionEvent.ACTION_MOVE -> {
            update(event)
            eligible || dragging
        }
        MotionEvent.ACTION_UP -> {
            val handled = eligible || dragging
            if (dragging) update(event)
            val refresh = dragging && fraction >= 1f && canStart() && atTop()
            cancelPull()
            if (refresh) onRefresh()
            handled
        }
        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
            cancelPull(); true
        }
        else -> eligible || dragging
    }

    override fun onDetachedFromWindow() {
        cancelPull()
        super.onDetachedFromWindow()
    }
}
