package smallthingz.ui.common

import android.content.Context
import android.view.View
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeToolbarContentAction

/** Circular action wrapper for caller-owned semantic content, including a caller-owned mark. */
open class NativeApplicationToolbarContentActionView(
    context: Context,
    content: View,
    label: String,
    inputRoot: View?,
    density: Float,
    palette: NativeColorScheme,
    standaloneAccessibility: Boolean = false,
) : NativeToolbarContentAction(context, content, label, inputRoot, density,
    NativeApplicationDesign.appearance.toolbars.action.minimumTargetDp,
    NativeApplicationDesign.appearance.toolbars.contentColor(palette), standaloneAccessibility) {
    fun bindToolbarContent(density: Float, palette: NativeColorScheme, callback: () -> Unit) {
        val style = NativeApplicationDesign.appearance.toolbars
        bindAction(density, style.action.minimumTargetDp, style.contentColor(palette), callback)
    }
}
