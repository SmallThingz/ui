package smallthingz.ui.reverb

import org.junit.Assert.*
import org.junit.Test

class ReverbBrowserChromeTrailingEdgeTest {
    @Test fun fitToOverflowAndRepeatedActualReflowsPreserveTheTrailingEdge() {
        val edge = ReverbBrowserChromeTrailingEdge()
        // First layout is not a reflow; ordinary initial reveal is separate.
        edge.prepare(0, false)
        assertFalse(edge.laidOut(200, 400, 300))
        assertTrue(edge.takeInitial())
        assertFalse(edge.takeInitial())
        edge.prepare(0, false)
        // A second callback must not replace the older actual-edge decision.
        edge.prepare(87, false)
        assertTrue(edge.laidOut(200, 200, 300))
        edge.prepare(100, false)
        assertTrue(edge.laidOut(200, 120, 300))
        edge.prepare(180, false)
        assertTrue(edge.laidOut(100, 120, 400))
        edge.prepare(280, false)
        assertFalse(edge.laidOut(100, 120, 400)) // unchanged geometry
    }

    @Test fun manualAwayAndNewInputNeverResetPreparedScroll() {
        val edge = ReverbBrowserChromeTrailingEdge()
        edge.laidOut(200, 200, 300)
        edge.prepare(20, false)
        assertFalse(edge.laidOut(200, 120, 300))
        // User input after the old edge has been sampled wins.
        edge.prepare(180, false)
        edge.input()
        edge.prepare(180, false)
        assertFalse(edge.laidOut(200, 100, 300))
        assertFalse(edge.takeInitial())
        // An active gesture at the edge does not admit retention.
        edge.prepare(200, true)
        assertFalse(edge.laidOut(200, 80, 300))
        // A subsequent independently observed trailing edge can retain again.
        edge.prepare(220, false)
        assertTrue(edge.laidOut(200, 60, 300))
    }

    @Test fun retirementInvalidatesInitialAndAnyLaterLayout() {
        val edge = ReverbBrowserChromeTrailingEdge()
        edge.laidOut(200, 400, 300)
        edge.prepare(0, false)
        edge.retire()
        assertFalse(edge.takeInitial())
        assertFalse(edge.laidOut(200, 200, 300))
        edge.prepare(100, false)
        assertFalse(edge.laidOut(200, 100, 300))
    }
}
