package smallthingz.ui.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import smallthingz.ui.components.NativeOperationStatus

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
