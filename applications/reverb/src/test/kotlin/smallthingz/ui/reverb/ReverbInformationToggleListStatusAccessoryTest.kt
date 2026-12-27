package smallthingz.ui.reverb

import android.app.Activity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import smallthingz.ui.components.NativeCompactStatusSlot
import smallthingz.ui.components.NativeOperationStatus
import smallthingz.ui.platform.AndroidUiDispatcher
import smallthingz.ui.runtime.MonotonicFrameClock

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class ReverbInformationToggleListStatusAccessoryTest {
    @Test fun optionalDetachedAccessoryRetainsDefaultNoteAndReleasesAtOwnerClose() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val theme = ReverbDesign.theme(activity, false)
        val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
        val default = ReverbInformationToggleList<String>(activity, theme) { _, _ -> }
        val compact = ReverbInformationToggleList<String>(activity, theme) { _, _ -> }
        val slot = NativeCompactStatusSlot(activity, theme.palette,
            requireNotNull(scope.coroutineContext[MonotonicFrameClock]), scope, { 0f })
        try {
            default.bind(emptyList(), "No providers")
            assertEquals(2, default.view.childCount)
            assertEquals(View.VISIBLE, default.view.getChildAt(1).visibility)
            compact.attachStatusAccessory(slot)
            assertEquals(3, compact.view.childCount)
            // This host verifies the retained hierarchy, not real window visibility.
            // The attached-only assertion lives in the Android instrumentation test.
            assertSame(compact.view, slot.parent)
            assertFalse(slot.isAttachedToWindow)
            compact.bind(emptyList(), null)
            slot.bind(NativeOperationStatus.Busy(9, "Loading integrations"), theme.palette)
            assertEquals(View.GONE, compact.view.getChildAt(1).visibility)
            assertEquals(View.VISIBLE, slot.visibility)
            val node = AccessibilityNodeInfo.obtain()
            try {
                slot.onInitializeAccessibilityNodeInfo(node)
                assertEquals("Loading integrations", node.contentDescription)
                assertNull(node.rangeInfo)
            } finally { node.recycle() }
            compact.bind(emptyList(), "No providers")
            slot.bind(NativeOperationStatus.Idle, theme.palette)
            assertEquals(View.VISIBLE, compact.view.getChildAt(1).visibility)
            assertEquals(View.GONE, slot.visibility)
            slot.bind(NativeOperationStatus.Busy(10, "Loading integrations"), theme.palette)
            compact.close()
            assertNull(slot.parent)
            assertEquals(View.INVISIBLE, slot.visibility)
        } finally {
            default.close(); compact.close(); scope.cancel(); controller.pause().stop().destroy()
        }
    }
}
