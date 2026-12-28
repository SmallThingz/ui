package app.smallthingz.bettermail

import org.json.JSONObject

/** Keep actions tied to its original account, folder and message keys. */
internal class MailActions(
    private val ui: MainActivity,
    private val page: JSONObject,
    private val folders: List<JSONObject>,
) {
    private val model = ui.model
    private val folder = if (page.optBoolean("unified")) folders.indexOfFirst { it.label("name").equals("inbox",true) }
        else page.optInt("folder", -1)
    private val targets = folders.filter { it.optInt("id") != folder }
    private val archive = setOf("archive", "archives", "all mail", "[gmail]/all mail", "[google mail]/all mail")
    private val junk = setOf("spam", "junk", "junk email", "junk e-mail", "[gmail]/spam", "[google mail]/spam")
    private fun JSONObject.name() = label("name").trim().lowercase()
    private val current = folders.getOrNull(folder)?.name()
    private val spamTarget = targets.singleOrNull { it.name() in junk }
    private val archiveTarget = targets.singleOrNull { it.name() in archive }
    val canArchive get() = current !in archive && archiveTarget != null
    val canSpam get() = current !in junk && spamTarget != null

    fun batch(entries: List<JSONObject>, operation: String, destination: Int? = null) {
        val key = destination?.let { id -> folders.singleOrNull { it.optInt("id") == id }?.getString("key") }
        if (destination != null && key == null || model.transfer(page, entries, operation, key) == null)
            ui.notice("Message unavailable.")
    }

    fun markPageRead(entries: List<JSONObject>) {
        val count = entries.size
        MailSheet(ui).setTitle("Mark as read?")
            .setMessage(if (count == 1) "One unread message on this page." else "$count unread messages on this page.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Mark read") { _, _ -> batch(entries, "read") }.show()
    }

    fun move(entries: List<JSONObject>, copy: Boolean = false) {
        ui.choose(if (copy) "Copy to" else "Move to", targets.map { it.label("name") }) {
            if (copy) batch(entries, "copy", targets[it].getInt("id"))
            else transfer(entries, targets[it])
        }
    }

    fun archive(entries: List<JSONObject>) = archiveTarget?.let { transfer(entries, it) }

    fun spam(entries: List<JSONObject>) = spamTarget?.let { transfer(entries, it) }

    fun trash(entries: List<JSONObject>) = transfer(entries, null)

    private fun transfer(entries: List<JSONObject>, target: JSONObject?) {
        val undo = model.transfer(page, entries, if (target == null) "trash" else "move", target?.getString("key"))
            ?: return ui.notice("Message unavailable.")
        ui.afterTransfer()
        ui.notice("Moved to " + (target?.label("name") ?: "Trash"), undo)
    }
}
