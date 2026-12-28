package smallthingz.ui.email

import org.junit.Assert.*
import org.junit.Test

class ReaderImageBudgetTest {
    @Test fun boundedPrefixReportsOmittedMarkerWithoutSelectingIt() {
        val markers = (0..32).map { "<!--bm-image:synthetic-$it-->" }
        val prefix = "ignored<!--bm-image:header-->"
        val exact = ReaderImageBudget.select(prefix + markers.take(32).joinToString(""), prefix.length)
        assertFalse(exact.limited)
        assertEquals(markers.take(32).joinToString("\n", postfix="\n"), exact.markers)
        val limited = ReaderImageBudget.select(prefix + markers.joinToString("") + "tail", prefix.length)
        assertTrue(limited.limited)
        assertEquals(exact.markers, limited.markers)
        assertFalse(limited.markers.contains(markers.last()))
        assertFalse(ReaderImageBudget.select(markers.take(32).joinToString("") + "<!--bm-image:unterminated", 0).limited)
        assertEquals(ReaderImageBudget.Selection("", false), ReaderImageBudget.select("ordinary",0))
    }
}
