package app.smallthingz.bettermail

import android.util.Patterns
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import smallthingz.ui.common.CredentialFieldGroup
import smallthingz.ui.common.CredentialFieldSpec
import smallthingz.ui.common.CredentialFieldState
import smallthingz.ui.common.CredentialKeyboard
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.dsl.SettingsSection

private enum class LoginField { HOST, PASSWORD }
internal enum class SetupProvider(val label: String, val id: String) {
    AUTO("Automatic", ""), GOOGLE("Google", "google"), MICROSOFT("Microsoft", "microsoft"), IMAP("IMAP over TLS", "imap")
}

// Only retained during rotation. The password stays in the form.
internal class AccountEntry(val user: String, val choice: SetupProvider, val detected: MailSetup?, val host: String)

internal fun MainActivity.addAccount(
    fromSettings: Boolean = false,
    lookup: suspend (String) -> MailSetup? = ::discoverHostedMail,
) {
    val route = if (fromSettings) "settings-add-account" else "add-account"
    val restored = model.accountEntry
    model.accountEntry = null
    val body = column()
    val identity = SettingsSection(this, palette, controls.uiAppearance.groupSurfaces.settingsGroup)
    body.addView(identity.view, -1, -2)
    val address = field("Email").apply { filterTouchesWhenObscured = true }
    val input = identity.append(controls.uiAppearance.joinedFields.createField(this, palette, "Email", address))
    val specs = listOf(
        CredentialFieldSpec(LoginField.HOST, "IMAP server · 993", CredentialKeyboard.URI),
        CredentialFieldSpec(LoginField.PASSWORD, "App password")
    )
    var host = restored?.host.orEmpty()
    var password = ""
    lateinit var form: CredentialFieldGroup<LoginField>
    fun bind(validate: Boolean = false): Boolean {
        val serverError = when {
            !validate -> null
            host.isBlank() -> "Required"
            host.trim().any { it.isWhitespace() || it.isISOControl() || it in "/:@?#" } -> "Enter just the host name"
            else -> null
        }
        val passwordError = when {
            !validate -> null
            password.isBlank() -> "Required"
            password.any(Char::isISOControl) -> "Invalid character"
            else -> null
        }
        form.bind(listOf(CredentialFieldState(LoginField.HOST, host, error = serverError),
            CredentialFieldState(LoginField.PASSWORD, password, error = passwordError)))
        return serverError == null && passwordError == null
    }
    form = CredentialFieldGroup(this, controls, specs) { id, value ->
        when (id) {
            LoginField.PASSWORD -> password = value
            LoginField.HOST -> if (host != value) {
                host = value
                if (password.isNotEmpty()) {
                    password = ""
                    bind()
                }
            }
        }
    }
    val manual = withLocalMailAccess(form.view)
    body.addView(manual, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    if (restored != null) {
        address.setText(restored.user)
        address.setSelection(address.length())
    }
    var choice = restored?.choice ?: SetupProvider.AUTO
    var provider = SetupProvider.AUTO
    var checking: Job? = null
    fun user() = address.text.toString().trim()
    fun domain() = user().substringAfterLast('@', "").lowercase()
    fun current() = model.route == route && body.isAttachedToWindow
    lateinit var row: NativeSettingsRow
    var previousDomain = domain()
    var detected = restored?.detected
    fun update() {
        if (previousDomain != domain()) detected = null
        val setup = detected ?: discoverMail(domain())
        checking?.cancel()
        checking = null
        provider = if (choice != SetupProvider.AUTO) choice else
            SetupProvider.entries.firstOrNull { it.id == setup?.provider } ?: SetupProvider.AUTO
        row.valueView.text = provider.label
        input.setLabel(if (choice == SetupProvider.IMAP) "Username" else "Email")
        input.setError(null)
        val show = provider == SetupProvider.IMAP
        if (!show || !manual.isVisible || previousDomain != domain()) host = when {
            !show -> ""
            setup != null -> setup.host
            Patterns.EMAIL_ADDRESS.matcher(user()).matches() -> "imap." + domain()
            else -> ""
        }
        previousDomain = domain()
        manual.isVisible = show
        password = ""
        bind()
    }
    row = identity.row("Provider", value = choice.label) {
        choose("Provider", SetupProvider.entries.map { it.label }, row, choice.ordinal) { i ->
            if (current() && choice.ordinal != i) {
                choice = SetupProvider.entries[i]
                update()
            }
        }
    }
    address.doAfterTextChanged { update() }
    update()
    fun submit() {
        if (!current() || checking?.isActive == true) return
        val email = user()
        if (email.isEmpty() || email.any(Char::isISOControl) ||
            choice != SetupProvider.IMAP && !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            input.setError(if (choice == SetupProvider.IMAP) "Enter a username" else "Enter an email address")
            address.requestFocus()
            return
        }
        if (provider == SetupProvider.AUTO) {
            val name = domain()
            row.valueView.text = "Checking…"
            checking = lifecycleScope.launch {
                val hosted = lookup(name)
                if (!current() || email != user() || choice != SetupProvider.AUTO) return@launch
                checking = null
                detected = hosted ?: MailSetup("imap", "imap.$name")
                update()
            }
            return
        }
        val login = JSONObject().put("user", email)
        if (provider == SetupProvider.IMAP) {
            if (!bind(true)) return
            model.send("connect", login.put("host", host.trim()).put("password", password))
        } else model.send("oauth", login.put("provider", provider.id))
        mailbox()
    }
    showPage("Add account", body, route, onBack = { if (fromSettings) settings() else mailbox() }, action = "Continue", submit = ::submit, cleanup = {
        checking?.cancel()
        if (isChangingConfigurations) model.accountEntry = AccountEntry(user(), choice, detected, host)
        form.close()
        password = ""
    })
    address.imeOptions = EditorInfo.IME_ACTION_NEXT
    address.setOnEditorActionListener { _, action, _ ->
        if (action != EditorInfo.IME_ACTION_NEXT || !current()) false
        else if (manual.isVisible) form.view.requestFocus()
        else toolbar.menu.performIdentifierAction(toolbar.menu.getItem(0).itemId, 0)
    }
    address.requestFocus()
}
