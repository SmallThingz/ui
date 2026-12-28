package smallthingz.ui.components

import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Centered title, independently measured navigation/action slots and clipped content viewport. */
open class NativeCenteredTopBarLayout(
    context: Context,
    private var density: Float,
    val navigationView: View,
    val titleView: View,
    val actionView: View,
    private var toolbarStyle: NativeToolbarStyle = NativeToolbarStyle.Default,
    private val useCompactActions: Boolean = false,
) : ViewGroup(context) {
    /** Opt in for compact toolbars whose action slot contains multiple full-size controls. */
    var measureCompactActionsNaturally: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }
    private var logicalHeight = 0
    private var titleWrapperWidth = 0
    private var navigationWrapperWidth = 0
    private var actionWrapperWidth = 0
    private var navigationPadding = 0
    private var actionPadding = 0
    private var titlePadding = 0
    private var laidOutDirection = LAYOUT_DIRECTION_LTR


    private val navigation get() = navigationView
    private val title get() = titleView
    private val done get() = actionView
    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        clipChildren = false; clipToPadding = false
        addView(navigation); addView(title); addView(done)
    }
    fun bindDensity(value: Float) = bindStyle(value, toolbarStyle)

    fun bindStyle(value: Float, style: NativeToolbarStyle) {
        if (density == value && toolbarStyle == style) return
        density = value
        toolbarStyle = style
        requestLayout()
    }
    private fun dp(value: Float) = (value * density).roundToInt()
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
            else MeasureSpec.getSize(heightMeasureSpec)
        val childH = if (maxH == Int.MAX_VALUE) unspecified() else atMost(maxH)
        val edgeInset = if (useCompactActions) toolbarStyle.compactEdgeInsetDp else toolbarStyle.centeredPaddingDp
        navigationPadding = dp(edgeInset)
        actionPadding = dp(edgeInset)
        if (useCompactActions && measureCompactActionsNaturally) {
            val targetHeight = MeasureSpec.makeMeasureSpec(
                dp(max(toolbarStyle.action.sizeDp, toolbarStyle.action.minimumTargetDp)), MeasureSpec.EXACTLY)
            // Ask both sides for their desired width before allocating
            // space. Sequential AT_MOST measurement with permanent insets
            // can starve the trailing actions even when all targets fit.
            navigation.measure(unspecified(), targetHeight)
            done.measure(unspecified(), targetHeight)
            val desiredNavigation = navigation.measuredWidth
            val desiredAction = done.measuredWidth
            val desired = desiredNavigation.toLong() + desiredAction
            val inset = min(navigationPadding, ((w.toLong() - desired) / 2).coerceAtLeast(0).toInt())
            navigationPadding = inset
            actionPadding = inset
            if (desired > w) {
                // No decorative space remains. Allocate the impossible
                // width proportionately to each side's natural content.
                val navigationWidth = ((w.toLong() * desiredNavigation + desired / 2) / desired).toInt()
                navigation.measure(MeasureSpec.makeMeasureSpec(navigationWidth, MeasureSpec.EXACTLY), targetHeight)
                done.measure(MeasureSpec.makeMeasureSpec(w - navigationWidth, MeasureSpec.EXACTLY), targetHeight)
            }
        } else if (useCompactActions) {
            val target = dp(toolbarStyle.action.sizeDp)
            // Keep both actual action rectangles disjoint before measuring
            // their children. Decorative edge space gives way first; only an
            // impossible two-target width reduces the action sizes.
            val inset = min(navigationPadding, ((w - target * 2) / 2).coerceAtLeast(0))
            navigationPadding = inset
            actionPadding = inset
            val navigationWidth = min(target, w / 2)
            val actionWidth = min(target, w - navigationWidth)
            val actionHeight = MeasureSpec.makeMeasureSpec(target, MeasureSpec.EXACTLY)
            navigation.measure(MeasureSpec.makeMeasureSpec(navigationWidth, MeasureSpec.EXACTLY), actionHeight)
            done.measure(MeasureSpec.makeMeasureSpec(actionWidth, MeasureSpec.EXACTLY), actionHeight)
        } else {
            navigation.measure(atMost((w - navigationPadding).coerceAtLeast(0)), childH)
            done.measure(atMost((w - actionPadding).coerceAtLeast(0)), childH)
        }
        navigationWrapperWidth = min(w, navigation.measuredWidth + navigationPadding)
        actionWrapperWidth = min(w, done.measuredWidth + actionPadding)
        val titleMax = (w - navigationWrapperWidth - actionWrapperWidth).coerceAtLeast(0)
        titlePadding = dp(toolbarStyle.centeredPaddingDp)
        if (useCompactActions) titlePadding = min(titlePadding, titleMax / 2)
        title.measure(atMost((titleMax - titlePadding * 2).coerceAtLeast(0)), childH)
        titleWrapperWidth = min(titleMax, title.measuredWidth + titlePadding * 2)
        val minimumHeight = if (useCompactActions) toolbarStyle.compactHeightPx(density)
            else dp(toolbarStyle.centeredHeightDp)
        logicalHeight = max(minimumHeight, title.measuredHeight)
        setMeasuredDimension(w, resolveSize(logicalHeight, heightMeasureSpec))
    }
    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        super.onRtlPropertiesChanged(layoutDirection)
        // Inherited direction can change while this viewport keeps the same bounds.
        if (layoutDirection != laidOutDirection) requestLayout()
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        laidOutDirection = layoutDirection
        val rtl = laidOutDirection == LAYOUT_DIRECTION_RTL
        val p = centeredTopBarPlacement(width, logicalHeight, navigationWrapperWidth,
            navigation.measuredHeight, titleWrapperWidth, title.measuredHeight,
            actionWrapperWidth, done.measuredHeight, density, rtl, toolbarStyle.centeredTitleStartDp)
        // Placeable apparentToRealOffset centers a source layout that exceeds constraints.
        val yOffset = (height - logicalHeight) / 2
        val nx = p.navigationX + if (rtl)
            navigationWrapperWidth - navigation.measuredWidth - navigationPadding else navigationPadding
        val actionRowHeight = min(height, toolbarStyle.compactHeightPx(density))
        val navigationY = if (useCompactActions) compactToolbarActionTop(actionRowHeight, navigation.measuredHeight)
            else p.navigationY + yOffset
        navigation.layout(nx, navigationY, nx + navigation.measuredWidth, navigationY + navigation.measuredHeight)
        // At extreme widths the ordinary minimum title start may exceed
        // the whole remaining middle slot (including an empty one).
        val titleOuterX = if (useCompactActions) {
            val leftBoundary = if (rtl) actionWrapperWidth else navigationWrapperWidth
            val rightBoundary = width - if (rtl) navigationWrapperWidth else actionWrapperWidth
            p.titleX.coerceIn(leftBoundary, (rightBoundary - titleWrapperWidth).coerceAtLeast(leftBoundary))
        } else p.titleX
        val tx = titleOuterX + if (rtl) titleWrapperWidth - title.measuredWidth - titlePadding else titlePadding
        title.layout(tx, p.titleY + yOffset, tx + title.measuredWidth,
            p.titleY + yOffset + title.measuredHeight)
        val ax = p.actionX + if (rtl) actionWrapperWidth - done.measuredWidth else 0
        val actionY = if (useCompactActions) compactToolbarActionTop(actionRowHeight, done.measuredHeight)
            else p.actionY + yOffset
        done.layout(ax, actionY, ax + done.measuredWidth, actionY + done.measuredHeight)
    }
    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        try {
            // Source windowInsetsPadding precedes clipToBounds: status/cutout area stays clear.
            canvas.clipRect(0, 0, width, height)
            super.draw(canvas)
        } finally { canvas.restoreToCount(save) }
    }
    private companion object {
        fun atMost(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.AT_MOST)
        fun unspecified() = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
    }
}
