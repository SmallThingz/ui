package smallthingz.ui.mydl

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout.LayoutParams
import androidx.core.view.ViewCompat
import smallthingz.ui.components.NativeChoice
import smallthingz.ui.components.NativeDialogEdge
import smallthingz.ui.components.NativeFloatingDialog
import smallthingz.ui.components.NativeFloatingDialogContent
import smallthingz.ui.reverb.*
import smallthingz.ui.common.NativeApplicationColumn
import smallthingz.ui.common.NativeApplicationWidgets
import kotlin.math.roundToInt

data class DownloadDefaults(val lanes: Int = 4, val ask: Boolean = false, val extract: Boolean = false)

data class Preferences(val defaults: DownloadDefaults, val appearance: String, val activeFirst: Boolean) {
    internal fun bundle() = Bundle().apply {
        putInt("lanes", defaults.lanes)
        putBoolean("ask", defaults.ask)
        putBoolean("extract", defaults.extract)
        putString("appearance", appearance)
        putBoolean("activeFirst", activeFirst)
    }

    companion object {
        internal fun from(saved: Bundle) = Preferences(
            DownloadDefaults(saved.getInt("lanes", 4), saved.getBoolean("ask"), saved.getBoolean("extract")),
            saved.getString("appearance", "System"), saved.getBoolean("activeFirst")
        )
    }
}

/** Values remain a draft until the toolbar's Apply action is activated. */
internal class SettingsPanel(
    host: Activity, anchor: View, theme: ReverbTheme, initial: Preferences,
    private val applySettings: (Preferences) -> Unit,
    private val onClose: () -> Unit,
) {
    private val scale = theme.density.density
    private fun dp(n: Int) = (scale * n).roundToInt()
    private val ui = NativeApplicationWidgets(host, theme.controls)
    private var mode = initial.appearance
    private var prioritize = initial.activeFirst
    private val options = Threads(host, theme, initial.defaults.lanes)
    private var ask = initial.defaults.ask
    private var extract = initial.defaults.extract
    private var accepted = false
    private val dialog = NativeFloatingDialog(anchor, scale, ::dismiss, NativeDialogEdge.TOP) { context, _, close ->
        val body = NativeApplicationColumn(context)
        val header = ReverbSettingsTopBar(context, theme, body)
        header.bind(theme, "Settings", ReverbHeaderAction("Back", close), null,
            ReverbHeaderAction("Apply settings", { accepted = true; close() }))
        body.addView(header, LayoutParams(-1, -2))
        val content = NativeApplicationColumn(context).apply { setPaddingRelative(dp(20), dp(16), dp(20), dp(12)) }
        body.addView(content, LayoutParams(-1, -2))
        val appearance = ui.settingsSegments { body.isShown && body.hasWindowFocus() }
        val choices = listOf("System", "Light", "Dark").map { NativeChoice(it, it) }
        fun bindAppearance() = appearance.bind(choices, mode, theme.palette.settingsControls, scale)
        appearance.onSelectionRequest = { mode = it; bindAppearance(); true }
        bindAppearance()
        content.addView(ui.selectorRow("Theme", appearance), LayoutParams(-1, -2))
        lateinit var first: smallthingz.ui.components.NativeToggleRow
        first = ui.toggle("Active downloads first") {
            prioritize = it
            ui.bindToggle(first, it)
        }
        ui.bindToggle(first, prioritize)
        content.addView(first, LayoutParams(-1, -2).apply {
            topMargin = dp(6)
            marginStart = -dp(14)
            marginEnd = -dp(14)
        })
        content.addView(ui.sectionLabel("New downloads", false).apply { setTextColor(theme.palette.primary) },
            LayoutParams(-1, -2).apply { topMargin = dp(16) })
        content.addView(options, LayoutParams(-1, -2))
        fun toggle(label: String, initialValue: Boolean, change: (Boolean) -> Unit) {
            lateinit var row: smallthingz.ui.components.NativeToggleRow
            row = ui.toggle(label) { change(it); ui.bindToggle(row, it) }
            ui.bindToggle(row, initialValue)
            content.addView(row, LayoutParams(-1, -2).apply {
                marginStart = -dp(14)
                marginEnd = -dp(14)
            })
        }
        toggle("Ask before downloading", ask) { ask = it }
        toggle("Extract while downloading", extract) { extract = it }
        val surface = ui.floatingPanel(body)
        NativeFloatingDialogContent.forPanel(surface, {
            ViewCompat.setAccessibilityPaneTitle(body, "Settings")
        }, {})
    }

    fun values() = Preferences(DownloadDefaults(options.lanes, ask, extract), mode, prioritize)
    fun show() = dialog.show()
    fun dismiss() {
        val commit = accepted
        accepted = false
        dialog.dismiss()
        onClose()
        if (commit) applySettings(values())
    }
}
