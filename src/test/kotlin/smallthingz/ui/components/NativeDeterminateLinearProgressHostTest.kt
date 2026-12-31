package smallthingz.ui.components

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.Choreographer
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
    @Test fun unchangedPollsAndDuplicateFrameDoNotInvalidateButRealChangesStillDo() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        val oldScale = ValueAnimator.getDurationScale()
        val oldPaused = ShadowChoreographer.isPaused()
        val oldDelay = ShadowChoreographer.getFrameDelay()
        val setScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val view = object : NativeDeterminateLinearProgress(activity, Color.BLACK, Color.GRAY, 1f) {
            var invalidations = 0
            override fun invalidate() { invalidations++; super.invalidate() }
        }
        val root = FrameLayout(activity)
        root.addView(view, FrameLayout.LayoutParams(240, 4))
        fun bind(value: Float, terminal: Boolean = false, density: Float = 1f, indicator: Int = Color.BLACK) =
            view.bind(value, indicator, Color.GRAY, density, Long.MAX_VALUE - 1L, terminal)
        fun sampleFrame(time: Long) {
            // Consume precisely the one callback that the real dispatcher
            // would have removed from its pending queue before delivery.
            Choreographer.getInstance().removeFrameCallback(view)
            view.doFrame(time)
        }
        try {
            activity.setContentView(root)
            controller.visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            setScale.invoke(null, 1f)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            ShadowChoreographer.setPaused(true)
            assertTrue(view.isAttachedToWindow && view.isShown)
            assertEquals(View.VISIBLE, view.windowVisibility)
            bind(.25f)
            view.invalidations = 0
            repeat(1_024) { bind(.25f); bind(.25f, terminal = true) }
            assertEquals("unchanged 2,048 polls", 0, view.invalidations)
            bind(.75f)
            assertEquals("new animated target retains current pose", 0, view.invalidations)
            sampleFrame(0L)
            assertEquals("first anchored sample retains current pose", 0, view.invalidations)
            sampleFrame(100_000_000L)
            assertTrue("changed painted fraction must invalidate", view.invalidations > 0)
            val changed = view.invalidations
            sampleFrame(100_000_000L)
            assertEquals("duplicate frame timestamp", changed, view.invalidations)
            bind(.75f, terminal = true)
            assertTrue("terminal snap must invalidate", view.invalidations > changed)
            view.invalidations = 0
            bind(.75f, terminal = true, density = 2f)
            assertTrue("density-only change must invalidate", view.invalidations > 0)
            view.invalidations = 0
            bind(.75f, terminal = true, density = 2f, indicator = Color.RED)
            assertTrue("color transition owns its own invalidation", view.invalidations > 0)
        } finally {
            root.removeAllViews()
            controller.pause().stop().destroy()
            ShadowChoreographer.setPaused(oldPaused)
            ShadowChoreographer.setFrameDelay(oldDelay)
            setScale.invoke(null, oldScale)
        }
    }

    @Test fun frameworkVsyncDispatchAdmitsMotionAndRetiresTerminalAndHiddenWork() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        val oldScale = ValueAnimator.getDurationScale()
        val oldPaused = ShadowChoreographer.isPaused()
        val oldDelay = ShadowChoreographer.getFrameDelay()
        val setScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val view = object : NativeDeterminateLinearProgress(activity, Color.BLACK, Color.GRAY, 1f) {
            val delivered = mutableListOf<Long>()
            var invalidations = 0
            override fun doFrame(frameTimeNanos: Long) {
                delivered.add(frameTimeNanos)
                super.doFrame(frameTimeNanos)
            }
            override fun invalidate() { invalidations++; super.invalidate() }
        }
        val root = FrameLayout(activity)
        root.addView(view, FrameLayout.LayoutParams(240, 4))
        val main = shadowOf(Looper.getMainLooper())
        fun field(name: String): Any = checkNotNull(NativeDeterminateLinearProgress::class.java
            .getDeclaredField(name).apply { isAccessible = true }.get(view))
        fun pending(): Boolean = field("motionPosted") as Boolean
        fun pose(): Float = (field("motion") as ClearProgressMotion).value
        fun bind(value: Float, terminal: Boolean = false) =
            view.bind(value, Color.BLACK, Color.GRAY, 1f, 17L, terminal)
        fun tick() {
            // Drive Robolectric's actual DisplayEventReceiver/Choreographer queue
            // from its paused clock. Never invoke the View frame callback directly.
            org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(17))
            main.idle()
        }
        try {
            activity.setContentView(root)
            controller.visible().windowFocusChanged(true)
            main.idle()
            setScale.invoke(null, 1f)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            ShadowChoreographer.setPaused(true)
            assertTrue(view.isAttachedToWindow && view.isShown && ValueAnimator.areAnimatorsEnabled())
            assertEquals(View.VISIBLE, view.windowVisibility)
            bind(.25f)
            repeat(3) { tick() }
            assertFalse(pending())
            assertTrue("settled View must own no Choreographer callback", view.delivered.isEmpty())

            bind(.75f)
            assertTrue(pending())
            assertEquals(.25f, pose(), 0f)
            view.invalidations = 0
            repeat(16) {
                val before = view.delivered.size
                tick()
                assertTrue("at most one callback admitted on a vsync", view.delivered.size - before in 0..1)
            }
            assertTrue("actual framework callbacks delivered", view.delivered.size >= 2)
            assertTrue("frame times strictly increase", view.delivered.zipWithNext().all { (a,b) -> a < b })
            assertTrue("actual framework motion changes the painted pose", pose() > .25f && pose() <= .75f)
            assertTrue("actual painted motion invalidates the View", view.invalidations > 0)

            bind(.75f, terminal = true)
            assertEquals(.75f, pose(), 0f)
            assertFalse(pending())
            val terminalFrames = view.delivered.size
            repeat(8) { tick() }
            assertEquals("terminal snap retires every future frame", terminalFrames, view.delivered.size)

            bind(.9f)
            assertTrue(pending())
            root.dispatchWindowVisibilityChanged(View.INVISIBLE)
            assertFalse(pending())
            assertEquals(.9f, pose(), 0f)
            val hiddenFrames = view.delivered.size
            repeat(8) { tick() }
            assertEquals("native window hide retires the real queue", hiddenFrames, view.delivered.size)
            root.dispatchWindowVisibilityChanged(View.VISIBLE)
            assertFalse(pending())
            repeat(4) { tick() }
            assertEquals("restored settled View must stay idle", hiddenFrames, view.delivered.size)
        } finally {
            root.removeAllViews()
            controller.pause().stop().destroy()
            ShadowChoreographer.setPaused(oldPaused)
            ShadowChoreographer.setFrameDelay(oldDelay)
            setScale.invoke(null, oldScale)
        }
    }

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
