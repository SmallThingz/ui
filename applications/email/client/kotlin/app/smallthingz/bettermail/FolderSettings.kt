package app.smallthingz.bettermail

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import smallthingz.ui.common.ToggleRow
import smallthingz.ui.common.ToggleState
import smallthingz.ui.components.NativeText

internal fun MainActivity.folderSettings(returnToIncoming: Boolean = false) {
    val index = model.settingsIndex
    val account = model.settingsAccount()?.takeUnless { it.pending } ?: return settings()
    val prefs = MailAccountPreferences(this, account.host, account.user)
    val body = column()
    val summary = NativeText(this, palette.pageControls).apply {
        text = "Loading folders…"
        setPadding(0, 0, 0, dp(12))
    }
    body.addView(summary, -1, -2)
    val controlsToClose = mutableListOf<ToggleRow>()
    var job: Job? = null
    var changed = false
    fun current() = body.isAttachedToWindow && model.settingsIndex == index &&
        model.settingsAccount()?.let { !it.pending && it.host == account.host && it.user == account.user } == true
    showPage("Folders", body, "account-folders", onBack = { if (returnToIncoming && current()) accountServer(false) else serverSettings() }, cleanup = {
        job?.cancel()
        controlsToClose.forEach { it.close() }
        if (changed) model.folderPreferencesChanged()
    })
    job = lifecycleScope.launch {
        val folders = try { model.settingsFolders(index) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { emptyList() }
        if (!current()) return@launch
        if (folders.isEmpty()) {
            summary.text = "Refresh to load folders."
            return@launch
        }
        body.removeView(summary)
        val hidden = prefs.hiddenFolders
        for (folder in folders) {
            val key = folder.opt("key") as? String ?: continue
            val inbox = UnifiedFolders.inbox(folder)
            val hash = UnifiedFolders.digest(key)
            val state = ToggleState(folder.label("name").ifBlank { key }, inbox || hash !in hidden, !inbox)
            lateinit var row: ToggleRow
            row = ToggleRow(this@folderSettings, state, controls) { checked ->
                if (!inbox && current()) {
                    prefs.hiddenFolders = if (checked) prefs.hiddenFolders - hash else prefs.hiddenFolders + hash
                    row.bind(state.copy(checked = checked), controls)
                    changed = true
                }
            }
            controlsToClose += row
            body.addView(row.view, -1, -2)
        }
    }
}
