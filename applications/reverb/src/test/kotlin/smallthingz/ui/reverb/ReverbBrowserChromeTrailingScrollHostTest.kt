package smallthingz.ui.reverb

import android.app.Activity
import android.app.Application
import android.graphics.Rect
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Actual shared ScrollView layout, with a synthetic fixed-height child.
 * This host fixture does not pretend to be an attached PopupWindow. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class ReverbBrowserChromeTrailingScrollHostTest {
    @Test fun pressPlacementTracksFingerAndStaysInVisibleFrame() {
        val frame = Rect(50, 80, 410, 680)
        for (x in listOf(51, 230, 409)) for (y in listOf(81, 350, 390, 679)) {
            val p = requireNotNull(browserPressPlacement(frame, x, y, 8, 280, 18))
            assertTrue(p.left >= 58 && p.left + p.width <= 402)
            if (x == 230) assertEquals(x, p.left + p.width / 2)
            assertEquals(y >= 380, p.above)
            assertTrue(if (p.above) p.edge < y else p.edge > y)
            assertTrue(p.top(p.maxHeight) >= 88 && p.top(p.maxHeight) + p.maxHeight <= 672)
        }
        assertNull(browserPressPlacement(Rect(0, 0, 14, 14), 7, 7, 8, 280, 18))
    }

    @Test fun overflowFollowsActualAnchorAndVisibleFrame() {
        val frame = Rect(10, 20, 370, 640)
        for (rtl in listOf(false, true)) for (bottom in listOf(false, true)) {
            val anchor = Rect(if (rtl) 14 else 318, if (bottom) 580 else 26,
                if (rtl) 62 else 366, if (bottom) 628 else 74)
            val p = requireNotNull(browserOverflowPlacement(frame, anchor, rtl, 8, 280))
            assertEquals(bottom, p.above)
            assertEquals(280, p.width)
            assertEquals(if (rtl) 18 else 82, p.left)
            assertEquals(if (bottom) 580 else 28, p.edge)
            assertEquals(if (bottom) p.edge - 120 else p.edge, p.top(120))
            val y = p.top(p.maxHeight)
            assertTrue(y >= 28 && y + p.maxHeight <= 632)
        }
        assertNull(browserOverflowPlacement(Rect(0, 0, 12, 12), Rect(0, 0, 8, 8), false, 8, 280))
    }

    @Test fun explicitDownwardOverflowKeepsTopStripWithoutChangingDefault() {
        val frame = Rect(10, 20, 370, 640)
        for (rtl in listOf(false, true)) for (bottom in listOf(false, true)) {
            val anchor = Rect(if (rtl) 14 else 318, if (bottom) 580 else 26,
                if (rtl) 62 else 366, if (bottom) 628 else 74)
            val p = requireNotNull(browserOverflowPlacement(frame, anchor, rtl, 8, 280,
                ReverbBrowserOverflowPolicy.DOWNWARD))
            assertFalse(p.above)
            assertEquals(280, p.width)
            assertEquals(if (rtl) 18 else 82, p.left)
            assertEquals(if (bottom) 28 else 82, p.edge)
            assertEquals(p.edge, p.top(120))
            assertTrue(p.top(p.maxHeight) >= 28 && p.top(p.maxHeight) + p.maxHeight <= 632)
        }
        val short = requireNotNull(browserOverflowPlacement(Rect(10, 20, 370, 120),
            Rect(318, 26, 366, 68), false, 8, 280, ReverbBrowserOverflowPolicy.DOWNWARD))
        assertEquals(28, short.edge)
        assertEquals(84, short.maxHeight)
        assertFalse(short.above)
    }

    @Test fun fixedStripKeepsFirstRowAndIntentionalScroll() {
        val context = RuntimeEnvironment.getApplication()
        val body = View(context).apply { minimumHeight = 500 }
        val strip = android.widget.LinearLayout(context).apply {
            addView(View(context), android.widget.LinearLayout.LayoutParams(48, 48))
        }
        val scroll = ReverbBrowserChromeTrailingScroll(context, body, false) { true }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        val view = ReverbBrowserChromeMenuViewport(context, scroll, strip)
        fun layout(height: Int) {
            view.measure(View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            assertEquals(48, strip.height)
            assertTrue(strip.bottom <= view.height)
        }
        view.position(true)
        layout(220)
        assertEquals(0, scroll.scrollY)
        assertEquals(view.height, strip.bottom)
        scroll.scrollTo(0, 70)
        layout(180)
        assertEquals(70, scroll.scrollY)
        scroll.scrollTo(0, body.height - scroll.height)
        layout(140)
        assertEquals(body.height - scroll.height, scroll.scrollY)
        view.position(false)
        layout(140)
        assertEquals(0, strip.top)
        assertEquals(strip.bottom, scroll.top)
    }

    @Test fun actualScrollLayoutRetainsOnlyOldTrailingEdgeAcrossFitAndOverflow() {
        val context = RuntimeEnvironment.getApplication()
        val body = View(context).apply { minimumHeight = 300 }
        var live = true
        val scroll = ReverbBrowserChromeTrailingScroll(context, body, true) { live }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        fun layout(height: Int) {
            scroll.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            scroll.layout(0, 0, 320, height)
            assertEquals(300, body.height)
        }
        layout(400)
        assertEquals(0, scroll.scrollY)
        layout(200)
        assertEquals(100, scroll.scrollY)
        layout(120)
        assertEquals(180, scroll.scrollY)
        scroll.scrollTo(0, 0)
        layout(100)
        assertEquals(0, scroll.scrollY)
        scroll.scrollTo(0, 200)
        layout(400)
        assertEquals(0, scroll.scrollY)
        layout(180)
        assertEquals(120, scroll.scrollY)
        // Owner loss refuses any reflow, even at the previous edge.
        live = false
        layout(100)
        assertNotEquals(200, scroll.scrollY)
        live = true
        scroll.scrollTo(0, 200)
        scroll.retireTrailingEdge()
        layout(80)
        assertNotEquals(220, scroll.scrollY)
    }

    @Test fun topNavigationNeverAcquiresTrailingRule() {
        val context = RuntimeEnvironment.getApplication()
        val body = View(context).apply { minimumHeight = 300 }
        val scroll = ReverbBrowserChromeTrailingScroll(context, body, false) { true }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        for (height in listOf(400, 140)) {
            scroll.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            scroll.layout(0, 0, 320, height)
            assertEquals(0, scroll.scrollY)
        }
    }

    @Test fun queuedInitialRevealYieldsToActualDispatchedInput() {
        // Use the existing Activity + visible + manual layout + paused looper
        // host mechanism. The positive control proves the queued callback
        // actually ran; the negative lanes dispatch input before that idle.
        for (input in listOf("none", "touch", "key", "wheel", "accessibility")) {
            val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
            val activity = controller.get()
            val host = FrameLayout(activity)
            activity.setContentView(host)
            controller.windowFocusChanged(true)
            val body = View(activity).apply { minimumHeight = 300 }
            val scroll = ReverbBrowserChromeTrailingScroll(activity, body, true) { true }
            scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
            // Keep the scroll viewport fixed through the Activity's real traversal.
            host.addView(scroll, FrameLayout.LayoutParams(320, 140))
            try {
                host.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(140, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 320, 140)
                assertTrue(scroll.isAttachedToWindow)
                assertEquals(160, body.height - scroll.height)
                scroll.scrollTo(0, 0)
                scroll.revealInitially()
                assertEquals(0, scroll.scrollY)
                when (input) {
                    "touch" -> {
                        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL)) {
                            val event = MotionEvent.obtain(10, 10, action, 10f, 10f, 0)
                            try { scroll.dispatchTouchEvent(event) } finally { event.recycle() }
                        }
                    }
                    "key" -> scroll.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT))
                    "wheel" -> {
                        // A zero-delta mouse scroll is intentionally harmless,
                        // but still an intervening dispatched user-input event.
                        val event = MotionEvent.obtain(10, 10, MotionEvent.ACTION_SCROLL, 10f, 10f, 0)
                        event.source = InputDevice.SOURCE_MOUSE
                        try { scroll.dispatchGenericMotionEvent(event) } finally { event.recycle() }
                    }
                    "accessibility" -> scroll.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null)
                }
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals("$input viewport", 140, scroll.height)
                assertEquals("$input content", 300, body.height)
                assertEquals("$input overflow", 160, body.height - scroll.height)
                assertEquals(input, if (input == "none") 160 else 0, scroll.scrollY)
            } finally {
                scroll.retireTrailingEdge()
                host.removeAllViews()
                controller.pause().stop().destroy()
            }
        }
    }
}
