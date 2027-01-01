package smallthingz.ui.components

import android.app.Activity
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rAU-w320dp-h640dp-mdpi")
class NativeToolbarContentActionOwnerTest {
    @Test fun semanticOwnerChangeRetiresOldPressWithoutReplacingFocusOrLatestAction() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val activity = activityController.get()
            val root = FrameLayout(activity)
            activity.setContentView(root)
            activityController.windowFocusChanged(true)
            val density = activity.resources.displayMetrics.density
            val action = NativeToolbarContentAction(activity, View(activity), "Selection", root,
                density, 48f, Color.BLACK, standaloneAccessibility = true)
            root.addView(action, FrameLayout.LayoutParams(48,48))
            root.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
            root.layout(0,0,320,640)
            val calls = mutableListOf<String>()
            fun bind(value: String) = action.bindAction(density, 48f, Color.BLACK) { calls += value }
            fun press(kind: Int, down: Long) {
                val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), kind, 24f,24f,0)
                try { action.dispatchTouchEvent(e) } finally { e.recycle() }
                shadowOf(Looper.getMainLooper()).idle()
            }
            fun down(): Long = SystemClock.uptimeMillis().also { press(MotionEvent.ACTION_DOWN,it) }
            fun up(t: Long) = press(MotionEvent.ACTION_UP,t)
            action.setActionOwnerKey("selection-A")
            bind("A")
            assertTrue(action.requestFocusFromTouch())
            val old = down()
            action.setActionOwnerKey("selection-B")
            bind("B")
            assertTrue(action.isFocused)
            up(old)
            assertTrue(calls.isEmpty())
            val same = down()
            action.setActionOwnerKey("selection-B")
            bind("B-latest")
            up(same)
            assertEquals(listOf("B-latest"), calls)
            val cancelled = down()
            action.cancelInput()
            up(cancelled)
            assertTrue(action.isFocused)
            assertEquals(listOf("B-latest"), calls)
            val disabled = down()
            action.isEnabled = false
            up(disabled)
            assertFalse(action.performClick())
            action.isEnabled = true
            action.cancelInput()
            action.visibility = View.GONE
            assertFalse(action.performClick())
            action.visibility = View.VISIBLE
            up(down())
            assertEquals(listOf("B-latest", "B-latest"), calls)
            assertSame(action, root.getChildAt(0))
        } finally { activityController.pause().stop().destroy() }
    }
}
