package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeCenteredTopBarWidthHostTest {
    @Test fun ordinaryAndRetainedNarrowSlotsKeepRealActionBoundsAndOwners() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        // This synthetic base Activity has no application manifest setting
        // supportsRtl; admit native View direction resolution explicitly.
        activity.applicationInfo.flags = activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        try {
            val root = FrameLayout(activity)
            activity.setContentView(root)
            owner.windowFocusChanged(true)
            val palette = NativeColorScheme.fallback(false)
            val calls = mutableListOf<String>()
            fun action(name: String) = NativeTopBarAction(activity, 1f, { root }, name,
                initialTint = palette.ink).apply {
                setActionOwnerKey(name)
                bindAction(1f, true, palette.ink, palette.ink) { calls += name }
            }
            val navigation = action("Back")
            val done = action("Done")
            val title = NaturalTitle(activity)
            val bar = NativeCenteredTopBarLayout(activity, 1f, navigation, title, done,
                useCompactActions = true)
            root.addView(bar)
            root.measure(exact(360), exact(640))
            root.layout(0, 0, 360, 640)
            val navLeaf = navigation.visual
            val doneLeaf = done.visual
            assertTrue(navLeaf.isAttachedToWindow && doneLeaf.isAttachedToWindow)

            fun layout(width: Int) {
                bar.measure(exact(width), exact(66))
                bar.layout(0, 0, width, 66)
            }

            fun verify(width: Int, rtl: Boolean) {
                layout(width)
                assertSame(navLeaf, navigation.visual)
                assertSame(doneLeaf, done.visual)
                assertEquals(width, bar.width)
                val left = if (rtl) done else navigation
                val right = if (rtl) navigation else done
                assertTrue("disjoint actual outer action rectangles, width=$width rtl=$rtl",
                    left.left >= 0 && left.right <= right.left && right.right <= width)
                assertTrue("title constrained to the middle slot, width=$width rtl=$rtl",
                    title.left >= left.right && title.right <= right.left)
                for (action in listOf(navigation, done)) {
                    val hit = action.hitBounds()
                    assertTrue("native painted/hit bounds inside its own slot",
                        hit.left >= action.left && hit.left + hit.width <= action.right &&
                            hit.top >= action.top && hit.top + hit.height <= action.bottom)
                    assertEquals(action.width, action.visual.width)
                }
                if (width == 320) {
                    assertEquals(14, left.left); assertEquals(60, left.right)
                    assertEquals(260, right.left); assertEquals(306, right.right)
                    assertEquals(110, title.left); assertEquals(210, title.right)
                    assertEquals(46, navigation.width); assertEquals(46, done.width)
                } else if (width == 100) {
                    assertEquals(4, left.left); assertEquals(50, left.right)
                    assertEquals(50, right.left); assertEquals(96, right.right)
                } else {
                    // No decorative inset while target size itself is constrained.
                    assertEquals(0, left.left); assertEquals(width, right.right)
                    assertEquals(width / 2, navigation.width)
                    assertEquals(width - navigation.width, done.width)
                }
                // Native Android parent dispatch, not direct callback invocation.
                // At 0/1px no physically usable target is invented.
                if (width >= 60) {
                    val before = calls.size
                    for (action in listOf(navigation, done)) {
                        val hit = action.hitBounds()
                        tap(bar, hit.left + hit.width / 2f, hit.top + hit.height / 2f)
                    }
                    assertEquals(listOf("Back", "Done"), calls.drop(before))
                }
            }

            for (rtl in listOf(false, true)) {
                bar.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                assertEquals(if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR, bar.layoutDirection)
                for (width in listOf(320, 100, 90, 60, 1, 0, 320)) verify(width, rtl)
            }
        } finally {
            owner.pause().stop().destroy()
        }
    }

    private class NaturalTitle(context: Context) : View(context) {
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(100, w), resolveSize(24, h))
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    private fun tap(target: View, x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        for (kind in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), kind, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { target.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }
}
