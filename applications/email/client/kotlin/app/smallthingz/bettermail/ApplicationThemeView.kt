package app.smallthingz.bettermail

import androidx.appcompat.app.AppCompatDelegate
import smallthingz.ui.common.DropdownGroup
import smallthingz.ui.components.NativeAdaptiveThemeSelector
import smallthingz.ui.components.NativeThemeMode

/** BetterMail owns only the persisted preference and the Activity's night mode. */
internal fun MainActivity.themeView(dropdowns: DropdownGroup) = NativeAdaptiveThemeSelector(
    context = this,
    dropdownOwner = dropdowns,
    appearance = controls.uiAppearance.run { copy(settingsSelectors = settingsSelectors.copy(compactTheme = true)) },
    colors = { palette },
    currentMode = {
        when (mailSettings.nightMode) {
            AppCompatDelegate.MODE_NIGHT_YES -> NativeThemeMode.DARK
            AppCompatDelegate.MODE_NIGHT_NO -> NativeThemeMode.LIGHT
            else -> NativeThemeMode.SYSTEM
        }
    },
) { choice ->
    mailSettings.set("theme", when (choice) {
        NativeThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        NativeThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        NativeThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    })
    window.decorView.post { if (!isDestroyed) delegate.localNightMode = mailSettings.nightMode }
    true
}
