package smallthingz.ui.reverb

import smallthingz.ui.components.NativeLauncherArtworkBounds
import smallthingz.ui.components.nativeLauncherArtworkTransform
import smallthingz.ui.components.validateNativeLauncherArtworkBounds

/**
 * Opt-in ink bounds within the supplied canonical drawable, normalized to its full viewport.
 * Supply the original foreground resource, not an adaptive wrapper whose inset is platform-owned.
 * No path, color, or tint is supplied here; all artwork remains owned by that resource.
 */
data class ReverbLauncherArtworkBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        validateNativeLauncherArtworkBounds(left, top, right, bottom)
    }
}

internal fun ReverbLauncherArtworkBounds.nativeBounds() = NativeLauncherArtworkBounds(left, top, right, bottom)

internal data class ReverbLauncherArtworkTransform(val scale: Float, val translateX: Float, val translateY: Float)

/** Uniform fit of the declared ink, centered in the existing identity slot. */
internal fun launcherArtworkTransform(bounds: ReverbLauncherArtworkBounds, drawableWidth: Int,
    drawableHeight: Int, width: Int, height: Int): ReverbLauncherArtworkTransform? {
    return nativeLauncherArtworkTransform(bounds.nativeBounds(), drawableWidth, drawableHeight, width, height)?.let {
        ReverbLauncherArtworkTransform(it.scale, it.translateX, it.translateY)
    }
}
