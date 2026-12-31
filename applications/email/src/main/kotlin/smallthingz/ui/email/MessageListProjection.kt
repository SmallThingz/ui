package smallthingz.ui.email

import org.json.JSONObject

/** Visible page projection and selection ownership, independent of toolbar/reader state. */
class MessageListProjection {
    var items: List<JSONObject> = emptyList()
        private set
    private var previousPage: JSONObject? = null
    private var previousQuery = ""
    private var previousLabels: List<String> = emptyList()
    private var previousOrderKey: Any? = null
    private var previousSelection: Set<Int> = emptySet()

    private data class Account(val host: String, val user: String)
    private data class Scope(val owner: Account, val folder: String)

    private fun account(host: Any?, user: Any?): Account? {
        val h = host as? String ?: return null
        val u = user as? String ?: return null
        // Compare the exact account tuple, not a normalized spelling.
        return if (h.isBlank() || u.isBlank()) null else Account(h, u)
    }

    // The protocol emits integer indices, not JSON strings or floating
    // point numbers. Never let JSONObject.optInt coerce a malformed record
    // into a valid selection identity (or truncate/wrap a large Long).
    private fun strictKey(raw: Any?): String? = (raw as? String)?.takeIf { it.isNotBlank() }

    private fun scope(page: JSONObject): Scope? {
        if (page.optBoolean("unified")) return null
        val folderIndex = strictId(page.opt("folder")) ?: return null
        val folder = page.optJSONArray("folders")?.optJSONObject(folderIndex)?.opt("key") as? String
            ?: return null
        // The backend can emit the explicit draft owner or the cached account
        // tuple. Both contain host + user. A signed-in username alone cannot
        // distinguish two servers; contradictory or malformed supplied owners
        // must not authorize retaining a selection across page revisions.
        val draft = page.optJSONObject("draftOwner")?.let { account(it.opt("host"), it.opt("user")) }
        val cached = page.optJSONArray("owner")?.takeIf { it.length() == 2 }
            ?.let { account(it.opt(0), it.opt(1)) }
        if ((page.has("draftOwner") && draft == null) || (page.has("owner") && cached == null) ||
            (draft != null && cached != null && draft != cached)) return null
        val owner = draft ?: cached ?: return null
        // Maildir uses the empty relative path for its root Inbox.
        if (folder.isBlank() && !(folder.isEmpty() && owner.host == "maildir")) return null
        return Scope(owner, folder)
    }

    private fun rows(page: JSONObject) = page.optJSONArray("rows")?.let { array ->
        buildList(array.length()) {
            for (index in 0 until array.length()) array.optJSONObject(index)?.let { add(it) }
        }
    }.orEmpty()

    private fun label(row: JSONObject, name: String) =
        if (row.isNull(name)) "" else row.optString(name)

    private fun identity(page: JSONObject, row: JSONObject, broad: Boolean = false): Pair<Scope?, String>? {
        val key = if (broad) label(row, "key") else strictKey(row.opt("key")) ?: return null
        if (!page.optBoolean("unified")) return null to key
        val index = strictId(row.opt("accountIndex")) ?: return null
        val sources = page.optJSONArray("accountCounts") ?: return null
        var source: JSONObject? = null
        for (i in 0 until sources.length()) {
            val candidate = sources.optJSONObject(i) ?: continue
            if (strictId(candidate.opt("index")) == index) {
                if (source != null) return null
                source = candidate
            }
        }
        val owner = source?.optJSONObject("owner") ?: return null
        val account = account(owner.opt("host"), owner.opt("user")) ?: return null
        val folder = strictId(source.opt("folder")) ?: return null
        if (folder != strictId(row.opt("folder"))) return null
        val name = strictKey(source.optJSONArray("folders")?.optJSONObject(folder)?.opt("key")) ?: return null
        return Scope(account, name) to key
    }

    private fun uniqueIdentities(page: JSONObject, rows: List<JSONObject>): Map<Int, Pair<Scope?, String>> {
        val pairs = rows.mapNotNull { row ->
            val id = strictId(row.opt("id"))
            val key = identity(page, row)
            if (id != null && key != null) id to key else null
        }
        // An incomplete or coercible malformed row still makes a repeated
        // ID or key ambiguous. Count both broad identity domains before
        // discarding invalid pairs; broad counts never authorize retention.
        val idCounts = rows.map { it.optInt("id", -1) }.filter { it >= 0 }.groupingBy { it }.eachCount()
        val keyCounts = rows.mapNotNull { identity(page, it, broad = true) }.groupingBy { it }.eachCount()
        return pairs.filter { idCounts[it.first] == 1 && keyCounts[it.second] == 1 }.toMap()
    }

    private fun pageNumber(raw: Any?): Long? = when (raw) {
        is Int -> raw.toLong().takeIf { it > 0 }
        is Long -> raw.takeIf { it > 0 }
        else -> null
    }

    private fun sameRefreshScope(old: JSONObject, next: JSONObject, origin: JSONObject?): Boolean =
        old === origin && scope(old)?.let { it == scope(next) } == true &&
            pageNumber(old.opt("number"))?.let { it == pageNumber(next.opt("number")) } == true

    /** A view-position receipt owns only the exact old page/row and its exact
     * replacement. It grants no message action and allocates no per-row index. */
    class ScrollAnchor internal constructor(internal val origin: JSONObject, internal val target: JSONObject,
        internal val row: JSONObject, internal val position: Int)

    fun scrollAnchorAt(position: Int, target: JSONObject, refreshOrigin: JSONObject?): ScrollAnchor? {
        val old = previousPage ?: return null
        val unified = old.optBoolean("unified") && target.optBoolean("unified")
        if (!unified && !sameRefreshScope(old, target, refreshOrigin)) return null
        val row = items.getOrNull(position) ?: return null
        val id = strictId(row.opt("id")) ?: return null
        if (!exactActionRow(old, row, id)) return null
        return ScrollAnchor(old, target, row, position)
    }

    // Find precisely one row in the broad identity domain, rejecting a
    // coerced duplicate even if its strict ID/key is invalid. Unlike the
    // multi-selection path this needs no all-row map or retained index.
    private fun uniqueAnchorRow(page: JSONObject, expected: Pair<Scope?, String>): JSONObject? {
        val source = page.optJSONArray("rows") ?: return null
        var match: JSONObject? = null
        for (i in 0 until source.length()) {
            val row = source.optJSONObject(i) ?: continue
            if (identity(page, row, broad = true) != expected) continue
            if (match != null || identity(page, row) != expected) return null
            match = row
        }
        val row = match ?: return null
        val id = strictId(row.opt("id")) ?: return null
        if (!exactActionRow(page, row, id)) return null
        for (i in 0 until source.length()) {
            if (i != id && source.optJSONObject(i)?.optInt("id", -1) == id) return null
        }
        return row
    }

    fun resolveScrollAnchor(anchor: ScrollAnchor): Int? {
        if (previousPage !== anchor.target) return null
        val row = if (anchor.origin === anchor.target) anchor.row else {
            val identity = identity(anchor.origin, anchor.row) ?: return null
            if (uniqueAnchorRow(anchor.origin, identity) !== anchor.row) return null
            uniqueAnchorRow(anchor.target, identity) ?: return null
        }
        val id = strictId(row.opt("id")) ?: return null
        if (!exactActionRow(anchor.target, row, id)) return null
        return if (items.getOrNull(anchor.position) === row) anchor.position else
            items.indexOfFirst { it === row }.takeIf { it >= 0 }
    }

    /** Return true only when one adapter notification is needed. */
    fun update(
        page: JSONObject, query: String, labels: List<String>, selection: MutableSet<Int>,
        orderKey: Any? = null,
        refreshOrigin: JSONObject? = null,
        order: (List<JSONObject>) -> List<JSONObject> = { rows ->
            rows.groupBy {
                it.optInt("accountIndex", -1) to label(it, "thread").ifEmpty { it.optInt("id", -1) }
            }.values.flatten()
        },
    ): Boolean {
        val oldPage = previousPage
        val reproject = oldPage !== page || previousQuery != query || previousLabels != labels ||
            previousOrderKey != orderKey
        if (reproject) {
            val samePage = oldPage === page
            val sameWarmScope = oldPage != null && page.optBoolean("warmed") &&
                scope(oldPage)?.let { it == scope(page) } == true
            // Only a host-owned exact preceding page receipt permits a
            // refresh (not arbitrary new JSON) to retain selections.
            val sameRefreshScope = oldPage != null && sameRefreshScope(oldPage, page, refreshOrigin)
            val retain = selection.isNotEmpty() && if (page.optBoolean("unified"))
                oldPage?.optBoolean("unified") == true
            else samePage || sameWarmScope || sameRefreshScope
            val sourceRows = rows(page)
            val oldIdentities = if (retain) uniqueIdentities(oldPage!!, if (samePage) sourceRows else rows(oldPage))
                else emptyMap()
            val selectedKeys = if (retain) {
                val visibleOldIds = items.mapTo(hashSetOf()) { it.optInt("id", -1) }
                selection.mapNotNullTo(hashSetOf()) { id -> oldIdentities[id]?.takeIf { id in visibleOldIds } }
            } else emptySet()
            items = order(if (query.isEmpty()) sourceRows else sourceRows.filter {
                label(it, "sender").contains(query, true) || label(it, "subject").contains(query, true) ||
                    label(it, "preview").contains(query, true) ||
                    labels.getOrNull(it.optInt("accountIndex", -1)).orEmpty().contains(query, true)
            })
            selection.clear()
            if (selectedKeys.isNotEmpty()) {
                val nextIdentities = if (samePage) oldIdentities else uniqueIdentities(page, sourceRows)
                for (row in items) {
                    val id = row.optInt("id", -1)
                    if (nextIdentities[id]?.let { it in selectedKeys } == true) selection.add(id)
                }
            }
            previousPage = page
            previousQuery = query
            previousLabels = labels.toList()
            previousOrderKey = orderKey
        }
        val selectionChanged = previousSelection != selection
        if (selectionChanged) previousSelection = selection.toSet()
        return reproject || selectionChanged
    }

    /** An on-screen row owns the exact page and row objects used to bind it.
     * A recycled numeric ID is not a message identity. */
    class ActionBinding internal constructor(internal val page: JSONObject, internal val row: JSONObject,
        internal val visiblePosition: Int) {
        // Preserve the old internal constructor for already compiled users;
        // its unknown position uses the same exact membership fallback.
        internal constructor(page: JSONObject, row: JSONObject) : this(page, row, -1)
        override fun equals(other: Any?) = other is ActionBinding && page === other.page && row === other.row
        override fun hashCode() = 31 * System.identityHashCode(page) + System.identityHashCode(row)
    }

    /** The adapter already owns an exact visible position and row. No list
     * scan (or per-message index) is needed to bind an ordinary visible row. */
    fun actionBindingAt(position: Int, row: JSONObject): ActionBinding? {
        val page = previousPage ?: return null
        return if (items.getOrNull(position) === row) ActionBinding(page, row, position) else null
    }

    fun actionBinding(row: JSONObject): ActionBinding? {
        val page = previousPage ?: return null
        val position = items.indexOfFirst { it === row }
        return if (position >= 0) ActionBinding(page, row, position) else null
    }

    fun admitsAction(binding: ActionBinding?, page: JSONObject, id: Int): Boolean =
        binding != null && binding.page === page && previousPage === page &&
            exactActionRow(page, binding.row, id) &&
            // A same-page filter/reorder can move the exact row after binding.
            // Normal unchanged membership is constant-time; keep precisely
            // the prior identity search when the position no longer matches.
            (items.getOrNull(binding.visiblePosition) === binding.row || items.any { it === binding.row })

    companion object {
        private fun strictId(raw: Any?): Int? = when (raw) {
            is Byte -> raw.toInt()
            is Short -> raw.toInt()
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()
            else -> null
        }?.takeIf { it >= 0 }

        private fun exactActionRow(page: JSONObject, row: JSONObject, id: Int): Boolean {
            if (id < 0 || page.optJSONArray("rows")?.optJSONObject(id) !== row) return false
            return strictId(row.opt("id")) == id && (row.opt("key") as? String)?.isNotBlank() == true
        }

        fun admitsReaderAction(bound: JSONObject, live: JSONObject, row: JSONObject): Boolean {
            if (bound !== live) return false
            val selected = strictId(live.opt("selected")) ?: return false
            return exactActionRow(live, row, selected)
        }
    }

    fun emptyMessage(query: String): String? =
        if (items.isNotEmpty()) null else if (query.isBlank()) "No messages" else "No matches"
}
