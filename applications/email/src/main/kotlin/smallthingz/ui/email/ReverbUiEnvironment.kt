package smallthingz.ui.email

import smallthingz.ui.components.NativeThemeMode

import smallthingz.ui.R

import smallthingz.ui.components.NativeDarkSurfacePreset
import smallthingz.ui.components.NativeDefaultColorScheme
import android.content.Context
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

// One opaque, untextured dark palette for the window, toolbar, menus and controls.
private val darkSurfaces = NativeDarkSurfacePreset.Amoled.copy(backgroundGrain = 0f, foregroundGrain = 0f)
val mailAppearance = NativeUiAppearance.Default.copy(
    colorScheme = { dark, sdk, read ->
        val colors = NativeDefaultColorScheme.resolve(dark, sdk, read)
        if (dark) colors.copy(surfacePreset = darkSurfaces) else colors
    },
    joinedFields = NativeUiAppearance.Default.joinedFields.copy(selectionColor = { it.mailSelection }),
)

/** Immutable appearance and current metrics for one app-themed window's retained native content. */
class ReverbUiEnvironment internal constructor(
    val appearance: NativeUiAppearance,
    val colors: NativeColorScheme,
    val textDensity: Density,
    val fontResolver: FontFamily.Resolver,
    val darkTheme: Boolean,
)

/**
 * Resolves the Reverb appearance from the actual app-themed Activity or sheet window context.
 * The window's explicit light/dark choice selects the native scheme's mode.
 * System dynamic colors and fallback roles remain owned by the native library.
 *
 * Keep the appearance and controls for their logical owner's lifetime. On palette changes,
 * resolve a new environment and bind its colors to the existing controls without replacing
 * editors, drafts, selection or open sheets. On font/display changes, also use the new
 * [ReverbUiEnvironment.textDensity] and [ReverbUiEnvironment.fontResolver] in supported
 * typography bindings. The window's real font scale is preserved.
 */
fun Context.reverbUiEnvironment(): ReverbUiEnvironment {
    val darkTheme = NativeThemeMode.SYSTEM.isDark(resources.configuration)
    val colors = mailAppearance.resolveColorScheme(this, darkTheme)
    return ReverbUiEnvironment(
        appearance = mailAppearance,
        colors = colors,
        textDensity = Density(this),
        fontResolver = createFontFamilyResolver(this),
        darkTheme = darkTheme,
    )
}


fun Context.nativeBackIcon() = checkNotNull(getDrawable(R.drawable.ic_arrow_back)).mutate()
fun Context.nativeColorScheme() = mailAppearance.resolveColorScheme(this, NativeThemeMode.SYSTEM.isDark(resources.configuration))
