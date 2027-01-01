package smallthingz.ui.components

import org.junit.Assert.*
import org.junit.Test

class NativeRetainedHeightMotionTest {
    @Test fun retargetAtSameFrameHasNoJumpAndReversalRetainsPresentedHeight() {
        val m = NativeRetainedHeightMotion(false)
        m.measure(128)
        m.measure(128, true)
        m.frame(1_000_000_000, 1f)
        m.frame(1_110_000_000, 1f)
        val before = m.height
        assertTrue(before in 1 until 128)
        m.measure(260, true)
        assertEquals(before, m.height)
        m.frame(1_110_000_000, 1f)
        assertEquals(before, m.height)
        m.frame(1_126_000_000, 1f)
        assertTrue(m.height >= before)
        val grow = m.height
        m.measure(48, true)
        assertEquals(grow, m.height)
        m.frame(1_126_000_000, 1f)
        assertEquals(grow, m.height)
        m.measure(48, false)
        val reverse = m.height
        assertEquals(grow, reverse)
        assertTrue(m.present)
        m.frame(1_142_000_000, 0f)
        assertEquals(0, m.height)
        assertFalse(m.running)
        assertFalse(m.present)
    }

    @Test fun expandedRemeasureAnimatesButInitialAndExplicitSettleAreImmediate() {
        val m = NativeRetainedHeightMotion(true)
        m.measure(100)
        assertEquals(100, m.height)
        assertFalse(m.running)
        m.measure(180)
        assertEquals(100, m.height)
        assertTrue(m.running)
        m.frame(10, 1f)
        m.frame(50_000_010, 1f)
        assertTrue(m.height in 101 until 180)
        m.settle()
        assertEquals(180, m.height)
        assertFalse(m.running)
        m.measure(90)
        assertEquals(180, m.height)
        m.frame(90_000_010, 0f)
        assertEquals(90, m.height)
        assertTrue(m.present)
    }
}
