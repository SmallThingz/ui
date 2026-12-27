package smallthingz.ui.components

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull

class NativeOperationStatusTest {
    @Test fun routineStateHasSemanticsWithoutVisibleText() {
        val busy = NativeOperationStatus.Busy(7, "Loading local drafts")
        assertNull(busy.progress)
        assertNull(busy.visibleDetail)
        assertEquals("Loading local drafts", busy.semanticSummary())
        assertEquals("", NativeOperationStatus.Idle.semanticSummary())
        val info = NativeOperationStatus.Message("No local drafts")
        assertEquals("No local drafts", info.visibleDetail)
        assertEquals("No local drafts", info.semanticSummary())
    }

    @Test fun numericProgressMustBeAuthoritativeAndFinite() {
        assertEquals(0f, NativeOperationStatus.Busy(1, "Download", 0f).progress!!, 0f)
        assertEquals(1f, NativeOperationStatus.Busy(1, "Download", 1f).progress!!, 0f)
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -0.1f, 1.1f)) {
            assertThrows(IllegalArgumentException::class.java) { NativeOperationStatus.Busy(1, "Download", bad) }
        }
    }

    @Test fun failureDetailCannotBeHiddenAndLabelsDoNotDuplicate() {
        assertThrows(IllegalArgumentException::class.java) { NativeOperationStatus.Failed("Download failed", "") }
        assertThrows(IllegalArgumentException::class.java) { NativeOperationStatus.Paused(" ") }
        val failure = NativeOperationStatus.Failed("Download failed", "Connection refused")
        assertEquals("Connection refused", failure.visibleDetail)
        assertEquals("Download failed, Connection refused", failure.semanticSummary())
        assertEquals("Paused", NativeOperationStatus.Paused("Paused", "Paused").semanticSummary())
    }
}
