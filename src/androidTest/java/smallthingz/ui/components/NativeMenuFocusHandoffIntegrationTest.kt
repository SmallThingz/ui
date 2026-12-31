package smallthingz.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.app.Dialog
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import smallthingz.ui.animation.core.SpringSpec
import smallthingz.ui.scroll.NativeVerticalScrollState
import smallthingz.ui.runtime.MonotonicFrameClock
import smallthingz.ui.input.phase.PhasePointerRoot
import smallthingz.ui.input.phase.NativePointerPhaseTree
import smallthingz.ui.input.phase.NativePhasePointerNode
import smallthingz.ui.input.phase.NativeDragPointerEvent
import smallthingz.ui.input.phase.NativePointerPass
import smallthingz.ui.text.NativeTypography
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

/** Actual sub-panel focus handoff, with a deliberately slow but finite visual exit. */
@RunWith(AndroidJUnit4::class)
class NativeMenuFocusHandoffIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun actionReturnsHostFocusBeforePaintDetachesAndReopenRejectsOldBackUp() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var popup: NativePopupMenu<Int>? = null
        var runtime: NativeModalWindowRuntime? = null
        lateinit var editor: EditText
        lateinit var anchor: View
        var rowCallbacks = 0
        var accepts = 0
        var dismisses = 0
        var collapseOnDismiss = false
        var terminals = 0
        val accepted = CountDownLatch(1)
        val retiredFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        var failure: Throwable? = null
        try {
            instrumentation.runOnMainSync {
                editor = EditText(activity).apply { setText("Rename recording") }
                anchor = View(activity)
                activity.setContentView(FrameLayout(activity).apply {
                    addView(editor, FrameLayout.LayoutParams(320, 72))
                    addView(anchor, FrameLayout.LayoutParams(180, 72).apply { topMargin = 100 })
                })
            }
            awaitState(anchor) { anchor.isLaidOut && anchor.hasWindowFocus() }
            instrumentation.runOnMainSync {
                val clock = NativeModalWindowRuntime(activity).also { runtime = it; it.setStarted(true) }
                val palette = NativeColorScheme.fallback(false)
                val icons = object : NativeMenuIcons<Int> {
                    override val check = 0
                    override fun create(context: Context, icon: Int, color: Int) = View(context)
                    override fun bind(view: View, icon: Int, color: Int) = Unit
                }
                val slow = NativeAnchoredMenuRecipe(motion = NativeAnchoredMenuMotionStyle(
                    scaleSpring = SpringSpec(dampingRatio = 1f, stiffness = 16f),
                    alphaSpring = SpringSpec(dampingRatio = 1f, stiffness = 16f)))
                val menu = NativePopupMenu(anchor, Density(1f), NativeTypography.Default, createFontFamilyResolver(activity),
                    palette, NativeVerticalScrollState(), clock.frames, clock.scope, icons, slow,
                    onDismissRequest = {
                        dismisses++
                        if (collapseOnDismiss) popup?.expanded(false)
                    }, onTerminal = { terminals++; popup?.close() })
                popup = menu
                menu.bindActions(listOf(NativeMenuAction("Rename", 0) {
                    rowCallbacks++
                    if (menu.acceptAction()) {
                        // Input authority is retired before the editor's own readiness handling.
                        assertEquals(retiredFlags, (menu.layoutParams as WindowManager.LayoutParams).flags and retiredFlags)
                        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, menu.importantForAccessibility)
                        assertFalse(menu.acceptAction())
                        accepts++
                        editor.requestFocus()
                        accepted.countDown()
                    }
                }))
                menu.show()
            }
            val menu = requireNotNull(popup)
            fun panel() = menu.getChildAt(0) as NativeAnchoredMenuPanel
            awaitState(menu) { menu.hasWindowFocus() && panel().scaleX == 1f && panel().alpha == 1f }
            val oldBack = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)
            instrumentation.runOnMainSync {
                assertEquals(0, (menu.layoutParams as WindowManager.LayoutParams).flags and retiredFlags)
                assertTrue(menu.isFocusableInTouchMode)
                assertFalse("Popup focus owner must not tint its content", menu.defaultFocusHighlightEnabled)
                assertEquals(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS, menu.descendantFocusability)
                assertTrue(menu.dispatchKeyEvent(oldBack))
                assertFalse(editor.hasWindowFocus())
            }
            tapFirstLabel(menu)
            assertTrue("Accepted callback did not run", accepted.await(2, TimeUnit.SECONDS))
            // If focus only returns after exit/removeViewImmediate, this condition never succeeds.
            awaitState(editor) { editor.hasWindowFocus() && menu.isAttachedToWindow && panel().alpha > 0f }
            instrumentation.runOnMainSync {
                assertEquals(1, accepts)
                assertEquals(0, terminals)
                assertTrue(menu.isAttachedToWindow)
                assertTrue(panel().alpha > 0f)
                assertTrue(editor.hasFocus())
                assertTrue(editor.hasWindowFocus())
                menu.expanded(true)
                assertEquals(0, (menu.layoutParams as WindowManager.LayoutParams).flags and retiredFlags)
                menu.dispatchKeyEvent(KeyEvent.changeAction(oldBack, KeyEvent.ACTION_UP))
                assertEquals(0, dismisses)
                val freshBack = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)
                assertTrue(menu.dispatchKeyEvent(freshBack))
                assertTrue(menu.dispatchKeyEvent(KeyEvent.changeAction(freshBack, KeyEvent.ACTION_UP)))
                assertEquals(1, dismisses)
                val oldEscape = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE)
                assertTrue(menu.dispatchKeyEvent(oldEscape))
                assertTrue(menu.acceptAction())
                menu.expanded(true)
                menu.dispatchKeyEvent(KeyEvent.changeAction(oldEscape, KeyEvent.ACTION_UP))
                assertEquals(1, dismisses)
                val freshEscape = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE)
                assertTrue(menu.dispatchKeyEvent(freshEscape))
                assertTrue(menu.dispatchKeyEvent(KeyEvent.changeAction(freshEscape, KeyEvent.ACTION_UP)))
                assertEquals(2, dismisses)
            }
            awaitState(menu) { menu.hasWindowFocus() && panel().scaleX == 1f && panel().alpha == 1f }
            instrumentation.runOnMainSync {
                assertEquals(0, terminals) // Old exit work did not close the explicitly reopened window.
                assertNotEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, menu.importantForAccessibility)
                val content = panel().getChildAt(0) as NativeMenuContent<*>
                val row = content.column.rows.single()
                val origin = IntArray(2).also(menu::getLocationOnScreen)
                val label = row.getChildAt(0)
                val point = IntArray(2).also(label::getLocationOnScreen)
                val x = point[0] - origin[0] + label.width / 2f
                val y = point[1] - origin[1] + label.height / 2f
                fun touch(down: Long, action: Int) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply {
                        source = InputDevice.SOURCE_TOUCHSCREEN
                    }
                    try {
                        val handled = menu.dispatchTouchEvent(event)
                        if (action == MotionEvent.ACTION_DOWN) assertTrue("Menu row must receive DOWN", handled)
                    } finally { event.recycle() }
                }
                fun dismissWithBack() {
                    val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)
                    assertTrue(menu.dispatchKeyEvent(down))
                    assertTrue(menu.dispatchKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP)))
                }

                collapseOnDismiss = true
                assertEquals(1, rowCallbacks)
                val heldUntilDismiss = SystemClock.uptimeMillis()
                touch(heldUntilDismiss, MotionEvent.ACTION_DOWN)
                dismissWithBack()
                assertEquals(3, dismisses)
                assertEquals(0, (menu.layoutParams as WindowManager.LayoutParams).flags and retiredFlags)
                assertTrue(menu.isAttachedToWindow && panel().alpha > 0f)
                touch(heldUntilDismiss, MotionEvent.ACTION_UP)
                assertEquals("A release cannot select a dismissed row", 1, rowCallbacks)
                row.performClick()
                assertEquals("Direct row activation cannot bypass dismissal", 1, rowCallbacks)
                assertFalse(menu.acceptAction())

                // Reopen before UP: an admission check alone would let this old press select.
                menu.expanded(true)
                val heldThroughReopen = SystemClock.uptimeMillis()
                touch(heldThroughReopen, MotionEvent.ACTION_DOWN)
                dismissWithBack()
                assertEquals(4, dismisses)
                menu.expanded(true)
                touch(heldThroughReopen, MotionEvent.ACTION_UP)
                assertEquals("The previous press must be canceled", 1, rowCallbacks)

                val fresh = SystemClock.uptimeMillis()
                touch(fresh, MotionEvent.ACTION_DOWN)
                touch(fresh, MotionEvent.ACTION_UP)
                assertEquals(2, rowCallbacks)
                assertEquals(2, accepts)
            }
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            var cleanup: Throwable? = null
            instrumentation.runOnMainSync {
                for (close in listOf<() -> Unit>({ popup?.close() }, { runtime?.close() }, { activity.finish() })) {
                    try { close() } catch (error: Throwable) {
                        val previous = failure ?: cleanup
                        if (previous != null) { if (previous !== error) previous.addSuppressed(error) }
                        else cleanup = error
                    }
                }
            }
            if (failure == null) cleanup?.let { throw it }
        }
    }

    @Test fun settledPopupTracksRealOwnerTraversalWithoutClockAndRetiresExactlyOnce() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var root: FrameLayout
        var runtime: NativeModalWindowRuntime? = null
        var popup: NativePopupMenu<Int>? = null
        var other: Dialog? = null
        val ticks = AtomicInteger()
        var commands = 0
        var terminals = 0
        try {
            instrumentation.runOnMainSync {
                root = FrameLayout(activity)
                activity.setContentView(root)
                runtime = NativeModalWindowRuntime(activity).also { it.setStarted(true) }
            }
            val actual = requireNotNull(runtime)
            val counted = object : MonotonicFrameClock {
                override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
                    actual.frames.withFrameNanos { time -> ticks.incrementAndGet(); onFrame(time) }
            }
            val icons = object : NativeMenuIcons<Int> {
                override val check = 0
                override fun create(context: Context, icon: Int, color: Int) = View(context)
                override fun bind(view: View, icon: Int, color: Int) = Unit
            }
            // Repeated actual windows: toolbar, pointer, foreign focus, reentrant owner loss.
            repeat(4) { generation ->
                lateinit var anchor: View
                val rtl = generation == 1
                val origin = if (rtl) NativeMenuOrigin(35f, 20f) else null
                instrumentation.runOnMainSync {
                    root.removeAllViews(); root.scrollTo(0, 0)
                    anchor = android.widget.Button(activity).apply { text = "More"; layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
                    root.addView(anchor, FrameLayout.LayoutParams(144, 80).apply {
                        gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
                        topMargin = 160
                    })
                }
                awaitActual("fresh owner") { anchor.isLaidOut && anchor.hasWindowFocus() && anchor.isShown }
                lateinit var menu: NativePopupMenu<Int>
                instrumentation.runOnMainSync {
                    menu = NativePopupMenu(anchor, Density(activity), NativeTypography.Default,
                        createFontFamilyResolver(activity), NativeColorScheme.fallback(false), NativeVerticalScrollState(),
                        counted, actual.scope, icons, onDismissRequest = { popup?.expanded(false) },
                        // Intentionally do not close here: owner loss must retire the actual window itself.
                        onTerminal = { terminals++ })
                    popup = menu
                    menu.setOrigin(origin)
                    menu.bindActions(listOf(NativeMenuAction("Owned action", 0) { if (menu.acceptAction()) commands++ }))
                    menu.show()
                }
                fun panel() = menu.getChildAt(0) as NativeAnchoredMenuPanel
                awaitActual("settled native popup") { menu.hasWindowFocus() && !panel().motionRunning && panel().scaleX == 1f && panel().alpha == 1f }
                instrumentation.waitForIdleSync()
                val settled = ticks.get()
                SystemClock.sleep(250)
                assertEquals("A settled popup requests zero idle animation frames", settled, ticks.get())
                fun position(): Pair<Int, Int> = (menu.layoutParams as WindowManager.LayoutParams).let { it.x to it.y }
                fun expected(): Pair<Int, Int> {
                    val location = IntArray(2)
                    if (origin == null) anchor.getLocationInWindow(location) else NativeMenuOriginMapper().also {
                        it.map(anchor, origin); location[0] = it.x; location[1] = it.y
                    }
                    val frame = Rect().also(anchor::getWindowVisibleDisplayFrame)
                    val bounds = NativeMenuBounds(location[0], location[1], location[0] + if (origin == null) anchor.width else 0,
                        location[1] + if (origin == null) anchor.height else 0)
                    val content = panel().getChildAt(0)
                    val place = nativeMenuPosition(bounds, frame.width(), frame.height(), content.measuredWidth, content.measuredHeight,
                        anchor.layoutDirection == View.LAYOUT_DIRECTION_RTL,
                        (48f * activity.resources.displayMetrics.density + .5f).toInt())
                    return place.x to place.y
                }
                var original = 0 to 0
                instrumentation.runOnMainSync { original = position(); assertEquals(expected(), original)
                    anchor.translationX = 24f; anchor.translationY = 40f
                }
                awaitActual("owner transform repositions native popup") { position() == expected() && position() != original }
                var translated = 0 to 0
                instrumentation.runOnMainSync {
                    translated = position()
                    root.scrollTo(8, 12)
                }
                awaitActual("owner scroll repositions exact pointer or toolbar") { position() == expected() && position() != translated }
                // Traverse a real property animation, not a new menu-driven polling timer.
                instrumentation.runOnMainSync { anchor.animate().translationY(64f).setDuration(180).start() }
                awaitActual("property animation reaches correct final popup geometry") {
                    anchor.translationY == 64f && position() == expected()
                }
                var preDirection = 0 to 0
                val priorAnchorPosition = IntArray(2)
                instrumentation.runOnMainSync {
                    preDirection = position()
                    anchor.getLocationInWindow(priorAnchorPosition)
                    anchor.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_RTL
                }
                awaitActual("same-geometry live owner RTL/LTR changes actual placement and layout") {
                    menu.layoutDirection == anchor.layoutDirection && position() == expected() && position() != preDirection
                }
                instrumentation.runOnMainSync {
                    assertArrayEquals(priorAnchorPosition, IntArray(2).also(anchor::getLocationInWindow))
                }
                SystemClock.sleep(200)
                assertEquals("Owner geometry updates do not restart settled menu animation", settled, ticks.get())
                instrumentation.runOnMainSync {
                    when (generation) {
                        0 -> anchor.visibility = View.GONE
                        1 -> root.removeView(anchor)
                        2 -> other = Dialog(activity).apply { setContentView(android.widget.Button(activity).apply { text = "Owned replacement" }); show() }
                        else -> {
                            // Real mounted menu with a held row, plus a deterministic test-only
                            // retained pointer node whose cancellation removes the actual anchor.
                            // No production callback is installed or replaced by this fixture.
                            val row = (panel().getChildAt(0) as NativeMenuContent<*>).column.rows.single()
                            val rowLocation = IntArray(2).also(row::getLocationOnScreen)
                            val menuLocation = IntArray(2).also(menu::getLocationOnScreen)
                            val event = MotionEvent.obtain(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(),
                                MotionEvent.ACTION_DOWN, rowLocation[0] - menuLocation[0] + row.width / 2f,
                                rowLocation[1] - menuLocation[1] + row.height / 2f, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
                            try { assertTrue(menu.dispatchTouchEvent(event)) } finally { event.recycle() }
                            val paths = PhasePointerRoot::class.java.getDeclaredField("paths").apply { isAccessible = true }
                                .get(menu) as NativePointerPhaseTree
                            var reentered = 0
                            paths.add(91L, listOf(object : NativePhasePointerNode {
                                override val attached = true
                                override fun dispatch(event: NativeDragPointerEvent, pass: NativePointerPass) = Unit
                                override fun cancel() { reentered++; root.removeView(anchor) }
                            }))
                            assertFalse("Reentrant actual anchor retirement must reject that acceptance", menu.acceptAction())
                            assertEquals(1, reentered)
                        }
                    }
                }
                awaitActual("old hidden/detached/unfocused popup released its actual window") { !menu.isAttachedToWindow }
                instrumentation.runOnMainSync {
                    assertEquals(generation + 1, terminals)
                    assertFalse(menu.acceptAction())
                    menu.close()
                    assertEquals(generation + 1, terminals)
                    assertEquals(0, commands)
                    popup = null
                    other?.dismiss(); other = null
                }
            }
        } finally { instrumentation.runOnMainSync { other?.dismiss(); popup?.close(); runtime?.close(); activity.finish() } }
    }

    @Test fun terminalCallbackNoopThrowAndReopenRetireOnlyTheirExactWindowGeneration() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var anchor: View
        var runtime: NativeModalWindowRuntime? = null
        var popup: NativePopupMenu<Int>? = null
        val primary = IllegalStateException("Owned synthetic terminal failure")
        try {
            instrumentation.runOnMainSync {
                anchor = android.widget.Button(activity).apply { text = "Owned menu" }
                activity.setContentView(FrameLayout(activity).apply {
                    addView(anchor, FrameLayout.LayoutParams(144, 80).apply { topMargin = 160; leftMargin = 80 })
                })
                runtime = NativeModalWindowRuntime(activity).also { it.setStarted(true) }
            }
            val actual = requireNotNull(runtime)
            val icons = object : NativeMenuIcons<Int> {
                override val check = 0
                override fun create(context: Context, icon: Int, color: Int) = View(context)
                override fun bind(view: View, icon: Int, color: Int) = Unit
            }
            for (mode in 0..2) {
                awaitActual("replacement owner regained actual focus") { anchor.isLaidOut && anchor.hasWindowFocus() }
                lateinit var menu: NativePopupMenu<Int>
                var callbacks = 0
                var reopen = mode == 2
                instrumentation.runOnMainSync {
                    menu = NativePopupMenu(anchor, Density(activity), NativeTypography.Default,
                        createFontFamilyResolver(activity), NativeColorScheme.fallback(false), NativeVerticalScrollState(),
                        actual.frames, actual.scope, icons, onDismissRequest = { menu.expanded(false) },
                        onTerminal = {
                            callbacks++
                            if (mode == 1) throw primary
                            if (reopen) { reopen = false; menu.expanded(true) }
                        })
                    popup = menu
                    menu.bindActions(listOf(NativeMenuAction("Owned action", 0) {}))
                    menu.show()
                }
                fun panel() = menu.getChildAt(0) as NativeAnchoredMenuPanel
                awaitActual("actual sub-panel settled") { menu.hasWindowFocus() && !panel().motionRunning && panel().alpha == 1f }
                fun acceptAtSynchronousTerminal() {
                    // Exercise the genuine already-settled terminal boundary deterministically
                    // without changing device-wide animation settings or injecting a fake owner.
                    panel().retargetMotion(false)
                    panel().advanceMotion(System.nanoTime(), visible = true, durationScale = 0f)
                    assertFalse(panel().motionShouldExist)
                    if (mode == 1) assertSame(primary, runCatching { menu.acceptAction() }.exceptionOrNull())
                    else assertTrue("A deliberate synchronous terminal close still accepts the valid owner", menu.acceptAction())
                }
                instrumentation.runOnMainSync { acceptAtSynchronousTerminal(); assertEquals(1, callbacks) }
                if (mode == 2) {
                    awaitActual("reopened generation retained its actual Window and focus") {
                        menu.isAttachedToWindow && menu.hasWindowFocus() && !panel().motionRunning && panel().alpha == 1f
                    }
                    instrumentation.runOnMainSync { assertEquals(1, callbacks); acceptAtSynchronousTerminal(); assertEquals(2, callbacks) }
                }
                awaitActual("same retired generation removed its actual Window") { !menu.isAttachedToWindow }
                instrumentation.runOnMainSync {
                    assertEquals(if (mode == 2) 2 else 1, callbacks)
                    assertFalse(menu.acceptAction())
                    popup = null
                }
            }
        } finally { instrumentation.runOnMainSync { popup?.close(); runtime?.close(); activity.finish() } }
    }

    private fun awaitActual(label: String, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8000
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = predicate() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        fail(label)
    }

    private fun tapFirstLabel(menu: NativePopupMenu<Int>) {
        val location = IntArray(2)
        var x = 0f; var y = 0f
        instrumentation.runOnMainSync {
            val panel = menu.getChildAt(0) as NativeAnchoredMenuPanel
            val content = panel.getChildAt(0) as NativeMenuContent<*>
            val label = content.column.rows.first().getChildAt(0)
            label.getLocationOnScreen(location)
            x = location[0] + label.width / 2f; y = location[1] + label.height / 2f
        }
        val down = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun awaitState(view: View, ready: () -> Boolean) {
        val latch = CountDownLatch(1)
        val observer = arrayOfNulls<ViewTreeObserver>(1)
        val draw = ViewTreeObserver.OnPreDrawListener { if (ready()) latch.countDown(); true }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { if (ready()) latch.countDown() }
        instrumentation.runOnMainSync {
            observer[0] = view.viewTreeObserver.also {
                it.addOnPreDrawListener(draw); it.addOnWindowFocusChangeListener(focus)
            }
            if (ready()) latch.countDown()
            view.invalidate()
        }
        try { assertTrue("Expected focus/paint state did not occur", latch.await(8, TimeUnit.SECONDS)) }
        finally { instrumentation.runOnMainSync {
            observer[0]?.takeIf { it.isAlive }?.let {
                it.removeOnPreDrawListener(draw); it.removeOnWindowFocusChangeListener(focus)
            }
        } }
    }
}
