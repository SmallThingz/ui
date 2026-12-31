package smallthingz.ui.components

/** Physical, half-open bounds in one coordinate space (normally screen pixels). */
data class NativeToolbarPopupBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init {
        require(right.toLong() - left in 0..Int.MAX_VALUE.toLong())
        require(bottom.toLong() - top in 0..Int.MAX_VALUE.toLong())
    }
    val width get() = right - left
    val height get() = bottom - top
}

enum class NativeToolbarPopupSide { ABOVE, BELOW }
enum class NativeToolbarPopupHorizontalAlignment { TRAILING, ADJACENT_POINT }
/** Captured physical point in the original live owner window. */
data class NativeToolbarPopupPoint(val x: Int, val y: Int)

/** The final physical bounds and animation pivot; no window, View or retained content. */
data class NativeToolbarPopupPosition(
    val bounds: NativeToolbarPopupBounds,
    val pivotX: Float,
    val pivotY: Float,
)

/** Measure the existing scroll panel at most [maxHeight], then place its actual measured height. */
class NativeToolbarPopupPlan internal constructor(
    val side: NativeToolbarPopupSide,
    val maxHeight: Int,
    val width: Int,
    private val left: Int,
    private val adjacentEdge: Int,
    private val anchor: NativeToolbarPopupBounds,
) {
    fun place(measuredHeight: Int): NativeToolbarPopupPosition {
        require(measuredHeight in 1..maxHeight)
        val top = if (side == NativeToolbarPopupSide.ABOVE) adjacentEdge - measuredHeight else adjacentEdge
        val right = left + width
        // If the panel and anchor do not overlap horizontally, animate from the nearest edge.
        val overlapLeft = maxOf(anchor.left, left)
        val overlapRight = minOf(anchor.right, right)
        val pivot = when {
            right <= anchor.left -> 1f
            left >= anchor.right -> 0f
            else -> ((overlapLeft.toLong() + overlapRight) / 2.0 - left).toFloat() / width
        }
        return NativeToolbarPopupPosition(
            NativeToolbarPopupBounds(left, top, right, top + measuredHeight),
            pivot.coerceIn(0f, 1f),
            if (side == NativeToolbarPopupSide.ABOVE) 1f else 0f,
        )
    }
}

/**
 * Opt-in placement for a toolbar action, not a context/long-press menu. Start from the actual
 * attached trigger and visible frame in the same physical coordinate space. The caller selects
 * ABOVE for a bottom toolbar or BELOW for a top toolbar. Oversized scroll content is clipped by
 * measurement on that side, not centered over the trigger. Use the opposite side only if the
 * preferred one cannot hold a minimum usable panel. Null means no side/anchor can admit it.
 *
 * Width is clamped to the frame; the host must measure at the returned width. [gapPx] is the gap
 * between panel and trigger; [marginPx] is a frame-edge margin. The result never uses logical
 * gravity: convert its physical coordinates exactly once at the platform window boundary.
 */
object NativeToolbarPopupPlacement {
    fun plan(
        anchor: NativeToolbarPopupBounds,
        frame: NativeToolbarPopupBounds,
        desiredWidth: Int,
        preferred: NativeToolbarPopupSide,
        minPanelHeight: Int,
        gapPx: Int = 0,
        marginPx: Int = 0,
        rtl: Boolean = false,
        horizontalAlignment: NativeToolbarPopupHorizontalAlignment = NativeToolbarPopupHorizontalAlignment.TRAILING,
    ): NativeToolbarPopupPlan? {
        require(desiredWidth > 0 && minPanelHeight > 0 && gapPx >= 0 && marginPx >= 0)
        if (anchor.width == 0 || anchor.height == 0 || frame.width == 0 || frame.height == 0 ||
            anchor.left >= frame.right || anchor.right <= frame.left ||
            anchor.top >= frame.bottom || anchor.bottom <= frame.top) return null
        // Long arithmetic makes collapsed margins and synthetic extreme coordinates safe.
        val frameLeft = frame.left.toLong() + marginPx
        val frameRight = frame.right.toLong() - marginPx
        val frameTop = frame.top.toLong() + marginPx
        val frameBottom = frame.bottom.toLong() - marginPx
        if (frameRight <= frameLeft || frameBottom <= frameTop) return null
        val aboveEdge = minOf(anchor.top.toLong() - gapPx, frameBottom)
        val belowEdge = maxOf(anchor.bottom.toLong() + gapPx, frameTop)
        val above = (aboveEdge - frameTop).coerceAtLeast(0)
        val below = (frameBottom - belowEdge).coerceAtLeast(0)
        val preferredCapacity = if (preferred == NativeToolbarPopupSide.ABOVE) above else below
        val otherCapacity = if (preferred == NativeToolbarPopupSide.ABOVE) below else above
        val side = when {
            preferredCapacity >= minPanelHeight -> preferred
            otherCapacity >= minPanelHeight -> if (preferred == NativeToolbarPopupSide.ABOVE)
                NativeToolbarPopupSide.BELOW else NativeToolbarPopupSide.ABOVE
            else -> return null
        }
        val width = minOf(desiredWidth.toLong(), frameRight - frameLeft)
        val trailing = if (rtl) anchor.left.toLong() else anchor.right.toLong() - width
        val leading = if (rtl) anchor.right.toLong() - width else anchor.left.toLong()
        val maxLeft = frameRight - width
        // Ordinary toolbar stays trailing. Opt-in point origin uses adjacent logical leading
        // where it fits, then trailing, then frame clamp. No default context geometry changes.
        val desiredLeft = if (horizontalAlignment == NativeToolbarPopupHorizontalAlignment.ADJACENT_POINT) {
            when {
                leading in frameLeft..maxLeft -> leading
                trailing in frameLeft..maxLeft -> trailing
                else -> leading
            }
        } else trailing
        val left = desiredLeft.coerceIn(frameLeft, maxLeft).toInt()
        val maximum = if (side == NativeToolbarPopupSide.ABOVE) above else below
        val edge = if (side == NativeToolbarPopupSide.ABOVE) aboveEdge else belowEdge
        return NativeToolbarPopupPlan(side, maximum.toInt(), width.toInt(), left, edge.toInt(), anchor)
    }
}
