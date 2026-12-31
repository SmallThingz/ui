package smallthingz.ui.components

import android.content.Intent
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import smallthingz.ui.unit.Density

/** Real popup focus handoff, input, fixed strip and owned retirement. No product browser or data. */
@RunWith(AndroidJUnit4::class)
class NativeToolbarPopupHostIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun attachedHostRetainsAdjacentStripScrollsAndAdmitsOneFocusedActionOrCancels() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var root: FrameLayout
        lateinit var anchor: Button
        var host: NativeToolbarPopupHost? = null
        var accepted = 0
        var retired = 0
        try {
            onMain {
                root = FrameLayout(activity)
                anchor = Button(activity).apply { text = "Toolbar" }
                root.addView(anchor, FrameLayout.LayoutParams(dp(anchor, 64), dp(anchor, 48), Gravity.TOP or Gravity.END))
                activity.setContentView(root)
            }
            await { anchor.isLaidOut && anchor.hasWindowFocus() }
            for ((index, side) in listOf(NativeToolbarPopupSide.BELOW, NativeToolbarPopupSide.ABOVE,
                NativeToolbarPopupSide.BELOW, NativeToolbarPopupSide.ABOVE, NativeToolbarPopupSide.BELOW).withIndex()) {
                onMain {
                    anchor.layoutParams = FrameLayout.LayoutParams(dp(anchor, 64), dp(anchor, 48),
                        (if (side == NativeToolbarPopupSide.ABOVE) Gravity.BOTTOM else Gravity.TOP) or Gravity.END)
                }
                instrumentation.waitForIdleSync()
                await { anchor.isLaidOut && !anchor.isLayoutRequested && anchor.hasWindowFocus() }
                lateinit var content: LinearLayout
                lateinit var strip: Button
                lateinit var scroll: ScrollView
                lateinit var last: Button
                lateinit var admitted: NativeToolbarPopupHost
                var current = true
                var cancellations = 0
                var downs = 0
                onMain {
                    content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    scroll = ScrollView(activity)
                    val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    val rowHeight = dp(anchor, 48)
                    val count = root.height / rowHeight + 3
                    repeat(count) { i ->
                        val row = Button(activity).apply { text = "Synthetic action $i" }
                        rows.addView(row, LinearLayout.LayoutParams(-1, rowHeight))
                        if (i == count - 1) last = row
                    }
                    scroll.addView(rows, FrameLayout.LayoutParams(-1, -2))
                    strip = Button(activity).apply { text = "Fixed actions" }
                    content.addView(strip, LinearLayout.LayoutParams(-1, rowHeight))
                    content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
                    admitted = NativeToolbarPopupHost(anchor, content, Density(anchor.resources.displayMetrics.density),
                        NativeColorScheme.fallback(false), NativeAnchoredMenuRecipe.Default,
                        preferredSide = { side }, desiredWidthPx = { dp(anchor, 224) },
                        minimumPanelHeightPx = { dp(anchor, 112) }, gapPx = dp(anchor, 4),
                        canUse = { current }, onPlacement = { placement ->
                            content.removeView(strip)
                            content.addView(strip, if (placement == NativeToolbarPopupSide.ABOVE) content.childCount else 0,
                                LinearLayout.LayoutParams(-1, rowHeight))
                        }, onRetired = { retired++ })
                    host = admitted
                    last.setOnTouchListener { _, event ->
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) downs++
                        if (event.actionMasked == MotionEvent.ACTION_CANCEL) cancellations++
                        false
                    }
                    last.setOnClickListener {
                        assertTrue(admitted.acceptAction {
                            assertTrue("Actual owner focus before action", anchor.hasWindowFocus())
                            accepted++
                        })
                        assertFalse("No second action for one popup", admitted.acceptAction { fail("duplicate action") })
                        if (index == 2) {
                            // Exact action accepted, then route retired before posted focus delivery.
                            current = false
                            admitted.close()
                        }
                    }
                    assertTrue(admitted.show())
                }
                await { content.isLaidOut && content.hasWindowFocus() && scroll.height > 0 }
                onMain {
                    val anchorRect = bounds(anchor)
                    val stripRect = bounds(strip)
                    val scrollRect = bounds(scroll)
                    assertTrue(scroll.getChildAt(0).height > scroll.height)
                    if (side == NativeToolbarPopupSide.ABOVE) {
                        assertTrue(stripRect.bottom <= anchorRect.top && stripRect.top >= scrollRect.bottom)
                    } else {
                        assertTrue(stripRect.top >= anchorRect.bottom && stripRect.bottom <= scrollRect.top)
                    }
                    scroll.scrollTo(0, scroll.getChildAt(0).height - scroll.height)
                }
                await { val r = bounds(last); val p = bounds(scroll); r.top >= p.top && r.bottom <= p.bottom }
                // Wait for normal panel entry animation so the painted and input regions agree.
                await {
                        var v: View? = content
                        while (v != null && v !is NativeAnchoredMenuPanel) v = v.parent as? View
                    v != null && v.scaleX == 1f && v.alpha == 1f
                }
                onMain {
                    val gate = inputGate(content)
                    val panel = bounds(gate)
                    val target = bounds(last)
                    val x = (target.left + target.right) / 2f - panel.left
                    val y = (target.top + target.bottom) / 2f - panel.top
                    val before = accepted
                    // Exercise real attached gate with Android-obscured flags (not a claim
                    // that UiAutomation produced a hostile overlay). A blocked DOWN cannot
                    // later acquire an unobscured UP. An obscured UP cancels its held child.
                    val first = SystemClock.uptimeMillis()
                    flagged(gate, first, MotionEvent.ACTION_DOWN, x, y, MotionEvent.FLAG_WINDOW_IS_OBSCURED)
                    flagged(gate, first, MotionEvent.ACTION_UP, x, y, 0)
                    assertEquals(0, downs)
                    val second = SystemClock.uptimeMillis()
                    flagged(gate, second, MotionEvent.ACTION_DOWN, x, y, 0)
                    flagged(gate, second, MotionEvent.ACTION_UP, x, y, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
                    assertEquals(1, downs)
                    assertEquals(1, cancellations)
                    assertEquals(before, accepted)
                    if (index == 3) {
                        // Disabled trigger invalidates a real held stream and retires.
                        val third = SystemClock.uptimeMillis()
                        flagged(gate, third, MotionEvent.ACTION_DOWN, x, y, 0)
                        anchor.isEnabled = false
                        admitted.refreshPlacement()
                        assertEquals(2, cancellations)
                        anchor.isEnabled = true
                    }
                }
                if (index == 4) {
                    // Actual owner detach retires open popup without delivering any command.
                    onMain { root.removeView(anchor) }
                } else if (index != 3) {
                    var hit: NativeToolbarPopupBounds? = null
                    onMain { hit = bounds(last) }
                    val r = requireNotNull(hit)
                    val down = SystemClock.uptimeMillis()
                    for (event in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), event,
                            (r.left + r.right) / 2f, (r.top + r.bottom) / 2f, 0).apply {
                            source = InputDevice.SOURCE_TOUCHSCREEN
                        }
                        try { instrumentation.sendPointerSync(ev) } finally { ev.recycle() }
                    }
                }
                await { retired == index + 1 }
                onMain {
                    assertFalse(admitted.isShowing)
                    assertEquals(minOf(index + 1, 2), accepted)
                    admitted.close()
                    assertEquals(index + 1, retired)
                    host = null
                }
            }
        } finally {
            onMain { host?.close(); activity.finish() }
        }
    }

    @Test fun pointPopupUsesActualOwnerOffsetAndRetiresWhenOwnerMoves() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var root: FrameLayout
        lateinit var anchor: FrameLayout
        lateinit var row: Button
        var host: NativeToolbarPopupHost? = null
        var retired = 0
        try {
            onMain {
                root = FrameLayout(activity)
                anchor = FrameLayout(activity).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
                root.addView(anchor, FrameLayout.LayoutParams(-1, -1).apply {
                    setMargins(dp(root, 16), dp(root, 20), dp(root, 18), dp(root, 24))
                })
                activity.setContentView(root)
            }
            await { anchor.isLaidOut && anchor.hasWindowFocus() }
            lateinit var point: NativeToolbarPopupPoint
            onMain {
                val owner = bounds(anchor)
                point = NativeToolbarPopupPoint(owner.left + owner.width / 3, owner.top + owner.height / 3)
                row = Button(activity).apply { text = "Synthetic point action" }
                host = NativeToolbarPopupHost(anchor, row, Density(anchor.resources.displayMetrics.density),
                    NativeColorScheme.fallback(false), NativeAnchoredMenuRecipe.Default,
                    preferredSide = { NativeToolbarPopupSide.BELOW }, desiredWidthPx = { dp(anchor, 144) },
                    minimumPanelHeightPx = { dp(anchor, 64) }, gapPx = dp(anchor, 4),
                    canUse = { true }, placementPoint = { point }, onRetired = { retired++ })
                assertTrue(requireNotNull(host).show())
            }
            await { row.isLaidOut && row.hasWindowFocus() }
            await {
                var v: View? = row
                while (v != null && v !is NativeAnchoredMenuPanel) v = v.parent as? View
                v != null && v.scaleX == 1f && v.alpha == 1f
            }
            onMain {
                var v: View? = row
                while (v != null && v !is NativeAnchoredMenuPanel) v = v.parent as? View
                val rect = bounds(requireNotNull(v))
                assertEquals(point.x, rect.left)
                assertEquals(point.y + 1 + dp(anchor, 4), rect.top)
                anchor.translationY = dp(anchor, 5).toFloat()
                requireNotNull(host).refreshPlacement()
                assertFalse(requireNotNull(host).isShowing)
                assertEquals(1, retired)
                anchor.translationY = 0f
            }
            await { anchor.hasWindowFocus() }
            var dispatched = 0
            onMain {
                val owner = bounds(anchor)
                point = NativeToolbarPopupPoint(owner.left + owner.width / 3, owner.top + owner.height / 3)
                row = Button(activity).apply { text = "Stale accepted fixture" }
                host = NativeToolbarPopupHost(anchor, row, Density(anchor.resources.displayMetrics.density),
                    NativeColorScheme.fallback(false), NativeAnchoredMenuRecipe.Default,
                    preferredSide = { NativeToolbarPopupSide.BELOW }, desiredWidthPx = { dp(anchor, 144) },
                    minimumPanelHeightPx = { dp(anchor, 64) }, canUse = { true },
                    placementPoint = { point }, onRetired = { retired++ })
                row.setOnClickListener {
                    assertTrue(requireNotNull(host).acceptAction { dispatched++ })
                    // Mutation occurs in the admitted action's actual input stack, before posted focus delivery.
                    anchor.translationY = dp(anchor, 6).toFloat()
                }
                assertTrue(requireNotNull(host).show())
            }
            await { row.isLaidOut && row.hasWindowFocus() }
            await {
                var v: View? = row
                while (v != null && v !is NativeAnchoredMenuPanel) v = v.parent as? View
                v != null && v.scaleX == 1f && v.alpha == 1f
            }
            var hit: NativeToolbarPopupBounds? = null
            onMain { hit = bounds(row) }
            val r = requireNotNull(hit)
            val down = SystemClock.uptimeMillis()
            for (event in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), event,
                    (r.left + r.right) / 2f, (r.top + r.bottom) / 2f, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                try { instrumentation.sendPointerSync(ev) } finally { ev.recycle() }
            }
            await { retired == 2 }
            onMain { assertEquals(0, dispatched) }
        } finally { onMain { host?.close(); activity.finish() } }
    }

    private fun inputGate(content: View): View {
        var v: View? = content
        while (v != null && v !is NativeInputGate) v = v.parent as? View
        return requireNotNull(v)
    }
    private fun flagged(gate: View, down: Long, action: Int, x: Float, y: Float, flags: Int) {
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coordinates = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f })
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags)
        try { gate.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun dp(view: View, value: Int) = (view.resources.displayMetrics.density * value + .5f).toInt()
    private fun bounds(view: View): NativeToolbarPopupBounds {
        val location = IntArray(2).also(view::getLocationOnScreen)
        return NativeToolbarPopupBounds(location[0], location[1], location[0] + view.width, location[1] + view.height)
    }
    private fun onMain(action: () -> Unit) {
        var result: Result<Unit>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        checkNotNull(result).getOrThrow()
    }
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            var ready = false
            onMain { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        fail("Actual owned popup did not reach expected state")
    }
}
