package smallthingz.ui.common

import android.content.Context
import androidx.annotation.ColorInt
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import java.util.function.LongSupplier
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeSettingsVisualEnvironment
import smallthingz.ui.components.NativeTextSurface
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.text.view.ParagraphView
import smallthingz.ui.unit.Density

/** Immutable resources and typography shared by native views in one application window. */
class NativeApplicationEnvironment private constructor(
    val theme: ControlTheme,
    private val settingsTextContrast: Boolean,
) : NativeSettingsVisualEnvironment {
    constructor(theme: ControlTheme) : this(theme, false)

    constructor(context: Context, darkTheme: Boolean) : this(NativeApplicationDesign.theme(context, darkTheme), false)

    constructor(textDensity: Density, sharedFontResolver: FontFamily.Resolver, palette: NativeColorScheme) :
        this(NativeApplicationDesign.windowTheme(textDensity, sharedFontResolver, palette), false)

    override val appearance get() = theme.appearance
    override val textDensity get() = theme.density
    override val sharedFontResolver get() = theme.fontResolver
    override val palette get() = theme.palette
    val audioBlobStyle = appearance.audioBlob.resolve(palette, appearance.typography)

    fun forSettings(): NativeApplicationEnvironment = if (settingsTextContrast) this else NativeApplicationEnvironment(theme, true)

    fun withPalette(value: NativeColorScheme): NativeApplicationEnvironment =
        NativeApplicationEnvironment(theme.withColorScheme(value), settingsTextContrast)

    @MainThread
    override fun paragraph(context: Context, text: String, role: NativeTypographyRole, @ColorInt textColor: Int): ParagraphView =
        theme.paragraph(context, text, role, textColor).also {
            bindTextContrast(it, textColor)
        }

    @MainThread
    override fun bindParagraphStyle(view: ParagraphView, role: NativeTypographyRole, @ColorInt textColor: Int) {
        view.setTypography(appearance.typography[role], textDensity, sharedFontResolver)
        bindTextContrast(view, textColor)
        view.animateTextColor(textColor)
    }

    private fun bindTextContrast(view: ParagraphView, color: Int) {
        if (!settingsTextContrast || (color != palette.onSurface && color != palette.onSurfaceVariant)) {
            view.paintedTextSurface = null
        } else if (view.paintedTextSurface == null) {
            view.paintedTextSurface = LongSupplier { NativeTextSurface.sample(view) }
        }
    }

    companion object {
        /** Configurable primitive tests use deliberately contrasting recipes to verify binding. */
        @VisibleForTesting(otherwise = VisibleForTesting.NONE)
        fun withTestAppearance(textDensity: Density, sharedFontResolver: FontFamily.Resolver, palette: NativeColorScheme,
                               appearance: NativeUiAppearance): NativeApplicationEnvironment =
            NativeApplicationEnvironment(ControlTheme.fromResolved(appearance, palette, textDensity, sharedFontResolver), false)

        @VisibleForTesting(otherwise = VisibleForTesting.NONE)
        fun withTestAppearance(context: Context, darkTheme: Boolean, appearance: NativeUiAppearance): NativeApplicationEnvironment =
            NativeApplicationEnvironment(ControlTheme.resolve(context, darkTheme, appearance), false)
    }
}
