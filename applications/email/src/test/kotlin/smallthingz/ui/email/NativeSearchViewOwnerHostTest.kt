package smallthingz.ui.email

import android.app.Activity
import android.app.Application
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.components.NativeTopBarAction

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeSearchViewOwnerHostTest {
    @Test fun changingClearToDoneAndBackCannotRetargetAnInFlightGesture() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = activityController.get()
        try {
            val root = FrameLayout(activity)
            activity.setContentView(root)
            val search = NativeSearchView(activity)
            search.isIconified = false
            search.setQuery("first", false)
            root.addView(search.presentation, FrameLayout.LayoutParams(360, 60))
            activityController.windowFocusChanged(true)
            root.measure(exact(360), exact(640))
            root.layout(0, 0, 360, 640)

            val clear = descendants(search.presentation).filterIsInstance<NativeTopBarAction>()
                .single { it.isShown }
            assertTrue(search.presentation.hasWindowFocus())
            assertTrue(clear.width > 0 && clear.height > 0)
            val clearing = SystemClock.uptimeMillis()
            assertTrue(dispatch(clear, clearing, MotionEvent.ACTION_DOWN))
            search.setQuery(null, false)
            dispatch(clear, clearing, MotionEvent.ACTION_UP)
            assertFalse("Clearing text while held must not turn its release into Done", search.isIconified)
            assertTrue(search.query.isEmpty())

            val done = SystemClock.uptimeMillis()
            assertTrue(dispatch(clear, done, MotionEvent.ACTION_DOWN))
            search.setQuery("second", false)
            dispatch(clear, done, MotionEvent.ACTION_UP)
            assertEquals("second", search.query.toString())

            val freshClear = SystemClock.uptimeMillis()
            assertTrue(dispatch(clear, freshClear, MotionEvent.ACTION_DOWN))
            dispatch(clear, freshClear, MotionEvent.ACTION_UP)
            assertTrue(search.query.isEmpty())
            assertFalse(search.isIconified)

            search.setQuery("third", false)
            val leaf = clear.visual
            assertTrue(leaf.onKeyDown(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
            search.setQuery(null, false)
            leaf.onKeyUp(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            assertFalse("A stale Clear keyboard gesture must not invoke Done", search.isIconified)
            assertTrue(leaf.onKeyDown(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
            leaf.onKeyUp(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            assertTrue(search.isIconified)
        } finally {
            activityController.pause().stop().destroy()
        }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
    private fun dispatch(action: NativeTopBarAction, downTime: Long, kind: Int): Boolean {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), kind,
            action.width / 2f, action.height / 2f, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        return try { action.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
