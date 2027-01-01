package smallthingz.ui.components

import android.content.Context
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout

/** Optional lazy ownership, using the shared retained geometry panel unchanged.
 * Hidden article sections need not allocate their body until first expansion.
 * A mid-flight reversal retains the exact child. When requested, the terminal
 * hidden callback alone releases it; close also retires an owned child exactly once.
 */
class NativeLazyRetainedExpansion(
    context: Context,
    initiallyVisible: Boolean,
    private val releaseWhenCollapsed: Boolean = true,
    private val onRetired: (View) -> Unit = {},
    private val content: () -> View,
) : AutoCloseable {
    private val holder = FrameLayout(context)
    private var child: View? = null
    private var expanded = initiallyVisible
    private var closed = false

    val view = NativeRetainedHeightPanel(holder, onHidden = {
        if (!closed && !expanded && releaseWhenCollapsed) release()
    })
    val acceptsActions get() = !closed && view.acceptsActions

    init {
        if (initiallyVisible) {
            ensure()
            view.show(true, false)
        }
    }

    private fun ensure() {
        if (child != null) return
        val created = content()
        if (closed) { onRetired(created); return }
        require(created.parent == null) { "Retained content must have one owner" }
        holder.addView(created, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        child = created
    }

    fun visible(value: Boolean, animate: Boolean = true) {
        if (closed) return
        if (value) ensure()
        if (closed) return
        expanded = value
        view.show(value, animate)
    }

    private fun release() {
        val retired = child ?: return
        child = null
        holder.removeView(retired)
        onRetired(retired)
    }

    override fun close() {
        if (closed) return
        closed = true
        var primary: Throwable? = null
        try { view.close() } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            try { release() } catch (cleanup: Throwable) {
                if (primary == null) throw cleanup
                if (primary !== cleanup) primary.addSuppressed(cleanup)
            }
        }
    }
}
