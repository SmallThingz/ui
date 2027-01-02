package smallthingz.ui.common

import android.content.Context
import androidx.annotation.MainThread
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.components.NativeThemeMode
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.view.ParagraphView
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

/**
 * Retained, window-scoped resources for semantic common controls.
 *
 * Resolve once from the actual window context and the owner's selected mode.
 * Construct or rebind views using this same snapshot rather than resolving
 * the palette, density and fonts again for each control. Call [refresh] only
 * when the window's configuration generation changes, or the narrower
 * [refreshPalette] / [refreshTypography] for the corresponding change.
 * Owners rebind retained controls themselves; this class neither observes
 * global state nor retains the window context.
 */
class ControlTheme internal constructor(
    internal val appearance: NativeUiAppearance,
    internal val colors: NativeColorScheme,
    internal val density: Density,
    internal val fontResolver: FontFamily.Resolver,
) {
    // Public, additive getters expose the actual resolved resources used by
    // common controls. Keep the existing internal getters (including their
    // Kotlin/JVM names) for binary compatibility with compiled consumers.
    val uiAppearance: NativeUiAppearance get() = appearance
    val palette: NativeColorScheme get() = colors
    val textDensity: Density get() = density
    val sharedFontResolver: FontFamily.Resolver get() = fontResolver

    /** A plain role-based label using this window's retained density, resolver and palette. */
    @MainThread
    fun paragraph(context: Context, text: String, role: NativeTypographyRole,
                  color: Int = palette.onSurface): ParagraphView =
        createNativeParagraph(context, text, appearance.typography[role], density, fontResolver, color)

    @MainThread
    fun bindParagraph(view: ParagraphView, role: NativeTypographyRole, color: Int = palette.onSurface) {
        view.setTypography(appearance.typography[role], density, fontResolver)
        view.animateTextColor(color)
    }

    /** Resolve only the palette using the owner's chosen mode; reuse text resources. */
    fun refreshPalette(context: Context, mode: NativeThemeMode): ControlTheme =
        withColorScheme(appearance.resolveColorScheme(context, mode.isDark(context.resources.configuration)))

    /** Replace text resources for a new display/font configuration; keep the current palette. */
    fun refreshTypography(context: Context): ControlTheme =
        withTypography(Density(context), createFontFamilyResolver(context))

    /** Resolve a whole new window configuration with the same immutable appearance recipe. */
    fun refresh(context: Context, mode: NativeThemeMode): ControlTheme =
        resolve(context, mode, appearance)

    /** Recolor retained controls while keeping their window's typography and density. */
    fun withColorScheme(colors: NativeColorScheme): ControlTheme =
        if (colors == this.colors) this else ControlTheme(appearance, colors, density, fontResolver)

    /** Replace a window's text resources without changing its appearance or color scheme. */
    fun withTypography(density: Density, fontResolver: FontFamily.Resolver): ControlTheme =
        if (density === this.density && fontResolver === this.fontResolver) this
        else ControlTheme(appearance, colors, density, fontResolver)

    companion object {
        /** Adapt an already resolved window environment without resolving colors or fonts again. */
        fun fromResolved(appearance: NativeUiAppearance, colors: NativeColorScheme,
                         density: Density, fontResolver: FontFamily.Resolver): ControlTheme =
            ControlTheme(appearance, colors, density, fontResolver)

        /** Resolve system or explicit appearance without duplicating night-mode policies. */
        fun resolve(context: Context, mode: NativeThemeMode = NativeThemeMode.SYSTEM,
                    appearance: NativeUiAppearance = NativeUiAppearance.Default): ControlTheme =
            resolve(context, mode.isDark(context.resources.configuration), appearance)

        fun resolve(context: Context, dark: Boolean): ControlTheme =
            resolve(context, dark, NativeUiAppearance.Default)

        /** Resolve a caller-supplied appearance while retaining the shared default entry point. */
        fun resolve(context: Context, dark: Boolean, appearance: NativeUiAppearance): ControlTheme {
            return ControlTheme(appearance, appearance.resolveColorScheme(context, dark),
                Density(context), createFontFamilyResolver(context))
        }
    }
}
