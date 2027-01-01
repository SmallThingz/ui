package app.smallthingz.bettermail

import android.text.format.DateUtils
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import smallthingz.ui.components.NativeSettingsRow

internal data class SavedDraft(override val owner: Pair<String, String>, val item: JSONObject) :
    smallthingz.ui.email.DraftMirrorEntry {
    override val providerKey get() = item.label("providerKey")
    override val providerFolder get() = item.label("providerFolder")

    fun matches(query: String) = query.isBlank() || listOf(owner.second, item.label("to"), item.label("subject"))
        .any { it.contains(query, true) }

    override fun mirrors(page: JSONObject, row: JSONObject): Boolean {
        val key = item.label("providerKey")
        val folder = item.label("providerFolder")
        if (key.isEmpty() || folder.isEmpty() || key != row.opt("key")) return false
        if (!page.optBoolean("unified")) return owner == UnifiedMailboxRoute.owner(page.optJSONObject("draftOwner")) &&
            folder == UnifiedMailboxRoute.folderKey(page)
        val source = page.optJSONArray("accountCounts")?.objects()?.singleOrNull {
            it.opt("index") == row.opt("accountIndex")
        } ?: return false
        return owner == UnifiedMailboxRoute.owner(source.optJSONObject("owner")) &&
            source.opt("folder") == row.opt("folder") && folder == UnifiedMailboxRoute.folderKey(source)
    }

    fun bind(ui: MainActivity, row: NativeSettingsRow, unified: Boolean, open: () -> Unit) {
        val detail = listOfNotNull(
            item.label("to").ifBlank { "No recipient" },
            owner.second.takeIf { unified },
            when {
                item.optBoolean("uncertain") -> "Delivery uncertain"
                !item.optBoolean("providerSynced") -> "Saved on this device"
                else -> null
            }
        ).joinToString(" · ")
        row.bind(item.label("subject").ifBlank { "(No subject)" }, detail,
            icon = ui.getDrawable(R.drawable.ic_drafts),
            value = DateUtils.getRelativeTimeSpanString(item.optLong("updated"),
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS), onClick = open)
    }
}

internal fun draftFolder(page: JSONObject): Int? =
    if (page.optBoolean("unified")) page.optJSONArray("folders")?.objects()
        ?.indexOfFirst { it.opt("key") == "drafts" }?.takeIf { it >= 0 }
    else UnifiedFolders.index(page, "drafts")

/** Local rows are editor receipts, never message IDs or IMAP action targets. */
internal class DraftFolder(private val ui: MainActivity, private val changed: () -> Unit) {
    private var page: JSONObject? = null
    private var revision = -1L
    private var job: Job? = null
    private var entries = emptyList<SavedDraft>()
    var visible = emptyList<SavedDraft>()
        private set
    var localOnly: JSONObject? = null

    fun bind(view: JSONObject, query: String) {
        val model = ui.model
        if (view !== localOnly) localOnly = null
        val current = view.takeIf { it === localOnly || draftFolder(it) == it.optInt("folder", -1) }
        if (page !== current || revision != model.draftRevision.value) {
            job?.cancel()
            page = current
            revision = model.draftRevision.value
            entries = emptyList()
            if (current != null && MailEngine.available) job = ui.lifecycleScope.launch {
                try {
                    val loaded = model.savedDrafts(current)
                    if (page === current && model.listPage() === current) {
                        entries = loaded
                        changed()
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (model.listPage() === current) ui.notice("Could not load saved drafts")
                }
            }
        }
        visible = if (current == null) emptyList() else entries.filter { it.matches(query) }
    }
}


/** A provider-only draft is a new copy. No local revision or sender data
 * may cross from the message into the composer. */
internal data class ProviderDraft(val id: Long, val owner: Pair<String, String>, val folder: String, val key: String) {
    companion object {
        fun capture(page: JSONObject): ProviderDraft? {
            val index = page.optInt("folder", -1)
            if (page.optBoolean("unified") || index < 0 || draftFolder(page) != index) return null
            val row = page.optJSONArray("rows")?.optJSONObject(page.optInt("selected", -1)) ?: return null
            return ProviderDraft(page.originalSourceId() ?: return null,
                UnifiedMailboxRoute.owner(page.optJSONObject("draftOwner"), canonical = true) ?: return null,
                UnifiedMailboxRoute.folderKey(page) ?: return null,
                row.label("key").takeIf { it.isNotBlank() } ?: return null)
        }
    }

    fun request(): JSONObject = JSONObject().put("action","message-source").put("path","draft-copy")
        .put("id",id).put("key",key).put("folderKey",folder)
        .put("owner", JSONObject().put("host",owner.first).put("user",owner.second))

    fun editor(result: JSONObject): JSONObject {
        check(result.optLong("id", -1) == id && result.opt("key") == key && result.opt("folderKey") == folder &&
            UnifiedMailboxRoute.owner(result.optJSONObject("owner"), canonical = true) == owner)
        val fields = result.getJSONObject("editor")
        val copy = JSONObject()
        for (name in listOf("to","cc","bcc","subject","body","replyTo","parent")) {
            fields.opt(name)?.let { copy.put(name, it as String) }
        }
        check(copy.has("body"))
        fields.optJSONArray("attachments")?.let { copy.put("attachments", it) }
        return copy
    }
}

internal fun MainActivity.editDraftCopy(page: JSONObject, source: ProviderDraft) {
    fun current() = !inPage && editor == null && model.reading && model.page.value === page &&
        source == ProviderDraft.capture(page) && model.ownsLocalDraft(page.getJSONObject("draftOwner"))
    if (!current()) return
    lifecycleScope.launch {
        try {
            val (copy, plain) = kotlinx.coroutines.withContext(MailEngine.worker) {
                val result = JSONObject(MailEngine.request(source.request().toString()))
                source.editor(result) to result.optBoolean("plainCopy")
            }
            if (!current()) return@launch
            editor = Composer(this@editDraftCopy, copy)
            if (plain) notice("This copy uses plain text. The original draft is unchanged.")
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { if (current()) notice("Could not copy this draft. The original is unchanged.") }
    }
}
