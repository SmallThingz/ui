package smallthingz.ui.components

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import smallthingz.ui.runtime.MonotonicFrameClock

/** Real attached Activity; the controllable clock measures admission, never fakes window state. */
@RunWith(AndroidJUnit4::class)
class NativeCompactStatusSlotLifecycleIntegrationTest {
    private class PendingFrameClock : MonotonicFrameClock {
        var pendingCount = 0
            private set

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
            suspendCancellableCoroutine { continuation ->
                pendingCount++
                continuation.invokeOnCancellation { pendingCount-- }
            }
    }

    @Test fun attachedSpinnerStopsForPresentationHierarchyMotionScaleAndDetach() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val clock = PendingFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val scheme = NativeColorScheme.fallback(true)
        val busy = NativeOperationStatus.Busy(3, "Loading message headers")
        var scale = 1f
        lateinit var root: FrameLayout
        lateinit var slot: NativeCompactStatusSlot
        try {
            onMain {
                root = FrameLayout(activity)
                slot = NativeCompactStatusSlot(activity, scheme, clock, scope, { scale })
                root.addView(slot, FrameLayout.LayoutParams(-2, -2))
                activity.setContentView(root)
            }
            instrumentation.waitForIdleSync()
            onMain {
                assertTrue(slot.isAttachedToWindow)
                assertTrue(root.isShown)
                assertEquals(View.VISIBLE, root.windowVisibility)
                assertEquals(0, clock.pendingCount)
                slot.bind(busy, scheme)
            }
            instrumentation.waitForIdleSync()
            onMain {
                val spinner = (slot.getChildAt(0) as ViewGroup).getChildAt(0)
                assertTrue(slot.isShown)
                assertEquals(View.VISIBLE, slot.windowVisibility)
                assertTrue(spinner.isAttachedToWindow)
                assertTrue(spinner.isShown)
                assertEquals(View.VISIBLE, spinner.windowVisibility)
                assertEquals(1, clock.pendingCount)
                slot.bind(busy, scheme)
                assertEquals(1, clock.pendingCount)
                slot.setPresentationActive(false)
                assertEquals(0, clock.pendingCount)
                slot.setPresentationActive(true)
                assertEquals(1, clock.pendingCount)
                root.visibility = View.INVISIBLE
                assertFalse(spinner.isShown)
                assertEquals(0, clock.pendingCount)
                root.visibility = View.VISIBLE
                assertTrue(spinner.isShown)
                assertEquals(1, clock.pendingCount)
                scale = 0f
                slot.motionScaleChanged()
                assertEquals(0, clock.pendingCount)
                scale = 1f
                slot.motionScaleChanged()
                assertEquals(1, clock.pendingCount)
                root.removeView(slot)
                assertFalse(spinner.isAttachedToWindow)
                assertEquals(0, clock.pendingCount)
            }
        } finally {
            onMain {
                scope.cancel()
                activity.finish()
            }
            instrumentation.waitForIdleSync()
        }
    }

    private fun onMain(action: () -> Unit) {
        var result: Result<Unit>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(action) }
        checkNotNull(result).getOrThrow()
    }
}
