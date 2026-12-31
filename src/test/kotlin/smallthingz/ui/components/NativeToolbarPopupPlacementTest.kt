package smallthingz.ui.components

import org.junit.Assert.*
import org.junit.Test

class NativeToolbarPopupPlacementTest {
    private val frame = NativeToolbarPopupBounds(40, 80, 440, 800)
    private fun plan(anchor: NativeToolbarPopupBounds, side: NativeToolbarPopupSide, width: Int = 140,
                     rtl: Boolean = false, minimum: Int = 48) = NativeToolbarPopupPlacement.plan(
        anchor, frame, width, side, minimum, gapPx = 4, marginPx = 8, rtl = rtl)

    @Test fun topAndBottomUseTheAdjacentMeasuredEdgeRatherThanFullWindowCenter() {
        val top = requireNotNull(plan(NativeToolbarPopupBounds(350, 100, 410, 152), NativeToolbarPopupSide.BELOW))
        assertEquals(NativeToolbarPopupSide.BELOW, top.side)
        assertEquals(636, top.maxHeight)
        assertEquals(NativeToolbarPopupBounds(270, 156, 410, 300), top.place(144).bounds)
        assertEquals(0f, top.place(144).pivotY, 0f)
        val bottom = requireNotNull(plan(NativeToolbarPopupBounds(350, 720, 410, 772), NativeToolbarPopupSide.ABOVE))
        assertEquals(NativeToolbarPopupSide.ABOVE, bottom.side)
        assertEquals(628, bottom.maxHeight)
        assertEquals(NativeToolbarPopupBounds(270, 572, 410, 716), bottom.place(144).bounds)
        assertEquals(1f, bottom.place(144).pivotY, 0f)
        assertEquals(NativeToolbarPopupBounds(270, 88, 410, 716), bottom.place(bottom.maxHeight).bounds)
        assertThrows(IllegalArgumentException::class.java) { bottom.place(bottom.maxHeight + 1) }
    }

    @Test fun rtlTrailingAndWidePanelRespectTranslatedVisibleFrame() {
        val anchor = NativeToolbarPopupBounds(58, 720, 118, 772)
        val rtl = requireNotNull(plan(anchor, NativeToolbarPopupSide.ABOVE, rtl = true))
        assertEquals(NativeToolbarPopupBounds(58, 572, 198, 716), rtl.place(144).bounds)
        assertEquals(30f / 140f, rtl.place(144).pivotX, .00001f)
        val wide = requireNotNull(plan(anchor, NativeToolbarPopupSide.ABOVE, width = 500))
        assertEquals(384, wide.width)
        assertEquals(NativeToolbarPopupBounds(48, 572, 432, 716), wide.place(144).bounds)
    }

    @Test fun onlyFlipWhenPreferredCannotHoldUsablePanelAndRefuseTinyOrDetachedAnchor() {
        val top = NativeToolbarPopupBounds(80, 96, 120, 136)
        assertEquals(NativeToolbarPopupSide.BELOW, requireNotNull(plan(top, NativeToolbarPopupSide.ABOVE)).side)
        assertEquals(NativeToolbarPopupSide.ABOVE, requireNotNull(plan(top, NativeToolbarPopupSide.ABOVE, minimum = 1)).side)
        assertNull(plan(NativeToolbarPopupBounds(90, 360, 150, 420), NativeToolbarPopupSide.ABOVE, minimum = 500))
        assertNull(plan(NativeToolbarPopupBounds(0, 0, 20, 20), NativeToolbarPopupSide.BELOW))
        assertNull(plan(NativeToolbarPopupBounds(100, 100, 100, 100), NativeToolbarPopupSide.BELOW))
        assertNull(NativeToolbarPopupPlacement.plan(top, frame, 140, NativeToolbarPopupSide.BELOW, 48, marginPx = Int.MAX_VALUE))
    }
    @Test fun adjacentPointUsesLeadingThenTrailingAndDoesNotChangeToolbarDefault() {
        val point = NativeToolbarPopupBounds(200, 400, 201, 401)
        fun at(anchor: NativeToolbarPopupBounds, rtl: Boolean) = requireNotNull(NativeToolbarPopupPlacement.plan(
            anchor, frame, 140, NativeToolbarPopupSide.BELOW, 48, gapPx = 4, marginPx = 8,
            rtl = rtl, horizontalAlignment = NativeToolbarPopupHorizontalAlignment.ADJACENT_POINT)).place(144).bounds
        assertEquals(NativeToolbarPopupBounds(200, 405, 340, 549), at(point, false))
        assertEquals(NativeToolbarPopupBounds(61, 405, 201, 549), at(point, true))
        val right = NativeToolbarPopupBounds(405, 400, 406, 401)
        assertEquals(NativeToolbarPopupBounds(266, 405, 406, 549), at(right, false))
        assertEquals(NativeToolbarPopupBounds(61, 405, 201, 549),
            requireNotNull(plan(point, NativeToolbarPopupSide.BELOW)).place(144).bounds)
    }

}
