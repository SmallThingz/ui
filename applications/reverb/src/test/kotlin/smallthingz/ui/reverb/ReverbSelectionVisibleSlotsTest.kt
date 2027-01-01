package smallthingz.ui.reverb

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import smallthingz.ui.common.mergedButtonGroup
import smallthingz.ui.components.NativeGroupLayout
import smallthingz.ui.components.NativeThemedToolbarAction
import smallthingz.ui.components.NativeToolbarActionTone
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rAU-w620dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReverbSelectionVisibleSlotsTest {
    @Test fun retainedActionsMeasureOnlyParticipatingSlotsInBothDirections() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = activityController.get()
        val originalFlags = activity.applicationInfo.flags
        activity.applicationInfo.flags = originalFlags or ApplicationInfo.FLAG_SUPPORTS_RTL
        try {
            val root = FrameLayout(activity)
            activity.setContentView(root)
            activityController.windowFocusChanged(true)
            val theme = ReverbDesign.theme(activity, dark = false)
            val style = ReverbDesign.appearance.toolbars
            val density = theme.density.density
            val target = (style.action.selectionSizeDp * density).roundToInt()
            val calls = IntArray(4)
            val glyphs = listOf(MaterialRoundedIcon.ArrowBack, MaterialRoundedIcon.ContentCut,
                MaterialRoundedIcon.Delete, MaterialRoundedIcon.MoreVert)
            fun action(i: Int) = NativeThemedToolbarAction(activity, density, theme.palette, { root }, "Action $i",
                selectionWrapper = true, sharedSurface = i != 0, rolePresent = true, style = style).apply {
                val tint = style.actionTint(theme.palette, NativeToolbarActionTone.MUTED)
                setGlyph(MaterialRoundedIconDrawable(glyphs[i], density, tint), tint)
                bindToolbarAction(density, theme.palette, true, NativeToolbarActionTone.MUTED) { calls[i]++ }
            }
            val back = action(0)
            val ends = (1..3).map(::action)
            val leaves = ends.map { it.accessibilityAction }
            val title = theme.paragraph(activity, "Selected items", style.selectionTitleRole)
            val group = mergedButtonGroup(activity, style.action.radiusDp, ends)
            group.setPaletteImmediately(Color.WHITE, Color.BLACK)
            val bar = ReverbSelectionTopBarLayout(activity, back, title, group, ends)
            root.addView(bar, FrameLayout.LayoutParams(-1, -2))
            fun place(width: Int, direction: Int) {
                root.layoutDirection = direction
                val height = (640 * density).roundToInt()
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, width, height)
                assertEquals(direction, bar.layoutDirection)
            }
            fun bounds(child: View) = Rect(0, 0, child.width, child.height).also {
                bar.offsetDescendantRectToMyCoords(child, it)
            }
            fun tap(child: View) {
                val box = bounds(child)
                val now = SystemClock.uptimeMillis()
                for (eventType in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(now, now, eventType, box.exactCenterX(), box.exactCenterY(), 0)
                    try { assertTrue(bar.dispatchTouchEvent(event)) } finally { event.recycle() }
                }
                shadowOf(Looper.getMainLooper()).idle()
            }
            for (widthDp in listOf(240, 620)) for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                val width = (widthDp * density).roundToInt()
                // All, interior hole, only middle, none, and invisible (still participating).
                val modes = listOf(listOf(View.VISIBLE, View.VISIBLE, View.VISIBLE),
                    listOf(View.VISIBLE, View.GONE, View.VISIBLE), listOf(View.GONE, View.VISIBLE, View.GONE),
                    listOf(View.GONE, View.GONE, View.GONE), listOf(View.INVISIBLE, View.VISIBLE, View.GONE))
                for (mode in modes) {
                    ends.forEachIndexed { i, view -> view.visibility = mode[i] }
                    place(width, direction)
                    val participating = ends.filter { it.visibility != View.GONE }
                    val visible = ends.filter { it.visibility == View.VISIBLE }
                    assertEquals(participating.size * target, group.measuredWidth)
                    assertEquals(participating.size * target, group.width)
                    assertEquals(leaves, ends.map { it.accessibilityAction })
                    assertTrue(!Rect.intersects(bounds(back.visual), bounds(title)))
                    if (participating.isNotEmpty()) {
                        assertTrue(!Rect.intersects(bounds(group), bounds(title)))
                        assertTrue(bounds(group).left >= 0 && bounds(group).right <= width)
                        participating.forEach { assertEquals(target, it.width) }
                        participating.zipWithNext().forEach { (a,b) ->
                            assertTrue(!Rect.intersects(bounds(a), bounds(b)))
                            if (direction == View.LAYOUT_DIRECTION_RTL) assertEquals(bounds(a).left, bounds(b).right)
                            else assertEquals(bounds(a).right, bounds(b).left)
                        }
                    }
                    val before = calls.copyOf()
                    visible.forEach { tap(it.visual) }
                    ends.forEachIndexed { i, view ->
                        assertEquals(before[i+1] + if (view.visibility == View.VISIBLE) 1 else 0, calls[i+1])
                    }
                }
                ends.forEach { it.visibility = View.VISIBLE }
                place(width, direction)
                val retainedFocus = leaves[1]
                assertTrue(retainedFocus.requestFocusFromTouch())
                ends.first().visibility = View.GONE
                place(width, direction)
                assertSame(retainedFocus, leaves[1])
                assertTrue(retainedFocus.isFocused)
                retainedFocus.clearFocus()
            }
        } finally {
            activityController.pause().stop().destroy()
            activity.applicationInfo.flags = originalFlags
        }
    }

    @Test fun sparseJoinedCellsPaintExactlyLikeTheEquivalentOrdinaryGroup() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = activityController.get()
        val originalFlags = activity.applicationInfo.flags
        activity.applicationInfo.flags = originalFlags or ApplicationInfo.FLAG_SUPPORTS_RTL
        try {
            val root = FrameLayout(activity)
            activity.setContentView(root)
            fun group(count: Int): Pair<NativeGroupLayout,List<View>> {
                val rows = List(count) { View(activity) }
                return mergedButtonGroup(activity, 16f, rows).apply {
                    setPaletteImmediately(Color.WHITE, Color.BLACK)
                } to rows
            }
            val (dynamic, rows) = group(3)
            root.addView(dynamic)
            fun pixels(group: NativeGroupLayout, width: Int, direction: Int): IntArray {
                group.layoutDirection = direction
                group.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(48, View.MeasureSpec.EXACTLY))
                group.layout(0, 0, width, 48)
                assertEquals(direction, group.layoutDirection)
                val bitmap = Bitmap.createBitmap(width, 48, Bitmap.Config.ARGB_8888)
                return try {
                    group.draw(Canvas(bitmap))
                    IntArray(width * 48).also { bitmap.getPixels(it, 0, width, 0, 0, width, 48) }
                } finally { bitmap.recycle() }
            }
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                for (indices in listOf(listOf(0,1,2), listOf(1,2), listOf(0,2), listOf(1), listOf(2))) {
                    rows.forEachIndexed { i, row -> row.visibility = if (i in indices) View.VISIBLE else View.GONE }
                    val (reference, _) = group(indices.size)
                    root.addView(reference)
                    val width = 48 * indices.size
                    try { assertArrayEquals(pixels(reference, width, direction), pixels(dynamic, width, direction)) }
                    finally { root.removeView(reference) }
                }
            }
            // Explicit ordinary flags remain caller-owned (not the merged convenience policy).
            val explicit = NativeGroupLayout(activity, 16f, android.widget.LinearLayout.HORIZONTAL).apply {
                setPaletteImmediately(Color.WHITE, Color.BLACK)
                addRow(View(activity), NativeGroupLayout.LayoutParams(0, -1, 1f).apply { dividerStart = true })
            }
            root.addView(explicit)
            pixels(explicit, 48, View.LAYOUT_DIRECTION_LTR)
            assertTrue(explicit.pointerContent.getChildAt(0).foreground != null)
        } finally {
            activityController.pause().stop().destroy()
            activity.applicationInfo.flags = originalFlags
        }
    }
}
