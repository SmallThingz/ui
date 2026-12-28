package smallthingz.ui.components

import android.app.Activity
import android.view.View

/** Keep the launch window, content and raised controls on one palette. */
fun Activity.setNativeContentView(
    root: View,
    colors: NativeColorScheme,
    appearance: NativeUiAppearance = NativeUiAppearance.Default,
) {
    window.setBackgroundDrawable(appearance.backdrops.windowBackground(colors))
    root.background = appearance.backdrops.pageBackground(colors)
    setContentView(root)
}

/** For sections over the page. Keep the page visible around the section. */
fun View.nativePanel(colors: NativeColorScheme) {
    background = NativeForeground.foregroundBackground(colors.pageControls)
}

/** Flat actions, compact editors and segmented settings. Retain typography, textures and palette. */
fun NativeUiAppearance.sharpControls(): NativeUiAppearance {
    fun NativeButtonRecipe.flat() = copy(surface = surface.copy(radiusDp = 0f), elevated = false)
    val segmented = settingsSelectors.segmented
    return copy(
        settingsSelectors = settingsSelectors.copy(segmented = segmented.copy(
            surfaceRadiusDp = 0f,
            choiceStyle = segmented.choiceStyle.copy(radiusDp = 0f),
        )),
        groupSurfaces = groupSurfaces.copy(settingsGroup = groupSurfaces.settingsGroup.copy(cornerRadiusDp = 0f)),
        buttons = NativeButtonRecipes(
            filled = buttons.filled.flat(), text = buttons.text.flat(),
            neutralText = buttons.neutralText.flat(), tonal = buttons.tonal.flat(),
        ),
        compactField = compactField.copy(style = compactField.style.copy(radiusDp = 0f)),
    )
}
