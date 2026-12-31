package smallthingz.ui.email

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageListProjectionTest {
    private fun row(id: Int, key: String, subject: String, preview: String = "") = JSONObject()
        .put("id", id).put("key", key).put("subject", subject).put("sender", "Synthetic")
        .put("preview", preview).put("accountIndex", 0)
    private fun page(vararg rows: JSONObject, warmed: Boolean = false, owner: String = "one") = JSONObject()
        .put("rows", JSONArray(rows.toList())).put("folder", 0)
        .put("folders", JSONArray().put(JSONObject().put("id", 0).put("key", "inbox")))
        .put("owner", JSONArray().put("fixture.invalid").put(owner)).put("warmed", warmed)
    private val labels = listOf("Fixture")

    @Test fun samePageReplayKeepsLocalSelectionButUnrelatedReplacementDropsIt() {
        val projection = MessageListProjection()
        val selected = linkedSetOf<Int>()
        val original = page(row(0, "first", "First"))
        projection.update(original, "", labels, selected)
        selected.add(0)
        projection.update(original, "", labels, selected)
        assertFalse(projection.update(original, "", labels, selected))
        assertEquals(setOf(0), selected)
        projection.update(page(row(0, "first", "First")), "", labels, selected)
        assertTrue(selected.isEmpty())
    }

    @Test fun searchUpdatesEmptyStateWithoutReprojectingIdenticalInput() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val page = page(row(0, "first", "First"), row(1, "second", "Second"))
        assertTrue(projection.update(page, "", labels, selection))
        assertNull(projection.emptyMessage(""))
        assertFalse(projection.update(page, "", labels.toList(), selection))
        assertTrue(projection.update(page, "absent", labels, selection))
        assertEquals("No matches", projection.emptyMessage("absent"))
        assertFalse(projection.update(page, "absent", labels, selection))
        assertTrue(projection.update(page, "first", labels, selection))
        assertEquals(listOf("first"), projection.items.map { it.getString("key") })
        assertNull(projection.emptyMessage("first"))
        assertTrue(projection.update(page(), "", labels, selection))
        assertEquals("No messages", projection.emptyMessage(""))
    }

    @Test fun passivePreviewRebindsVisibleRowsAndRetainsOnlyVisibleStableSelection() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val original = page(row(0, "first", "Casey first"), row(1, "second", "Casey second"))
        projection.update(original, "Casey", labels, selection)
        selection.addAll(listOf(0,1))
        assertTrue(projection.update(original, "Casey", labels, selection))
        assertFalse(projection.update(original, "Casey", labels, selection))
        // Warm enrichment has new row records and a changed index; keep
        // stable identity, not the old page index or stale row JSON.
        val warmed = page(row(0, "second", "Other"), row(1, "first", "Casey first", "New preview"), warmed = true)
        assertTrue(projection.update(warmed, "Casey", labels, selection))
        assertEquals(setOf(1), selection)
        assertEquals("New preview", projection.items.single().getString("preview"))
        assertFalse(projection.update(warmed, "Casey", labels, selection))
        assertTrue(projection.update(warmed, "none", labels, selection))
        assertTrue(selection.isEmpty())
        assertEquals("No matches", projection.emptyMessage("none"))
    }

    @Test fun malformedDuplicateIdsAndKeysCannotRetainSelection() {
        for (other in listOf(row(0, "", "Missing stable key"), row(-1, "first", "Missing ID"))) {
            val projection = MessageListProjection()
            val selection = linkedSetOf<Int>()
            val original = page(row(0, "first", "First"))
            projection.update(original, "", labels, selection)
            selection.add(0)
            projection.update(original, "", labels, selection)
            val duplicate = page(row(0, "first", "First"), other, warmed = true)
            assertTrue(projection.update(duplicate, "", labels, selection))
            assertTrue(selection.isEmpty())
        }
    }

    @Test fun coercedMalformedPairsAndAliasDuplicatesCannotAuthorizeWarmSelection() {
        fun retained(nextRows: List<JSONObject>): Set<Int> {
            val projection = MessageListProjection()
            val selection = linkedSetOf<Int>()
            val original = page(row(0, "7", "First"))
            projection.update(original, "", labels, selection)
            selection.add(0)
            projection.update(original, "", labels, selection)
            projection.update(page(*nextRows.toTypedArray(), warmed = true), "", labels, selection)
            return selection.toSet()
        }
        for (malformed in listOf(
            row(0, "7", "String ID").put("id", "0"),
            row(0, "7", "Fractional ID").put("id", 0.5),
            row(0, "7", "Overflow ID").put("id", 4294967296L),
            row(0, "7", "Numeric key").put("key", 7),
        )) assertTrue(retained(listOf(malformed)).isEmpty())
        // Even an invalid pair can collide with a real, otherwise valid ID
        // or key in the UI's broad lookup domain.
        assertTrue(retained(listOf(row(0, "7", "First"),
            row(1, "", "Coerced duplicate ID").put("id", "0"))).isEmpty())
        assertTrue(retained(listOf(row(0, "7", "First"),
            row(-1, "", "Coerced duplicate key").put("key", 7))).isEmpty())
    }

    @Test fun warmedScopeNeedsExactAccountAndRejectsContradictoryOwners() {
        fun retained(old: JSONObject, next: JSONObject): Set<Int> {
            val projection = MessageListProjection()
            val selection = linkedSetOf<Int>()
            projection.update(old, "", labels, selection)
            selection.add(0)
            projection.update(old, "", labels, selection)
            projection.update(next, "", labels, selection)
            return selection.toSet()
        }
        fun unsignedOwner(warmed: Boolean) = page(row(0, "first", "First"), warmed = warmed)
            .apply { remove("owner"); put("signedIn", "one") }
        assertTrue(retained(unsignedOwner(false), unsignedOwner(true)).isEmpty())
        val original = page(row(0, "first", "First"))
        val exact = page(row(0, "first", "First"), warmed = true)
            .apply { remove("owner"); put("draftOwner", JSONObject().put("host", "fixture.invalid").put("user", "one")) }
        assertEquals(setOf(0), retained(original, exact))
        val contradictory = page(row(0, "first", "First"), warmed = true)
            .put("draftOwner", JSONObject().put("host", "other.invalid").put("user", "one"))
        assertTrue(retained(original, contradictory).isEmpty())
        val whitespaceConflict = page(row(0, "first", "First"), warmed = true)
            .put("draftOwner", JSONObject().put("host", "fixture.invalid").put("user", "one "))
        assertTrue(retained(original, whitespaceConflict).isEmpty())
        val whitespaceOwner = page(row(0, "first", "First"), warmed = true, owner = "one ")
        assertTrue(retained(original, whitespaceOwner).isEmpty())
        val whitespaceHost = page(row(0, "first", "First"), warmed = true)
            .put("owner", JSONArray().put("fixture.invalid ").put("one"))
        assertTrue(retained(original, whitespaceHost).isEmpty())
        val numericFolderKey = page(row(0, "first", "First"), warmed = true)
            .put("folders", JSONArray().put(JSONObject().put("key", 7)))
        val stringFolderKey = page(row(0, "first", "First"))
            .put("folders", JSONArray().put(JSONObject().put("key", "7")))
        assertTrue(retained(stringFolderKey, numericFolderKey).isEmpty())
        val malformed = page(row(0, "first", "First"), warmed = true)
            .put("owner", JSONArray().put("fixture.invalid"))
        assertTrue(retained(original, malformed).isEmpty())
    }

    @Test fun scopeAndDuplicateIdentityFenceAndOrderKeyCache() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val original = page(row(0, "first", "First"), row(1, "second", "Second"))
        var orders = 0
        fun update(page: JSONObject, orderKey: Int) =
            projection.update(page, "", labels, selection, orderKey) { items ->
                orders++
                if (orderKey == 1) items.reversed() else items
            }
        assertTrue(update(original, 0))
        selection.add(0)
        assertTrue(update(original, 0))
        assertEquals(1, orders)
        assertTrue(update(original, 1))
        assertEquals(setOf(0), selection)
        assertEquals("second", projection.items.first().getString("key"))
        assertFalse(update(original, 1))
        assertEquals(2, orders)
        val duplicate = page(row(0, "first", "First"), row(1, "first", "Duplicate"), warmed = true)
        assertTrue(update(duplicate, 1))
        assertTrue(selection.isEmpty())
        val different = page(row(0, "first", "First"), warmed = true, owner = "two")
        selection.add(0)
        assertTrue(update(different, 1))
        assertTrue(selection.isEmpty())
    }
    private class CountingProjection(private val source: List<JSONObject>) : AbstractList<JSONObject>() {
        var accesses = 0
        override val size get() = source.size
        override fun get(index: Int): JSONObject { accesses++; return source[index] }
    }

    @Test fun indexedVisibleBindingAndOrdinaryAdmissionDoNotScanMailbox() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val entries = List(5003) { i -> row(i, "key-$i", if (i == 0) "singular-first" else "Message $i") }
        val live = page(*entries.toTypedArray())
        val visible = CountingProjection(entries)
        projection.update(live, "", labels, selection, orderKey = 1, order = { visible })
        visible.accesses = 0
        val last = entries.last()
        val binding = requireNotNull(projection.actionBindingAt(entries.lastIndex, last))
        assertEquals("one indexed bind lookup", 1, visible.accesses)
        assertTrue(projection.admitsAction(binding, live, entries.lastIndex))
        assertEquals("one indexed action lookup", 2, visible.accesses)
        assertNull(projection.actionBindingAt(entries.lastIndex, entries.first()))
        assertEquals(3, visible.accesses)
        assertNull(projection.actionBindingAt(-1, last))
        assertNull(projection.actionBindingAt(entries.size, last))
        assertEquals(3, visible.accesses)

        // Same page, different ordering: the old exact row is still visible,
        // and its identity/hash remain independent of its display position.
        val reversed = CountingProjection(entries.asReversed())
        projection.update(live, "", labels, selection, orderKey = 2, order = { reversed })
        reversed.accesses = 0
        assertTrue(projection.admitsAction(binding, live, entries.lastIndex))
        assertEquals("one wrong-position lookup then the same exact identity", 2, reversed.accesses)
        val moved = requireNotNull(projection.actionBindingAt(0,last))
        assertEquals(binding,moved); assertEquals(binding.hashCode(),moved.hashCode())
        assertTrue(projection.admitsAction(moved,live,entries.lastIndex))

        // Filtering out a row still fails closed even when its page and native
        // numeric id remain the same; no position is guessed for another row.
        projection.update(live, "singular-first", labels, selection, orderKey = 3, order = { it })
        assertEquals(1,projection.items.size)
        assertFalse(projection.admitsAction(binding,live,entries.lastIndex))
        assertFalse(projection.admitsAction(moved,live,entries.lastIndex))
        assertNull(projection.actionBindingAt(0,last))
    }

    @Test fun positionalBindingKeepsExactOwnerAndNativeIdAdmission() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val original = row(0,"first","First")
        val duplicate = row(0,"duplicate","Duplicate")
        val malformed = row(2,"bad","Malformed").put("id","2")
        val initial = page(original,duplicate,malformed)
        projection.update(initial,"",labels,selection,order={it})
        val first=requireNotNull(projection.actionBindingAt(0,original))
        val wrong=requireNotNull(projection.actionBindingAt(1,duplicate))
        val invalid=requireNotNull(projection.actionBindingAt(2,malformed))
        assertTrue(projection.admitsAction(first,initial,0))
        assertFalse(projection.admitsAction(wrong,initial,0));assertFalse(projection.admitsAction(wrong,initial,1))
        assertFalse(projection.admitsAction(invalid,initial,2))
        val replacement=page(original)
        projection.update(replacement,"",labels,selection,order={it})
        assertFalse(projection.admitsAction(first,replacement,0))
        assertFalse(projection.admitsAction(first,initial,0))
        assertTrue(projection.admitsAction(projection.actionBindingAt(0,original),replacement,0))
    }

    @Test fun sameNumericIdMustNotReplayActionAfterPageOrProjectionChange() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val old = row(0, "old", "First")
        val initial = page(old)
        projection.update(initial, "", labels, selection)
        val bound = projection.actionBinding(old)
        assertTrue(projection.admitsAction(bound, initial, 0))
        assertFalse(projection.admitsAction(bound, initial, 1))
        val replacement = row(0, "new", "Second")
        val next = page(replacement)
        // Model can publish before ListView rebinds the old row.
        assertFalse(projection.admitsAction(bound, next, 0))
        projection.update(next, "", labels, selection)
        assertFalse(projection.admitsAction(bound, next, 0))
        val fresh = projection.actionBinding(replacement)
        assertTrue(projection.admitsAction(fresh, next, 0))
        assertNotEquals(bound, fresh)
        assertEquals(fresh, projection.actionBinding(replacement))
        projection.update(next, "absent", labels, selection)
        assertFalse(projection.admitsAction(fresh, next, 0))
    }

    @Test fun readerAndWarmCopyRequireExactBoundPageAndRow() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val shared = row(0, "first", "First")
        val first = page(shared).put("selected", 0)
        projection.update(first, "", labels, selection)
        val bound = projection.actionBinding(shared)
        assertTrue(MessageListProjection.admitsReaderAction(first, first, shared))
        val copied = page(shared, warmed = true).put("selected", 0)
        assertFalse(MessageListProjection.admitsReaderAction(first, copied, shared))
        assertFalse(projection.admitsAction(bound, copied, 0))
        projection.update(copied, "", labels, selection)
        assertNotEquals(bound, projection.actionBinding(shared))
        assertTrue(MessageListProjection.admitsReaderAction(copied, copied, shared))
        assertFalse(MessageListProjection.admitsReaderAction(copied, copied, row(0, "first", "First")))
        for (malformed in listOf<Any>("0", 0.0, 4294967296L, -1, JSONObject.NULL)) {
            copied.put("selected", malformed)
            assertFalse("Malformed selected ID must not coerce: $malformed",
                MessageListProjection.admitsReaderAction(copied, copied, shared))
        }
        copied.put("selected", 0L)
        assertTrue(MessageListProjection.admitsReaderAction(copied, copied, shared))
    }

    @Test fun exactExplicitRefreshKeepsOnlySelectedVisibleUniqueStableKeys() {
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        val original = page(row(0,"keep","Match keep"),row(1,"missing","Match missing"),
            row(2,"filtered","Match filtered"),row(3,"duplicate","Match ambiguous")).put("number", 1)
        projection.update(original,"Match",labels,selection)
        selection.addAll(listOf(0,1,2,3))
        projection.update(original,"Match",labels,selection)
        val oldBinding=projection.actionBinding(original.getJSONArray("rows").getJSONObject(0))
        val refreshed = page(row(0,"new","Match new"),row(1,"filtered","Hidden by query"),
            row(2,"keep","Match keep updated"),row(3,"duplicate","Match one"),row(4,"duplicate","Match two")).put("number",1L)
        assertTrue(projection.update(refreshed,"Match",labels,selection,refreshOrigin=original))
        assertEquals(setOf(2),selection)
        assertEquals("keep",projection.items.single { it.optInt("id")==2 }.getString("key"))
        assertFalse(projection.admitsAction(oldBinding,refreshed,0))
    }

    @Test fun refreshSelectionCannotCrossWrongReceiptAccountFolderPageOrNavigation() {
        val cases=listOf("none","wrong","owner","folder","page","malformed","unified")
        for (broken in cases) {
            val projection=MessageListProjection()
            val selection=linkedSetOf<Int>()
            val original=page(row(0,"keep","First")).put("number",1)
            projection.update(original,"",labels,selection)
            selection.add(0)
            projection.update(original,"",labels,selection)
            val next=page(row(0,"keep","Next"),owner=if(broken=="owner")"other" else "one")
                .put("number",when(broken){"page"->2;"malformed"->"1";else->1})
            if(broken=="folder")next.getJSONArray("folders").getJSONObject(0).put("key","other")
            if(broken=="unified")next.put("unified",true)
            val receipt=when(broken){"none"->null;"wrong"->page(row(0,"keep","First")).put("number",1);else->original}
            assertTrue(projection.update(next,"",labels,selection,refreshOrigin=receipt))
            assertTrue("case $broken",selection.isEmpty())
        }
    }
    @Test fun unifiedRefreshTracksTheAccountWhenBothInboxesHaveTheSameUid() {
        fun inbox(vararg users: String): JSONObject {
            val sources = JSONArray()
            val messages = JSONArray()
            users.forEachIndexed { i, user ->
                sources.put(page().put("index", i).put("owner",
                    JSONObject().put("host", "fixture.invalid").put("user", user)))
                messages.put(row(i, "imap:1:1", user).put("folder", 0).put("accountIndex", i))
            }
            return JSONObject().put("unified", true).put("accountCounts", sources).put("rows", messages)
        }
        val projection = MessageListProjection()
        val selection = linkedSetOf<Int>()
        projection.update(inbox("a", "b"), "", labels, selection)
        selection.add(0)
        projection.update(inbox("b", "a"), "", labels, selection)
        assertEquals(setOf(1), selection)
        projection.update(inbox("b", "c"), "", labels, selection)
        assertTrue(selection.isEmpty())
    }

    @Test fun unfilteredRefreshSkipsInvalidRowsWithoutChangingRowOwnership() {
        val first = row(0, "a", "One")
        val last = row(3, "b", "Two")
        val source = page(first).apply {
            getJSONArray("rows").put(JSONObject.NULL).put(42).put(last)
        }
        val projection = MessageListProjection()
        val selection = mutableSetOf<Int>()
        assertTrue(projection.update(source, "", emptyList(), selection, order = { it }))
        assertEquals(listOf(first, last), projection.items)
        val binding = projection.actionBindingAt(1, last)
        assertTrue(projection.admitsAction(binding, source, 3))
        assertTrue(projection.update(source, "One", emptyList(), selection))
        assertFalse(projection.admitsAction(binding, source, 3))
    }
}
