package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.icons.MaterialRoundedIcon
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeCompactPresentationHostTest {
    private fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
    private fun unspecified() = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    private fun atMost(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.AT_MOST)
    private fun descendants(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(descendants(v.getChildAt(i)))
    }

    @Test fun compactGeometryKeepsReadableNativeTextAndFullTargets() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        val theme = ControlTheme.resolve(activity, false)
        val adapted = ControlTheme.fromResolved(theme.uiAppearance, theme.palette, theme.textDensity, theme.sharedFontResolver)
        assertSame(theme.uiAppearance, adapted.uiAppearance)
        assertSame(theme.palette, adapted.palette)
        assertSame(theme.textDensity, adapted.textDensity)
        assertSame(theme.sharedFontResolver, adapted.sharedFontResolver)
        try {
            val full = NativeSettingsRow(activity, theme.palette.settingsControls)
            val compact = NativeSettingsRow(activity, theme.palette.settingsControls, NativeSettingsRowStyle.Compact)
            for (row in listOf(full, compact)) {
                row.bind("Download", onClick = {})
                row.measure(exact(300), unspecified())
            }
            assertTrue(compact.measuredHeight >= 48)
            assertTrue(compact.measuredHeight < full.measuredHeight)
            assertTrue(compact.titleView.measuredHeight > 0)
            val nav = View(activity); val endAction = View(activity)
            val centeredTitle = TextView(activity).apply { text = "Library"; textSize = 20f }
            val centered = NativeCenteredTopBarLayout(activity, 1f, nav, centeredTitle, endAction,
                NativeToolbarStyle.Compact, useCompactActions = true)
            centered.measure(exact(300), unspecified()); centered.layout(0, 0, 300, centered.measuredHeight)
            assertEquals(48, nav.width); assertEquals(48, nav.height)
            assertEquals(48, endAction.width); assertEquals(48, endAction.height)
            assertTrue(centeredTitle.left >= nav.right && centeredTitle.right <= endAction.left)
            for (font in listOf(20f, 30f, 40f)) {
                val start = View(activity)
                val end = View(activity)
                val title = TextView(activity).apply { text = "Selected item"; textSize = font; maxLines = 1 }
                val bar = NativeSelectionTopBarLayout(activity, NativeToolbarStyle.Compact, start, title, end, 1)
                bar.measure(exact(300), unspecified()); bar.layout(0, 0, 300, bar.measuredHeight)
                assertTrue(bar.measuredHeight >= 56)
                assertEquals(48, start.width); assertEquals(48, end.width)
                assertTrue(title.top >= 0 && title.bottom <= bar.height)
                assertTrue(title.height >= title.lineHeight)
                assertTrue(start.right <= title.left && title.right <= end.left)
            }
        } finally { owner.pause().stop().destroy() }
    }

    @Test fun immediatePartialStateKeepsSiblingContentAndCurrentActionOwner() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        val theme = ControlTheme.resolve(activity, false)
        val surface = NativeStatusSurface(activity, theme, inline = true)
        try {
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val ready = TextView(activity).apply { text = "Ready item" }
            var opens = 0
            ready.setOnClickListener {
                opens++
                surface.bind(NativeStatusPresentation(NativeStatusKind.PARTIAL, "Loading more",
                    title = "Ready metadata", detail = "More content pending",
                    titleMaxLines = 1, detailMaxLines = 2))
            }
            root.addView(ready, LinearLayout.LayoutParams(-1, 48))
            root.addView(surface, LinearLayout.LayoutParams(-1, -2))
            activity.setContentView(root); owner.windowFocusChanged(true)
            fun layout() { root.measure(exact(300), exact(500)); root.layout(0, 0, 300, 500) }
            layout()
            assertTrue(ready.performClick())
            assertEquals(1, opens)
            // No looper advance/network completion: click already publishes feedback and keeps content.
            val progress = descendants(surface).filterIsInstance<ProgressBar>().single()
            assertEquals(View.VISIBLE, progress.visibility)
            assertTrue(descendants(surface).any { it.isShown && it.contentDescription == "Loading more" })
            assertTrue(descendants(surface).filterIsInstance<TextView>().any {
                it.text.toString() == "Ready metadata" && it.maxLines == 1 })
            assertTrue(ready.isEnabled && ready.isAttachedToWindow); assertSame(ready, root.getChildAt(0))
            assertTrue(ready.performClick()); assertEquals(2, opens)
            val state = NativeStatusPresentation(NativeStatusKind.ERROR, "Load failed",
                icon = MaterialRoundedIcon.Warning, title = "Load failed",
                detail = "Connection timed out", actionText = "Retry")
            var first = 0
            var latest = 0
            surface.bind(state) { first++ }
            surface.bind(state) { latest++ }
            layout()
            val target = descendants(surface).filterIsInstance<NativeButtonTouchTarget>().single()
            assertTrue(target.height >= 48 && target.width >= 48)
            assertTrue(target.button.performClick())
            assertEquals(0, first); assertEquals(1, latest)
            assertEquals(View.GONE, progress.visibility)
            surface.bind(NativeStatusPresentation(NativeStatusKind.EMPTY, "Nothing more",
                iconResource = android.R.drawable.ic_dialog_info))
            assertEquals(View.GONE, target.visibility)
            assertNotNull(descendants(surface).filterIsInstance<android.widget.ImageView>().single().drawable)
            surface.close()
            assertFalse(target.button.performClick())
        } finally { surface.close(); owner.pause().stop().destroy() }
    }

    @Test fun emptyAndErrorFitNarrowNativeLightDarkAndLargeText() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        try {
            for (densityDpi in listOf(160, 240, 320)) {
                val config = android.content.res.Configuration(activity.resources.configuration).apply {
                    this.densityDpi = densityDpi
                    fontScale = if (densityDpi == 160) 1f else if (densityDpi == 240) 1.3f else 2f
                }
                val context = activity.createConfigurationContext(config)
                val density = context.resources.displayMetrics.density
                assertEquals(densityDpi / 160f, density, .01f)
                fun px(dp: Int) = (dp * density).toInt()
                for (dark in listOf(false, true)) {
                    val theme = ControlTheme.resolve(context, dark)
                    val view = NativeStatusSurface(context, theme)
                    try {
                        activity.setContentView(view)
                        for (widthDp in listOf(240, 360)) {
                            for (error in listOf(false, true)) {
                                val state = if (error) NativeStatusPresentation(NativeStatusKind.ERROR, "Connection unavailable",
                                    icon = MaterialRoundedIcon.Warning, title = "Connection unavailable",
                                    detail = "The device did not respond. Check the connection.",
                                    actionText = "Retry")
                                else NativeStatusPresentation(NativeStatusKind.EMPTY, "No downloads yet",
                                    icon = MaterialRoundedIcon.Folder, title = "No downloads yet",
                                    actionText = "New download")
                                view.bind(state) {}
                                val width = px(widthDp); val height = px(480)
                                view.measure(exact(width), exact(height)); view.layout(0, 0, width, height)
                                val target = descendants(view).filterIsInstance<NativeButtonTouchTarget>().single()
                                assertTrue(target.width >= px(48) && target.height >= px(48))
                                assertTrue(descendants(view).filterIsInstance<TextView>()
                                    .any { it.text.toString() == state.title && it.measuredHeight >= it.lineHeight })
                                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                bitmap.eraseColor(theme.palette.background); view.draw(Canvas(bitmap))
                                val directory = System.getenv("SMALLTHINGZ_UI_FIXTURE_DIR")
                                if (directory != null) File(directory).apply { mkdirs() }
                                    .resolve("status-$densityDpi-$dark-$widthDp-$error.png")
                                    .outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                                assertTrue(bitmap.getPixel(width / 2, height / 2) != android.graphics.Color.TRANSPARENT)
                                bitmap.recycle()
                            }
                        }
                    } finally { view.close() }
                }
            }
        } finally { owner.pause().stop().destroy() }
    }

    @Test fun staticPreviewReservesReadableGeometryWithoutReplacingReadyHeader() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        try {
            val theme = ControlTheme.resolve(activity, false)
            val preview = NativePreviewPlaceholder(activity, theme.palette, "Message body loading")
            preview.measure(exact(240), atMost(400)); preview.layout(0, 0, 240, preview.measuredHeight)
            assertEquals(52, preview.height)
            assertFalse(preview.isClickable)
            assertEquals("Message body loading", preview.contentDescription.toString())
            val image = Bitmap.createBitmap(240, preview.height, Bitmap.Config.ARGB_8888)
            preview.draw(Canvas(image))
            assertEquals(theme.palette.surfaceContainerHighest, image.getPixel(20, 6))
            assertEquals(android.graphics.Color.TRANSPARENT, image.getPixel(20, 15))
            image.recycle()
        } finally { owner.pause().stop().destroy() }
    }
}
