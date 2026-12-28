package smallthingz.ui.components

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit.MILLISECONDS

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeSharpSegmentedHostTest {
    @Test fun optInOnlyFlattensSegmentedAppearanceAndPreservesOtherRecipes() {
        val original = NativeUiAppearance.Default
        val custom = original.copy(settingsSelectors = original.settingsSelectors.copy(
            segmented = original.settingsSelectors.segmented.copy(surfaceRadiusDp = 19f,
                choiceStyle = original.settingsSelectors.segmented.choiceStyle.copy(radiusDp = 11f,
                    iconGapDp = 9f, minHeightDp = 43f))))
        val sharp = custom.sharpControls()
        val segmented = custom.settingsSelectors.segmented
        assertEquals(19f, segmented.surfaceRadiusDp, 0f)
        assertEquals(11f, segmented.choiceStyle.radiusDp, 0f)
        assertEquals(custom.settingsSelectors.copy(segmented = segmented.copy(surfaceRadiusDp = 0f,
            choiceStyle = segmented.choiceStyle.copy(radiusDp = 0f))), sharp.settingsSelectors)
        assertSame(custom.typography, sharp.typography)
        assertSame(custom.colorScheme, sharp.colorScheme)
        assertSame(custom.backdrops, sharp.backdrops)
        assertSame(custom.toolbars, sharp.toolbars)
        assertEquals(custom.modals, sharp.modals)
        assertSame(custom.captureControls, sharp.captureControls)
        assertEquals(sharp.settingsSelectors, sharp.sharpControls().settingsSelectors)
        assertEquals(NativeSegmentedStyle.Default, original.settingsSelectors.segmented)
        assertTrue(original.settingsSelectors.segmented.choiceStyle.animateSelection)
        assertTrue(original.sharpControls().settingsSelectors.segmented.choiceStyle.animateSelection)
    }

    @Test fun directAndGroupedActualNativeCornersRespectOptIn() = exercise(false)
    @Test fun directAndGroupedKeepNativeInputAndAccessibility() = exercise(true)
    private fun exercise(input: Boolean) = withSettledAnimations {
        val original = NativeUiAppearance.Default
        val sharp = original.sharpControls()
        for (appearance in listOf(original, sharp)) {
            val rounded = appearance === original
            val controller = Robolectric.buildActivity(Activity::class.java).setup()
            try {
                val activity = controller.get()
                val root = FrameLayout(activity)
                activity.setContentView(root)
                controller.visible().windowFocusChanged(true)
                val palette = NativeColorScheme.fallback(false).settingsControls.copy(
                    surface = 0xffb5c5d5.toInt(), selection = 0xff2459a2.toInt(),
                    outline = 0xff4b5158.toInt(), surfacePreset = null)
                val options = listOf(NativeChoice("a", "First"), NativeChoice("b", "Second"),
                    NativeChoice("disabled", "Unavailable", enabled = false))
                val style = appearance.settingsSelectors.segmented
                for (grouped in listOf(false, true)) {
                    val direct = if (!grouped) NativeSegmentedChoice(activity, palette, style.choiceStyle,
                        gapDp = 0f, singleRow = true, activateOnFocusNavigation = false) else null
                    val capsule = if (grouped) appearance.settingsSelectors.createSegmentedControl(activity, palette) else null
                    val host: ViewGroup = direct ?: requireNotNull(capsule)
                    val choices = direct ?: descendants(host).filterIsInstance<NativeSegmentedChoice>().single()
                    val callbacks = mutableListOf<String>()
                    fun bind(id: String) {
                        direct?.bind(options, id)
                        capsule?.bind(options, id, palette)
                    }
                    val select: (String) -> Boolean = { id -> callbacks += id; bind(id); true }
                    if (direct != null) direct.onSelectionRequest = select else capsule!!.onSelectionRequest = select
                    try {
                        bind("a")
                        root.addView(host, FrameLayout.LayoutParams(320, FrameLayout.LayoutParams.WRAP_CONTENT))
                        settle(root)
                        val first = requireNotNull(choices.choiceView("a"))
                        val second = requireNotNull(choices.choiceView("b"))
                        val unavailable = requireNotNull(choices.choiceView("disabled"))
                        assertTrue(first.isAttachedToWindow && first.hasWindowFocus() && first.isChecked)
                        if (!input) {
                        val image = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
                        try {
                            image.eraseColor(Color.MAGENTA)
                            host.draw(Canvas(image))
                            val bounds = Rect(0, 0, first.width, first.height)
                            host.offsetDescendantRectToMyCoords(first, bounds)
                            val px = bounds.left + first.selectedFillHorizontalInset + 2
                            val py = bounds.top + first.selectedFillInset + 2
                            val middle = image.getPixel(bounds.left + first.width / 2, py + 2)
                            assertEquals("selected fill actually painted", palette.selection, middle)
                            val choiceCorner = image.getPixel(px, py)
                            if (rounded) assertNotEquals("default choice keeps rounded corner", palette.selection, choiceCorner)
                            else assertEquals("sharp selected choice corner is filled", palette.selection, choiceCorner)
                            if (grouped) {
                                val surfaceCorner = image.getPixel(2, 2)
                                if (rounded) assertEquals("default grouped rounded surface", Color.MAGENTA, surfaceCorner)
                                else assertEquals("sharp grouped surface corner is filled", palette.surface, surfaceCorner)
                            }
                        } finally { image.recycle() }
                        } else {
                        assertTrue(first.createAccessibilityNodeInfo().let { node ->
                            try { node.isCheckable && node.isChecked && node.className == "android.widget.RadioButton" }
                            finally { node.recycle() }
                        })
                        tap(root, second) { callbacks.size == 1 }
                        assertEquals(listOf("b"), callbacks)
                        assertTrue(second.isChecked && !first.isChecked)
                        tap(root, unavailable) { false }
                        assertEquals(listOf("b"), callbacks)
                        assertTrue(first.requestFocusFromTouch())
                        assertTrue(first.requestFocus())
                        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                            root.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_DPAD_RIGHT))
                        }
                        assertTrue("arrow focuses retained second choice", second.hasFocus())
                        assertEquals(listOf("b"), callbacks)
                        assertTrue(first.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SELECT, null))
                        assertTrue(first.isChecked && !second.isChecked)
                        assertEquals(listOf("b", "a"), callbacks)
                        }
                    } finally {
                        root.removeView(host)
                        direct?.close()
                        capsule?.close()
                    }
                }
            } finally { controller.pause().stop().destroy() }
        }
    }

    private fun settle(root: FrameLayout) {
        root.measure(exact(360), exact(640)); root.layout(0, 0, 360, 640)
        shadowOf(Looper.getMainLooper()).idleFor(16, MILLISECONDS)
        root.measure(exact(360), exact(640)); root.layout(0, 0, 360, 640)
        shadowOf(Looper.getMainLooper()).idleFor(16, MILLISECONDS)
    }
    private fun tap(root: FrameLayout, target: View, completed: () -> Boolean) {
        val bounds = Rect(0, 0, target.width, target.height)
        root.offsetDescendantRectToMyCoords(target, bounds)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try { root.dispatchTouchEvent(event) } finally { event.recycle() }
            shadowOf(Looper.getMainLooper()).idleFor(16, MILLISECONDS)
        }
        if (!completed()) shadowOf(Looper.getMainLooper()).idleFor(16, MILLISECONDS)
    }
    // Match the existing Native host settled-animation fixture: Android's
    // real remove-animations setting is scoped to the synthetic activity.
    // The production recipe retains its animation policy and actual renderer.
    private fun withSettledAnimations(test: () -> Unit) {
        val setScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val getScale = ValueAnimator::class.java.getDeclaredMethod("getDurationScale").apply { isAccessible = true }
        val prior = getScale.invoke(null) as Float
        setScale.invoke(null, 0f)
        try { assertFalse(ValueAnimator.areAnimatorsEnabled()); test() }
        finally { setScale.invoke(null, prior) }
    }
    private fun descendants(parent: ViewGroup): Sequence<View> = sequence {
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            yield(child)
            if (child is ViewGroup) yieldAll(descendants(child))
        }
    }
    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
}
