package smallthingz.ui.components

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.core.view.accessibility.AccessibilityEventCompat
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeDeterminateLinearProgressHostTest {
    @Test fun retainedWindowAndAncestorHideRetireMotionAndAnnouncements() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        val manager = activity.getSystemService(AccessibilityManager::class.java)
        val oldEnabled = manager.isEnabled
        val oldScale = ValueAnimator.getDurationScale()
        val oldPaused = ShadowChoreographer.isPaused()
        val oldDelay = ShadowChoreographer.getFrameDelay()
        val setScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val events = mutableListOf<Int>()
        val root = object : FrameLayout(activity) {
            override fun requestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
                if(event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                    event.className == "android.view.View" &&
                    event.contentChangeTypes == AccessibilityEventCompat.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION)
                    events.add(event.contentChangeTypes)
                return true
            }
        }
        val view = NativeDeterminateLinearProgress(activity, Color.BLACK, Color.GRAY, 1f)
        root.addView(view, FrameLayout.LayoutParams(240, 4))
        fun field(name: String): Any? = NativeDeterminateLinearProgress::class.java
            .getDeclaredField(name).apply { isAccessible = true }.get(view)
        fun bind(value: Float) = view.bind(value, Color.BLACK, Color.GRAY, 1f, 1L, false)
        fun assertRetired(value: Float) {
            assertFalse("hidden determinate progress retained its pending frame", field("motionPosted") as Boolean)
            assertFalse("hidden determinate progress retained its semantic callback", field("semanticsPosted") as Boolean)
            assertEquals(value, (field("motion") as ClearProgressMotion).value, 0f)
            val node = checkNotNull(view.createAccessibilityNodeInfo())
            try { assertEquals(value, checkNotNull(node.rangeInfo).current, 0f) }
            finally { node.recycle() }
        }
        try {
            activity.setContentView(root)
            controller.visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            setScale.invoke(null, 1f)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            ShadowChoreographer.setPaused(true)
            shadowOf(manager).setEnabled(true)
            assertTrue(view.isAttachedToWindow && view.isShown)
            assertEquals(View.VISIBLE, view.windowVisibility)
            assertTrue(ValueAnimator.areAnimatorsEnabled())
            bind(.2f)
            shadowOf(Looper.getMainLooper()).idle()
            events.clear()
            bind(.4f)
            assertTrue(field("motionPosted") as Boolean)
            assertTrue(field("semanticsPosted") as Boolean)
            // Actual framework dispatch through the attached view hierarchy.
            // A retained window can be hidden without making its child isShown false.
            root.dispatchWindowVisibilityChanged(View.INVISIBLE)
            assertTrue(view.isAttachedToWindow && view.isShown)
            assertRetired(.4f)
            bind(.6f)
            bind(.7f)
            assertRetired(.7f)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(events.isEmpty())
            root.dispatchWindowVisibilityChanged(View.VISIBLE)
            assertRetired(.7f)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(events.isEmpty())
            bind(.8f)
            assertTrue(field("motionPosted") as Boolean)
            assertTrue(field("semanticsPosted") as Boolean)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(events.contains(AccessibilityEventCompat.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION))
            events.clear()
            root.visibility=View.GONE
            assertRetired(.8f)
            bind(.9f)
            assertRetired(.9f)
            root.visibility=View.VISIBLE
            assertRetired(.9f)
            root.removeView(view)
            assertRetired(.9f)
        } finally {
            root.removeAllViews()
            controller.pause().stop().destroy()
            shadowOf(manager).setEnabled(oldEnabled)
            ShadowChoreographer.setPaused(oldPaused)
            ShadowChoreographer.setFrameDelay(oldDelay)
            setScale.invoke(null, oldScale)
        }
    }
}
