package app.smallthingz.bettermail

import android.text.InputType
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import smallthingz.ui.dsl.SettingsSection
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph

internal fun intervalLabel(minutes: Int) = when {
    minutes == 0 -> "Manual"
    minutes == 1 -> "1 minute"
    minutes == 60 -> "1 hour"
    minutes % 60 == 0 -> "${minutes / 60} hours"
    else -> "$minutes minutes"
}

internal fun MainActivity.refreshSettings(returnToIncoming: Boolean = false) {
    val account = model.settingsAccount()?.takeUnless { it.pending } ?: return settings()
    fun done() {
        if (returnToIncoming && model.settingsCurrent(account)) accountServer(false) else serverSettings()
    }
    val prefs = MailAccountPreferences(this, account.host, account.user)
    val presets = listOf(0, 5, 15, 30, 60, 300, 720, 1440)
    val group = SettingsSection(this, palette, controls.uiAppearance.groupSurfaces.settingsGroup)
    var selected = prefs.refreshMinutes.takeIf { it in presets }
    val custom = field("Custom minutes (1–1440)").apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        if (selected == null) setText(prefs.refreshMinutes.toString())
    }
    val rows = presets.associateWith { group.row(intervalLabel(it)) }
    group.append(custom)
    fun render() {
        rows.forEach { (minutes, row) ->
            row.isSelected = minutes == selected
            val icon = if (row.isSelected) Glyph.CheckCircle else Glyph.RadioButtonUnchecked
            row.bind(intervalLabel(minutes), icon = glyph(icon)) {
                if (custom.hasFocus()) {
                    ViewCompat.getWindowInsetsController(custom)?.hide(WindowInsetsCompat.Type.ime())
                    custom.clearFocus()
                }
                if (custom.text.isNotEmpty()) custom.setText("")
                selected = minutes
                render()
            }
        }
    }
    custom.doAfterTextChanged {
        if (selected != null) {
            selected = null
            render()
        }
    }
    render()
    showPage("Auto-refresh", group.view, "auto-refresh", onBack = ::done, action = "Save", submit = {
        val minutes = selected ?: custom.text.toString().toIntOrNull()?.takeIf { it in 1..1440 }
        when {
            !group.view.isAttachedToWindow || !model.settingsCurrent(account) ->
                notice("Account changed. Reopen settings.")
            minutes == null -> {
                custom.requestFocus()
                notice("Enter 1 to 1440 minutes or choose Manual.")
            }
            else -> {
                prefs.refreshMinutes = minutes
                scheduleAutoRefresh()
                done()
            }
        }
    })
}
