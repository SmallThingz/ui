package app.smallthingz.bettermail

import android.util.Patterns
import androidx.core.view.isVisible
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph
import smallthingz.ui.R as MailUi
import org.json.JSONObject
import smallthingz.ui.common.CredentialFieldGroup
import smallthingz.ui.common.CredentialFieldSpec
import smallthingz.ui.common.CredentialFieldState
import smallthingz.ui.common.CredentialKeyboard
import smallthingz.ui.dsl.SettingsSection
import android.widget.LinearLayout

private enum class ServerField { FROM, HOST, USER, PASSWORD }

internal fun MainActivity.serverSettings() {
    val index = model.settingsIndex
    val account = model.settingsAccount() ?: return settings()
    val user = account.user
    val host = account.host
    fun valid() = model.settingsIndex == index &&
        model.settingsAccount()?.let { it.user == user && it.host == host && it.automatic == account.automatic && it.pending == account.pending } == true
    val body = column()
    fun group() = SettingsSection(this, palette, controls.uiAppearance.groupSurfaces.settingsGroup).also {
        body.addView(it.view, LinearLayout.LayoutParams(-1, -2).apply {
            if (body.childCount > 0) topMargin = dp(12)
        })
    }
    fun current(): Boolean {
        if (!body.isAttachedToWindow) return false
        if (valid()) return true
        notice("Account changed. Reopen settings.")
        return false
    }
    val identity = group()
    if (account.pending) {
        identity.row("Sign in", user, icon = getDrawable(R.drawable.ic_person)) {
            if (current()) { mailbox(); model.signIn(index) }
        }
    } else {
        val prefs = MailAccountPreferences(this, host, user)
        identity.row("Profile picture", user, icon = getDrawable(R.drawable.ic_person)) {
            if (current()) profileSettings()
        }.setAccessory(accountAvatarView("$user · $host", false))
        identity.row("Auto-refresh", value = intervalLabel(prefs.refreshMinutes), icon = glyph(Glyph.RestartAlt)) {
            if (current()) refreshSettings()
        }
        identity.row("Folders", icon = glyph(Glyph.Folder)) {
            if (current()) folderSettings()
        }
        val servers = group()
        servers.row("Incoming server", host, icon = getDrawable(MailUi.drawable.ic_inbox)) {
            if (current()) accountServer(false)
        }
        servers.row("Outgoing server", account.outgoingHost().ifBlank { "SMTP" }, icon = getDrawable(MailUi.drawable.ic_send)) {
            if (current()) accountServer(true)
        }
    }
    group().row("Remove account", icon = glyph(Glyph.Delete)) {
        if (current()) MailSheet(this).setTitle("Remove account?")
            .setMessage("Remove $user and its cached mail from this device?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ -> if (current()) { mailbox(); model.forget(index) } }
            .show()
    }
    showPage("Account settings", body, "servers", onBack = { settings() })
}

private fun MailModel.AccountSettings.outgoingHost(): String = smtpHost.ifBlank {
    when (host.lowercase()) {
        "imap.gmail.com", "imap.googlemail.com" -> "smtp.gmail.com"
        "outlook.office365.com", "imap-mail.outlook.com" -> "smtp.office365.com"
        else -> discoverMail(user.substringAfterLast('@', ""))?.takeIf { host.equals(it.host, true) }?.smtp.orEmpty()
    }
}

internal fun MainActivity.accountServer(sending: Boolean) {
    val account = model.settingsAccount()?.takeUnless { it.pending } ?: return settings()
    val title = if (sending) "Outgoing server" else "Incoming server"
    val route = if (sending) "outgoing-server" else "incoming-server"
    val body = column()
    fun current(): Boolean {
        if (!body.isAttachedToWindow) return false
        if (model.settingsCurrent(account)) return true
        notice("Account changed. Reopen settings.")
        return false
    }
    val details = SettingsSection(this, palette, controls.uiAppearance.groupSurfaces.settingsGroup)
    body.addView(details.view, -1, -2)
    val smtp = account.outgoingHost()
    val startTls = sending && account.automatic
    details.row("Protocol", value = if (sending) "SMTP" else "IMAP")
    if (!sending || account.automatic) {
        details.row("Server", value = if (sending) smtp.ifBlank { "Managed by provider" } else account.host)
        details.row("Username", value = account.user)
    }
    details.row("Port", value = if (!sending) "993" else if (startTls) "587" else "465")
    details.row("Connection security", value = if (startTls) "STARTTLS" else "SSL/TLS")
    details.row("Authentication", value = if (account.automatic) "OAuth2" else "App password")
    if (!sending) {
        val prefs = MailAccountPreferences(this, account.host, account.user)
        details.row("Auto-refresh", value = intervalLabel(prefs.refreshMinutes), icon = glyph(Glyph.RestartAlt)) {
            if (current()) refreshSettings(returnToIncoming = true)
        }
        details.row("Folders", icon = glyph(Glyph.Folder)) {
            if (current()) folderSettings(returnToIncoming = true)
        }
    }
    if (account.automatic) {
        showPage(title, body, route, onBack = { serverSettings() })
        return
    }
    val values = mutableMapOf(ServerField.HOST to smtp, ServerField.USER to account.smtpUser, ServerField.FROM to account.from)
    val specs = listOf(
        CredentialFieldSpec(ServerField.HOST, "SMTP server", CredentialKeyboard.URI),
        CredentialFieldSpec(ServerField.USER, "Username", CredentialKeyboard.TEXT),
        CredentialFieldSpec(ServerField.FROM, "From address", CredentialKeyboard.TEXT),
    )
    fun field(id: ServerField) = values[id].orEmpty().trim()
    fun keep() = sending && account.canKeepPassword(field(ServerField.HOST), field(ServerField.USER))
    val password = CredentialFieldGroup(this, controls, listOf(CredentialFieldSpec(ServerField.PASSWORD, "New app password"))) {
        id, value -> values[id] = value
    }
    var showPassword = false
    val fields = column()
    lateinit var change: NativeSettingsRow
    var endpoint: CredentialFieldGroup<ServerField>? = null
    fun bind(validate: Boolean): Boolean {
        val optional = keep()
        val visible = showPassword || sending && !optional
        change.isVisible = !visible
        password.view.isVisible = visible
        val currentPassword = values[ServerField.PASSWORD].orEmpty()
        val passwordError = when {
            !validate || optional && currentPassword.isEmpty() -> null
            currentPassword.isBlank() -> "Required"
            currentPassword.any(Char::isISOControl) -> "Invalid character"
            else -> null
        }
        password.bind(listOf(CredentialFieldState(ServerField.PASSWORD, currentPassword, error = passwordError,
            placeholder = if (optional) "Keep current password" else null)))
        if (!sending) return passwordError == null
        val inputs = specs.map { spec ->
            val value = values[spec.id].orEmpty()
            val error = when {
                !validate -> null
                value.isBlank() -> "Required"
                value.any(Char::isISOControl) -> "Invalid character"
                spec.id == ServerField.FROM && !Patterns.EMAIL_ADDRESS.matcher(value.trim()).matches() -> "Check address"
                spec.id == ServerField.HOST && value.trim().any { it.isWhitespace() || it in "/:@?#" } -> "Enter just the host name"
                else -> null
            }
            CredentialFieldState(spec.id, value, error = error)
        }
        endpoint?.bind(inputs)
        return passwordError == null && inputs.none { it.error != null }
    }
    if (sending) {
        val server = CredentialFieldGroup(this, controls, specs) { id, value ->
            if (values.put(id, value) != value && (id == ServerField.HOST || id == ServerField.USER)) {
                values.remove(ServerField.PASSWORD)
                bind(false)
            }
        }
        endpoint = server
        fields.addView(server.view, -1, -2)
    }
    fields.addView(password.view, LinearLayout.LayoutParams(-1, -2).apply { if (sending) topMargin = dp(12) })
    val form = withLocalMailAccess(fields)
    body.addView(form, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    showPage(title, body, route, onBack = { serverSettings() }, action = "Save", submit = submit@{
        if (!current() || !sending && !showPassword || !bind(true)) return@submit
        val input = values[ServerField.PASSWORD].orEmpty()
        if (sending) model.saveOutgoing(account, JSONObject()
            .put("host", field(ServerField.HOST)).put("user", field(ServerField.USER))
            .put("from", field(ServerField.FROM)).put("password", input))
        else model.saveIncoming(account, input)
        mailbox()
    }, cleanup = { endpoint?.close(); password.close(); values.clear(); body.removeView(form) })
    val save = toolbar.menu.getItem(0)
    save.isVisible = sending
    form.isVisible = sending
    change = details.row("Change password", icon = glyph(Glyph.Edit)) {
        if (current()) {
            showPassword = true
            form.isVisible = true
            save.isVisible = true
            bind(false)
            password.view.requestFocus()
        }
    }
    bind(false)
}
