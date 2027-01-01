package smallthingz.ui.components

import android.animation.ValueAnimator
import android.app.Activity
import android.content.pm.ApplicationInfo
import android.os.Looper
import android.view.View
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

/** Source-authored host checks; compositor/predictive parity requires separate qualification. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
// Robolectric's native window session supplies ADD_FLAG_APP_VISIBLE to the real ViewRoot.
// Legacy graphics leaves that flag unset by default, even for an attached/shown Activity.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativePageTransitionRetargetBaselineRedTest {
    private fun layout(host: FrameLayout, width: Int = 360, height: Int = 600) {
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, width, height)
    }

    private fun animator(motion: NativePageTransition.Panels): ValueAnimator =
        ReflectionHelpers.getField(motion, "animator")

    private fun withPanels(edge: Int = Gravity.BOTTOM, pager: Boolean = false, rtl: Boolean = false, block: (FrameLayout, FrameLayout, FrameLayout, NativePageTransition.Panels) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val applicationInfo = controller.get().applicationInfo
        val previousFlags = applicationInfo.flags
        // The library's empty test manifest does not enable RTL. Opt the fixture in before
        // creating its Views, as the consuming application's manifest does in production.
        applicationInfo.flags = previousFlags or ApplicationInfo.FLAG_SUPPORTS_RTL
        val host = FrameLayout(controller.get()).apply {
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        val first = FrameLayout(controller.get())
        val next = FrameLayout(controller.get()).apply { visibility = View.GONE }
        host.addView(first, FrameLayout.LayoutParams(-1, -1))
        host.addView(next, FrameLayout.LayoutParams(-1, -1))
        val previousScale = ValueAnimator.getDurationScale()
        val setScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val motion = NativePageTransition.Panels(host, edge, pager = pager)
        try {
            controller.get().setContentView(host)
            // Manual child layout alone does not deliver the paused window's pending traversal.
            // Establish the same ordinary visible/focused window used by production host fixtures.
            controller.visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            layout(host)
            // A geometry test must own its animator scale after window initialization. Do not
            // depend on the platform cache/default or a prior test's disabled-animation setting.
            setScale.invoke(null, 1f)
            val state = "attached=${host.isAttachedToWindow}, shown=${host.isShown}, " +
                "window=${host.windowVisibility}, laidOut=${host.isLaidOut}, height=${host.height}, " +
                "scale=${ValueAnimator.getDurationScale()}, enabled=${ValueAnimator.areAnimatorsEnabled()}"
            assertTrue(state, host.isAttachedToWindow)
            assertTrue(state, host.isShown)
            assertEquals(state, View.VISIBLE, host.windowVisibility)
            assertTrue(state, host.isLaidOut && host.height > 0)
            assertEquals(state, 1f, ValueAnimator.getDurationScale(), 0f)
            assertTrue(state, ValueAnimator.areAnimatorsEnabled())
            block(host, first, next, motion)
        } finally {
            motion.close()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            setScale.invoke(null, previousScale)
            applicationInfo.flags = previousFlags
        }
    }

    private fun owned(host: FrameLayout, incoming: FrameLayout, outgoing: FrameLayout,
                      motion: NativePageTransition.Panels, completed: Int) {
        assertTrue("same retained transition owner survives geometry change", motion.isRunning)
        assertTrue(motion.owns(incoming) && motion.owns(outgoing))
        assertTrue(motion.isOutgoing(outgoing))
        assertSame(host, incoming.parent)
        assertSame(host, outgoing.parent)
        assertEquals(3, host.childCount) // exact roots + single interaction shield
        assertEquals(View.VISIBLE, incoming.visibility)
        assertEquals(View.VISIBLE, outgoing.visibility)
        assertEquals(1f, incoming.alpha, 0f)
        assertEquals(1f, outgoing.alpha, 0f)
        assertEquals(0, completed)
    }

    private fun settlement(host: FrameLayout, incoming: FrameLayout, outgoing: FrameLayout,
                           motion: NativePageTransition.Panels, completed: () -> Int) {
        animator(motion).end()
        assertFalse(motion.isRunning)
        assertFalse(motion.owns(incoming) || motion.owns(outgoing))
        assertEquals(1, completed())
        assertEquals(View.VISIBLE, incoming.visibility)
        assertEquals(View.GONE, outgoing.visibility)
        assertEquals(2, host.childCount)
        assertEquals(1f, incoming.alpha, 0f)
        assertEquals(1f, outgoing.alpha, 0f)
        motion.cancel()
        assertEquals(1, completed())
    }

    @Test fun ordinaryBottomResizeRetainsPresentedMovingRootAndNoEarlyCleanup() =
        withPanels(Gravity.BOTTOM) { host, first, next, motion ->
            var completed = 0
            motion.show(next, first, NativePageTransition.Direction.FORWARD) { completed++ }
            animator(motion).currentPlayTime = 110L
            owned(host, next, first, motion, completed)
            val before = next.translationY
            assertTrue(before > 0f && before < 600f)
            assertEquals(0f, first.translationY, .001f)
            layout(host, 360, 720)
            println("PANELS_RETARGET_BOTTOM before=$before after=${next.translationY} prior=600 actual=${host.height} running=${motion.isRunning} completed=$completed children=${host.childCount}")
            // No animation clock/Looper advancement between samples.
            owned(host, next, first, motion, completed)
            assertEquals("same-frame moving root must not snap", before, next.translationY, .001f)
            assertEquals(0f, first.translationY, .001f)
            settlement(host, next, first, motion) { completed }
        }

    @Test fun ordinaryEndPagerResizeRetainsOwnerAndContiguousSeam() =
        withPanels(Gravity.END, pager = true) { host, first, next, motion ->
            var completed = 0
            motion.show(next, first, NativePageTransition.Direction.FORWARD) { completed++ }
            animator(motion).currentPlayTime = 110L
            owned(host, next, first, motion, completed)
            val before = next.translationX
            val fraction = before / host.width
            assertTrue(fraction > 0f && fraction < 1f)
            assertEquals(360f, next.translationX - first.translationX, .001f)
            layout(host, 480, 600)
            println("PANELS_RETARGET_END before=$before after=${next.translationX} prior=360 actual=${host.width} seam=${next.translationX-first.translationX} running=${motion.isRunning} completed=$completed children=${host.childCount}")
            owned(host, next, first, motion, completed)
            // A resized pager can keep the exact moving root or its fractional viewport pose;
            // either must keep a single contiguous shared seam and no terminal cleanup.
            assertTrue("same-frame moving root must retain its pixel or normalized pose",
                kotlin.math.abs(next.translationX - before) <= .001f ||
                    kotlin.math.abs(next.translationX - fraction * host.width) <= .001f)
            assertEquals("new viewport seam", 480f, next.translationX - first.translationX, .001f)
            settlement(host, next, first, motion) { completed }
        }

    @Test fun predictiveEndResizeRebasesTheSameExactGestureProgressWithoutNextSeekJump() =
        withPanels(Gravity.END, pager = true) { host, first, next, motion ->
            var completed = 0
            motion.show(next, first, NativePageTransition.Direction.FORWARD)
            animator(motion).end()
            assertTrue(motion.preview(first, next, NativePageTransition.Direction.BACK) { completed++ })
            motion.seekPreview(.4f)
            owned(host, first, next, motion, completed)
            val before = next.translationX
            assertEquals(144f, before, .001f)
            assertEquals(360f, next.translationX - first.translationX, .001f)
            layout(host, 480, 600)
            val resized = next.translationX
            val resizedOther = first.translationX
            motion.seekPreview(.4f)
            println("PANELS_RETARGET_PREVIEW before=$before resized=$resized resizedOther=$resizedOther repeated=${next.translationX} repeatedOther=${first.translationX} extent=${host.width} running=${motion.isRunning} completed=$completed")
            owned(host, first, next, motion, completed)
            assertEquals("same progress at new endpoint", 192f, resized, .001f)
            assertEquals("new contiguous seam before next gesture event", 480f, resized - resizedOther, .001f)
            assertEquals("repeat same progress must not jump", resized, next.translationX, .001f)
            assertEquals(resizedOther, first.translationX, .001f)
            motion.commitPreview()
            settlement(host, first, next, motion) { completed }
        }

    @Test fun predictiveEndSameSizeRtlFlipDoesNotMixSignsOrJumpOnRepeatedProgress() =
        withPanels(Gravity.END, pager = true) { host, first, next, motion ->
            var completed = 0
            assertEquals(View.LAYOUT_DIRECTION_LTR, host.layoutDirection)
            motion.show(next, first, NativePageTransition.Direction.FORWARD)
            animator(motion).end()
            assertTrue(motion.preview(first, next, NativePageTransition.Direction.BACK) { completed++ })
            motion.seekPreview(.4f)
            owned(host, first, next, motion, completed)
            assertEquals(144f, next.translationX, .001f)
            host.layoutDirection = View.LAYOUT_DIRECTION_RTL
            layout(host, 360, 600)
            assertEquals(View.LAYOUT_DIRECTION_RTL, host.layoutDirection)
            val flipped = next.translationX
            val flippedOther = first.translationX
            motion.seekPreview(.4f)
            println("PANELS_RETARGET_RTL flipped=$flipped flippedOther=$flippedOther repeated=${next.translationX} repeatedOther=${first.translationX} extent=${host.width} running=${motion.isRunning} completed=$completed")
            owned(host, first, next, motion, completed)
            assertEquals("logical END flips both endpoints at the same progress", -144f, flipped, .001f)
            assertEquals("mirrored contiguous seam", -360f, flipped - flippedOther, .001f)
            assertEquals(flipped, next.translationX, .001f)
            assertEquals(flippedOther, first.translationX, .001f)
            motion.commitPreview()
            settlement(host, first, next, motion) { completed }
        }

    @Test fun repeatedPreviewResizeAndCancelResumesSameOwnedEntry() = withPanels(Gravity.END, pager = true) { host, first, next, motion ->
        val policy = NativePageTransition.PredictiveSettlement.REMAINING_PROGRESS
        var obsolete = 0; var discarded = 0; var restored = 0
        motion.show(next, first, NativePageTransition.Direction.FORWARD) { obsolete++ }
        val original = animator(motion); original.currentPlayTime = 110L
        val entryPose = next.translationX
        assertTrue(motion.preview(first, next, NativePageTransition.Direction.BACK) { discarded++ })
        motion.seekPreview(.3f)
        val preview = next.translationX
        layout(host, 480, 600)
        assertEquals(preview / 360f * 480f, next.translationX, .001f)
        assertEquals(480f, next.translationX - first.translationX, .001f)
        motion.cancelPreview(policy) { restored++ }
        val returning = animator(motion); val shield = host.getChildAt(2)
        returning.currentPlayTime = 80L
        val mid = next.translationX
        layout(host, 420, 600)
        assertSame(returning, animator(motion)); assertSame(shield, host.getChildAt(2))
        assertEquals(mid / 480f * 420f, next.translationX, .001f)
        assertEquals(420f, next.translationX - first.translationX, .001f)
        assertEquals(0, restored); assertEquals(0, discarded); assertEquals(0, obsolete)
        returning.end()
        val resumed = animator(motion)
        assertNotSame(returning, resumed); assertSame(shield, host.getChildAt(2))
        assertEquals(entryPose / 360f * 420f, next.translationX, .001f)
        assertTrue(motion.isRunning)
        resumed.currentPlayTime = 110L
        val resumedPose = next.translationX
        layout(host, 300, 600)
        assertSame(resumed, animator(motion))
        assertEquals(resumedPose / 420f * 300f, next.translationX, .001f)
        assertEquals(300f, next.translationX - first.translationX, .001f)
        resumed.end()
        assertEquals(1, restored); assertEquals(0, discarded); assertEquals(0, obsolete)
        assertEquals(View.VISIBLE, next.visibility); assertEquals(View.GONE, first.visibility)
        assertEquals(2, host.childCount); assertFalse(motion.isRunning)
    }

    @Test fun ordinarySameSizeRtlRebasesExistingAnimatorWithoutEarlyRetirement() = withPanels(Gravity.END, pager = true) { host, first, next, motion ->
        var completed = 0
        motion.show(next, first, NativePageTransition.Direction.FORWARD) { completed++ }
        val running = animator(motion); running.currentPlayTime = 110L
        val before = next.translationX; val shield = host.getChildAt(2)
        host.layoutDirection = View.LAYOUT_DIRECTION_RTL
        layout(host, 360, 600)
        assertEquals(View.LAYOUT_DIRECTION_RTL, host.layoutDirection)
        assertSame(running, animator(motion)); assertSame(shield, host.getChildAt(2))
        assertEquals(-before, next.translationX, .001f)
        assertEquals(-360f, next.translationX - first.translationX, .001f)
        owned(host, next, first, motion, completed)
        running.currentPlayTime = 160L
        assertTrue(next.translationX > -before && next.translationX < 0f)
        settlement(host, next, first, motion) { completed }
    }
}
