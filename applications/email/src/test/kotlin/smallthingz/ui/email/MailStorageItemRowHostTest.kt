package smallthingz.ui.email

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.widget.ImageView
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.components.NativeDecorativeIconView
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.dsl.SettingsSection
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MailStorageItemRowHostTest {
    @Test fun legendDotsKeepDistinctSliceColorsAfterRowTint() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        for (dark in listOf(false, true)) {
            val scheme = NativeColorScheme.fallback(dark)
            val group = SettingsSection(context, scheme)
            val categories = ManagedMailStorage.Category.entries
            val colors = categories.map { EmailStorageChart.categoryColor(it.ordinal, scheme) }
            assertEquals(categories.size, colors.distinct().size)
            for ((category, color) in categories.zip(colors)) {
                val row = group.row(category.label, value = "1 KB", icon = EmailStorageChart.legendDot(color)) {}
                val icon = descendants(row).filterIsInstance<ImageView>().single().drawable
                val image = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
                icon.setBounds(0, 0, 24, 24)
                icon.draw(Canvas(image))
                assertEquals(color, image.getPixel(12, 12))
            }
        }
    }

    @Test fun actualInventoryRowsShowCompactStateIconsAndOnlyAdmitCachedCopyConfirmation() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val activity = controller.get()
            val theme = ControlTheme.resolve(activity, false)
            val section = SettingsSection(activity, theme.palette, theme.uiAppearance.groupSurfaces.settingsGroup)
            val cached = ManagedMailStorage.Item("synthetic-offline", ManagedMailStorage.Category.MESSAGES,
                "Synthetic item", 1024, 1, true)
            val protected = cached.copy(id = "synthetic-draft", category = ManagedMailStorage.Category.DRAFTS,
                label = "Synthetic draft", removable = false)
            val called = mutableListOf<ManagedMailStorage.Item>()
            val date = "28 Dec 2026"
            val size = "1 KB"
            val removableRow = section.storageItemRow(cached, date, size, theme, false) { called += it }
            val protectedRow = section.storageItemRow(protected, date, size, theme, false) { called += it }
            val busyRow = section.storageItemRow(cached, date, size, theme, true) { called += it }
            // The previous production row used precisely this longer detail and same recipe.
            val oldRow = section.row(cached.label, "$date • Tap to remove cached copy", size) {}
            activity.setContentView(section.view)
            val density = theme.textDensity.density
            for (widthDp in listOf(320, 240, 200, 320)) {
                val width = (widthDp * density).toInt()
                section.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                section.view.layout(0, 0, width, section.view.measuredHeight)
                assertTrue(removableRow.isAttachedToWindow)
                println("MAIL_STORAGE_HEIGHT width=$widthDp compact=${removableRow.height} previous=${oldRow.height}")
                assertTrue("New concise inventory row should not be taller, width=$widthDp",
                    removableRow.height <= oldRow.height)
                assertMarker(removableRow, MaterialRoundedIcon.Delete)
                assertMarker(protectedRow, MaterialRoundedIcon.GppMaybe)
                assertMarker(busyRow, MaterialRoundedIcon.Delete)
            }
            for ((row, item) in listOf(removableRow to cached, protectedRow to protected, busyRow to cached)) {
                assertEquals(item.label, row.titleView.text.toString())
                assertEquals(date, row.detailView.text.toString())
                assertEquals(size, row.valueView.text.toString())
            }
            assertEquals("Synthetic item, $date, $size, Remove cached copy", removableRow.contentDescription)
            assertEquals("Synthetic draft, Protected", protectedRow.titleView.contentDescription)
            assertTrue(removableRow.isClickable && removableRow.isEnabled)
            assertFalse(protectedRow.isClickable)
            assertFalse(busyRow.isEnabled)
            assertTrue(removableRow.performClick())
            protectedRow.performClick()
            busyRow.performClick()
            assertEquals(listOf(cached), called)

            val largeContext = activity.createConfigurationContext(
                Configuration(activity.resources.configuration).apply { fontScale = 1.6f })
            val largeTheme = ControlTheme.resolve(largeContext, false)
            assertEquals(1.6f, largeTheme.textDensity.fontScale, .001f)
            val largeSection = SettingsSection(largeContext, largeTheme.palette,
                largeTheme.uiAppearance.groupSurfaces.settingsGroup)
            val largeRow = largeSection.storageItemRow(cached.copy(label = "A longer synthetic cached item"),
                date, size, largeTheme, false) { called += it }
            activity.setContentView(largeSection.view)
            for (widthDp in listOf(320, 200, 160)) {
                val width = (widthDp * largeTheme.textDensity.density).toInt()
                largeSection.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                largeSection.view.layout(0, 0, width, largeSection.view.measuredHeight)
                for (label in listOf(largeRow.titleView, largeRow.detailView, largeRow.valueView)) {
                    assertTrue("Large-font label retains real visible bounds, width=$widthDp",
                        label.width > 0 && label.height > 0 && label.lineCount > 0)
                    val bounds = Rect(0, 0, label.width, label.height)
                    largeRow.offsetDescendantRectToMyCoords(label, bounds)
                    assertTrue("Large-font label remains inside its native row: $bounds",
                        bounds.left >= 0 && bounds.right <= largeRow.width &&
                            bounds.top >= 0 && bounds.bottom <= largeRow.height)
                }
                assertMarker(largeRow, MaterialRoundedIcon.Delete)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun assertMarker(row: NativeSettingsRow, expected: MaterialRoundedIcon) {
        val marker = descendants(row).filterIsInstance<NativeDecorativeIconView>().single()
        assertTrue(marker.isShown && marker.width > 0 && marker.height > 0)
        assertFalse(marker.isClickable)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, marker.importantForAccessibility)
        val glyph = NativeDecorativeIconView::class.java.getDeclaredField("glyph").apply { isAccessible = true }
            .get(marker) as MaterialRoundedIconDrawable
        assertEquals(expected, glyph.icon)
        val bitmap = Bitmap.createBitmap(marker.width, marker.height, Bitmap.Config.ARGB_8888)
        try {
            marker.draw(Canvas(bitmap))
            assertTrue("Actual native glyph should paint nontransparent pixels",
                (0 until bitmap.width).any { x ->
                    (0 until bitmap.height).any { y -> android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 0 }
                })
        } finally {
            bitmap.recycle()
        }
    }

    private fun descendants(parent: ViewGroup): Sequence<View> = sequence {
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            yield(child)
            if (child is ViewGroup) yieldAll(descendants(child))
        }
    }
}
