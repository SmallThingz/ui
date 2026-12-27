package smallthingz.ui.components

import android.app.Application
import android.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import smallthingz.ui.animation.core.AnimationPlayTime
import smallthingz.ui.runtime.MonotonicFrameClock

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class NativeCircularProgressHostTest {
    @Test fun retainedPresentationStopReanchorsTheActualCircularClock() {
        val noFrames = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
                error("Detached indicator requested a frame")
        }
        val spinner = NativeCircularProgress(RuntimeEnvironment.getApplication(), Color.BLACK,
            noFrames, CoroutineScope(Dispatchers.Unconfined), { 1f })
        // This Robolectric fixture is detached. Seed the actual private animation clock
        // and its owned job directly, then exercise the production presentation callback rather than
        // pretending that this is an attached, visible Activity.
        val clock = NativeCircularProgress::class.java.getDeclaredField("clock")
            .apply { isAccessible = true }.get(spinner) as AnimationPlayTime
        assertEquals(0L, clock.advance(100L, 1f))
        assertEquals(700L, clock.advance(800L, 1f))
        val job = Job()
        NativeCircularProgress::class.java.getDeclaredField("frameJob")
            .apply { isAccessible = true }.set(spinner, job)
        spinner.setPresentationActive(false)
        assertTrue(job.isCancelled)
        spinner.setPresentationActive(false)
        assertEquals(700L, clock.advance(30_000_000_000L, 2f))
        assertEquals(900L, clock.advance(30_000_000_400L, 2f))
        // Repeated stops without owned work must not schedule any frame.
        spinner.setPresentationActive(true)
    }
}
