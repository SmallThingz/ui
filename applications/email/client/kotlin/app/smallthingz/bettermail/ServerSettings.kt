package app.smallthingz.bettermail

import android.util.Patterns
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
    val automatic = account.automatic
    val outgoing = account.outgoing
    fun valid() = model.settingsIndex == index &&
        model.settingsAccount()?.let { it.user == user && it.host == host && it.automatic == automatic && it.pending == account.pending } == true
    val smtp = when {
        !automatic -> outgoing?.label("host").orEmpty()
        host.equals("imap.gmail.com", true) || host.equals("imap.googlemail.com", true) -> "smtp.gmail.com"
        else -> "smtp.office365.com"
    }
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
            if (current()) editProfile(prefs, ::current)
        }.setAccessory(accountAvatarView("$user · $host", false))
        val minutes = listOf(0, 1, 5, 15, 30, 60)
        fun interval(value: Int) = when (value) {
            0 -> "Manual"
            1 -> "1 minute"
            else -> "$value minutes"
        }
        identity.row("Auto-refresh", value = interval(prefs.refreshMinutes), icon = glyph(Glyph.RestartAlt)) {
            if (current()) choose("Auto-refresh", minutes.map(::interval)) { i ->
                if (current()) {
                    prefs.refreshMinutes = minutes[i]
                    scheduleAutoRefresh()
                    serverSettings()
                }
            }
        }
        identity.row("Folders", "Choose which folders to show", icon = glyph(Glyph.Folder)) {
            if (current()) folderSettings()
        }
        identity.row("Recover drafts", "Saved copies on this device", icon = getDrawable(R.drawable.ic_drafts)) {
            if (current()) model.openDraftRecovery(index) { owner ->
                if (current()) showLocalDrafts(owner)
            }
        }
        val servers = group()
        fun edit(sending: Boolean): () -> Unit = {
            if (current()) {
                if (!automatic) editServer(sending, user, host, outgoing, false, ::valid)
                else MailSheet(this).setTitle("Use a custom server?")
                    .setMessage("Keep $user on $host signed in with OAuth. Connect a separate manual account with an app password." +
                        if (sending) " Enter SMTP first, then connect its IMAP account." else "")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Set up") { _, _ ->
                        if (current()) editServer(sending, user, host, null, true, ::valid)
                    }.show()
            }
        }
        servers.row("Incoming server", "$host · IMAP · TLS · 993", icon = getDrawable(MailUi.drawable.ic_inbox), onClick = edit(false))
        val security = if (automatic) "STARTTLS · 587" else "TLS · 465"
        servers.row("Outgoing server", if (smtp.isBlank()) "Set up SMTP" else "$smtp · SMTP · $security",
            icon = getDrawable(MailUi.drawable.ic_send), onClick = edit(true))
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

private fun MainActivity.editServer(sending: Boolean, user: String, host: String, outgoing: JSONObject?, manualSetup: Boolean, valid: () -> Boolean) {
    val specs = buildList {
        if (sending) add(CredentialFieldSpec(ServerField.FROM, "From address", CredentialKeyboard.TEXT))
        add(CredentialFieldSpec(ServerField.HOST, if (sending) "SMTP server" else "IMAP server", CredentialKeyboard.URI))
        add(CredentialFieldSpec(ServerField.USER, "Username", CredentialKeyboard.TEXT))
        add(CredentialFieldSpec(ServerField.PASSWORD, "App password"))
    }
    // Keep secrets out of the editable form, including when both servers use the same username.
    val values = mutableMapOf(
        ServerField.HOST to if (manualSetup) "" else if (sending) outgoing?.label("host").orEmpty() else host,
        ServerField.USER to if (sending) outgoing?.label("user").orEmpty().ifBlank { user } else user,
        ServerField.FROM to outgoing?.label("from").orEmpty().ifBlank { user.takeIf { '@' in it }.orEmpty() },
    )
    fun identity() = values.getValue(ServerField.HOST).trim() to values.getValue(ServerField.USER).trim()
    lateinit var form: CredentialFieldGroup<ServerField>
    fun bind(validate: Boolean): Boolean {
        val fields = specs.map { spec ->
            val value = values[spec.id].orEmpty()
            val error = when {
                !validate -> null
                value.isBlank() -> "Required"
                spec.id == ServerField.FROM && !Patterns.EMAIL_ADDRESS.matcher(value.trim()).matches() -> "Check address"
                spec.id == ServerField.HOST && value.trim().any { it.isWhitespace() || it in "/:@?#" } -> "Enter just the host name"
                else -> null
            }
            if (error != null && spec.id == ServerField.PASSWORD) values.remove(spec.id)
            CredentialFieldState(spec.id, values[spec.id].orEmpty(), error = error)
        }
        form.bind(fields)
        return fields.none { it.error != null }
    }
    form = CredentialFieldGroup(this, controls, specs) { id, value ->
        val changed = values.put(id, value) != value
        if (changed && (id == ServerField.HOST || id == ServerField.USER) && values.remove(ServerField.PASSWORD) != null)
            bind(false)
    }
    bind(false)
    showPage(if (sending) "SMTP · TLS · 465" else "IMAP · TLS · 993", withLocalMailAccess(form.view), "servers",
        onBack = { serverSettings() }, action = if (!sending) "Connect" else if (manualSetup) "Next" else "Save", submit = submit@{
        if (!bind(true)) return@submit
        if (!valid()) {
            mailbox()
            notice("Account changed. Reopen settings.")
            return@submit
        }
        val (server, username) = identity()
        val login = JSONObject().put("host", server).put("user", username)
            .put("password", values.getValue(ServerField.PASSWORD))
        when {
            sending -> {
                login.put("from", values.getValue(ServerField.FROM).trim())
                if (manualSetup) {
                    editServer(false, user, host, login, true, valid)
                    return@submit
                }
                model.saveOutgoing(login)
            }
            !manualSetup && server == host && username == user -> {
                if (outgoing != null) login.put("smtp", outgoing)
                model.send("connect", login)
            }
            else -> {
                fun available() = model.accounts.value.none {
                    it.substringBeforeLast(" · ") == username && it.substringAfterLast(" · ").equals(server, true)
                }
                if (!available()) {
                    notice("Open the existing account to edit its server.")
                    return@submit
                }
                val smtp = outgoing.takeIf { manualSetup }
                if (smtp != null) login.put("smtp", smtp)
                MailSheet(this).setTitle("Connect new account?")
                    .setMessage("Connect $username on $server and keep $user on $host. " +
                        if (smtp == null) "Set up outgoing mail separately." else "Send via ${smtp.label("host")}.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Connect") { _, _ ->
                        if (form.view.isAttachedToWindow) when {
                            !valid() || !available() -> notice("Account changed. Reopen settings.")
                            model.busy.value -> notice("Mail operation in progress. Try again.")
                            else -> { model.send("connect", login); mailbox() }
                        }
                    }.show()
                return@submit
            }
        }
        mailbox()
    }, cleanup = { form.close(); values.clear() })
}
