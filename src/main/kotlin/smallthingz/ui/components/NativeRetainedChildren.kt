package smallthingz.ui.components

import android.view.View
import android.widget.LinearLayout
import androidx.annotation.MainThread
import java.util.IdentityHashMap

/**
 * Reconcile the order of owned children in a native linear layout.
 *
 * Unchanged order is an allocation- and mutation-free fast path. Removed
 * children detach normally; retained children keep their parent, focus,
 * layout parameters, listeners and input state even when order changes.
 * The optional layout-params factory is only for genuinely new children.
 * Supply a stable desired list and a side-effect-free factory on the UI thread.
 *
 * @return true only when the child inventory/order changed.
 */
@MainThread
fun LinearLayout.reconcileOwnedChildren(
    desired: List<View>,
    newLayoutParams: ((View, Int) -> LinearLayout.LayoutParams)? = null,
): Boolean {
    if (childCount == desired.size) {
        var identical = true
        for (i in desired.indices) {
            if (getChildAt(i) !== desired[i]) {
                identical = false
                break
            }
        }
        if (identical) return false
    }

    // False = an existing child not yet requested. True = desired. This one
    // identity map also validates that a retained parent reference refers to
    // an actual child (rather than a disappearing/transitioning old view).
    val retained = IdentityHashMap<View, Boolean>(maxOf(childCount, desired.size))
    for (i in 0 until childCount) retained[getChildAt(i)] = false
    for (child in desired) {
        val prior = retained[child]
        require(prior != true) { "Duplicate desired child" }
        val owner = child.parent
        require((owner == null && prior == null) || (owner === this && prior == false)) {
            "Desired view belongs to another parent or is not an attached child"
        }
        retained[child] = true
    }
    var ancestor: View? = this
    while (ancestor != null) {
        require(retained[ancestor] != true) { "Cannot insert the layout or its ancestor into itself" }
        ancestor = ancestor.parent as? View
    }

    // Evaluate a supplied params factory before removing any existing child.
    // A bad request/factory never partially retires the existing layout.
    var additions: IdentityHashMap<View, LinearLayout.LayoutParams>? = null
    if (newLayoutParams != null) {
        desired.forEachIndexed { index, child ->
            if (child.parent == null) {
                val planned = additions ?: IdentityHashMap<View, LinearLayout.LayoutParams>().also {
                    additions = it
                }
                planned[child] = newLayoutParams(child, index)
            }
        }
    }

    for (i in childCount - 1 downTo 0) {
        if (retained[getChildAt(i)] != true) removeViewAt(i)
    }
    // Insert new items directly at their intended indices. The common
    // insert/remove-without-reorder case needs no further movement.
    desired.forEachIndexed { index, child ->
        if (child.parent == null) {
            val params = additions?.get(child)
            if (params == null) addView(child, index) else addView(child, index, params)
        }
    }

    // Keep the longest prefix of the desired order already in relative
    // order. Putting every remaining child at the end in desired order gives
    // the exact final sequence without removeView/addView on retained rows.
    // LinearLayout's native child order follows its layout/drawing order.
    var prefix = 0
    for (i in 0 until childCount) {
        if (prefix < desired.size && getChildAt(i) === desired[prefix]) prefix++
    }
    for (i in prefix until desired.size) bringChildToFront(desired[i])
    return true
}
