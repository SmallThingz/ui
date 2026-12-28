package app.smallthingz.bettermail

import smallthingz.ui.dsl.SettingsSection
import android.content.Context
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph
import smallthingz.ui.R as MailUi
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatDelegate
import android.widget.FrameLayout
import smallthingz.ui.common.DropdownContent
import smallthingz.ui.common.DropdownField
import smallthingz.ui.common.DropdownGroup
import smallthingz.ui.common.DropdownSelectionPolicy
import smallthingz.ui.common.DropdownDismissPolicy
import smallthingz.ui.common.ToggleRow
import smallthingz.ui.common.ToggleState
import smallthingz.ui.components.*

// One effective rendering recipe, independent of the storage defaults or
// number of preference changes while a settings page is open.
internal data class MailRowPresentation(val previewLines: Int, val left: Int, val right: Int) {
    val swipe get() = left != 0 || right != 0
}
internal data class MailPresentation(val rows: MailRowPresentation, val fontPercent: Int)

internal class MailSettings(context: Context) {
    private val store = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    val previewLines get() = if (store.getBoolean("preview", store.getInt("lines", 1) > 0)) 1 else 0
    val senderAboveSubject get() = true
    val pageOrder get() = MailPageOrder.entries.getOrElse(store.getInt("pageOrder", 0)) { MailPageOrder.Server }
    val left get() = store.getInt("left", if (store.getBoolean("swipe", true)) 4 else 0).coerceIn(0, 4)
    val right get() = store.getInt("right", if (store.getBoolean("swipe", true)) 2 else 0).coerceIn(0, 4)
    val swipe get() = left != 0 || right != 0
    val fontPercent get() = store.getInt("font", 100).coerceIn(80, 160)
    val nightMode get() = store.getInt("theme", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
    fun rowPresentation() = MailRowPresentation(previewLines, left, right)
    fun presentation() = MailPresentation(rowPresentation(), fontPercent)
    fun set(key: String, value: Int) {
        val current = when (key) {
            "font" -> fontPercent
            "left" -> left
            "right" -> right
            "theme" -> nightMode
            "pageOrder" -> pageOrder.ordinal
            else -> if (store.contains(key)) store.getInt(key, value) else null
        }
        if (current != value) store.edit().putInt(key, value).apply()
    }
    fun set(key: String, value: Boolean) {
        val current = if (key == "preview") previewLines > 0
            else if (store.contains(key)) store.getBoolean(key, value) else null
        if (current != value) store.edit().putBoolean(key, value).apply()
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
    // Appearance and interactions are ordinary inline rows, without
    // nested section destinations or section-surface chrome.
    fun addInline(view: View, title: String, detail: String? = null) {
        view.filterTouchesWhenObscured = true
        body.addView(view, -1, -2)
        search?.add(title, detail) { view.revealSetting() }
    }
    fun toggle(title: String, key: String, initial: Boolean) {
        val state = ToggleState(title, initial, true)
        lateinit var control: ToggleRow
        control = ToggleRow(body.context, state, controls) { value ->
            if (body.isAttachedToWindow) {
                prefs.set(key, value)
                control.bind(state.copy(checked = value), controls)
            }
        }
        cleanup += control
        addInline(control.view, title)
    }
    val dropdowns by lazy {
        DropdownGroup(controls, { window.findViewById<FrameLayout>(android.R.id.content) },
            { body.isAttachedToWindow }, DropdownSelectionPolicy.EXPLICIT, DropdownDismissPolicy.CANCEL)
            .also { cleanup += it }
    }
    fun choice(title: String, key: String, initial: Int, options: List<Int>, suffix: String = "", labels: List<String>? = null) {
        val content = DropdownContent(title, initial, options) { labels?.get(it) ?: "$it$suffix" }
        lateinit var field: DropdownField<Int>
        field = dropdowns.field(body.context, content) { selected ->
            prefs.set(key, selected)
            field.bind(content.copy(selected = selected))
        }
        cleanup += field
        addInline(field.view, title, options.joinToString(" · ", transform = content.optionLabel))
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
        toggle("Show message preview", "preview", prefs.previewLines > 0)
        choice("Message text size", "font", prefs.fontPercent, listOf(80, 90, 100, 110, 125, 140, 160), "%")
        val actions = listOf("None", "Mark read or unread", "Select", "Add or remove star", "Move to Trash")
        choice("Swipe left", "left", prefs.left, actions.indices.toList(), labels = actions)
        choice("Swipe right", "right", prefs.right, actions.indices.toList(), labels = actions)
    }
    if (home) {
        val general = group()
        fun destination(title: String, icon: Glyph, action: () -> Unit) {
            general.row(title, icon = glyph(icon)) { open(action) }
            search?.add(title) { open(action) }
        }
        destination("Connections", Glyph.Devices) { connections() }
        if(android.os.Build.VERSION.SDK_INT>=37)
            destination("Local network mail access",Glyph.Devices){requestLocalMailPermission()}
        destination("Storage used", Glyph.Folder) { storageSettings() }
        destination("Account backups", Glyph.Folder) {
            choose("Account backups", listOf("Save encrypted file", "Restore encrypted file",
                "Save plain JSON (includes passwords)", "Restore plain JSON")) {
                when (it) {
                    0 -> encryptedCredentials(true)
                    1 -> encryptedCredentials(false)
                    2 -> exportCredentials()
                    3 -> importCredentials()
                }
            }
        }
        val labels = model.accounts.value.toList()
        if (labels.isNotEmpty()) {
            val accounts = group()
            (accounts.view.layoutParams as LinearLayout.LayoutParams).topMargin = dp(spacing.stackedGapDp)
            labels.forEachIndexed { index, label ->
                val user = label.substringBeforeLast(" · ")
                val host = label.substringAfterLast(" · ")
                val openAccount: () -> Unit = {
                    open {
                        if (model.accounts.value == labels) {
                            model.settingsIndex = index
                            serverSettings()
                        }
                    }
                }
                accounts.row(user, host, icon = getDrawable(MailUi.drawable.ic_group), onClick = openAccount)
                search?.addAccount(user, host, openAccount)
            }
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
