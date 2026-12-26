package smallthingz.ui.email

import org.junit.Assert.*
import org.junit.Test

class MailSettingResultTest {
    @Test fun wordsCanSpanChoiceLabelAndOptions() {
        val result = MailSettingResult("Swipe left", "None · Mark read or unread · Add or remove star") {}
        assertTrue(result.matches("STAR   left"))
        assertFalse(result.matches("star right"))
        assertTrue(MailSettingResult("Message text size", "90% · 100% · 125%") {}.matches("125% text"))
    }

    @Test fun accountSearchRoutesToMatchingRowWithoutSavingQuery() {
        val opened = mutableListOf<Int>()
        val history = mutableListOf<String>()
        val results = listOf("one.invalid", "two.invalid").mapIndexed { index, host ->
            MailSettingResult("example", host, account = true) { opened += index }
        }
        val query = "account TWO.invalid example"
        results.single { it.matches(query) }.activate(query) { history += it }
        assertEquals(listOf(1), opened)
        assertTrue(history.isEmpty())
        MailSettingResult("Storage used") {}.activate("storage") { history += it }
        assertEquals(listOf("storage"), history)
    }
}
