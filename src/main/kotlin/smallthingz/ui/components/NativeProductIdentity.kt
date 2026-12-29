package smallthingz.ui.components

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Matrix
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.core.content.res.ResourcesCompat
import smallthingz.ui.common.ControlTheme

/** Product artwork supported by the shared toolbar and About panel. */
sealed interface NativeProductIdentity {
    /** Original launcher artwork, including adaptive icon layers; never palette-tinted. */
    data class Launcher @JvmOverloads constructor(
        @DrawableRes val drawable: Int,
        val artworkBounds: NativeLauncherArtworkBounds? = null,
        /** Circle and fixed AMOLED thin outline; original resource colors remain unchanged. */
        val circularOutline: Boolean = false,
    ) : NativeProductIdentity
    data class Monochrome(@DrawableRes val drawable: Int) : NativeProductIdentity
}

/** Shared retained product artwork. An optional built-in brand belongs to its adapter. */
open class NativeProductMarkView protected constructor(
    context: Context,
    private val brand: View?,
    private val refreshBrandPalette: () -> Unit,
    private val monochromeTint: (NativeColorScheme) -> Int,
) : NativeRoundedClipLayout(context) {
    constructor(context: Context) : this(context, null, {}, { NativeUiAppearance.Default.toolbars.contentColor(it) })
    private val artworkMatrix = Matrix()
    private val monochrome = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        visibility = GONE
        // A size change needs the same fit as binding a new identity. Keep the original
        // platform ImageView and its resource/tint semantics instead of creating a subclass.
        addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) alignArtwork()
        }
    }

    private fun alignArtwork() {
        val bounds = (identity as? NativeProductIdentity.Launcher)?.artworkBounds
        val art = monochrome.drawable
        if (bounds == null || art == null || art.intrinsicWidth <= 0 || art.intrinsicHeight <= 0) {
            monochrome.scaleType = ImageView.ScaleType.FIT_CENTER
            return
        }
        val fit = nativeLauncherArtworkTransform(bounds, art.intrinsicWidth, art.intrinsicHeight,
            monochrome.width, monochrome.height)
        if (fit == null) {
            monochrome.scaleType = ImageView.ScaleType.FIT_CENTER
            return
        }
        monochrome.scaleType = ImageView.ScaleType.MATRIX
        artworkMatrix.setScale(fit.scale, fit.scale)
        artworkMatrix.postTranslate(fit.translateX, fit.translateY)
        monochrome.imageMatrix = artworkMatrix
    }
    private var identity: NativeProductIdentity? = null
    private var launcherConfiguration: Configuration? = null
    private var launcherOutline: MarkPlateOutline? = null

    init {
        setRoundedClippingEnabled(false)
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        brand?.let {
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(it, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        monochrome.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(monochrome, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.ImageView"

    private fun refreshLauncherArtwork(value: NativeProductIdentity.Launcher, force: Boolean = false): Boolean {
        // Launcher resources follow the application/system configuration, even in a forced-theme Activity.
        val resources = context.applicationContext.resources
        if (!force && launcherConfiguration == resources.configuration) return false
        monochrome.setImageDrawable(ResourcesCompat.getDrawable(resources, value.drawable, null))
        launcherConfiguration = Configuration(resources.configuration)
        return true
    }

    private fun bindLauncherOutline(value: NativeProductIdentity?) {
        val enabled = value is NativeProductIdentity.Launcher && value.circularOutline
        setRoundedClippingEnabled(enabled)
        if (enabled) {
            if (launcherOutline == null) {
                val preset = NativeDarkSurfacePreset.Amoled
                launcherOutline = MarkPlateOutline(preset.borderColor, preset.borderWidthDp)
                updateLauncherOutline()
                invalidate()
            }
        } else if (launcherOutline != null) {
            launcherOutline = null
            invalidate()
        }
    }

    private fun updateLauncherOutline() {
        launcherOutline?.update(width.toFloat(), height.toFloat(), resources.displayMetrics.density,
            minOf(width, height) / 2f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // A retained mark can miss a density change while detached and keep the same pixel bounds.
        if (launcherOutline != null) {
            updateLauncherOutline()
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateLauncherOutline()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        launcherOutline?.draw(canvas)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateLauncherOutline()
        (identity as? NativeProductIdentity.Launcher)?.let {
            refreshLauncherArtwork(it)
            alignArtwork()
        }
    }

    fun bind(value: NativeProductIdentity, palette: NativeColorScheme) = bindIdentity(value, palette)

    /** Bind the actual window's retained palette and appearance instead of resolving it again. */
    fun bind(value: NativeProductIdentity, theme: ControlTheme) = bindIdentity(value, theme.palette,
        theme.uiAppearance.toolbars.contentColor(theme.palette))

    /** Null selects the adapter-supplied built-in artwork, never an app in common code. */
    protected fun bindIdentity(value: NativeProductIdentity?, palette: NativeColorScheme, tintOverride: Int? = null) {
        bindLauncherOutline(value)
        val previous = identity
        if (value != previous) {
            identity = value
            brand?.visibility = if (value == null) VISIBLE else GONE
            monochrome.visibility = if (value != null) VISIBLE else GONE
            when (value) {
                is NativeProductIdentity.Monochrome -> monochrome.setImageResource(value.drawable)
                is NativeProductIdentity.Launcher -> Unit
                null -> monochrome.setImageResource(0)
            }
            if (value !is NativeProductIdentity.Launcher) launcherConfiguration = null
        }
        val launcherReloaded = if (value is NativeProductIdentity.Launcher) {
            refreshLauncherArtwork(value, force = previous !is NativeProductIdentity.Launcher ||
                previous.drawable != value.drawable)
        } else false
        if (value == null) refreshBrandPalette()
        // Reapplying even a null tint can invalidate an adaptive icon's retained child raster.
        // New resources still receive the original clearing; an established Launcher is untinted.
        if (value !is NativeProductIdentity.Launcher || launcherReloaded) monochrome.imageTintList = null
        if (value is NativeProductIdentity.Monochrome) {
            monochrome.setColorFilter(tintOverride ?: monochromeTint(palette))
        } else monochrome.clearColorFilter()
        alignArtwork()
    }
}
