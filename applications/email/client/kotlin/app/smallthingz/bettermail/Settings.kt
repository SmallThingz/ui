package app.smallthingz.bettermail

import smallthingz.ui.dsl.SettingsSection
import android.content.Context
import android.view.View
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph
import smallthingz.ui.R as MailUi
import android.graphics.drawable.Drawable
import androidx.appcompat.app.AppCompatDelegate
import android.widget.FrameLayout
import smallthingz.ui.common.DropdownGroup
import smallthingz.ui.common.NativeChoicePopup
import smallthingz.ui.common.DropdownSelectionPolicy
import smallthingz.ui.common.DropdownDismissPolicy
import smallthingz.ui.components.*

// One effective rendering recipe, independent of the storage defaults or
// number of preference changes while a settings page is open.
internal data class MailRowPresentation(val previewLines: Int, val left: Int, val right: Int, val names: Boolean = true) {
    val swipe get() = left != 0 || right != 0
}
internal data class MailPresentation(val rows: MailRowPresentation, val fontPercent: Int)

internal class MailSettings(context: Context) {
    private val store = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    val lines get() = if (store.getInt("lines", 2) == 3) 3 else 2
    val previewLines get() = lines
    val senderAboveSubject get() = true
    val pageOrder get() = MailPageOrder.entries.getOrElse(store.getInt("pageOrder", 0)) { MailPageOrder.Server }
    val left get() = store.getInt("left", if (store.getBoolean("swipe", true)) 4 else 0).coerceIn(0, 4)
    val right get() = store.getInt("right", if (store.getBoolean("swipe", true)) 2 else 0).coerceIn(0, 4)
    val swipe get() = left != 0 || right != 0
    val fontPercent get() = store.getInt("font", 100).coerceIn(80, 160)
    val nightMode get() = store.getInt("theme", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
    val names get() = store.getInt("names", 1) != 0
    fun rowPresentation() = MailRowPresentation(previewLines, left, right, names)
    fun presentation() = MailPresentation(rowPresentation(), fontPercent)
    fun set(key: String, value: Int) {
        val current = when (key) {
            "font" -> fontPercent
            "lines" -> lines
            "left" -> left
            "right" -> right
            "theme" -> nightMode
            "pageOrder" -> pageOrder.ordinal
            else -> if (store.contains(key)) store.getInt(key, value) else null
        }
        if (current != value) store.edit().putInt(key, value).apply()
    }
}

internal val Context.mailSettings get() = MailSettings(this)

internal fun MainActivity.settings() = settingsPage()

internal fun MainActivity.settingsPage(connectionRows: List<ConnectionRow>? = null) {
    val prefs = mailSettings
    val appearance = controls.uiAppearance
    val colors = palette
    val spacing = appearance.settingsSelectors.retentionSection
    val home = connectionRows == null
    val title = if (home) "Settings" else "Connections"
    val body = column()
    val search = if (connectionRows == null) SettingsSearch(this, body) else null
    val cleanup = mutableListOf<AutoCloseable>()
    val originalPresentation = prefs.presentation()
    val recipe = appearance.groupSurfaces.settingsGroup
    fun group() = SettingsSection(body.context, colors, recipe).also {
        body.addView(it.view, -1, -2)
    }
    val settingsChoices by lazy {
        NativeChoicePopup(controls) { body.isAttachedToWindow && body.isShown && inPage }
            .also { cleanup += it }
    }
    fun chooseSetting(anchor: View, names: List<String>, selected: Int = -1, pick: (Int) -> Unit) {
        settingsChoices.show(anchor, NativeMenuChoices(selected, names.indices.toList()) { names[it] }, onSelected = pick)
    }
    val dropdowns by lazy {
        DropdownGroup(controls, { window.findViewById<FrameLayout>(android.R.id.content) },
            { body.isAttachedToWindow }, DropdownSelectionPolicy.EXPLICIT, DropdownDismissPolicy.CANCEL)
            .also { it.useAnchoredChoiceMenu(); cleanup += it }
    }
    fun open(action: () -> Unit) {
        if (body.isAttachedToWindow) action()
    }
    if (home) {
        val theme = themeView(dropdowns)
        body.addView(theme, -1, -2)
        cleanup += theme
        search?.add(getString(MailUi.string.native_theme_title),
            NativeThemeMode.entries.joinToString(" · ") { getString(it.labelRes) }) { theme.revealSetting() }
    }
    if (connectionRows != null) {
        val group = group()
        connectionRows.forEach { item ->
            group.row(item.title, item.detail, icon = glyph(Glyph.Devices), onClick = item.action)
        }
    } else {
        val general = group()
        fun choice(title: String, icon: Int, initial: String, choices: List<String>, save: (Int) -> Unit) {
            val drawable = getDrawable(icon)
            lateinit var row: NativeSettingsRow
            fun pick(): Unit = open {
                chooseSetting(row, choices, choices.indexOf(row.valueView.text.toString())) { index ->
                    if (body.isAttachedToWindow) {
                        save(index)
                        row.bind(title, icon = drawable, value = choices[index], onClick = ::pick)
                    }
                }
            }
            row = general.row(title, value = initial, icon = drawable, onClick = ::pick)
            search?.add(title, choices.joinToString(" · ")) { row.revealSetting() }
        }
        val sizes = listOf(80, 90, 100, 110, 125, 140, 160)
        choice("Message text size", R.drawable.ic_format_size, "${prefs.fontPercent}%", sizes.map { "$it%" }) {
            prefs.set("font", sizes[it])
        }
        val layouts = listOf("2 lines", "3 lines")
        choice("Message preview", R.drawable.ic_description, layouts[prefs.lines - 2], layouts) {
            prefs.set("lines", it + 2)
        }
        val senders = listOf("Email addresses", "Names")
        choice("Show senders as", R.drawable.ic_person, senders[if (prefs.names) 1 else 0], senders) {
            prefs.set("names", it)
        }
        val actions = listOf("None", "Mark read or unread", "Select", "Add or remove star", "Move to Trash")
        choice("Swipe left", R.drawable.ic_swipe_left, actions[prefs.left], actions) { prefs.set("left", it) }
        choice("Swipe right", R.drawable.ic_swipe_right, actions[prefs.right], actions) { prefs.set("right", it) }
        fun destination(title: String, icon: Drawable?, section: SettingsSection = general, action: () -> Unit) {
            section.row(title, icon = icon) { open(action) }
            search?.add(title) { open(action) }
        }
        destination("Connections", glyph(Glyph.Devices)) { connections() }
        if (android.os.Build.VERSION.SDK_INT >= 37)
            destination("Local network mail access", getDrawable(R.drawable.ic_wifi)) { requestLocalMailPermission() }
        destination("Storage", getDrawable(R.drawable.ic_storage)) { storageSettings() }
        lateinit var backup: NativeSettingsRow
        backup = general.row("Backup", icon = getDrawable(R.drawable.ic_backup)) {
            chooseSetting(backup, listOf("Back up encrypted JSON", "Back up JSON (includes passwords)", "Restore", "Review MySync connection")) {
                when (it) {
                    0 -> encryptedCredentials()
                    1 -> exportCredentials()
                    2 -> importCredentials()
                    3 -> reviewMySyncConnection()
                }
            }
        }
        search?.add("Backup") { backup.revealSetting() }
        // Temporary local handoff only; never present after the old package
        // is absent. The permanent portable Restore remains independent.
        if (CredentialRecovery.trusted(this@settingsPage, CredentialRecovery.OLD))
            destination("Recover previous installation", getDrawable(R.drawable.ic_backup)) { recoverPreviousInstallation() }
        val labels = model.accounts.value.toList()
        body.addView(NativeText(this, colors.pageControls, NativeTextStyle(16f, 22f, 500)).apply {
            text = "Accounts"
            isAccessibilityHeading = true
            setPadding(0, dp(spacing.bodyGapDp), 0, dp(spacing.stackedGapDp))
        }, -1, -2)
        val accounts = group()
        destination("Add account", getDrawable(MailUi.drawable.ic_person_add), accounts) {
            addAccount(fromSettings = true)
        }
        labels.forEachIndexed { index, label ->
            val user = label.substringBeforeLast(" · ")
            val host = label.substringAfterLast(" · ")
            val owner = model.settingsOwnerAt(index)
            val openAccount: () -> Unit = {
                open {
                    if (model.selectSettingsAccount(owner)) serverSettings()
                    else {
                        settings()
                        notice("Accounts changed. List refreshed.")
                    }
                }
            }
            val alias = accountAlias(label)
            val detail = if (alias == null) host else label
            accounts.row(alias ?: user, detail, icon = getDrawable(R.drawable.ic_person), onClick = openAccount)
                .setAccessory(accountAvatarView(label, true))
            search?.addAccount(alias ?: user, detail, openAccount)
        }
    }
    val route = if (home) "settings" else "connections"
    showPage(title, body, route, onBack = {
        if (search?.collapse() != true) {
            if (route == "settings") mailbox() else settings()
        }
    }) {
        search?.close()
        cleanup.asReversed().forEach { it.close() }
        if (!isDestroyed && !isFinishing) applyPresentationSettings(originalPresentation, prefs.presentation())
    }
    search?.attach()
}
