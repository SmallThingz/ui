package smallthingz.ui.components

import android.content.Intent
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.common.NativeChoicePopup
import smallthingz.ui.common.DropdownGroup
import smallthingz.ui.common.DropdownSelectionPolicy
import smallthingz.ui.common.DropdownDismissPolicy
import android.view.ViewGroup
import smallthingz.ui.text.view.ParagraphView

/** Actual system sub-panel and injected pointer, not View.performClick or a simulated wheel. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class NativeChoicePopupIntegrationTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private fun onMain(block: () -> Unit) {
        var result: Result<Unit>? = null
        instrument.runOnMainSync { result = runCatching(block) }
        checkNotNull(result).getOrThrow()
    }
    private fun await(label: String, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            onMain { ready = condition() }
            if (ready) return
            SystemClock.sleep(15)
        }
        error("Timed out: $label")
    }
    private fun menu(): NativePopupMenu<*>? = WindowInspector.getGlobalWindowViews()
        .filterIsInstance<NativePopupMenu<*>>().singleOrNull { it.isAttachedToWindow }
    private fun panel(menu: NativePopupMenu<*>) = menu.getChildAt(0) as NativeAnchoredMenuPanel
    private fun rows(menu: NativePopupMenu<*>) = (panel(menu).getChildAt(0) as NativeMenuContent<*>).column.rows
    private fun xy(view: View) = IntArray(2).also(view::getLocationOnScreen)
    private fun tap(view: View) {
        var x = 0f; var y = 0f
        onMain { val a = xy(view); x = a[0] + view.width / 2f; y = a[1] + view.height / 2f }
        val t = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try { instrument.sendPointerSync(e) } finally { e.recycle() }
        }
    }

    @Test fun typedSettingsAndBackupUseAnchoredRowsAndRetireExactlyOnce() {
        val activity = instrument.startActivitySync(Intent(instrument.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var host: FrameLayout
        lateinit var top: View
        lateinit var bottom: View
        lateinit var owner: NativeChoicePopup
        var ownerCreated = false
        val accepted = mutableListOf<Int>()
        var terminals = 0
        var permit = true
        try {
            onMain {
                val theme = ControlTheme.resolve(activity)
                val d = activity.resources.displayMetrics.density
                fun dp(n: Int) = (n * d).toInt()
                host = FrameLayout(activity)
                top = NativeSettingsRow(activity, theme.palette.settingsControls).apply { bind("Message preview", value = "2 lines") }
                bottom = NativeSettingsRow(activity, theme.palette.settingsControls).apply { bind("Backup") }
                host.addView(top, FrameLayout.LayoutParams(-1, dp(52), Gravity.TOP).apply { topMargin = dp(64) })
                host.addView(bottom, FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM).apply { bottomMargin = dp(64) })
                activity.setContentView(host)
                owner = NativeChoicePopup(theme) { permit && host.isAttachedToWindow }
                ownerCreated = true
            }
            await("real focused settings rows") { top.isLaidOut && bottom.isLaidOut && top.hasWindowFocus() }
            fun open(anchor: View, names: List<String>, selected: Int, expectedBelow: Boolean) {
                onMain { check(owner.show(anchor, NativeMenuChoices(selected, names.indices.toList()) { names[it] },
                    onTerminal = { terminals++ }, onSelected = { accepted += it })) }
                await("settled real menu") { menu()?.let { it.hasWindowFocus() && panel(it).scaleX == 1f && panel(it).alpha == 1f } == true }
                onMain {
                    val m = checkNotNull(menu()); val r = rows(m)
                    check(r.map { (it.getChildAt(0) as ParagraphView).getText().toString() } == names)
                    check(r.map { checkNotNull(it.createAccessibilityNodeInfo()).isSelected } == names.indices.map { it == selected })
                    val a = xy(anchor); val popup = xy(panel(m))
                    if (expectedBelow) check(popup[1] >= a[1] + anchor.height)
                    else check(popup[1] + panel(m).height <= a[1])
                    check(host.getChildAt(if (expectedBelow) 0 else 1) === anchor)
                }
            }
            open(top, listOf("2 lines", "3 lines"), 0, true)
            lateinit var option: View
            onMain { option = rows(checkNotNull(menu()))[1].getChildAt(0) }
            tap(option)
            await("typed selection retired") { terminals == 1 && !owner.isShowing && top.hasWindowFocus() }
            onMain { check(accepted == listOf(1)) }
            val backup = listOf("Back up encrypted JSON", "Back up JSON (includes passwords)", "Restore", "Review MySync connection")
            for (index in 0..1) {
                open(bottom, backup, -1, false)
                onMain { option = rows(checkNotNull(menu()))[index].getChildAt(0) }
                tap(option)
                await("Backup command $index accepted once with owner focus") {
                    terminals == index + 2 && !owner.isShowing && bottom.hasWindowFocus() &&
                        accepted == (if (index == 0) listOf(1, 0) else listOf(1, 0, 1))
                }
            }
            open(bottom, backup, -1, false)
            instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("Back cancels without command") { terminals == 4 && !owner.isShowing && bottom.hasWindowFocus() }
            onMain { check(accepted == listOf(1, 0, 1)) }
            open(bottom, backup, -1, false)
            onMain { permit = false; host.removeView(bottom) }
            await("detached owner retired") { terminals == 5 && !owner.isShowing }
            onMain { check(accepted == listOf(1, 0, 1)) }
        } finally { onMain { if (ownerCreated) owner.close(); activity.finish() } }
    }
    @Test fun narrowAdaptiveThemeCommitsOnlyAfterActualHostFocus() {
        val activity = instrument.startActivitySync(Intent(instrument.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var host: FrameLayout
        lateinit var group: DropdownGroup
        lateinit var row: NativeAdaptiveThemeSelector
        var created = false
        var selected = NativeThemeMode.SYSTEM
        var requests = 0
        fun all(view: View): Sequence<View> = sequence {
            yield(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(all(view.getChildAt(i)))
        }
        try {
            onMain {
                host = FrameLayout(activity); activity.setContentView(host)
                val appearance = smallthingz.ui.components.NativeUiAppearance.Default
                val palette = { appearance.resolveColorScheme(activity, selected.isDark(activity.resources.configuration)) }
                group = DropdownGroup(ControlTheme.resolve(activity, selected, appearance),
                    { host }, { host.isAttachedToWindow }, DropdownSelectionPolicy.EXPLICIT, DropdownDismissPolicy.CANCEL)
                    .also { it.useAnchoredChoiceMenu() }
                row = NativeAdaptiveThemeSelector(activity, group, palette, { selected }, appearance = appearance) {
                    check(row.hasWindowFocus()) { "Accepted theme dispatched before actual owner focus" }
                    requests++; selected = it; true
                }
                created = true
                host.addView(row, FrameLayout.LayoutParams(-1,-2))
            }
            await("actual wide native theme") { row.hasWindowFocus() && all(row).any { it is NativeThemeSelector } }
            onMain {
                val capsule = all(row).filterIsInstance<NativeSegmentedControl>().single()
                val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                capsule.measure(free, free)
                row.layoutParams = FrameLayout.LayoutParams((capsule.measuredWidth / 2).coerceAtLeast(1), -2)
                row.requestLayout()
            }
            await("actual narrow native theme trigger") { all(row).filterIsInstance<NativeDropdown<*>>().count { it.isShown } == 1 }
            lateinit var trigger: View
            onMain { trigger = all(row).filterIsInstance<NativeDropdown<*>>().single { it.isShown } }
            tap(trigger)
            await("actual narrow anchored popup") { menu()?.hasWindowFocus() == true && requests == 0 }
            lateinit var dark: View
            onMain { dark = rows(checkNotNull(menu()))[NativeThemeMode.entries.indexOf(NativeThemeMode.DARK)].getChildAt(0) }
            tap(dark)
            await("actual committed mode and exact return focus") {
                row.hasWindowFocus() && requests == 1 && selected == NativeThemeMode.DARK && !group.isExpanded
            }
            onMain { check(requests == 1 && selected == NativeThemeMode.DARK) }
        } finally {
            onMain { if (created) { row.close();group.close() };activity.finish() }
        }
    }

    @Test fun acceptedActionMayOpenSuccessorWithoutOldTerminalRetirement() {
        val activity = instrument.startActivitySync(Intent(instrument.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var host: FrameLayout
        lateinit var first: View
        lateinit var second: View
        lateinit var owner: NativeChoicePopup
        var created = false
        val accepted = mutableListOf<Int>()
        val retired = mutableListOf<Int>()
        try {
            onMain {
                val theme = ControlTheme.resolve(activity)
                host = FrameLayout(activity)
                first = NativeSettingsRow(activity, theme.palette.settingsControls).apply { bind("First") }
                second = NativeSettingsRow(activity, theme.palette.settingsControls).apply { bind("Second") }
                host.addView(first, FrameLayout.LayoutParams(-1, 60, Gravity.TOP))
                host.addView(second, FrameLayout.LayoutParams(-1, 60, Gravity.BOTTOM))
                activity.setContentView(host)
                owner = NativeChoicePopup(theme) { host.isAttachedToWindow }
                created = true
            }
            await("real host focus") { first.hasWindowFocus() && first.isLaidOut && second.isLaidOut }
            onMain {
                check(owner.show(first, NativeMenuChoices(-1, listOf(1)) { "First action" }, { retired += 1 }) {
                    check(first.hasWindowFocus()); accepted += it
                    check(owner.show(second, NativeMenuChoices(-1, listOf(2)) { "Second action" }, { retired += 2 }) {
                        check(second.hasWindowFocus()); accepted += it
                    })
                })
            }
            await("first exact popup") { menu()?.hasWindowFocus() == true }
            lateinit var choice: View
            onMain { choice = rows(checkNotNull(menu())).single().getChildAt(0) }
            tap(choice)
            await("successor still owns actual popup") {
                accepted == listOf(1) && retired == listOf(1) && menu()?.hasWindowFocus() == true &&
                    (rows(checkNotNull(menu())).single().getChildAt(0) as ParagraphView).getText().toString() == "Second action"
            }
            onMain { choice = rows(checkNotNull(menu())).single().getChildAt(0) }
            tap(choice)
            await("both exact actions retired once") { accepted == listOf(1,2) && retired == listOf(1,2) && !owner.isShowing }
        } finally { onMain { if (created) owner.close(); activity.finish() } }
    }

}
