package smallthingz.ui.reverb

import android.content.Context
import android.view.View
import smallthingz.ui.common.NativeApplicationDesign
import smallthingz.ui.components.NativeActionSheet
import smallthingz.ui.components.NativeActionSheetStyle
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.view.ParagraphView

/** Reverb's appearance binding; all window/input/state ownership lives in NativeActionSheet. */
fun createReverbActionSheet(
    anchor: View,
    environment: ReverbTheme,
    title: String,
    onDismiss: () -> Unit,
): NativeActionSheet {
    return NativeApplicationDesign.actionSheet(anchor, environment.controls, title, onDismiss)
}

fun NativeActionSheet.bindReverbTheme(environment: ReverbTheme) {
    NativeApplicationDesign.bindActionSheet(this, environment.controls)
}

fun reverbActionSheetStyle(theme: ReverbTheme): NativeActionSheetStyle =
    theme.appearance.actionSheetStyle(theme.density, theme.fontResolver, theme.palette)

internal fun createReverbSupportingParagraph(
    context: Context, text: String, role: NativeTypographyRole, theme: ReverbTheme,
): ParagraphView = theme.controls.paragraph(context, text, role, theme.palette.onSurfaceVariant)

internal fun ReverbTheme.bindSupportingParagraph(view: ParagraphView, role: NativeTypographyRole) {
    controls.bindParagraph(view, role, palette.onSurfaceVariant)
}
