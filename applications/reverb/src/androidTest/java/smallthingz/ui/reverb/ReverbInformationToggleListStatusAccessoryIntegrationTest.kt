package smallthingz.ui.reverb

import android.content.Intent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import smallthingz.ui.components.NativeCompactStatusSlot
import smallthingz.ui.components.NativeMenuAccessibilityTestActivity
import smallthingz.ui.components.NativeOperationStatus
import smallthingz.ui.platform.AndroidUiDispatcher
import smallthingz.ui.runtime.MonotonicFrameClock

/** Actual attached accessory visibility and semantics; no simulated window state. */
@RunWith(AndroidJUnit4::class)
class ReverbInformationToggleListStatusAccessoryIntegrationTest {
    @Test fun attachedAccessoryShowsRoutineProgressAndReturnsToEmptyNote() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
        lateinit var list: ReverbInformationToggleList<String>
        var createdList: ReverbInformationToggleList<String>? = null
        lateinit var slot: NativeCompactStatusSlot
        lateinit var theme: ReverbTheme
        try {
            onMain {
                theme = ReverbDesign.theme(activity, false)
                list = ReverbInformationToggleList<String>(activity, theme) { _, _ -> }
                createdList = list
                slot = NativeCompactStatusSlot(activity, theme.palette,
                    requireNotNull(scope.coroutineContext[MonotonicFrameClock]), scope, { 0f })
                list.attachStatusAccessory(slot)
                list.bind(emptyList(), null)
                activity.setContentView(list.view)
            }
            instrumentation.waitForIdleSync()
            onMain {
                assertSame(list.view, slot.parent)
                assertTrue(slot.isAttachedToWindow)
                assertTrue(list.view.isShown)
                assertEquals(View.VISIBLE, list.view.windowVisibility)
                slot.bind(NativeOperationStatus.Busy(9, "Loading integrations"), theme.palette)
            }
            instrumentation.waitForIdleSync()
            onMain {
                assertEquals(View.GONE, list.view.getChildAt(1).visibility)
                assertEquals(View.VISIBLE, slot.visibility)
                assertTrue(slot.isShown)
                assertEquals(View.VISIBLE, slot.windowVisibility)
                val node = requireNotNull(slot.createAccessibilityNodeInfo())
                try {
                    assertEquals("Loading integrations", node.contentDescription)
                    assertNull(node.rangeInfo)
                } finally { node.recycle() }
                list.bind(emptyList(), "No providers")
                slot.bind(NativeOperationStatus.Idle, theme.palette)
                assertEquals(View.VISIBLE, list.view.getChildAt(1).visibility)
                assertEquals(View.GONE, slot.visibility)
                slot.bind(NativeOperationStatus.Busy(10, "Loading integrations"), theme.palette)
                list.close()
                assertNull(slot.parent)
                assertFalse(slot.isAttachedToWindow)
                assertEquals(View.INVISIBLE, slot.visibility)
            }
        } finally {
            onMain {
                createdList?.close()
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
