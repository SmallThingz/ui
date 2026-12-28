package smallthingz.ui.components

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import smallthingz.ui.runtime.MonotonicFrameClock

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class NativeCompactStatusSlotHostTest {
    @Test fun idleRoutineMessageFailureAndAuthoritativeRange() {
        val scheme = NativeColorScheme.fallback(false)
        // This detached fixture must not schedule a progress frame.
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
                error("Detached operation slot tried to animate")
        }
        val slot = NativeCompactStatusSlot(RuntimeEnvironment.getApplication(), scheme,
            clock, CoroutineScope(Dispatchers.Unconfined), { 0f })
        fun node(): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain().also(slot::onInitializeAccessibilityNodeInfo)
        val indicator = slot.getChildAt(0) as ViewGroup
        val detail = slot.getChildAt(1) as NativeText
        assertEquals(View.GONE, slot.visibility)
        slot.bind(NativeOperationStatus.Busy(2, "Loading local drafts"), scheme)
        assertEquals(View.VISIBLE, slot.visibility)
        assertEquals(View.GONE, detail.visibility)
        assertEquals(1, indicator.childCount)
        assertEquals("Loading local drafts", node().contentDescription)
        assertNull(node().rangeInfo)
        slot.bind(NativeOperationStatus.Busy(2, "Loading local drafts"), scheme)
        assertEquals(1, indicator.childCount)
        slot.bind(NativeOperationStatus.Busy(2, "Loading local drafts", .25f), scheme)
        assertEquals(.25f, node().rangeInfo!!.current, 0f)
        slot.setPresentationActive(false)
        assertEquals(View.INVISIBLE, slot.visibility)
        slot.setPresentationActive(true)
        val custom = scheme.pageControls.copy(muted = 0xff123456.toInt())
        slot.bind(NativeOperationStatus.Message("No local drafts"), scheme, custom)
        assertEquals(View.GONE, indicator.visibility)
        assertEquals("No local drafts", detail.text.toString())
        assertEquals(custom.muted, detail.currentTextColor)
        slot.bind(NativeOperationStatus.Failed("Load failed", "Connection refused"), scheme, custom)
        assertEquals(View.VISIBLE, detail.visibility)
        assertEquals("Connection refused", detail.text.toString())
        assertEquals(scheme.error, detail.currentTextColor)
        assertEquals("Load failed, Connection refused", node().contentDescription)
        slot.bind(NativeOperationStatus.Idle, scheme)
        assertEquals(View.GONE, slot.visibility)
    }
    @Test fun retainedDeterminateSlotUpdatesDensityWithoutNewOperation() {
        val context = RuntimeEnvironment.getApplication()
        val scheme = NativeColorScheme.fallback(false)
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
                error("Detached operation slot tried to animate")
        }
        val slot = NativeCompactStatusSlot(context, scheme, clock,
            CoroutineScope(Dispatchers.Unconfined), { 0f })
        val busy = NativeOperationStatus.Busy(77, "Copying", .25f)
        val indicator = slot.getChildAt(0) as ViewGroup
        fun layout() {
            slot.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.AT_MOST))
            slot.layout(0, 0, slot.measuredWidth, slot.measuredHeight)
        }
        fun node(): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain().also(slot::onInitializeAccessibilityNodeInfo)
        slot.bind(busy, scheme)
        layout()
        val bar = indicator.getChildAt(0) as NativeDeterminateLinearProgress
        assertEquals(32, bar.width)
        assertEquals(4, bar.height)
        assertEquals(-10f, bar.semanticsBoundsInView().top, 0f)
        assertEquals(.25f, node().rangeInfo!!.current, 0f)

        try {
            RuntimeEnvironment.setQualifiers("xhdpi")
            assertEquals(2f, context.resources.displayMetrics.density, 0f)
            // Real ViewGroup configuration traversal; no replacement or new
            // progress sample. The same operation's exact bind is a no-op.
            slot.dispatchConfigurationChanged(context.resources.configuration)
            slot.bind(busy, scheme)
            layout()
            assertSame(bar, indicator.getChildAt(0))
            assertEquals(64, bar.width)
            assertEquals(8, bar.height)
            assertEquals(-20f, bar.semanticsBoundsInView().top, 0f)
            assertEquals(28f, bar.semanticsBoundsInView().bottom, 0f)
            assertEquals(.25f, node().rangeInfo!!.current, 0f)
            assertEquals("Copying", node().contentDescription)

            slot.bind(NativeOperationStatus.Busy(77, "Copying"), scheme)
            layout()
            assertEquals(View.INVISIBLE, bar.visibility)
            val spinner = indicator.getChildAt(1)
            assertEquals(View.VISIBLE, spinner.visibility)
            assertEquals(40, spinner.width)
            assertEquals(40, spinner.height)
            assertNull(node().rangeInfo)
            slot.bind(busy, scheme)
            assertSame(bar, indicator.getChildAt(0))
            assertEquals(.25f, node().rangeInfo!!.current, 0f)
            slot.bind(NativeOperationStatus.Idle, scheme)
            assertEquals(View.GONE, slot.visibility)
        } finally {
            RuntimeEnvironment.setQualifiers("mdpi")
        }
    }
}
