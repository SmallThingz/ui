package smallthingz.ui.email

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import smallthingz.ui.components.NativeColorScheme

// Checked mail rows keep the same ink during press feedback. Editors use ControlPalette.textSelection.
val NativeColorScheme.mailSelection: Int
    get() {
        val dark = Color.luminance(surface) < Color.luminance(onSurface)
        val base = if (dark) Color.BLACK else Color.WHITE
        var fill = ColorUtils.blendARGB(base, primary, if (dark) .36f else .25f)
        // Leave room for press feedback on unusually bright dynamic palettes.
        if (ColorUtils.calculateContrast(onSurface, fill) < 6.0) fill = ColorUtils.blendARGB(base, fill, .65f)
        return if (ColorUtils.calculateContrast(onSurface, fill) >= 4.5) fill else base
    }
