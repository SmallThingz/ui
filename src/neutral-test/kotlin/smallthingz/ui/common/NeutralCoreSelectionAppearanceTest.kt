package smallthingz.ui.common

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import java.util.concurrent.TimeUnit.MILLISECONDS
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.R
import smallthingz.ui.components.NativeAnchoredDropdown
import smallthingz.ui.components.NativeDropdownChoicePresentation
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.view.ParagraphView

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NeutralCoreSelectionAppearanceTest {
    @Test fun retainedRoleParagraphMatchesDirectNeutralPrimitive() {
        val context = RuntimeEnvironment.getApplication()
        for (dark in listOf(false, true)) {
            val theme = ControlTheme.resolve(context, dark)
            for (role in NativeTypographyRole.entries) {
                val color = if (role == NativeTypographyRole.BODY_SMALL) theme.palette.onSurfaceVariant else theme.palette.onSurface
                val label = if (role == NativeTypographyRole.BODY_SMALL)
                    theme.paragraph(context, "Neutral label", role, color)
                else theme.paragraph(context, "Neutral label", role)
                val direct = ParagraphView(context, theme.uiAppearance.typography[role],
                    theme.textDensity, theme.sharedFontResolver, color).apply { setText("Neutral label") }
                assertEquals("Neutral label", label.getText())
                assertArrayEquals(render(direct), render(label))
            }
        }
    }

    @Test fun launcherPlateInflatesNeutralFixedCharcoalWithActualSharedGrain() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(context.getColor(R.color.native_amoled_foreground_fill), context.getColor(R.color.native_launcher_surface))
        val plate = context.getDrawable(R.drawable.native_launcher_plate) as LayerDrawable
        assertEquals(2, plate.numberOfLayers)
        val bitmap = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        try {
            plate.setBounds(0, 0, 108, 108); plate.draw(Canvas(bitmap))
            val samples = IntArray(108 * 108)
            bitmap.getPixels(samples, 0, 108, 0, 0, 108, 108)
            assertTrue(samples.all { (it ushr 24) == 255 })
            assertTrue(samples.all {
                val r = (it ushr 16) and 255
                r == ((it ushr 8) and 255) && r == (it and 255) && r in 0..32
            })
            assertTrue("The plate must contain actual grain, not a flat fill", samples.toSet().size > 3)
        } finally { bitmap.recycle() }
    }

    @Test fun explicitChoicesBrowseThenBackAndActivateExactlyOnceWithRetainedOwner() = withPicker { root, anchor, picker ->
        val requests = mutableListOf<String>()
        var terminals = 0
        var allowed = true
        val content = DropdownContent("Provider", "a", listOf("a", "b", "c"), { "Identical label" })
        fun open() = picker.openExplicitChoices(anchor, content, NativeDropdownChoicePresentation(),
            canUse = { allowed }, onTerminal = { terminals++ }, onSelected = { requests += it })
        assertTrue(open())
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, anchor.importantForAccessibility)
        val firstLayer = root.getChildAt(root.childCount - 1)
        assertNotSame(anchor, firstLayer)
        assertEquals(root.width, firstLayer.width)
        assertEquals(root.height, firstLayer.height)
        settle()
        key(firstLayer, KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        assertTrue(requests.isEmpty())
        key(firstLayer, KeyEvent.KEYCODE_BACK)
        settle()
        assertFalse(picker.isShowing)
        assertTrue(requests.isEmpty())
        assertEquals(1, terminals)
        assertNotEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, anchor.importantForAccessibility)

        assertTrue(open())
        settle()
        val secondLayer = root.getChildAt(root.childCount - 1)
        key(secondLayer, KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        key(secondLayer, KeyEvent.KEYCODE_ENTER)
        settle()
        assertFalse(picker.isShowing)
        assertEquals(listOf("b"), requests)
        assertEquals(2, terminals)

        assertTrue(open())
        settle()
        val thirdLayer = root.getChildAt(root.childCount - 1)
        key(thirdLayer, KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        allowed = false
        // The old owner loses admission before activation, not merely after a callback.
        key(thirdLayer, KeyEvent.KEYCODE_ENTER)
        settle()
        assertFalse(picker.isShowing)
        assertEquals(listOf("b"), requests)
        assertEquals(3, terminals)
        assertFalse(open())
    }

    private fun withPicker(block: (FrameLayout, View, NativeAnchoredDropdown) -> Unit) {
        val ctl = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = ctl.get()
        val root = FrameLayout(activity)
        val anchor = View(activity).apply { isFocusableInTouchMode = true; isClickable = true }
        root.addView(anchor, FrameLayout.LayoutParams(240, 48).apply { topMargin = 240; leftMargin = 24 })
        activity.setContentView(root)
        ctl.visible().windowFocusChanged(true)
        root.measure(exact(360), exact(640)); root.layout(0, 0, 360, 640)
        anchor.requestFocus()
        settle()
        assertTrue(anchor.isAttachedToWindow && anchor.hasWindowFocus() && anchor.width > 0)
        val picker = NativeAnchoredDropdown.forChoiceAnchor(activity, root, ControlTheme.resolve(activity, false))
        try { block(root, anchor, picker) }
        finally { try { picker.close() } finally { ctl.pause().stop().destroy() } }
    }

    private fun key(view: View, key: Int) {
        assertTrue(view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key)))
        assertTrue(view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key)))
    }

    private fun settle() { shadowOf(Looper.getMainLooper()).idleFor(1000, MILLISECONDS) }
    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    private fun render(view: View): IntArray {
        view.measure(exact(240), exact(100)); view.layout(0, 0, 240, 100)
        val bitmap = Bitmap.createBitmap(240, 100, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bitmap))
            return IntArray(24000).also {
                bitmap.getPixels(it, 0, 240, 0, 0, 240, 100)
                assertTrue("Must render real text pixels", it.any { pixel -> pixel != 0 })
            }
        } finally { bitmap.recycle() }
    }
}
