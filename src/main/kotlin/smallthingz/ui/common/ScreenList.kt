package smallthingz.ui.common

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.scroll.NativeSourceRecyclerView

/** One optional scrolling header and a recycled pool of themed rows. */
class ScreenList(private val ui: ScreenControls, private val header: View, inset: Int) {
    private class Holder(view: View) : RecyclerView.ViewHolder(view)
    private var count = 0
    private var bindRow: NativeSettingsRow.(Int) -> Unit = {}
    private val rows = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = count + 1
        override fun getItemViewType(position: Int) = if (position == 0) 0 else 1
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) =
            Holder((if (type == 0) header else ui.row("")).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        override fun onBindViewHolder(holder: Holder, position: Int) {
            if (position > 0) bindRow(holder.itemView as NativeSettingsRow, position - 1)
        }
    }
    val view = NativeSourceRecyclerView(header.context).apply {
        layoutManager = LinearLayoutManager(context)
        setPadding(inset, 0, inset, inset)
        itemAnimator = null
        adapter = rows
    }
    fun <T> submit(items: List<T>, bind: NativeSettingsRow.(T) -> Unit) {
        val previous = count
        count = items.size
        bindRow = { bind(items[it]) }
        val common = minOf(count, previous)
        if (common > 0) rows.notifyItemRangeChanged(1, common)
        if (count > previous) rows.notifyItemRangeInserted(previous + 1, count - previous)
        if (count < previous) rows.notifyItemRangeRemoved(count + 1, previous - count)
    }
    fun onNearEnd(remaining: Int, load: () -> Unit) {
        view.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val last = (view.layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
                if (last >= 0 && last + remaining >= count) load()
            }
        })
    }
    fun appended(size: Int) {
        require(size >= count)
        val previous = count
        count = size
        rows.notifyItemRangeInserted(previous + 1, size - previous)
    }
    fun clear() = submit(emptyList<Unit>()) {}
}
