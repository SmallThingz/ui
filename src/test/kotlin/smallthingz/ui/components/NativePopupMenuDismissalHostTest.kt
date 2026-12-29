package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.scroll.NativeVerticalScrollState
import smallthingz.ui.text.NativeTypography
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativePopupMenuDismissalHostTest {
    @Test fun predictiveBackCancelsThenCommitsFromThePaintedPose() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        try {
            val host = FrameLayout(activity)
            val anchor = View(activity)
            activity.setContentView(host)
            host.addView(anchor, FrameLayout.LayoutParams(180, 48))
            NativeModalWindowRuntime(activity).use { runtime ->
                var requests = 0
                val icons = object : NativeMenuIcons<Int> {
                    override val check = 0
                    override fun create(context: Context, icon: Int, color: Int) = View(context)
                    override fun bind(view: View, icon: Int, color: Int) = Unit
                }
                lateinit var menu: NativePopupMenu<Int>
                menu = NativePopupMenu(anchor, Density(1f), NativeTypography.Default, createFontFamilyResolver(activity),
                    NativeColorScheme.fallback(false), NativeVerticalScrollState(), runtime.frames, runtime.scope, icons,
                    onDismissRequest = { requests++; menu.expanded(false) }, onTerminal = { menu.close() })
                menu.use {
                    menu.bindActions(listOf(NativeMenuAction("Rename", 0) { error("Back activated a row") }))
                    controller.windowFocusChanged(true)
                    host.addView(menu, FrameLayout.LayoutParams(-2, -2))
                    val panel = menu.getChildAt(0) as NativeAnchoredMenuPanel
                    val back = menu.javaClass.getDeclaredField("back").apply { isAccessible = true }
                        .get(menu) as OnBackAnimationCallback
                    fun event(progress: Float) = BackEvent(0f, 0f, progress, BackEvent.EDGE_LEFT)
                    try {
                        menu.expanded(true)
                        panel.advanceMotion(0L, true, 0f)
                        back.onBackStarted(event(0f))
                        back.onBackProgressed(event(.5f))
                        panel.advanceMotion(100_000_000L, true, 1f)
                        assertEquals(.5f, panel.alpha, .001f)
                        assertEquals(.9f, panel.scaleX, .001f)
                        back.onBackCancelled()
                        assertEquals(0, requests)
                        assertEquals(.5f, panel.alpha, .001f)
                        panel.advanceMotion(200_000_000L, true, 0f)
                        assertEquals(1f, panel.alpha, 0f)
                        assertEquals(1f, panel.scaleX, 0f)

                        back.onBackStarted(event(0f))
                        back.onBackProgressed(event(.75f))
                        back.onBackInvoked()
                        panel.advanceMotion(300_000_000L, true, 1f)
                        assertEquals(.25f, panel.alpha, .001f)
                        assertEquals(1, requests)
                        menu.expanded(true)
                        back.onBackInvoked()
                        assertEquals("Retired callback cannot dismiss a reopened menu", 1, requests)
                    } finally {
                        host.removeView(menu)
                    }
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun outgoingRowRejectsActivationAndReopenedRowAcceptsOnce() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        try {
            val host = FrameLayout(activity)
            val anchor = View(activity)
            activity.setContentView(host)
            host.addView(anchor, FrameLayout.LayoutParams(180, 48))
            NativeModalWindowRuntime(activity).use { runtime ->
                var dismissRequests = 0
                var actions = 0
                val icons = object : NativeMenuIcons<Int> {
                    override val check = 0
                    override fun create(context: Context, icon: Int, color: Int) = View(context)
                    override fun bind(view: View, icon: Int, color: Int) = Unit
                }
                lateinit var menu: NativePopupMenu<Int>
                menu = NativePopupMenu(anchor, Density(1f), NativeTypography.Default, createFontFamilyResolver(activity),
                    NativeColorScheme.fallback(false), NativeVerticalScrollState(), runtime.frames, runtime.scope, icons,
                    onDismissRequest = { dismissRequests++; menu.expanded(false) }, onTerminal = { menu.close() })
                val menuActions = listOf(
                    NativeMenuAction("Rename", 0) { actions++ },
                    NativeMenuAction("Delete", 0, enabled = false) { error("Disabled action delivered") },
                )
                menu.use {
                    menu.bindActions(menuActions)
                    // Attach the real popup as a child for this input test. Android sub-window routing is device coverage.
                    host.addView(menu, FrameLayout.LayoutParams(-2, -2))
                    host.measure(exact(360), exact(640))
                    host.layout(0, 0, 360, 640)
                    val panel = menu.getChildAt(0) as NativeAnchoredMenuPanel
                    val rows = (panel.getChildAt(0) as NativeMenuContent<*>).column.rows
                    val row = rows[0]
                    val disabled = rows[1]
                    try {
                        menu.expanded(true)
                        panel.advanceMotion(1_000_000_000L, visible = true, durationScale = 1f)
                        panel.advanceMotion(6_000_000_000L, visible = true, durationScale = 1f)
                        assertTrue(row.isAttachedToWindow && row.width > 0 && row.height > 0)
                        assertEquals(1f, panel.alpha, 0f)
                        assertTrue(menu.isFocusableInTouchMode)
                        assertFalse("Popup focus parking must not tint the entire panel",
                            menu.defaultFocusHighlightEnabled)
                        assertRowAdmission(row, admitted = true)
                        assertFalse(disabled.performClick())

                        val held = SystemClock.uptimeMillis()
                        assertTrue(dispatch(menu, row, held, MotionEvent.ACTION_DOWN))
                        assertTrue(dispatch(menu, row, held, MotionEvent.ACTION_OUTSIDE))
                        assertEquals(1, dismissRequests)
                        panel.advanceMotion(7_000_000_000L, visible = true, durationScale = 1f)
                        panel.advanceMotion(7_016_000_000L, visible = true, durationScale = 1f)
                        assertTrue(menu.isAttachedToWindow && panel.alpha > 0f && panel.alpha < 1f)
                        dispatch(menu, row, held, MotionEvent.ACTION_UP)
                        assertEquals("The held press must not activate during exit", 0, actions)
                        assertRowAdmission(row, admitted = false)
                        assertFalse(row.performClick())
                        assertFalse(row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                        assertEquals("Direct activation must also reject the outgoing row", 0, actions)

                        menu.bindTheme(NativeColorScheme.fallback(true))
                        menu.bindActions(menuActions)
                        assertSame(row, rows[0])
                        assertRowAdmission(row, admitted = false)
                        assertFalse(row.performClick())
                        assertFalse(row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                        assertEquals(0, actions)

                        menu.expanded(true)
                        panel.advanceMotion(12_016_000_000L, visible = true, durationScale = 1f)
                        assertEquals(1f, panel.alpha, 0f)
                        assertTrue(menu.isFocusableInTouchMode)
                        assertFalse("Popup focus parking must not tint the entire panel",
                            menu.defaultFocusHighlightEnabled)
                        assertRowAdmission(row, admitted = true)
                        assertFalse(disabled.createAccessibilityNodeInfo().isEnabled)
                        assertFalse(disabled.performClick())
                        assertTrue(row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                        assertEquals(1, actions)

                        menu.expanded(false)
                        menu.expanded(true)
                        val fresh = SystemClock.uptimeMillis()
                        assertTrue(dispatch(menu, row, fresh, MotionEvent.ACTION_DOWN))
                        assertTrue(dispatch(menu, row, fresh, MotionEvent.ACTION_UP))
                        assertEquals(2, actions)
                        var replacements = 0
                        menu.bindActions(listOf(NativeMenuAction("Old", 0, ownerKey = "old") { actions++ }))
                        val oldPress = SystemClock.uptimeMillis()
                        assertTrue(dispatch(menu, row, oldPress, MotionEvent.ACTION_DOWN))
                        menu.bindActions(listOf(NativeMenuAction("New", 0, ownerKey = "new") { replacements++ }))
                        assertSame(row, rows[0])
                        dispatch(menu, row, oldPress, MotionEvent.ACTION_UP)
                        assertEquals("Replacement must retire the pressed owner", 0, replacements)
                        assertEquals(2, actions)

                        val freshPress = SystemClock.uptimeMillis()
                        assertTrue(dispatch(menu, row, freshPress, MotionEvent.ACTION_DOWN))
                        menu.bindTheme(NativeColorScheme.fallback(false))
                        menu.bindActions(listOf(NativeMenuAction("New label", 0, ownerKey = "new") { replacements++ }))
                        dispatch(menu, row, freshPress, MotionEvent.ACTION_UP)
                        assertEquals("Theme and stable action updates retain the press", 1, replacements)

                        assertTrue(row.onKeyDown(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
                        menu.bindActions(listOf(NativeMenuAction("Other", 0, ownerKey = "other") { actions++ }))
                        row.onKeyUp(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                        assertEquals("Replacement must retire the pressed key owner", 2, actions)
                        assertTrue(row.onKeyDown(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
                        row.onKeyUp(KeyEvent.KEYCODE_ENTER, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                        assertEquals(3, actions)
                    } finally {
                        host.removeView(menu)
                    }
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun disabledActionUsesCurrentPaletteInkAcrossSemanticRoles() {
        for (dark in listOf(false, true)) {
            val palette = NativeColorScheme.fallback(dark)
            for (role in NativeMenuActionRole.entries) {
                val disabled = NativeMenuAction("Unavailable", 0, role, enabled = false) {}.resolve(palette)
                val enabled = NativeMenuAction("Available", 0, role) {}.resolve(palette)
                assertEquals(srgbColorWithAlpha(palette.onSurface, .38f), disabled.textColor)
                assertEquals(disabled.textColor, disabled.iconColor)
                assertFalse(disabled.textColor == enabled.textColor)
                assertFalse(disabled.iconColor == enabled.iconColor)
            }
        }
    }

    private fun assertRowAdmission(row: NativeMenuRowView<*>, admitted: Boolean) {
        val node = row.createAccessibilityNodeInfo()
        assertEquals(admitted, node.isEnabled)
        assertEquals(admitted, node.isClickable)
        assertEquals(admitted, node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK })
    }

    private fun dispatch(menu: NativePopupMenu<Int>, row: NativeMenuRowView<*>, downTime: Long, action: Int): Boolean {
        val label = row.getChildAt(0)
        val origin = IntArray(2).also(menu::getLocationOnScreen)
        val point = IntArray(2).also(label::getLocationOnScreen)
        val x = point[0] - origin[0] + label.width / 2f
        val y = point[1] - origin[1] + label.height / 2f
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        return try { menu.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
