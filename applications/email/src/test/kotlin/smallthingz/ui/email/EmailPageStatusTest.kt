package smallthingz.ui.email

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import smallthingz.ui.components.NativeCircularProgress
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeCompactStatusSlot
import smallthingz.ui.components.NativeOperationStatus
import smallthingz.ui.components.NativeText
import smallthingz.ui.runtime.MonotonicFrameClock

class EmailPageStatusTest {
    @Test fun waitingAndLoadingRetainOneOperationAndNoPrintedStatus() {
        val waiting = EmailPageStatus.draftsLoading(7, true)
        val loading = EmailPageStatus.draftsLoading(7, false)
        assertEquals(7L, waiting.operationId)
        assertEquals(waiting.operationId, loading.operationId)
        assertEquals("Waiting for mail activity to finish", waiting.label)
        assertEquals("Loading local drafts", loading.label)
        assertNull(waiting.visibleDetail)
        assertNull(loading.visibleDetail)
        assertNull(loading.progress)
    }

    @Test fun attachmentLoadingHasSemanticStateAndNoDuplicateText() {
        val operation = EmailPageStatus.attachmentLoading(31)
        assertEquals(31L, operation.operationId)
        assertEquals("Preparing attachment", operation.semanticSummary())
        assertNull(operation.visibleDetail)
        assertNull(operation.progress)
        val next = EmailPageStatus.attachmentLoading(32)
        assertEquals(32L, next.operationId)
        assertNotEquals(operation, next)
    }

    @Test fun emptyAndFailureMessagesRemainReadable() {
        assertEquals(NativeOperationStatus.Message("No local drafts"), EmailPageStatus.draftsResult(0))
        assertEquals(NativeOperationStatus.Idle, EmailPageStatus.draftsResult(1))
        assertEquals("Account changed. Reopen Local drafts.", EmailPageStatus.draftsFailed("Account changed. Reopen Local drafts.").visibleDetail)
        assertEquals("Local drafts unavailable", EmailPageStatus.draftsFailed("  ").visibleDetail)
        val headers = EmailPageStatus.headersLoading(23)
        assertEquals(23L, headers.operationId)
        assertEquals("Loading message headers", headers.label)
        assertNull(headers.visibleDetail)
        assertTrue(EmailPageStatus.headersFailed(true).visibleDetail.contains("Reopen"))
        assertEquals("Message headers unavailable", EmailPageStatus.headersFailed(false).visibleDetail)
    }
}


// Supported detached Android host contract: the actual shared component
// receives the product's two independent attachment generations. No real
// Activity, sheet animation, provider or account is needed to test this.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class EmailAttachmentStatusHostTest {
    @Test fun successiveAttachmentsUseOneIndicatorAndNoPrintedState() {
        val scheme = NativeColorScheme.fallback(false)
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
                error("Detached attachment indicator must not animate")
        }
        val slot=NativeCompactStatusSlot(RuntimeEnvironment.getApplication(),scheme,
            clock,CoroutineScope(Dispatchers.Unconfined),{0f})
        val indicator=slot.getChildAt(0) as ViewGroup
        val detail=slot.getChildAt(1) as NativeText
        fun node()=AccessibilityNodeInfo.obtain().also(slot::onInitializeAccessibilityNodeInfo)
        assertEquals(View.GONE,slot.visibility)
        slot.bind(EmailPageStatus.attachmentLoading(31),scheme)
        assertEquals(View.VISIBLE,slot.visibility)
        assertEquals(View.GONE,detail.visibility)
        assertEquals(1,indicator.childCount)
        val spinner=indicator.getChildAt(0)
        assertTrue(spinner is NativeCircularProgress)
        assertEquals("Preparing attachment",node().contentDescription)
        assertEquals("android.widget.ProgressBar",node().className)
        assertNull(node().rangeInfo)
        slot.bind(EmailPageStatus.attachmentLoading(32),scheme)
        assertEquals(1,indicator.childCount)
        assertSame(spinner,indicator.getChildAt(0))
        assertEquals(View.GONE,detail.visibility)
        assertEquals("Preparing attachment",node().contentDescription)
        slot.bind(NativeOperationStatus.Idle,scheme)
        assertEquals(View.GONE,slot.visibility)
        assertEquals(View.INVISIBLE,spinner.visibility)
    }
}
