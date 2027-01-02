package smallthingz.ui.reverb

import smallthingz.ui.common.NativeApplicationTitledTopBarLayout

import android.app.Activity
import android.app.Application
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.components.NativeTopBarAction

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ReverbBrowserPanelNarrowToolbarHostTest {
    @Test fun settingsDraftTargetsShareNarrowViewportAndRetainOwners() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        activity.applicationInfo.flags = activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        try {
            val root = FrameLayout(activity)
            activity.setContentView(root)
            owner.windowFocusChanged(true)
            val theme = ReverbDesign.theme(activity, false)
            val panel = ReverbBrowserPanelSettings(activity, theme, "Settings", "Back", "Undo", "Apply")
            val calls = mutableListOf<ReverbBrowserPanelSettingsAction>()
            panel.onPanelAction = { calls += it }
            panel.bindPendingActions(true)
            root.addView(panel, FrameLayout.LayoutParams(-1, -1))
            val toolbar = (panel.getChildAt(0) as NativeApplicationTitledTopBarLayout).contentClipView
            val back = toolbar.navigationView as NativeTopBarAction
            val group = toolbar.actionView as ViewGroup
            val undo = group.getChildAt(0) as NativeTopBarAction
            val apply = group.getChildAt(1) as NativeTopBarAction
            val actions = listOf(back, undo, apply)
            val leaves = actions.map { it.visual }
            val expected = listOf(ReverbBrowserPanelSettingsAction.BACK,
                ReverbBrowserPanelSettingsAction.UNDO, ReverbBrowserPanelSettingsAction.APPLY)
            try {
                fun layout(width: Int) {
                    root.measure(exact(width), exact(640))
                    root.layout(0, 0, width, 640)
                }
                fun relative(view: View) = Rect(0, 0, view.width, view.height).also {
                    toolbar.offsetDescendantRectToMyCoords(view, it)
                }
                fun verify(width: Int) {
                    layout(width)
                    assertEquals(width, toolbar.width)
                    for (index in actions.indices) assertSame(leaves[index], actions[index].visual)
                    val boxes = leaves.map(::relative).sortedBy { it.left }
                    val title = relative(toolbar.titleView)
                    assertEquals(3, boxes.size)
                    for (box in boxes) {
                        assertTrue("Actual native leaf within width=$width: $box", box.left >= 0 && box.right <= width)
                        assertEquals(48, box.height())
                        assertFalse("Title overlaps action at width=$width", Rect.intersects(title, box))
                    }
                    for ((a,b) in boxes.zipWithNext()) assertTrue("overlapping targets at $width", a.right <= b.left)
                    assertTrue(title.left >= 0 && title.right <= width)
                    when (width) {
                        320 -> {
                            assertEquals(14, boxes.first().left); assertEquals(306, boxes.last().right)
                            assertEquals(listOf(48,48,48), boxes.map { it.width() })
                        }
                        160 -> {
                            assertEquals(8, boxes.first().left); assertEquals(152, boxes.last().right)
                            assertEquals(listOf(48,48,48), boxes.map { it.width() })
                        }
                        100 -> assertEquals(listOf(33,33,34), boxes.map { it.width() }.sorted())
                        60 -> assertEquals(listOf(20,20,20), boxes.map { it.width() })
                        0 -> assertEquals(listOf(0,0,0), boxes.map { it.width() })
                    }
                    if (width >= 60) {
                        val before = calls.size
                        for (leaf in leaves) {
                            val bounds = Rect(0,0,leaf.width,leaf.height)
                            root.offsetDescendantRectToMyCoords(leaf,bounds)
                            tap(root, bounds.exactCenterX(), bounds.exactCenterY())
                        }
                        assertEquals(expected, calls.drop(before))
                    }
                }
                for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                    panel.layoutDirection = direction
                    for (width in listOf(320,160,100,60,0,320)) {
                        verify(width)
                        assertEquals(direction, toolbar.layoutDirection)
                    }
                    // In the same retained Settings page, hide the draft
                    // pair, leaving the natural empty trailing placeholder.
                    panel.bindPendingActions(false)
                    layout(60)
                    assertEquals(0, group.width)
                    assertEquals(48, back.width)
                    assertEquals(View.GONE, undo.visibility)
                    assertEquals(View.GONE, apply.visibility)
                    val backBounds = Rect(0,0,back.visual.width,back.visual.height)
                    root.offsetDescendantRectToMyCoords(back.visual, backBounds)
                    val before = calls.size
                    tap(root, backBounds.exactCenterX(), backBounds.exactCenterY())
                    assertEquals(listOf(ReverbBrowserPanelSettingsAction.BACK), calls.drop(before))
                    panel.bindPendingActions(true)
                    verify(320)
                }
            } finally { panel.close() }
        } finally { owner.pause().stop().destroy() }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    private fun tap(target: View, x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        for (kind in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val pointer = MotionEvent.PointerProperties().apply { id=0; toolType=MotionEvent.TOOL_TYPE_FINGER }
            val coords = MotionEvent.PointerCoords().apply { this.x=x; this.y=y; pressure=1f; size=1f }
            val event = MotionEvent.obtain(downTime,SystemClock.uptimeMillis(),kind,1,
                arrayOf(pointer),arrayOf(coords),0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
            try { target.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }
}
