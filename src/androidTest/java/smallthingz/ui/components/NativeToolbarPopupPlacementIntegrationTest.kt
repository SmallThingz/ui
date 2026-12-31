package smallthingz.ui.components

import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Neutral actual attached popup fixture, not an application or BrowserChrome clone. */
@RunWith(AndroidJUnit4::class)
class NativeToolbarPopupPlacementIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun attachedToolbarPopupStaysAdjacentAcrossEdgesInsetsRtlAndOverflowScroll() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var root: FrameLayout
        lateinit var inset: FrameLayout
        lateinit var anchor: View
        var popup: PopupWindow? = null
        var taps = 0
        try {
            onMain {
                root = FrameLayout(activity)
                inset = FrameLayout(activity)
                root.addView(inset, FrameLayout.LayoutParams(-1, -1).apply {
                    setMargins(dp(root, 12), dp(root, 18), dp(root, 16), dp(root, 20))
                })
                anchor = Button(activity).apply { text = "More" }
                inset.addView(anchor, FrameLayout.LayoutParams(dp(inset, 64), dp(inset, 48), Gravity.TOP or Gravity.END))
                activity.setContentView(root)
            }
            awaitLayout(anchor)
            for (side in listOf(NativeToolbarPopupSide.BELOW, NativeToolbarPopupSide.ABOVE)) {
                for (rtl in listOf(false, true)) {
                    onMain {
                        inset.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                        anchor.layoutParams = FrameLayout.LayoutParams(dp(inset, 64), dp(inset, 48),
                            (if (side == NativeToolbarPopupSide.ABOVE) Gravity.BOTTOM else Gravity.TOP) or Gravity.END)
                    }
                    instrumentation.waitForIdleSync()
                    awaitLayout(anchor)
                    for (overflow in listOf(false, true)) {
                        lateinit var scroll: ScrollView
                        lateinit var finalRow: Button
                        lateinit var expected: NativeToolbarPopupPosition
                        lateinit var plan: NativeToolbarPopupPlan
                        onMain {
                            val frame = bounds(inset)
                            val visible = Rect().also(anchor::getWindowVisibleDisplayFrame)
                            // Actual nested inset host and actual current window visible frame, not a fabricated origin.
                            val allowed = NativeToolbarPopupBounds(maxOf(frame.left, visible.left),
                                maxOf(frame.top, visible.top), minOf(frame.right, visible.right), minOf(frame.bottom, visible.bottom))
                            val trigger = bounds(anchor)
                            val gap = dp(anchor, 4)
                            plan = requireNotNull(NativeToolbarPopupPlacement.plan(trigger, allowed, dp(anchor, 192),
                                side, dp(anchor, 48), gapPx = gap, rtl = rtl))
                            assertEquals(side, plan.side)
                            val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                            val rowHeight = dp(anchor, 48)
                            val count = if (overflow) plan.maxHeight / rowHeight + 2 else 2
                            repeat(count) { i ->
                                val row = Button(activity).apply {
                                    text = "Fixture action $i"
                                    setOnClickListener { if (i == count - 1) taps++ }
                                }
                                rows.addView(row, LinearLayout.LayoutParams(-1, dp(row, 48)))
                                if (i == count - 1) finalRow = row
                            }
                            scroll = ScrollView(activity).apply { addView(rows, FrameLayout.LayoutParams(-1, -2)) }
                            scroll.measure(View.MeasureSpec.makeMeasureSpec(plan.width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(plan.maxHeight, View.MeasureSpec.AT_MOST))
                            expected = plan.place(scroll.measuredHeight)
                            if (overflow) assertEquals(plan.maxHeight, scroll.measuredHeight)
                            popup = PopupWindow(scroll, plan.width, scroll.measuredHeight, true).apply {
                                setBackgroundDrawable(ColorDrawable(Color.WHITE))
                                isOutsideTouchable = true
                                // Fitted physical offset relative to the real anchor's lower-left corner.
                                showAsDropDown(anchor, expected.bounds.left - trigger.left,
                                    expected.bounds.top - trigger.bottom, Gravity.LEFT)
                            }
                        }
                        awaitLayout(scroll)
                        onMain {
                            val actual = bounds(scroll)
                            val target = bounds(anchor)
                            assertEquals(expected.bounds, actual)
                            assertEquals(if (side == NativeToolbarPopupSide.ABOVE) 1f else 0f, expected.pivotY, 0f)
                            if (side == NativeToolbarPopupSide.ABOVE) assertTrue(actual.bottom <= target.top)
                            else assertTrue(actual.top >= target.bottom)
                            if (rtl) assertEquals(target.left, actual.left) else assertEquals(target.right, actual.right)
                            if (overflow) {
                                assertTrue("Actual panel must scroll", scroll.getChildAt(0).height > scroll.height)
                                scroll.scrollTo(0, scroll.getChildAt(0).height - scroll.height)
                            }
                        }
                        instrumentation.waitForIdleSync()
                        val tap = arrayOfNulls<NativeToolbarPopupBounds>(1)
                        onMain {
                            val last = bounds(finalRow)
                            val panel = bounds(scroll)
                            assertTrue("Final row visible and actionable", last.top >= panel.top && last.bottom <= panel.bottom)
                            tap[0] = last
                        }
                        var before = 0
                        onMain { before = taps }
                        val hit = requireNotNull(tap[0])
                        val down = SystemClock.uptimeMillis()
                        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                            val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                                (hit.left + hit.right) / 2f, (hit.top + hit.bottom) / 2f, 0).apply {
                                source = InputDevice.SOURCE_TOUCHSCREEN
                            }
                            try { instrumentation.sendPointerSync(ev) } finally { ev.recycle() }
                        }
                        instrumentation.waitForIdleSync()
                        onMain {
                            assertEquals(before + 1, taps)
                            popup?.dismiss(); popup = null
                        }
                    }
                }
            }
            onMain { assertEquals(8, taps) }
        } finally {
            onMain { popup?.dismiss(); activity.finish() }
        }
    }

    private fun dp(view: View, value: Int) = (view.resources.displayMetrics.density * value + .5f).toInt()
    private fun bounds(view: View): NativeToolbarPopupBounds {
        val location = IntArray(2).also(view::getLocationOnScreen)
        return NativeToolbarPopupBounds(location[0], location[1], location[0] + view.width, location[1] + view.height)
    }
    private fun onMain(body: () -> Unit) {
        var result: Result<Unit>? = null
        instrumentation.runOnMainSync { result = runCatching(body) }
        checkNotNull(result).getOrThrow()
    }
    private fun awaitLayout(view: View) {
        val ready = CountDownLatch(1)
        val listener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) ready.countDown()
        }
        onMain {
            if (view.isLaidOut && !view.isLayoutRequested && view.width > 0 && view.height > 0) ready.countDown()
            else view.addOnLayoutChangeListener(listener)
        }
        try { assertTrue("Actual attached view layout", ready.await(5, TimeUnit.SECONDS)) }
        finally { onMain { view.removeOnLayoutChangeListener(listener) } }
    }
}
