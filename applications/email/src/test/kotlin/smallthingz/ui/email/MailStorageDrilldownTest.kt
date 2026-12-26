package smallthingz.ui.email

import org.junit.Assert.*
import org.junit.Test

class MailStorageDrilldownTest {
    private val route = MailStorageDrilldown<String>()
    private val rows = (1..81).toList()

    @Test fun nextPreviousAndBackToOverview() {
        assertFalse(route.back())
        route.open("Images")
        val first = route.window(rows)
        assertEquals((1..40).toList(), first.rows)
        assertFalse(first.hasPrevious)
        assertTrue(first.hasNext)
        route.move(1)
        val second = route.window(rows)
        assertEquals(40, second.start)
        assertEquals(80, second.end)
        assertEquals(81, second.total)
        assertTrue(second.hasPrevious)
        route.move(-1)
        assertEquals(first, route.window(rows))
        route.move(1)
        assertTrue(route.back())
        assertNull(route.category)
        assertFalse(route.back())
        route.open("Drafts")
        assertEquals("Drafts", route.category)
        assertEquals(first, route.window(rows))
    }

    @Test fun removingLastRowRewindsToLastAvailablePage() {
        route.open("Messages")
        route.move(2)
        assertEquals(listOf(81), route.window(rows).rows)
        val after = route.window(rows.take(80))
        assertFalse(after.hasNext)
        assertEquals((41..80).toList(), after.rows)
        val empty = route.window(emptyList<Int>())
        assertFalse(empty.hasPrevious)
        assertFalse(empty.hasNext)
        assertEquals(0, empty.end)
    }
}
