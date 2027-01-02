package smallthingz.ui.email

import android.content.Context
import smallthingz.ui.R
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.components.NativeThemeMode
import smallthingz.ui.components.NativeDarkSurfacePreset
import smallthingz.ui.components.NativeDefaultColorScheme
import smallthingz.ui.components.NativeUiAppearance

// One opaque, untextured dark palette for the window, toolbar, menus and controls.
private val darkSurfaces = NativeDarkSurfacePreset.Amoled.copy(backgroundGrain = 0f, foregroundGrain = 0f)
val mailAppearance = NativeUiAppearance.Default.copy(
    colorScheme = { dark, sdk, read ->
        val colors = NativeDefaultColorScheme.resolve(dark, sdk, read)
        if (dark) colors.copy(surfacePreset = darkSurfaces) else colors
    },
)

/** Mail owns its palette recipe; common ControlTheme owns window resource resolution. */
fun Context.mailUiEnvironment(): ControlTheme =
    ControlTheme.resolve(this, NativeThemeMode.SYSTEM, mailAppearance)

fun Context.nativeBackIcon() = checkNotNull(getDrawable(R.drawable.ic_arrow_back)).mutate()
fun Context.nativeColorScheme() = mailAppearance.resolveColorScheme(this, NativeThemeMode.SYSTEM.isDark(resources.configuration))
