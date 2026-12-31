package app.smallthingz.bettermail

import smallthingz.ui.dsl.SettingsSection
import android.text.format.Formatter
import android.view.Gravity
import android.util.TypedValue
import smallthingz.ui.components.NativeText
import smallthingz.ui.components.NativeTextStyle
import android.widget.LinearLayout
import android.widget.FrameLayout
import smallthingz.ui.components.NativeForeground
import smallthingz.ui.components.nativeActionSpinner
import android.widget.ScrollView
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.email.bindStorageItem
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import smallthingz.ui.email.EmailStorageChart
import smallthingz.ui.email.ManagedMailStorage
import smallthingz.ui.email.MailStorageFlight
import smallthingz.ui.email.storageItemRow
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph
import java.util.Date

/** Explicit storage route; each row is a single app-owned receipt, never a raw pathname. */
internal fun MainActivity.storageSettings(
    remove: suspend ManagedMailStorage.(ManagedMailStorage.Snapshot, String) -> ManagedMailStorage.DeleteResult =
        { snapshot, id -> withContext(MailEngine.worker) { delete(snapshot, id) } },
    scan: suspend ManagedMailStorage.() -> ManagedMailStorage.Snapshot = { scanReadOnly() },
) {
    val storage = ManagedMailStorage(filesDir, cacheDir)
    val body = column()
    val recipe = controls.uiAppearance.groupSurfaces.settingsGroup
    val colors = palette
    val categories = ManagedMailStorage.Category.entries - ManagedMailStorage.Category.OTHER
    val spacing = controls.uiAppearance.settingsSelectors.retentionSection
    var current: ManagedMailStorage.Snapshot? = null
    var category: ManagedMailStorage.Category? = null
    val host = FrameLayout(this)
    val inset = dp(spacing.sideInsetDp)
    val overview = ScrollView(this).apply {
        setPadding(inset, dp(spacing.stackedGapDp), inset, dp(24))
        clipToPadding = false
        addView(body, -1, -2)
    }
    val inventory = ListView(this).apply {
        setBackgroundColor(colors.background)
        setPadding(inset, dp(spacing.stackedGapDp), inset, dp(24))
        clipToPadding = false
        divider = null
        dividerHeight = dp(2)
    }
    val flight = MailStorageFlight()
    var job: Job? = null
    var confirmation: MailSheet? = null
    fun size(bytes: Long) = Formatter.formatFileSize(this, bytes)
    fun group() = SettingsSection(body.context, colors, recipe).also {
        body.addView(it.view, LinearLayout.LayoutParams(-1, -2).apply {
            if (body.childCount > 0) topMargin = dp(spacing.stackedGapDp)
        })
    }
    lateinit var render: () -> Unit
    fun navigate(next: ManagedMailStorage.Category?) {
        if (!flight.admitsNavigation(current != null)) return
        motion.reset()
        category = next
        render()
        motion.enter(host.getChildAt(0), next == null)
    }
    fun refresh() {
        val token = flight.begin() ?: return
        render()
        job = lifecycleScope.launch {
            val measured = scan(storage)
            // A restored route may receive its result before initial window attachment.
            // Only the route cleanup retires ownership; attachment is an admission gate.
            if (!flight.finish(token)) return@launch
            current = measured
            render()
        }
    }
    fun confirm(item: ManagedMailStorage.Item, snapshot: ManagedMailStorage.Snapshot) {
        if (flight.closed || flight.working || !host.isAttachedToWindow || current !== snapshot || !item.removable) return
        confirmation?.dismiss()
        confirmation = MailSheet(this).setTitle("Remove cached copy?")
            .setMessage("${item.label} · ${size(item.bytes)}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                if (host.isAttachedToWindow && current === snapshot) {
                    val token = flight.begin() ?: return@setPositiveButton
                    render()
                    job = lifecycleScope.launch {
                        // Only removal must exclude the serialized mail cache writers.
                        val result = remove(storage, snapshot, item.id)
                        val measured = scan(storage)
                        if (!flight.finish(token)) return@launch
                        current = measured
                        render()
                        notice(when (result) {
                            ManagedMailStorage.DeleteResult.DELETED -> "Cached item removed"
                            ManagedMailStorage.DeleteResult.CHANGED -> "Storage changed. Choose the item again."
                            ManagedMailStorage.DeleteResult.PROTECTED -> "This item is protected and was not removed"
                            ManagedMailStorage.DeleteResult.FAILED -> "Could not remove cached item"
                        })
                    }
                }
            }.setOnDismissListener { sheet -> if (confirmation === sheet) confirmation = null }.show()
    }
    lateinit var refreshAction: android.view.MenuItem
    fun showInventory(snapshot: ManagedMailStorage.Snapshot, selected: ManagedMailStorage.Category) {
        val entries = snapshot.entries(selected)
        val first = inventory.firstVisiblePosition.coerceAtLeast(0)
        val top = (inventory.getChildAt(0)?.top ?: inventory.paddingTop) - inventory.paddingTop
        val dateFormat = android.text.format.DateFormat.getDateFormat(this)
        val remove = { item: ManagedMailStorage.Item -> confirm(item, snapshot) }
        inventory.adapter = object : BaseAdapter() {
            override fun getCount() = entries.size
            override fun getItem(position: Int) = entries[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(position: Int) = if (entries[position].removable) 1 else 0
            override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                val item = entries[position]
                val date = dateFormat.format(Date(item.modifiedMillis))
                val bytes = size(item.bytes)
                if (recycled != null) {
                    (recycled.tag as NativeSettingsRow).bindStorageItem(item, date, bytes, flight.working, remove)
                    return recycled
                }
                val section = SettingsSection(parent.context, colors, recipe)
                section.view.tag = section.storageItemRow(item, date, bytes, controls, flight.working, remove)
                return section.view
            }
        }
        inventory.setSelectionFromTop(first.coerceAtMost(entries.lastIndex), top)
    }
    render = {
        val snapshot = current
        val selected = category?.takeIf { (snapshot?.totals?.get(it) ?: 0) > 0 }
        category = selected
        if (selected == null) body.removeAllViews()
        val target = if (selected != null) inventory else overview
        if (target.parent !== host) {
            host.removeAllViews()
            host.addView(target, -1, -1)
        }
        motion.nested = if (selected != null) MailPageMotion.Surface(inventory, overview) else null
        target.accessibilityPaneTitle = selected?.label ?: "Storage"
        refreshAction.isVisible = selected == null
        if (flight.working && selected == null) group().row("Updating storage").setAccessory(nativeActionSpinner(this, colors.primary).apply {
            NativeForeground.bindProgress(this, colors.pageControls)
            contentDescription = "Updating local storage"
        }, FrameLayout.LayoutParams(dp(24), dp(24)))
        if (snapshot != null) {
            if (selected == null && snapshot.partial) group().row("Partial inventory")
            if (selected == null) {
                toolbar.setHeading("Storage")
                inventory.adapter = null
                val visible = categories.filter { snapshot.totals.getValue(it) > 0 }
                val totals = visible.map { snapshot.totals.getValue(it) }
                val total = size(totals.fold(0L) { sum, bytes -> sum + bytes.coerceAtMost(Long.MAX_VALUE - sum) })
                // Leave room for the category rows in shorter windows.
                val diameter = (resources.configuration.screenHeightDp / 4).coerceIn(128, 176)
                val chart = EmailStorageChart(body.context, diameter).apply {
                    bind(totals, colors, visible.map { EmailStorageChart.categoryColor(it.ordinal, colors) })
                }
                val label = NativeText(this, colors.pageControls, NativeTextStyle(22f, weight = 600)).apply {
                    text = if (snapshot.partial) "≥ $total" else total
                    contentDescription = "Storage used, $text"
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(10, 22, 1, TypedValue.COMPLEX_UNIT_DIP)
                }
                body.addView(FrameLayout(this).apply {
                    addView(chart, -1, -1)
                    addView(label, FrameLayout.LayoutParams(dp(diameter * 5 / 8), dp(48), Gravity.CENTER))
                }, -1, dp(diameter + 2 * spacing.stackedGapDp))
                val legend = group()
                for (entry in visible) {
                    val count = snapshot.entries(entry).size
                    val quantity = when (count) {
                        1 -> "1 item"
                        else -> "$count items"
                    }
                    legend.row(entry.label, quantity, size(snapshot.totals.getValue(entry)),
                        icon = EmailStorageChart.legendDot(EmailStorageChart.categoryColor(entry.ordinal, colors), dp(16)),
                        onClick = { navigate(entry) })
                }
            } else {
                val amount = size(snapshot.totals.getValue(selected))
                toolbar.setHeading(selected.label, trailing = if (snapshot.partial) "≥ $amount" else amount)
                showInventory(snapshot, selected)
            }
        }
    }
    showPage("Storage", host, "storage", selfScrolling = true, onBack = {
        if (!flight.closed) {
            if (category != null) navigate(null) else settings()
        }
    }) {
        flight.close()
        confirmation?.dismiss()
        confirmation = null
        job?.cancel()
        job = null
    }
    refreshAction = toolbar.menu.add("Refresh storage").apply {
        setIcon(glyph(Glyph.RestartAlt))
        setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        setOnMenuItemClickListener { refresh(); true }
    }
    refresh()
}
