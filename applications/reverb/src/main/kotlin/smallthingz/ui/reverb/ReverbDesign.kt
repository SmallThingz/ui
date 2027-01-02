package smallthingz.ui.reverb

import android.content.Context
import androidx.annotation.MainThread
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.common.NativeApplicationDesign
import smallthingz.ui.components.NativeDarkSurfacePreset
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.graphics.NoiseDrawable
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.text.view.ParagraphView
import smallthingz.ui.unit.Density

/** Reverb's visual defaults. Semantic Reverb components resolve these recipes internally. */
object ReverbDesign {
    /** Fixed brand/launcher ring, independent of a window's forced light or dark theme. */
    val headerIconOutline get() = NativeDarkSurfacePreset.Amoled

    val appearance: NativeUiAppearance get() = NativeApplicationDesign.appearance

    fun modalSurface(palette: ReverbPalette): Int = NativeApplicationDesign.modalSurface(palette)
    internal fun modalLinkSurface(palette: ReverbPalette): Int = NativeApplicationDesign.modalLinkSurface(palette)
    fun windowBackdrop(palette: ReverbPalette): NoiseDrawable = NativeApplicationDesign.windowBackdrop(palette)
    fun bindWindowBackdrop(backdrop: NoiseDrawable, palette: ReverbPalette) =
        NativeApplicationDesign.bindWindowBackdrop(backdrop, palette)
    fun statusBarProtection(context: Context) = NativeApplicationDesign.statusBarProtection(context)
    fun statusBarProtection(context: Context, theme: ReverbTheme) =
        NativeApplicationDesign.statusBarProtection(context, theme.controls)
    internal fun statusBarAppearance(context: Context, theme: ReverbTheme) =
        NativeApplicationDesign.statusBarAppearance(context, theme.controls)

    fun theme(context: Context, dark: Boolean): ReverbTheme = windowTheme(
        Density(context), createFontFamilyResolver(context), appearance.resolveColorScheme(context, dark),
    )

    /** Adapt an existing window's resolved resources and palette without taking a style override. */
    fun windowTheme(density: Density, fontResolver: FontFamily.Resolver, palette: NativeColorScheme): ReverbTheme =
        ReverbTheme(density, fontResolver, palette)
}

/** Window resource and text configuration. Construct a new value when the configuration changes. */
class ReverbTheme internal constructor(
    val density: Density,
    val fontResolver: FontFamily.Resolver,
    val palette: NativeColorScheme,
    internal val appearance: NativeUiAppearance = ReverbDesign.appearance,
) {
    /** Resolved theme for common controls in the same window. */
    val controls: ControlTheme = ControlTheme(appearance, palette, density, fontResolver)

    /** Common semantic controls in the same window use this already-resolved theme. */
    val controlTheme: ControlTheme get() = controls

    @MainThread
    fun paragraph(context: Context, text: String, role: NativeTypographyRole): ParagraphView =
        controls.paragraph(context, text, role)

    @MainThread
    fun bindParagraph(view: ParagraphView, role: NativeTypographyRole) {
        controls.bindParagraph(view, role)
    }
}

/** Paragraph construction shared by Reverb components and existing native host adapters. */
@MainThread
fun createReverbParagraph(
    context: Context,
    text: String,
    role: NativeTypographyRole,
    density: Density,
    fontResolver: FontFamily.Resolver,
    color: Int,
): ParagraphView = NativeApplicationDesign.paragraph(context, text, role, density, fontResolver, color)
