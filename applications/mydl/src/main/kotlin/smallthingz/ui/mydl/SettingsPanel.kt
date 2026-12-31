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
import kotlin.math.roundToInt

data class DownloadDefaults(val lanes: Int = 4, val limit: Int = 0, val extract: Boolean = false)

data class Preferences(val defaults: DownloadDefaults, val appearance: String, val activeFirst: Boolean) {
    internal fun bundle() = Bundle().apply {
        putInt("lanes", defaults.lanes)
        putInt("limit", defaults.limit)
        putBoolean("extract", defaults.extract)
        putString("appearance", appearance)
        putBoolean("activeFirst", activeFirst)
    }

    companion object {
        internal fun from(saved: Bundle) = Preferences(
            DownloadDefaults(saved.getInt("lanes", 4), saved.getInt("limit"), saved.getBoolean("extract")),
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
    private val ui = ReverbApplicationWidgets(host, theme)
    private var mode = initial.appearance
    private var prioritize = initial.activeFirst
    private val options = DownloadOptions(host, theme, initial.defaults)
    private var accepted = false
    private val dialog = NativeFloatingDialog(anchor, scale, ::dismiss, NativeDialogEdge.TOP) { context, _, close ->
        val body = ReverbColumn(context)
        val header = ReverbSettingsTopBar(context, theme, body)
        header.bind(theme, "Settings", ReverbHeaderAction("Back", close), null,
            ReverbHeaderAction("Apply settings", { accepted = true; close() }))
        body.addView(header, LayoutParams(-1, -2))
        val content = ReverbColumn(context).apply { setPaddingRelative(dp(20), dp(16), dp(20), dp(12)) }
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
        val surface = ui.floatingPanel(body)
        NativeFloatingDialogContent.forPanel(surface, {
            ViewCompat.setAccessibilityPaneTitle(body, "Settings")
        }, {})
    }

    fun values() = Preferences(options.values(), mode, prioritize)
    fun show() = dialog.show()
    fun dismiss() {
        val commit = accepted
        accepted = false
        dialog.dismiss()
        onClose()
        if (commit) applySettings(values())
    }
}
