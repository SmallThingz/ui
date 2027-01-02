package smallthingz.ui.reverb

import android.content.Context
import androidx.annotation.ColorInt
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import smallthingz.ui.common.NativeApplicationEnvironment
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeSettingsVisualEnvironment
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.text.view.ParagraphView
import smallthingz.ui.unit.Density

typealias ReverbPalette = NativeColorScheme
typealias ReverbTextRole = NativeTypographyRole

/** Immutable resources and typography shared by native views in one Reverb window. */
class ReverbEnvironment private constructor(
    val theme: ReverbTheme,
    private val settingsTextContrast: Boolean,
) : NativeSettingsVisualEnvironment {
    internal constructor(theme: ReverbTheme) : this(theme, false)

    constructor(context: Context, darkTheme: Boolean) : this(ReverbDesign.theme(context, darkTheme), false)

    constructor(textDensity: Density, sharedFontResolver: FontFamily.Resolver, palette: ReverbPalette) :
        this(ReverbDesign.windowTheme(textDensity, sharedFontResolver, palette), false)

    private val neutral = NativeApplicationEnvironment(theme.controls).let {
        if (settingsTextContrast) it.forSettings() else it
    }

    override val appearance get() = neutral.appearance
    override val textDensity get() = neutral.textDensity
    override val sharedFontResolver get() = neutral.sharedFontResolver
    override val palette get() = neutral.palette
    val audioBlobStyle get() = neutral.audioBlobStyle

    fun forSettings(): ReverbEnvironment = if (settingsTextContrast) this else ReverbEnvironment(theme, true)

    fun withPalette(value: ReverbPalette): ReverbEnvironment =
        ReverbEnvironment(ReverbTheme(textDensity, sharedFontResolver, value, appearance), settingsTextContrast)

    @MainThread
    override fun paragraph(context: Context, text: String, role: ReverbTextRole, @ColorInt textColor: Int): ParagraphView =
        neutral.paragraph(context, text, role, textColor)

    @MainThread
    override fun bindParagraphStyle(view: ParagraphView, role: ReverbTextRole, @ColorInt textColor: Int) =
        neutral.bindParagraphStyle(view, role, textColor)

    companion object {
        /** Configurable primitive tests use deliberately contrasting recipes to verify binding. */
        @VisibleForTesting(otherwise = VisibleForTesting.NONE)
        fun withTestAppearance(textDensity: Density, sharedFontResolver: FontFamily.Resolver, palette: ReverbPalette,
                               appearance: NativeUiAppearance): ReverbEnvironment =
            ReverbEnvironment(ReverbTheme(textDensity, sharedFontResolver, palette, appearance), false)

        @VisibleForTesting(otherwise = VisibleForTesting.NONE)
        fun withTestAppearance(context: Context, darkTheme: Boolean, appearance: NativeUiAppearance): ReverbEnvironment =
            ReverbEnvironment(ReverbTheme(Density(context), smallthingz.ui.text.font.createFontFamilyResolver(context),
                appearance.resolveColorScheme(context, darkTheme), appearance), false)
    }
}
