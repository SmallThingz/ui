package smallthingz.ui.email

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.widget.TextView
import androidx.core.view.descendants
import androidx.core.graphics.ColorUtils
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.R
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeTextField
import smallthingz.ui.components.NativeJoinedFieldRecipe

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MailSelectionContrastTest {
    @Test fun darkSelectionPaintsReadableSenderSubjectAndPreviewAfterRecycling() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val dark = NativeColorScheme.fallback(true)
            for (colors in listOf(dark, dark.copy(primary = Color.WHITE, surfaceVariant = Color.WHITE),
                dark.copy(surfaceVariant = dark.surfaceContainerHigh, primaryContainer = Color.WHITE))) {
                val row = NativeMessageItemView(activity, colors, intArrayOf(), {}, {}, {}, {}, previewLines = 2)
                val message = NativeMessageItemView.Message(1, "Subject", "Sender", "", "Preview", false, false)
                row.bind(message, false, "12:34")
                row.bind(message, true, "12:34")
                val width = (360 * activity.resources.displayMetrics.density).toInt()
                row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                row.layout(0, 0, width, row.measuredHeight)
                val bitmap = Bitmap.createBitmap(width, row.height, Bitmap.Config.ARGB_8888)
                try {
                    row.draw(Canvas(bitmap))
                    val paper = bitmap.getPixel(1, row.height / 2)
                    assertEquals(colors.mailSelection, paper)
                    assertNotEquals(colors.surfaceContainerHigh, paper)
                    for (id in listOf(R.id.message_list_first_line, R.id.message_list_second_line,
                        R.id.message_list_preview, R.id.message_list_date)) {
                        val text = row.findViewById<TextView>(id)
                        assertTrue(ColorUtils.calculateContrast(text.currentTextColor, paper) >= 4.5)
                        val box = Rect(0, 0, text.width, text.height)
                        row.offsetDescendantRectToMyCoords(text, box)
                        assertTrue("No readable glyph in ${text.text}", (box.top until box.bottom).any { y ->
                            (box.left until box.right).any { x ->
                                ColorUtils.calculateContrast(bitmap.getPixel(x, y), paper) >= 4.5
                            }
                        })
                    }
                } finally { bitmap.recycle() }
                assertTrue(row.findViewById<View>(R.id.message_list_avatar).isSelected)
                row.bind(message, false, "12:34")
                assertFalse(row.findViewById<View>(R.id.message_list_avatar).isSelected)
            }
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun editorHighlightContrastsWithUnchangedTextInBothThemes() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            for (dark in listOf(true, false)) {
                val colors = NativeColorScheme.fallback(dark)
                val field = NativeTextField(controller.get(), colors.settingsControls)
                field.setText("Selected body text")
                field.selectAll()
                assertEquals(colors.settingsControls.textSelection, field.highlightColor)
                assertTrue(ColorUtils.calculateContrast(field.currentTextColor, field.highlightColor) >= 4.5)
            }
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun mailFieldsRetainSelectionAndRecomputeHighlightWhenPaletteChanges() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val dark = NativeColorScheme.fallback(true)
            val light = NativeColorScheme.fallback(false)
            val recipe = mailAppearance.joinedFields
            val field = recipe.createField(activity, dark, "Address")
            val editor = field.editor
            editor.setText("Synthetic")
            editor.setSelection(1, 5)
            val group = recipe.createGroup(activity, dark, field)
            for (colors in listOf(dark, light, dark.copy(primary = Color.WHITE))) {
                group.bindPalette(colors)
                assertSame(editor, field.editor)
                assertEquals(1, editor.selectionStart)
                assertEquals(5, editor.selectionEnd)
                assertEquals(colors.settingsControls.textSelection, editor.highlightColor)
                assertTrue(ColorUtils.calculateContrast(editor.currentTextColor, editor.highlightColor) >= 4.5)
            }
            val other = NativeJoinedFieldRecipe.Default.createField(activity, dark, "Default")
            assertEquals(dark.settingsControls.textSelection, other.editor.highlightColor)
        } finally { controller.pause().stop().destroy() }
    }

    @Test @Config(sdk = [35], qualifiers = "night")
    fun toolbarSearchKeepsReadableSelectionAfterRebind() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val search = NativeSearchView(activity)
            search.isIconified = false
            search.setQuery("Find a message", false)
            val field = search.presentation.descendants.filterIsInstance<NativeTextField>().single()
            field.selectAll()
            search.rebindEnvironment()
            assertEquals(0, field.selectionStart)
            assertEquals(field.length(), field.selectionEnd)
            assertEquals(activity.nativeColorScheme().pageControls.textSelection, field.highlightColor)
            assertTrue(ColorUtils.calculateContrast(field.currentTextColor, field.highlightColor) >= 4.5)
        } finally { controller.pause().stop().destroy() }
    }
}
