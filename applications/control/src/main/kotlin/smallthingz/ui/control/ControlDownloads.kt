package smallthingz.ui.control

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeSettingsRow

data class DownloadRow(val id: Long, val title: String, val status: String, val enabled: Boolean = true)
data class DownloadAnchor(val id: Long, val offsetPx: Int)

/** A host-owned command. Change revision when its meaning changes, not on byte progress. */
data class DownloadChoice(val row: DownloadRow, val revision: Long, val actionLabel: String) {
    init { require(actionLabel.isNotBlank()) }
}

/** Keep the anchor in host state across recreation. An empty snapshot can represent loading. */
class ControlDownloads(
    context: Context,
    private val colors: NativeColorScheme,
    host: ControlHost,
    restored: DownloadAnchor? = null,
) : ListView(context), AutoCloseable {
    private var closed = false
    private var pending = restored
    private var loading = false
    private var choices = emptyList<DownloadChoice>()
    private var select: ((Long, Long) -> Unit)? = null

    // Identity survives progress refreshes only while this exact row owns the same operation.
    private class Command(val position: Int, val id: Long, val revision: Long?) {
        fun matches(item: DownloadRow?, choice: DownloadChoice?) =
            item != null && item.enabled && id == item.id && revision == choice?.revision
    }

    private var keyOwner: Command? = null
    private var activationCode = KeyEvent.KEYCODE_UNKNOWN

    private inner class RowView : NativeSettingsRow(this@ControlDownloads.context, colors.settingsControls) {
        var command: Command? = null
            private set
        private var touchOwner: Command? = null

        fun retire() {
            if (command == null) return
            command = null
            touchOwner = null
            cancelPendingInputEvents() // Includes a click posted by View after UP.
            isPressed = false
        }

        fun display(position: Int, item: DownloadRow, choice: DownloadChoice?) {
            val old = command
            if (old == null || old.position != position || !old.matches(item, choice)) {
                retire()
                if (item.enabled) command = Command(position, item.id, choice?.revision)
            }
            // Let the child own the press. ListView can still intercept scrolling, but cannot
            // post a position-only click that later executes against a recycled child.
            bind(item.title, item.status, value = choice?.actionLabel) {
                command?.let { performItemClick(this, it.position, it.id) }
            }
            isFocusable = false // ListView owns keyboard selection.
            isEnabled = item.enabled
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> touchOwner = command
                MotionEvent.ACTION_CANCEL -> touchOwner = null
                MotionEvent.ACTION_UP -> {
                    val owner = touchOwner
                    touchOwner = null
                    if (owner == null || owner !== command) return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onCancelPendingInputEvents() {
            touchOwner = null
            super.onCancelPendingInputEvents()
        }
    }

    private fun activationKey(code: Int) = code == KeyEvent.KEYCODE_ENTER ||
        code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER ||
        code == KeyEvent.KEYCODE_BUTTON_A

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (activationKey(keyCode) && event.repeatCount == 0) {
            activationCode = keyCode
            keyOwner = (selectedView as? RowView)?.command
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (activationKey(keyCode)) {
            val owner = keyOwner
            keyOwner = null
            if (event.isCanceled || keyCode != activationCode || owner == null ||
                owner !== (selectedView as? RowView)?.command) {
                isPressed = false
                selectedView?.isPressed = false
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onCancelPendingInputEvents() {
        keyOwner = null
        super.onCancelPendingInputEvents()
    }

    private var rows = emptyList<DownloadRow>()
    private val entries = object : BaseAdapter() {
        override fun hasStableIds() = true
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = rows[position].enabled
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = getItem(position).id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? RowView ?: RowView()
            row.display(position, getItem(position), choices.getOrNull(position))
            return row
        }
    }

    init {
        divider = null
        filterTouchesWhenObscured = true
        adapter = entries
        setOnItemClickListener { _, view, position, id ->
            val command = (view as? RowView)?.command ?: return@setOnItemClickListener
            if (command.position != position || command.id != id ||
                getChildAt(position - firstVisiblePosition) !== view ||
                !command.matches(rows.getOrNull(position), choices.getOrNull(position))) return@setOnItemClickListener
            if (command.revision == null) host.download(id) else select?.invoke(id, command.revision)
        }
    }

    fun anchor(): DownloadAnchor? {
        pending?.let { return it }
        val first = getChildAt(0) ?: return null
        val item = rows.getOrNull(firstVisiblePosition) ?: return null
        return DownloadAnchor(item.id, first.top - listPaddingTop)
    }

    fun bind(items: List<DownloadRow>) = bind(items, loading = items.isEmpty())

    fun bind(items: List<DownloadRow>, loading: Boolean) =
        update(items, emptyList(), loading, null)

    /** Use for manager selection or the current primary operation on each transfer. */
    fun bindChoices(items: List<DownloadChoice>, loading: Boolean = false, onSelect: (Long, Long) -> Unit) =
        update(items.map { it.row }, items, loading, onSelect)

    private fun update(
        items: List<DownloadRow>, commands: List<DownloadChoice>, loading: Boolean,
        onSelect: ((Long, Long) -> Unit)?,
    ) {
        check(!closed)
        if (items == rows && commands == choices && this.loading == loading) {
            select = onSelect
            return
        }
        // A progress update must not let ListView scrap and detach the active touch target.
        val refresh = !isLayoutRequested && loading == this.loading && items.size == rows.size &&
            items.indices.all { i ->
                items[i].id == rows[i].id && items[i].enabled == rows[i].enabled &&
                    commands.getOrNull(i)?.revision == choices.getOrNull(i)?.revision
            }
        if (refresh) {
            val oldRows = rows
            val oldChoices = choices
            rows = items.toList()
            choices = commands.toList()
            select = onSelect
            for (i in 0 until childCount) {
                val position = firstVisiblePosition + i
                val row = getChildAt(i) as? RowView ?: continue
                val item = rows.getOrNull(position) ?: continue
                val choice = choices.getOrNull(position)
                if (item != oldRows[position] || choice != oldChoices.getOrNull(position)) {
                    row.display(position, item, choice)
                }
            }
            return
        }
        require(items.distinctBy { it.id }.size == items.size)
        // Invalidate immediately, even if another snapshot arrives before layout.
        for (i in 0 until childCount) {
            val row = getChildAt(i) as? RowView ?: continue
            val command = row.command ?: continue
            val index = command.position
            if (!command.matches(items.getOrNull(index), commands.getOrNull(index))) row.retire()
        }
        pending = anchor()
        this.loading = loading
        if (!loading && items.isEmpty()) pending = null
        choices = commands.toList()
        select = onSelect
        rows = items.toList()
        entries.notifyDataSetChanged()
    }

    override fun close() {
        if (closed) return
        closed = true
        cancelPendingInputEvents()
        onItemClickListener = null
        adapter = null
        rows = emptyList()
        choices = emptyList()
        select = null
        pending = null
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // ListView reconciles stable IDs during layout and may override an earlier selection.
        super.onLayout(changed, l, t, r, b)
        val target = pending
        if (target != null && rows.isNotEmpty() && b > t && r > l) {
            val index = rows.indexOfFirst { it.id == target.id }
            if (index < 0 && loading) return
            pending = null
            if (index >= 0 && anchor() != target) {
                setSelectionFromTop(index, target.offsetPx)
                layoutChildren()
            }
        }
    }
}
