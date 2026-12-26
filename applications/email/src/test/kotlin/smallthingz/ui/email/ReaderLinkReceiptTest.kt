package smallthingz.ui.email

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLinkReceiptTest {
    private data class EqualValue(val id: Int)

    @Test fun currentCommittedVisiblePageAdmitsAtOfferAndConfirmation() {
        val page = EqualValue(1)
        val view = EqualValue(2)
        val document = EqualValue(3)
        val receipt = ReaderLinkReceipt(page, view, document, 7L)
        assertTrue(receipt.admits(page, view, document, document, 7L, true))
        assertTrue(receipt.admits(page, view, document, document, 7L, true))
        assertFalse(receipt.admits(page, view, document, null, 7L, true))
        assertFalse(receipt.admits(page, view, document, document, 7L, false))
    }

    @Test fun routeRetirementOrVisualReplacementCannotReopenOldConfirmation() {
        val page = EqualValue(1)
        val view = EqualValue(2)
        val document = EqualValue(3)
        val receipt = ReaderLinkReceipt(page, view, document, 7L)
        val replacement = EqualValue(3)
        assertFalse(receipt.admits(EqualValue(1), view, document, document, 7L, true))
        assertFalse(receipt.admits(page, EqualValue(2), document, document, 7L, true))
        assertFalse(receipt.admits(page, view, replacement, replacement, 7L, true))
        assertFalse(receipt.admits(page, view, replacement, document, 7L, true))
        assertFalse(receipt.admits(page, view, document, replacement, 7L, true))
        // The exact page and view can be redisplayed after hide/background/return.
        assertFalse(receipt.admits(page, view, document, document, 8L, true))
        assertFalse(receipt.admits(null, view, document, document, 7L, true))
        assertFalse(receipt.admits(page, null, document, document, 7L, true))
    }
}
