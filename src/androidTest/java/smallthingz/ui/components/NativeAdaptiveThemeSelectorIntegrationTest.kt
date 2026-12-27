package smallthingz.ui.components

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.common.DropdownDismissPolicy
import smallthingz.ui.common.DropdownContent
import smallthingz.ui.common.DropdownField
import smallthingz.ui.common.DropdownGroup
import smallthingz.ui.common.DropdownSelectionPolicy
import smallthingz.ui.components.dropdown.DropdownInteractionHostActivity

/** Attached synthetic window; no real app preferences or accounts are involved. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class NativeAdaptiveThemeSelectorIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    @Test fun adaptiveOwnersRetainModeAndRetireExpandedDropdown() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            DropdownInteractionHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var group: DropdownGroup
        lateinit var row: NativeAdaptiveThemeSelector
        lateinit var host: FrameLayout
        lateinit var original: NativeThemeSelector
        var rowCreated = false
        var groupCreated = false
        var otherField: DropdownField<Int>? = null
        var selected = NativeThemeMode.SYSTEM
        var requests = 0
        var admitted = true
        var wide = 0
        var narrow = 0
        fun resize(width: Int) {
            row.layoutParams = FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            row.requestLayout()
        }
        fun await(description: String, predicate: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 5000
            var good = false
            do {
                instrumentation.waitForIdleSync()
                main { good = predicate() }
                if (!good) SystemClock.sleep(20)
            } while (!good && SystemClock.uptimeMillis() < deadline)
            assertTrue(description, good)
        }
        try {
            main {
                host = FrameLayout(activity)
                activity.setContentView(host)
                val appearance = NativeUiAppearance.Default
                val palette = { appearance.resolveColorScheme(activity, selected.isDark(activity.resources.configuration)) }
                group = DropdownGroup(ControlTheme.resolve(activity, selected, appearance),
                    { host }, { host.isAttachedToWindow }, DropdownSelectionPolicy.EXPLICIT, DropdownDismissPolicy.CANCEL)
                groupCreated = true
                row = NativeAdaptiveThemeSelector(activity, group, palette, { selected },
                    appearance = appearance, inputAllowed = { admitted }) {
                    requests++
                    selected = it
                    true
                }
                rowCreated = true
                row.isEnabled = false // Must propagate when native children are created on attachment.
                host.addView(row, FrameLayout.LayoutParams(-1, -2))
            }
            await("Theme row did not attach to a focused window") {
                row.isAttachedToWindow && row.hasWindowFocus() &&
                    descendants(row).any { it is NativeThemeSelector }
            }
            main {
                original = descendants(row).filterIsInstance<NativeThemeSelector>().single()
                val capsule = descendants(original).filterIsInstance<NativeSegmentedControl>().single()
                val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                capsule.measure(free, free)
                assertTrue(capsule.measuredWidth > 1)
                wide = capsule.measuredWidth + 64
                narrow = (capsule.measuredWidth / 2).coerceAtLeast(1)
                resize(wide)
            }
            await("Wide segmented selector not visible") { original.isShown }
            main {
                val choices = descendants(original).filterIsInstance<NativeSegmentedChoice>().single()
                assertEquals(NativeThemeMode.SYSTEM.name, choices.selectedId)
                val chips = NativeThemeMode.entries.map { requireNotNull(choices.choiceView(it.name)) }
                assertTrue(chips.none { it.isEnabled })
                assertFalse(original.isEnabled)
                assertFalse(choices.onSelectionRequest!!.invoke(NativeThemeMode.DARK.name))
                assertEquals(0, requests)
                row.refresh()
                assertTrue(chips.none { it.isEnabled })
                row.isEnabled = true
                assertTrue(original.isEnabled && chips.all { it.isEnabled })
                // Deliver a real DOWN through the attached row, then disable
                // and re-enable before the matching UP. No delayed callback,
                // pressed state or new owner selection may survive the fence.
                val chip = requireNotNull(choices.choiceView(NativeThemeMode.LIGHT.name))
                val bounds = Rect(0, 0, chip.width, chip.height)
                row.offsetDescendantRectToMyCoords(chip, bounds)
                assertTrue(bounds.width() > 0 && bounds.height() > 0)
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try { assertTrue(row.dispatchTouchEvent(down)) } finally { down.recycle() }
                row.isEnabled = false
                assertFalse(chip.isPressed)
                assertTrue(chips.none { it.isEnabled })
                row.isEnabled = true
                val up = MotionEvent.obtain(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try { row.dispatchTouchEvent(up) } finally { up.recycle() }
                assertEquals(0, requests)
                assertEquals(NativeThemeMode.SYSTEM.name, choices.selectedId)
                assertTrue(choices.onSelectionRequest!!.invoke(NativeThemeMode.DARK.name))
                assertEquals(NativeThemeMode.DARK.name, choices.selectedId)
                assertEquals(1, requests)
                admitted = false
                assertFalse(choices.onSelectionRequest!!.invoke(NativeThemeMode.LIGHT.name))
                assertEquals(1, requests)
                admitted = true
                resize(narrow)
            }
            await("Narrow dropdown not visible") {
                !original.isShown && descendants(row).any { it is NativeDropdown<*> && it.isShown }
            }
            main {
                val trigger = descendants(row).filterIsInstance<NativeDropdown<*>>().single { it.isShown }
                admitted = false
                assertFalse(trigger.performClick())
                assertFalse(group.isExpanded)
                admitted = true
                assertTrue(trigger.performClick())
                assertTrue(group.isExpanded)
                row.isEnabled = false
                assertFalse(group.isExpanded)
                assertFalse(trigger.isEnabled || trigger.isFocusable || trigger.hasFocus())
                row.refresh()
                assertFalse(trigger.isEnabled || trigger.isFocusable)
                row.isEnabled = true
                assertTrue(trigger.isEnabled && trigger.isFocusable)

                // Disabling this row must not dismiss a different owner in
                // the same host group (nor its admitted input session).
                val sibling = group.field(activity, DropdownContent("Other", 1, listOf(1, 2)) { it.toString() }) {}
                otherField = sibling
                host.addView(sibling.view, FrameLayout.LayoutParams(wide, -2).apply { topMargin = 400 })
            }
            await("Sibling dropdown trigger did not lay out") {
                otherField?.view?.let { it.isAttachedToWindow && it.width > 0 && it.height > 0 } == true
            }
            main {
                val sibling = requireNotNull(otherField)
                assertTrue(sibling.view.performClick())
                assertTrue(group.isExpanded)
                row.isEnabled = false
                assertTrue(group.isExpanded)
                row.isEnabled = true
                assertTrue(group.isExpanded)
                sibling.close()
                host.removeView(sibling.view)
                otherField = null

                val trigger = descendants(row).filterIsInstance<NativeDropdown<*>>().single { it.isShown }
                assertTrue(trigger.performClick())
                assertTrue(group.isExpanded)
                resize(wide) // Must defer retirement until current measurement has ended.
            }
            await("Resize failed to retire open dropdown") {
                original.isShown && !group.isExpanded && descendants(row).none { it is NativeDropdown<*> }
            }
            main {
                assertSame(original, descendants(row).filterIsInstance<NativeThemeSelector>().single())
                val choices = descendants(original).filterIsInstance<NativeSegmentedChoice>().single()
                assertEquals(NativeThemeMode.DARK.name, choices.selectedId)
                selected = NativeThemeMode.LIGHT // External owner rebind, not a selection event.
                assertFalse(choices.onSelectionRequest!!.invoke(NativeThemeMode.SYSTEM.name))
                row.refresh()
                assertEquals(NativeThemeMode.LIGHT.name, choices.selectedId)
                assertEquals(1, requests)
                host.removeView(row)
                host.addView(row, FrameLayout.LayoutParams(wide, -2))
            }
            await("Reattached row did not restore committed mode") {
                descendants(row).filterIsInstance<NativeSegmentedChoice>().singleOrNull()
                    ?.selectedId == NativeThemeMode.LIGHT.name
            }
            main {
                assertEquals(1, requests)
                row.close()
                host.removeView(row)
                host.addView(row, FrameLayout.LayoutParams(wide, -2))
                assertEquals(0, row.childCount)
            }
        } finally {
            main {
                otherField?.close()
                if (rowCreated) row.close()
                if (groupCreated) group.close()
                activity.finish()
            }
        }
    }
}
