package smallthingz.ui.components

import android.content.Intent
import android.graphics.Color
import android.view.View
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

/** Real Activity attachment/visibility, with a clock that records frame request ownership. */
@RunWith(AndroidJUnit4::class)
class NativeIndeterminateLinearProgressLifecycleIntegrationTest {
    private class PendingFrameClock : MonotonicFrameClock {
        private var pending: ((Long) -> Unit)? = null
        val pendingCount: Int get() = if (pending == null) 0 else 1
        var requests = 0
            private set

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
            suspendCancellableCoroutine { continuation ->
                check(pending == null) { "duplicate frame request" }
                requests++
                val callback: (Long) -> Unit = { time ->
                    continuation.resumeWith(runCatching { onFrame(time) })
                }
                pending = callback
                continuation.invokeOnCancellation {
                    if (pending === callback) pending = null
                }
            }

        fun deliver(time: Long) {
            val callback = checkNotNull(pending)
            pending = null
            callback(time)
        }
    }

    @Test fun retainedLinearProgressStopsAndRestartsWithoutDuplicateFrameRequests() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val clock = PendingFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var scale = 1f
        lateinit var root: FrameLayout
        lateinit var progress: NativeIndeterminateLinearProgress
        try {
            onMain {
                root = FrameLayout(activity)
                progress = NativeIndeterminateLinearProgress(activity, Color.WHITE, Color.GRAY, 1f,
                    clock, scope, { scale })
                root.addView(progress, FrameLayout.LayoutParams(-1, 4))
                activity.setContentView(root)
            }
            instrumentation.waitForIdleSync()
            onMain {
                assertTrue(progress.isAttachedToWindow)
                assertTrue(progress.isShown)
                assertEquals(View.VISIBLE, progress.windowVisibility)
                assertEquals(1, clock.pendingCount)
                clock.deliver(100_000_000L)
                assertEquals(1, clock.pendingCount)
                val before = clock.requests
                progress.setPresentationActive(false)
                progress.setPresentationActive(false)
                assertEquals(0, clock.pendingCount)
                root.visibility = View.INVISIBLE
                progress.setPresentationActive(true)
                assertEquals(0, clock.pendingCount)
                assertEquals(before, clock.requests)
                root.visibility = View.VISIBLE
                assertEquals(1, clock.pendingCount)
                progress.setPresentationActive(true)
                assertEquals(1, clock.pendingCount)
                assertEquals(before + 1, clock.requests)
                progress.visibility = View.GONE
                assertEquals(0, clock.pendingCount)
                progress.visibility = View.VISIBLE
                assertEquals(1, clock.pendingCount)
                scale = 0f
                progress.motionScaleChanged()
                clock.deliver(200_000_000L)
                assertEquals(0, clock.pendingCount)
                progress.setPresentationActive(false)
                scale = 1f
                progress.motionScaleChanged()
                assertEquals(0, clock.pendingCount)
                progress.setPresentationActive(true)
                assertEquals(1, clock.pendingCount)
                root.removeView(progress)
                assertFalse(progress.isAttachedToWindow)
                assertEquals(0, clock.pendingCount)
                root.addView(progress, FrameLayout.LayoutParams(-1, 4))
            }
            instrumentation.waitForIdleSync()
            onMain {
                assertTrue(progress.isAttachedToWindow)
                assertEquals(1, clock.pendingCount)
                root.removeView(progress)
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
