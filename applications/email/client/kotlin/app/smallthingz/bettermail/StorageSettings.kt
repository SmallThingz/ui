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
import smallthingz.ui.email.MailStorageDrilldown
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
internal fun MainActivity.storageSettings() {
    val storage = ManagedMailStorage(filesDir, cacheDir)
    val body = column()
    val recipe = controls.uiAppearance.groupSurfaces.settingsGroup
    val colors = palette
    val categoryColors = ManagedMailStorage.Category.entries.map { EmailStorageChart.categoryColor(it.ordinal, colors) }
    val spacing = controls.uiAppearance.settingsSelectors.retentionSection
    var current: ManagedMailStorage.Snapshot? = null
    val drilldown = MailStorageDrilldown<ManagedMailStorage.Category>()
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
    fun navigate(change: () -> Unit) {
        if (!flight.admitsNavigation(current != null)) return
        change()
        render()
        (body.parent as? ScrollView)?.scrollTo(0, 0)
    }
    fun refresh() {
        val token = flight.begin() ?: return
        render()
        job = lifecycleScope.launch {
            val measured = storage.scanReadOnly()
            // A restored route may receive its result before initial window attachment.
            // Only the route cleanup retires ownership; attachment is an admission gate.
            if (!flight.finish(token)) return@launch
            current = measured
            render()
        }
    }
    fun confirm(item: ManagedMailStorage.Item, snapshot: ManagedMailStorage.Snapshot) {
        if (flight.closed || flight.working || !body.isAttachedToWindow || current !== snapshot || !item.removable) return
        confirmation?.dismiss()
        val note = when (item.category) {
            ManagedMailStorage.Category.MESSAGES -> "Only the downloaded offline copy is removed. The original message on your mail server is not deleted. Reconnecting may download it again."
            ManagedMailStorage.Category.IMAGES -> "Only the cached image is removed. It may be loaded again if you allow remote images."
            ManagedMailStorage.Category.ATTACHMENTS -> "Only this temporary local copy is removed. Saved files and original message attachments are unchanged. An external viewer may need to reopen the attachment."
            else -> return
        }
        confirmation = MailSheet(this).setTitle("Remove cached item?")
            .setMessage("${item.label}\n${size(item.bytes)}\n\n$note")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                if (body.isAttachedToWindow && current === snapshot) {
                    val token = flight.begin() ?: return@setPositiveButton
                    render()
                    job = lifecycleScope.launch {
                        // Only removal must exclude the serialized mail cache writers.
                        val result = withContext(MailEngine.worker) { storage.delete(snapshot, item.id) }
                        val measured = storage.scanReadOnly()
                        if (!flight.finish(token)) return@launch
                        current = measured
                        render()
                        notice(when (result) {
                            ManagedMailStorage.DeleteResult.DELETED -> "Cached item removed"
                            ManagedMailStorage.DeleteResult.CHANGED -> "Item changed or was already removed. Storage refreshed; choose it again."
                            ManagedMailStorage.DeleteResult.PROTECTED -> "This item is protected and was not removed"
                            ManagedMailStorage.DeleteResult.FAILED -> "Could not remove cached item"
                        })
                    }
                }
            }.setOnDismissListener { sheet -> if (confirmation === sheet) confirmation = null }.show()
    }
    render = {
        body.removeAllViews()
        val snapshot = current
        if (flight.working) group().row("Storage used").setAccessory(nativeActionSpinner(this, colors.primary).apply {
            NativeForeground.bindProgress(this, colors.pageControls)
            contentDescription = "Updating local storage"
        }, FrameLayout.LayoutParams(dp(24), dp(24)))
        if (snapshot != null) {
            val selected = drilldown.category
            if (snapshot.partial) group().row("Partial inventory", "At least ${size(snapshot.bytes)} in managed storage")
            if (selected == null) {
                val total = size(snapshot.bytes)
                val chart = EmailStorageChart(body.context, 176).apply {
                    bind(ManagedMailStorage.Category.entries.map { snapshot.totals.getValue(it) }, colors, categoryColors)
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
                    addView(label, FrameLayout.LayoutParams(dp(112), dp(48), Gravity.CENTER))
                }, -1, dp(200))
                val categories = group()
                for (entry in ManagedMailStorage.Category.entries) {
                    val count = snapshot.entries(entry).size
                    val quantity = when (count) {
                        0 -> if (snapshot.partial) "No items found in partial scan" else "No items"
                        1 -> "1 item"
                        else -> "$count items"
                    }
                    categories.row(entry.label, quantity, size(snapshot.totals.getValue(entry)),
                        icon = EmailStorageChart.legendDot(categoryColors[entry.ordinal]),
                        onClick = { navigate { drilldown.open(entry) } })
                }
            } else {
                val entries = snapshot.entries(selected)
                val page = drilldown.window(entries)
                val items = group()
                items.row(selected.label, if (entries.isEmpty()) {
                    if (snapshot.partial) "No items found in partial scan" else "No items"
                } else "Showing ${page.start + 1}–${page.end} of ${page.total}", size(snapshot.totals.getValue(selected)))
                items.row("All categories", onClick = { navigate { drilldown.back() } })
                val dateFormat = android.text.format.DateFormat.getDateFormat(this)
                page.rows.forEach { item ->
                    val date = dateFormat.format(Date(item.modifiedMillis))
                    items.storageItemRow(item, date, size(item.bytes), controls, flight.working) { chosen ->
                        confirm(chosen, snapshot)
                    }
                }
                if (page.hasPrevious) items.row("Previous items", onClick = { navigate { drilldown.move(-1) } })
                if (page.hasNext) items.row("Next items", onClick = { navigate { drilldown.move(1) } })
            }
        }
        group().row("Refresh storage", icon = glyph(Glyph.RestartAlt), enabled = !flight.working,
            onClick = { refresh() })
    }
    showPage("Storage", body, "storage", onBack = {
        if (!flight.closed) {
            if (drilldown.category != null) navigate { drilldown.back() } else settings()
        }
    }) {
        flight.close()
        confirmation?.dismiss()
        confirmation = null
        job?.cancel()
        job = null
    }
    refresh()
}
