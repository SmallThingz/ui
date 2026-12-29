package app.smallthingz.bettermail

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.activity.BackEventCompat
import smallthingz.ui.components.NativeBackPreview

/** Only show the previous content during a gesture. Back is the sole route commit. */
internal class MailPageMotion(private val ui: MainActivity) : NativeBackPreview.Motion {
    data class Surface(val front: View, val behind: View? = null, val alsoShow: List<View> = emptyList())
    private data class Layer(val view: View, val visibility: Int, val accessibility: Int)
    private val parents = linkedMapOf<String, View>()
    private val revealed = mutableListOf<Layer>()
    private var moving: Surface? = null
    private var mounted: View? = null
    private var readerReturn: Pair<View, Float>? = null
    fun revealing(view: View) = moving?.alsoShow?.contains(view) == true
    private var direction = 1
    private var progress = 0f
    private var settling: ValueAnimator? = null
    var nested: Surface? = null
    lateinit var surface: () -> Surface
    val parent get() = parents.values.lastOrNull()

    // Keep detached, read-only parents. Rebind from the current settings on commit.
    fun leave(route: String, page: View?, next: String): Int? {
        reset()
        nested = null
        if (page == null) parents.clear()
        if (next in parents) {
            val scroll = parents.getValue(next).scrollY
            while (next in parents) parents.remove(parents.keys.last())
            return scroll
        }
        if (page != null && route != next && route in setOf("settings", "servers", "incoming-server"))
            parents[route] = page
        return null
    }

    fun clear() {
        reset()
        nested = null
        parents.clear()
    }

    fun enter(view: View, returning: Boolean) {
        val offset = readerReturn?.takeIf { returning && it.first === view }?.second
        readerReturn = null
        if (!ui.hasWindowFocus() || !ValueAnimator.areAnimatorsEnabled()) return
        view.animate().cancel()
        val sign = if ((view.layoutDirection == View.LAYOUT_DIRECTION_RTL) xor returning) -1 else 1
        view.translationX = offset ?: sign * ui.dp(if (returning) 24 else 48).toFloat()
        view.animate().translationX(0f).setDuration(175).setInterpolator(DecelerateInterpolator()).start()
    }

    override fun begin(edge: Int) {
        reset()
        val layer = surface()
        moving = layer
        direction = if (edge == BackEventCompat.EDGE_RIGHT) -1 else 1
        layer.front.animate().cancel()
        val behind = layer.behind ?: return
        behind.animate().cancel()
        val container = layer.front.parent as? ViewGroup ?: return
        if (behind.parent == null) {
            mounted = behind
            container.addView(behind, container.indexOfChild(layer.front), ViewGroup.LayoutParams(-1, -1))
        }
        for (view in listOf(behind) + layer.alsoShow) {
            revealed += Layer(view, view.visibility, view.importantForAccessibility)
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            view.visibility = View.VISIBLE
        }
    }

    override fun seek(progress: Float) {
        val layer = moving ?: return
        this.progress = progress
        val dx = direction * layer.front.width
        if (layer.front !== ui.toolbar) {
            layer.front.translationX = dx * progress * .88f
            layer.behind?.translationX = -dx * .12f * (1f - progress)
        }
        ui.toolbar.translationX = direction * ui.dp(48) * progress
        ui.toolbar.alpha = 1f - .36f * progress
    }

    override fun finish(committed: Boolean) {
        // A committed reader gesture reveals this same mailbox on either edge.
        // Keep its exact displacement for enter(), including a fully settled zero.
        readerReturn = moving?.takeIf { committed && it.front is MessageReader }
            ?.behind?.let { it to it.translationX }
        if (committed || progress == 0f || !ui.hasWindowFocus() || !ValueAnimator.areAnimatorsEnabled()) {
            reset()
            return
        }
        settling = ValueAnimator.ofFloat(progress, 0f).apply {
            interpolator = DecelerateInterpolator()
            duration = 145L
            addUpdateListener {
                if (it.animatedFraction == 1f) reset() else seek(it.animatedValue as Float)
            }
            start()
        }
    }

    fun reset() {
        settling?.let { it.removeAllUpdateListeners(); it.cancel() }
        settling = null
        val layer = moving ?: return
        moving = null
        progress = 0f
        ui.toolbar.translationX = 0f
        ui.toolbar.alpha = 1f
        layer.front.translationX = 0f
        layer.behind?.translationX = 0f
        for ((view, visibility, accessibility) in revealed) {
            view.visibility = visibility
            view.importantForAccessibility = accessibility
        }
        revealed.clear()
        mounted?.let { (it.parent as? ViewGroup)?.removeView(it) }
        mounted = null
    }
}
