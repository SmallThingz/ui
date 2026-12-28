package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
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
class NativeTopBarActionOwnerHostTest {
    @Test fun heldInputCannotCrossActionReplacementButSameOwnerKeepsInput() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = activityController.get()
        try {
            val root = FrameLayout(activity)
            activity.setContentView(root)
            activityController.windowFocusChanged(true)
            val light = NativeColorScheme.fallback(false)
            val dark = NativeColorScheme.fallback(true)
            val action = NativeTopBarAction(activity, 1f, { root }, "Select all",
                selectionWrapper = true, sharedSurface = true, initialTint = light.ink)
            root.addView(action, FrameLayout.LayoutParams(48, 48))
            root.measure(exact(360), exact(640))
            root.layout(0, 0, 360, 640)
            assertTrue(action.visual.isAttachedToWindow && action.visual.width > 0)
            var selectedAll = 0
            var deselectedAll = 0
            action.setActionOwnerKey("select-all")
            action.bindAction(1f, true, light.ink, light.ink) { selectedAll++ }
            val held = SystemClock.uptimeMillis()
            assertTrue(dispatch(action, held, MotionEvent.ACTION_DOWN))
            action.setActionOwnerKey("deselect-all")
            action.setDescription("Deselect all")
            action.bindAction(1f, true, light.ink, light.ink) { deselectedAll++ }
            dispatch(action, held, MotionEvent.ACTION_UP)
            assertEquals(0, selectedAll)
            assertEquals(0, deselectedAll)

            val stable = SystemClock.uptimeMillis()
            assertTrue(dispatch(action, stable, MotionEvent.ACTION_DOWN))
            action.setActionOwnerKey("deselect-all")
            action.bindAction(1f, true, dark.ink, dark.ink) { deselectedAll++ }
            dispatch(action, stable, MotionEvent.ACTION_UP)
            assertEquals("Theme-only rebind must retain the press", 1, deselectedAll)

            val leaf = action.visual
            leaf.isFocusableInTouchMode = true
            assertTrue(leaf.requestFocus())
            assertTrue(leaf.onKeyDown(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
            action.setActionOwnerKey("select-all")
            action.setDescription("Select all")
            action.bindAction(1f, true, dark.ink, dark.ink) { selectedAll++ }
            assertTrue("Semantic replacement does not move keyboard focus", leaf.isFocused)
            leaf.onKeyUp(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            assertEquals(0, selectedAll)
            assertTrue(leaf.onKeyDown(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
            leaf.onKeyUp(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            assertEquals(1, selectedAll)
        } finally {
            activityController.pause().stop().destroy()
        }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    private fun dispatch(action: NativeTopBarAction, downTime: Long, kind: Int): Boolean {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), kind,
            action.width / 2f, action.height / 2f, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        return try { action.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
