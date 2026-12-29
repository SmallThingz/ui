package smallthingz.ui.reverb

import android.content.Context
import androidx.annotation.DrawableRes
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeProductIdentity
import smallthingz.ui.components.NativeProductMarkView

/** Product artwork supported by the shared toolbar and About panel. */
sealed interface ReverbProductIdentity {
    data object Reverb : ReverbProductIdentity
    /** Original launcher artwork, including adaptive icon layers; never palette-tinted. */
    data class Launcher @JvmOverloads constructor(
        @DrawableRes val drawable: Int,
        val artworkBounds: ReverbLauncherArtworkBounds? = null,
        /** Circle and fixed AMOLED thin outline; original resource colors remain unchanged. */
        val circularOutline: Boolean = false,
    ) : ReverbProductIdentity
    data class Monochrome(@DrawableRes val drawable: Int) : ReverbProductIdentity
}

/** Compatibility adapter: Reverb owns only its special brand; root owns other product artwork. */
internal class ReverbIdentityMarkView private constructor(
    context: Context,
    brand: ReverbBrandMarkView,
) : NativeProductMarkView(context, brand, brand::refreshResourcePalette,
    { ReverbDesign.appearance.toolbars.contentColor(it) }) {
    constructor(context: Context) : this(context, ReverbBrandMarkView(context))

    private var previous: ReverbProductIdentity? = null
    private var sharedIdentity: NativeProductIdentity? = null

    fun bind(value: ReverbProductIdentity, palette: NativeColorScheme) {
        if (previous != value) {
            previous = value
            sharedIdentity = when (value) {
                ReverbProductIdentity.Reverb -> null
                is ReverbProductIdentity.Launcher -> NativeProductIdentity.Launcher(value.drawable,
                    value.artworkBounds?.nativeBounds(), value.circularOutline)
                is ReverbProductIdentity.Monochrome -> NativeProductIdentity.Monochrome(value.drawable)
            }
        }
        bindIdentity(sharedIdentity, palette)
    }
}
