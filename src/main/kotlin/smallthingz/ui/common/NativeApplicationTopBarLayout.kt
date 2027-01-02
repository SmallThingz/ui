package smallthingz.ui.common

import android.content.Context
import android.os.Build
import android.view.View
import kotlin.math.roundToInt
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeToolbarBackground
import smallthingz.ui.components.NativeTopBarLayout
import smallthingz.ui.components.NativeTopBarLayout.Slot

/** Compact application slot geometry and chrome for hosts with their own semantic action owners. */
open class NativeApplicationTopBarLayout(
    context: Context,
    density: Float,
    palette: NativeColorScheme,
) : NativeTopBarLayout(context, NativeApplicationDesign.appearance.toolbars) {
    private val visualStyle = NativeApplicationDesign.appearance.toolbars
    private val chrome = NativeToolbarBackground(this, visualStyle, visualStyle.backgroundColor(palette))

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
        bindToolbar(density, palette)
    }

    private var launcherIdentity = false

    internal fun bindLauncherIdentity(launcher: Boolean) {
        if (launcherIdentity == launcher) return
        launcherIdentity = launcher
        requestLayout()
    }

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        if (!launcherIdentity) return
        val size = (48f * touchDensity).roundToInt()
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if ((child.layoutParams as? ActionLayoutParams)?.slot == Slot.CENTER) {
                val exact = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
                child.measure(exact, exact)
            }
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!launcherIdentity) return
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if ((child.layoutParams as? ActionLayoutParams)?.slot == Slot.CENTER) {
                val x = leftInsetPx + ((width - leftInsetPx - rightInsetPx - child.measuredWidth) / 2f).roundToInt()
                val y = child.top + ((child.height - child.measuredHeight) / 2f).roundToInt()
                child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            }
        }
    }

    fun addToolbarSlot(view: View, slot: Slot, index: Int = -1) {
        addView(view, index, ActionLayoutParams(slot, minimumVisualOffset = slot == Slot.CENTER))
    }

    fun bindToolbar(density: Float, palette: NativeColorScheme, statusInsetPx: Int = 0) {
        bindStyle(density, statusInsetPx, visualStyle)
        chrome.bind(visualStyle, visualStyle.backgroundColor(palette), palette.backgroundGrain)
    }
}

