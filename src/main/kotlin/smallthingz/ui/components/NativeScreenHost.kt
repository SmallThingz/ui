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
