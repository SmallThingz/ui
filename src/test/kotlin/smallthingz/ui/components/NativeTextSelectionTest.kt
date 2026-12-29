package smallthingz.ui.components

import android.graphics.Color
import android.widget.EditText
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import smallthingz.ui.controls.ControlStyle
import smallthingz.ui.controls.textSelectionColor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeTextSelectionTest {
    private fun readable(view: TextView, paper: Int) {
        assertEquals(255, Color.alpha(view.highlightColor))
        assertNotEquals(paper, view.highlightColor)
        assertTrue(ColorUtils.calculateContrast(view.currentTextColor, view.highlightColor) >= 4.5)
    }

    @Test fun nativeEditorsAndLabelsUseReadableSelectionWithoutRecoloringOtherControls() {
        val context = RuntimeEnvironment.getApplication()
        val dark = NativeColorScheme.fallback(true)
        val editor = NativeTextField(context, dark.settingsControls)
        editor.setText("Selected text")
        editor.setSelection(1, 5)
        val original = editor.text
        val label = NativeText(context, dark.settingsControls).apply { setTextIsSelectable(true) }
        val plain = EditText(context)
        for (scheme in listOf(dark, NativeColorScheme.fallback(false), dark.copy(primary = Color.WHITE))) {
            val palette = scheme.settingsControls
            editor.applyPalette(palette)
            label.applyPalette(palette)
            ControlStyle(context, palette).applyInput(plain)
            for (view in listOf(editor, label, plain)) readable(view, palette.surface)
            assertSame(original, editor.text)
            assertEquals(1, editor.selectionStart)
            assertEquals(5, editor.selectionEnd)
            assertEquals(scheme.primary, palette.selection)
            assertEquals(scheme.onPrimary, palette.onAccent)
            assertEquals(scheme.primaryContainer, scheme.pageControls.selection)
        }
    }

    @Test fun customPaperAndInkRequalifyTheHighlight() {
        val context = RuntimeEnvironment.getApplication()
        val tint = 0xff303060.toInt()
        val palette = NativeColorScheme.fallback(true).settingsControls.copy(
            content = Color.WHITE, surface = Color.BLACK, raised = Color.BLACK, selection = tint)
        val field = NativeTextField(context, palette)
        assertEquals(tint, field.highlightColor)
        field.setBackgroundColor(tint)
        readable(field, tint)
        field.setTextColor(Color.BLACK)
        field.setBackgroundColor(Color.WHITE)
        readable(field, Color.WHITE)
        val labeled = NativeLabeledTextField(context, palette, "Name",
            NativeLabeledTextFieldStyle(Color.RED, containerColor = tint))
        readable(labeled.editor, tint)
    }

    @Test fun translucentAndMonochromeHighlightsUseActualTextContrast() {
        for (ink in listOf(Color.WHITE, Color.BLACK, 0xff757575.toInt(), 0xff808080.toInt())) {
            for (paper in listOf(Color.WHITE, Color.BLACK, Color.DKGRAY)) {
                for (preferred in listOf(ink, paper, Color.TRANSPARENT, 0x88ffff00.toInt(), Color.BLUE)) {
                    val highlight = textSelectionColor(ink, paper, preferred)
                    assertTrue(ColorUtils.calculateContrast(ink, highlight) >= 4.5)
                }
            }
        }
    }
}
