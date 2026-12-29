package smallthingz.ui.email

import android.widget.FrameLayout
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.components.NativeDecorativeIconView
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.components.NativeSettingsRowStyle
import smallthingz.ui.dsl.SettingsSection
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import kotlin.math.roundToInt

/** A compact inventory receipt. Only the owning screen may admit its confirm/delete action. */
fun SettingsSection.storageItemRow(
    item: ManagedMailStorage.Item,
    date: String,
    size: String,
    theme: ControlTheme,
    working: Boolean,
    onRemove: (ManagedMailStorage.Item) -> Unit,
): NativeSettingsRow {
    // Receipt lists have a short date and a wrapping filename, not a long
    // settings label and an interactive switch. Keep their native inline
    // values compact, while the same row still reflows at narrow/large text.
    val row = append(NativeSettingsRow(view.context, theme.palette.settingsControls,
        NativeSettingsRowStyle(gapDp = 6f, trailingGapDp = 8f, minTextWidthDp = 96f)).apply {
        filterTouchesWhenObscured = true
    })
    val symbol = if (item.removable) MaterialRoundedIcon.Delete else MaterialRoundedIcon.GppMaybe
    val density = theme.textDensity.density
    val ink = row.accessoryContentColor
    val marker = NativeDecorativeIconView(row.context, MaterialRoundedIconDrawable(symbol, density, ink), ink)
    val side = (20f * density).roundToInt()
    row.setAccessory(marker, FrameLayout.LayoutParams(side, side)) { marker.setColorImmediately(it) }
    row.bindStorageItem(item, date, size, working, onRemove)
    return row
}

fun NativeSettingsRow.bindStorageItem(
    item: ManagedMailStorage.Item, date: String, size: String, working: Boolean,
    onRemove: (ManagedMailStorage.Item) -> Unit,
) {
    bind(item.label, date, value = size,
        onClick = if (item.removable) ({ if (!working) onRemove(item) }) else null)
    isEnabled = !item.removable || !working
    contentDescription = if (item.removable) "${item.label}, $date, $size, Remove cached copy" else null
    titleView.contentDescription = if (item.removable) null else "${item.label}, Protected"
}
