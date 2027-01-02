package smallthingz.ui.common

import android.content.Context
import android.view.View
import androidx.annotation.MainThread
import smallthingz.ui.components.NativeActionSheet
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.graphics.NoiseDrawable
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.TextStyle
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.text.view.ParagraphView
import smallthingz.ui.unit.Density

/** Shared compact application appearance. App-specific glyphs and domain behavior remain with their owner. */
object NativeApplicationDesign {
    val appearance: NativeUiAppearance = NativeUiAppearance.Default.copy(
        toolbars = NativeUiAppearance.Default.toolbars.copy(compactHeightDp = 58f),
    )

    fun modalSurface(palette: NativeColorScheme): Int = appearance.modals.sheet.surfaceColor(palette)
    internal fun modalLinkSurface(palette: NativeColorScheme): Int = appearance.modals.floating.link.fill(palette)

    fun windowBackdrop(palette: NativeColorScheme): NoiseDrawable =
        appearance.backdrops.windowBackground(palette)

    fun bindWindowBackdrop(backdrop: NoiseDrawable, palette: NativeColorScheme) {
        appearance.backdrops.bindWindowBackground(backdrop, palette)
    }

    fun statusBarProtection(context: Context) = appearance.modals.statusBar.let { style ->
        style.create(appearance.resolveColorScheme(context, darkTheme = !style.darkIcons))
    }

    fun statusBarProtection(context: Context, theme: ControlTheme) =
        statusBarAppearance(context, theme).createProtection()

    internal fun statusBarAppearance(context: Context, theme: ControlTheme) =
        theme.appearance.modals.statusBar.let { style ->
            val palette = theme.appearance.resolveColorScheme(context, darkTheme = !style.darkIcons)
            style.resolve(palette, theme.palette.surfacePreset ?: palette.surfacePreset)
        }

    fun theme(context: Context, dark: Boolean): ControlTheme =
        ControlTheme.resolve(context, dark, appearance)

    fun windowTheme(density: Density, fontResolver: FontFamily.Resolver, palette: NativeColorScheme): ControlTheme =
        ControlTheme.fromResolved(appearance, palette, density, fontResolver)

    @MainThread
    fun paragraph(context: Context, text: String, role: NativeTypographyRole, density: Density,
        fontResolver: FontFamily.Resolver, color: Int): ParagraphView =
        createNativeParagraph(context, text, appearance.typography[role], density, fontResolver, color)

    fun actionSheet(anchor: View, theme: ControlTheme, title: String, onDismiss: () -> Unit): NativeActionSheet =
        NativeActionSheet(anchor, theme.appearance.actionSheetStyle(theme.density, theme.fontResolver, theme.palette),
            title, onDismiss, closeIcon = null, contentBackground = null,
            statusBarProtection = statusBarProtection(anchor.context, theme))

    fun bindActionSheet(sheet: NativeActionSheet, theme: ControlTheme) {
        sheet.updateStyle(theme.appearance.actionSheetStyle(theme.density, theme.fontResolver, theme.palette))
        sheet.updateStatusBarAppearance { statusBarAppearance(it, theme) }
    }
}

/** Exact common label construction shared by retained theme and explicit host typography. */
@MainThread
internal fun createNativeParagraph(context: Context, text: String, style: TextStyle, density: Density,
    fontResolver: FontFamily.Resolver, color: Int): ParagraphView =
    ParagraphView(context, style, density, fontResolver, color).also { it.setText(text) }
