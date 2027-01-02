package smallthingz.ui.common

import android.content.Context
import android.view.View
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeThemedToolbarAction
import smallthingz.ui.components.NativeTextSurface
import smallthingz.ui.components.NativeTextSurfaceTarget
import smallthingz.ui.controls.textSurfaceForeground

/** Shared compact application toolbar action; shared toolbar paint, motion and input live in the common control. */
open class NativeApplicationToolbarActionView(
    context: Context,
    density: Float,
    initialPalette: NativeColorScheme,
    inputRoot: () -> View?,
    label: String,
    selectionWrapper: Boolean = false,
    sharedSurface: Boolean = false,
    rolePresent: Boolean = false,
    onPaintedSurfaceChanged: (View) -> Unit = NativeTextSurface::invalidate,
    foreground: (View, Int) -> Int = { view, tint -> textSurfaceForeground(NativeTextSurface.sample(view), tint) },
) : NativeThemedToolbarAction(context, density, initialPalette, inputRoot, label, selectionWrapper,
    sharedSurface, rolePresent, onPaintedSurfaceChanged, foreground, NativeApplicationDesign.appearance.toolbars),
    NativeTextSurfaceTarget
