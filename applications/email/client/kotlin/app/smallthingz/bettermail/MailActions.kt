package app.smallthingz.bettermail

import org.json.JSONObject

/** Folder keys belong to a single source on the captured page. */
internal class MailDestinations(page: JSONObject, entries: List<JSONObject>) {
    private val unified = page.optBoolean("unified")
    private val sources = entries.map { it.optInt("accountIndex", -1) }.distinct().associateWith {
        if (unified) UnifiedMailboxRoute.source(page, it)?.value else page
    }
    class Folder(val name: String, val key: String)
    val targets = sources.mapValues { (_, source) ->
        val current = source?.optInt("folder", -1)
        source?.optJSONArray("folders")?.objects().orEmpty().mapIndexedNotNull { index, folder ->
            if (index == current) null else (folder.opt("key") as? String)?.let { Folder(folder.label("name"), it) }
        }
    }
    val available = targets.isNotEmpty() && targets.values.all { it.isNotEmpty() }
    fun account(index: Int): String {
        val owner = sources[index]?.optJSONObject("owner") ?: return ""
        return "${owner.label("user")} · ${owner.label("host")}"
    }

    private fun matching(roles: List<String>, names: Set<String>): Map<Int, String>? {
        if (!available) return null
        return targets.mapValues { (index, options) ->
            val source = sources[index] ?: return null
            val folders = source.optJSONArray("folders") ?: return null
            val current = folders.optJSONObject(source.optInt("folder", -1))
            if (current?.has("unifiedFolder") == true) {
                val destination = roles.firstNotNullOfOrNull { UnifiedFolders.index(source, it) } ?: return null
                if (destination == source.optInt("folder", -1)) return null
                return@mapValues folders.optJSONObject(destination)?.opt("key") as? String ?: return null
            }
            if (current?.label("name")?.trim()?.lowercase() in names) return null
            options.singleOrNull { it.name.trim().lowercase() in names }?.key ?: return null
        }
    }
    val archive = matching(listOf("archive", "all"), setOf("archive", "archives", "all mail", "[gmail]/all mail", "[google mail]/all mail"))
    val spam = matching(listOf("spam"), setOf("spam", "junk", "junk email", "junk e-mail", "[gmail]/spam", "[google mail]/spam"))
    val common by lazy {
        val byName = targets.mapValues { (_, options) -> options.groupBy { it.name } }
        byName.values.firstOrNull()?.keys.orEmpty().mapNotNull { name ->
            if (name.isBlank()) return@mapNotNull null
            name to byName.mapValues { (_, options) -> options[name]?.singleOrNull()?.key ?: return@mapNotNull null }
        }
    }
}

/** Capture the displayed order before publishing a removal. The list can
 * re-render synchronously and lose the reader's anchor during transfer(). */
internal class TransferReader(val source: JSONObject, private val visible: List<JSONObject>, val current: JSONObject) {
    fun next(hidden: Set<Pair<Int, String>>): JSONObject? {
        val anchor = visible.indexOf(current)
        if (anchor < 0) return null
        fun available(row: JSONObject) = (row.optInt("accountIndex", -1) to row.optString("key")) !in hidden
        for (i in anchor..visible.lastIndex) if (available(visible[i])) return visible[i]
        for (i in anchor - 1 downTo 0) if (available(visible[i])) return visible[i]
        return null
    }
}

internal class MailActions(
    private val ui: MainActivity,
    private val page: JSONObject,
    private val entries: List<JSONObject>,
) {
    val destinations by lazy { MailDestinations(page, entries) }

    fun batch(operation: String, keys: Map<Int, String>? = null, label: String? = null) {
        val reader = if (operation == "trash" && ui.model.reading) ui.captureTransferReader() else null
        val undo = ui.model.transfer(page, entries, operation, keys, keepReader = reader != null)
            ?: return ui.notice("Message or folder changed. Select the messages again.")
        if (operation == "move" || operation == "trash") {
            ui.afterTransfer(reader)
            ui.notice(if (label == null) "Moving messages" else "Moving to $label", undo)
        }
    }

    fun move(copy: Boolean = false) {
        val title = if (copy) "Copy to" else "Move to"
        val operation = if (copy) "copy" else "move"
        val groups = destinations.targets.entries.toList()
        fun choose(position: Int, keys: Map<Int, String>) {
            val (index, options) = groups[position]
            val heading = if (groups.size == 1) title else "$title · ${destinations.account(index)}"
            ui.choose(heading, options.map { it.name }) {
                val target = options[it]
                val chosen = keys + (index to target.key)
                if (position < groups.lastIndex) choose(position + 1, chosen)
                else batch(operation, chosen, target.name.takeIf { groups.size == 1 })
            }
        }
        if (groups.size == 1 || destinations.common.isEmpty()) return choose(0, emptyMap())
        val common = destinations.common
        ui.choose(title, common.map { it.first } + "Choose per account") {
            if (it == common.size) choose(0, emptyMap())
            else batch(operation, common[it].second, common[it].first)
        }
    }

    fun trash() = batch("trash", label = "Trash")
}
