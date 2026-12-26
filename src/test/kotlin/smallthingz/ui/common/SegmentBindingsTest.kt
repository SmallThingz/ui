package smallthingz.ui.common

import org.junit.Assert.*
import org.junit.Test

class SegmentBindingsTest {
    private val first = SegmentOption(1, "Same")
    private val second = SegmentOption(2, "Same")
    private val options = listOf(first, second)
    private val model = SegmentBindings<Int, String> { id, _ -> id }

    @Test fun selectionOnlyAndEquivalentBindsKeepRows() {
        val id = model.bind(options, 1)
        val rows = model.rows
        assertNotEquals(id, model.selectionId(2))
        assertEquals(model.selectionId(2), model.bind(options.toList(), 2))
        assertSame(rows, model.rows)
        assertEquals(1, model.value(id))
    }

    @Test fun mutableListReorderAndRelabelKeepIds() {
        val items = options.toMutableList()
        val id = model.bind(items, 1)
        items.reverse()
        items[1] = first.copy(label = "Changed")
        assertEquals(id, model.bind(items, 1))
        assertEquals(id, model.rows.last())
    }

    @Test fun removedIdsStayRetired() {
        val id = model.bind(options, 1)
        model.bind(listOf(second), 2)
        assertNull(model.value(id))
        assertNotEquals(id, model.bind(options, 1))
        assertNull(model.value(id))
    }

    @Test fun invalidUpdatesLeaveBindingsIntact() {
        val id = model.bind(options, 1)
        val rows = model.rows
        assertThrows(IllegalArgumentException::class.java) { model.bind(options, 3) }
        assertThrows(IllegalArgumentException::class.java) { model.selectionId(3) }
        assertThrows(IllegalArgumentException::class.java) { model.bind(listOf(first), 2) }
        assertThrows(IllegalArgumentException::class.java) { model.bind(listOf(first, first), 1) }
        assertThrows(IllegalArgumentException::class.java) { model.bind(emptyList(), 1) }
        assertSame(rows, model.rows)
        assertEquals(1, model.value(id))
    }

    @Test fun disabledSettingAnnouncesDistinctReasonsOnly() {
        val source = listOf(first.copy(disabledReason = "Unused"),
            second.copy(enabled = false, disabledReason = " Setup "),
            SegmentOption(3, "Third", false, "Requires permission"),
            SegmentOption(4, "Fourth", false, " "))
        val disabled = source.withSelectorEnabled(false, "Setup")
        assertTrue(disabled.none { it.enabled })
        assertEquals(listOf(null, null, "Requires permission", null), disabled.map { it.disabledReason })
        assertSame(source, source.withSelectorEnabled(true))
        assertTrue(source.first().enabled)
        assertEquals(" Setup ", source.withSelectorEnabled(false)[1].disabledReason)
    }
}
