package smallthingz.ui.email

import org.json.JSONObject

/** Existing local draft authority; its original matcher remains the exact
 * fallback for unusual source handles. This only filters presentation rows. */
interface DraftMirrorEntry {
    val owner: Pair<String, String>
    val providerKey: String
    val providerFolder: String
    fun mirrors(page: JSONObject, row: JSONObject): Boolean
}

private data class MirrorOwnerFolder(val owner: Pair<String, String>, val folder: String)
private data class MirrorSource(val folder: Int, val keys: Set<String>?)

/** One fresh projection, no retained cache or native action admission. */
fun filterDraftMirrors(
    page: JSONObject, rows: List<JSONObject>, drafts: List<DraftMirrorEntry>,
    hidden: (JSONObject) -> Boolean,
    ownerFor: (JSONObject?) -> Pair<String, String>?,
    folderKey: (JSONObject) -> String?
): List<JSONObject> {
    fun baseline() = rows.filterNot { row -> hidden(row) || drafts.any { it.mirrors(page, row) } }
    if (drafts.size <= 2) return baseline()
    if (!page.optBoolean("unified")) {
        val owner = ownerFor(page.optJSONObject("draftOwner"))
        val folder = folderKey(page)
        val keys = HashSet<String>()
        if (owner != null && folder != null) for (draft in drafts) {
            val key = draft.providerKey
            if (key.isNotEmpty() && draft.owner == owner && draft.providerFolder == folder) keys.add(key)
        }
        return rows.filterNot { row -> hidden(row) || (row.opt("key") as? String)?.let(keys::contains) == true }
    }
    val entries = page.optJSONArray("accountCounts") ?: return rows.filterNot(hidden)
    val grouped = HashMap<MirrorOwnerFolder, MutableSet<String>>()
    for (draft in drafts) {
        val key = draft.providerKey
        val folder = draft.providerFolder
        if (key.isNotEmpty() && folder.isNotEmpty())
            grouped.getOrPut(MirrorOwnerFolder(draft.owner, folder)) { HashSet() }.add(key)
    }
    val sources = HashMap<Int, MirrorSource>()
    val duplicate = HashSet<Int>()
    for (i in 0 until entries.length()) {
        val entry = entries.optJSONObject(i) ?: return baseline()
        val index = entry.opt("index") as? Int ?: return baseline()
        val folder = entry.opt("folder") as? Int ?: return baseline()
        if (index in duplicate) continue
        if (sources.containsKey(index)) {
            sources.remove(index)
            duplicate.add(index)
            continue
        }
        val owner = ownerFor(entry.optJSONObject("owner"))
        val key = folderKey(entry)
        val keys = if (owner != null && key != null) grouped[MirrorOwnerFolder(owner, key)] else null
        sources[index] = MirrorSource(folder, keys)
    }
    return rows.filterNot { row ->
        if (hidden(row)) return@filterNot true
        val key = row.opt("key") as? String ?: return@filterNot false
        val index = row.opt("accountIndex") as? Int ?: return@filterNot drafts.any { it.mirrors(page, row) }
        val folder = row.opt("folder") as? Int ?: return@filterNot drafts.any { it.mirrors(page, row) }
        val source = sources[index]
        source != null && source.folder == folder && source.keys?.contains(key) == true
    }
}
