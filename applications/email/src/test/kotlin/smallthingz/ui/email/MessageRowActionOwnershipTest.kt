package smallthingz.ui.email

import android.app.Activity
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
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
import smallthingz.ui.R
import smallthingz.ui.components.NativeColorScheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class MessageRowActionOwnershipTest {
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun timestampStaysAtEndAsOneRowMovesBetweenWidths() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val row = NativeMessageItemView(activity, NativeColorScheme.fallback(false), intArrayOf(Color.BLUE),
                onOpen = {}, onSelect = {}, onStar = {}, onSeen = {}, previewLines = 1)
            activity.setContentView(row)
            val date = row.findViewById<View>(R.id.message_list_date)
            val title = row.findViewById<View>(R.id.message_list_first_line)
            val second = row.findViewById<android.widget.TextView>(R.id.message_list_second_line)
            val message = NativeMessageItemView.Message(0, "Subject", "Library", "", "First\nsecond", false, false,
                attachments = true, threadCount = 12)
            row.bind(message, false, "Wednesday 11:59 PM")
            assertEquals("Library", (title as android.widget.TextView).text.toString())
            val preview = row.findViewById<android.widget.TextView>(R.id.message_list_preview)
            assertEquals("Subject", second.text.toString())
            assertEquals("First second", preview.text.toString())
            assertEquals(1, preview.maxLines)
            assertEquals(1, second.maxLines)
            assertEquals(android.text.TextUtils.TruncateAt.END, second.ellipsize)
            row.bind(message.copy(preview = "long ".repeat(100)), false, "Wednesday 11:59 PM")
            val header = date.parent as View
            for (dp in listOf(320, 720, 320)) {
                val width = (dp * activity.resources.displayMetrics.density).toInt()
                row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                row.layout(0, 0, width, row.measuredHeight)
                assertTrue(title.width > 0 && date.width > 0)
                assertEquals(header.width - header.paddingRight, date.right)
                assertTrue(date.top < title.bottom)
                assertEquals(1, second.lineCount)
                assertEquals(1, preview.lineCount)
                assertTrue(preview.layout.getEllipsisCount(0) > 0)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun unifiedAvatarAndBothSwipeDirectionsHaveDistinctActions() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val actions = mutableListOf<String>()
            val row = NativeMessageItemView(activity, NativeColorScheme.fallback(false), intArrayOf(Color.BLUE),
                onOpen = { actions.add("open") }, onSelect = { actions.add("select") },
                onStar = { actions.add("star") }, onSeen = {}, unified = true,
                swipeLeft = { actions.add("trash") }, swipeRight = { actions.add("right") })
            activity.setContentView(row)
            row.bind(NativeMessageItemView.Message(0, "Subject", "Sender", "", "", false, false), true, "")
            val density = activity.resources.displayMetrics.density
            row.measure(View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((100 * density).toInt(), View.MeasureSpec.EXACTLY))
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            val title = row.findViewById<android.widget.TextView>(R.id.message_list_first_line)
            val second = row.findViewById<android.widget.TextView>(R.id.message_list_second_line)
            assertEquals("Sender", title.text.toString())
            assertEquals("Subject", second.text.toString())
            assertTrue(title.height > 0 && second.height > 0)
            val avatar = row.findViewById<View>(R.id.message_list_avatar)
            assertTrue(avatar.isSelected && avatar.visibility == View.VISIBLE)
            fun gesture(start: Int, end: Int) {
                val time = SystemClock.uptimeMillis()
                for ((action, x) in listOf(MotionEvent.ACTION_DOWN to start, MotionEvent.ACTION_MOVE to end,
                        MotionEvent.ACTION_UP to end)) {
                    val e = MotionEvent.obtain(time, time + (if (action == MotionEvent.ACTION_DOWN) 0L else 30L),
                        action, x * density, 24 * density, 0)
                    try { row.dispatchTouchEvent(e) } finally { e.recycle() }
                }
                shadowOf(Looper.getMainLooper()).idle()
            }
            val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 150 * density, 24 * density, 0)
            row.dispatchTouchEvent(down)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1000))
            down.action = MotionEvent.ACTION_UP
            row.dispatchTouchEvent(down)
            down.recycle()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("select"), actions)
            actions.clear()
            gesture(32, 32)
            gesture(32, 130)
            // The activity may remeasure its content during the long-press traversal.
            val end = kotlin.math.ceil(row.width / density).toInt()
            gesture(end - 32, end - 152)
            assertEquals(listOf("select", "right", "trash"), actions)
            gesture(0, 110)
            gesture(end, end - 110)
            assertEquals("Edge drags cannot click or swipe a message", listOf("select", "right", "trash"), actions)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun cancelledDragCannotActivateAReattachedOrSwipeDisabledRow() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val parent = FrameLayout(activity)
            activity.setContentView(parent)
            val density = activity.resources.displayMetrics.density
            val actions = mutableListOf<String>()
            for (enabled in listOf(true, false)) {
                val row = NativeMessageItemView(activity, NativeColorScheme.fallback(false), intArrayOf(Color.BLUE),
                    onOpen = { actions += "open" }, onSelect = { actions += "select" },
                    onStar = { actions += "star" }, onSeen = { actions += "seen" }, swipe = enabled)
                val message = NativeMessageItemView.Message(0, "Subject", "Sender", "", "", false, false)
                row.bind(message, true, "")
                fun attach() {
                    parent.addView(row, FrameLayout.LayoutParams(-1, -2))
                    parent.measure(View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
                }
                fun touch(action: Int, x: Int) {
                    val event = MotionEvent.obtain(0, 30, action, x * density, 24 * density, 0)
                    try { row.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                attach()
                touch(MotionEvent.ACTION_DOWN, 200)
                touch(MotionEvent.ACTION_MOVE, 100)
                if (enabled) {
                    assertTrue(row.translationX < 0f)
                    parent.removeView(row)
                    attach()
                }
                touch(MotionEvent.ACTION_UP, 100)
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(actions.isEmpty())
                assertEquals(0f, row.translationX, 0f)
                assertFalse(row.isPressed)
                assertTrue(row.findViewById<View>(R.id.message_list_selected).isShown)
                assertFalse(row.findViewById<View>(R.id.message_list_star).isSelected)
                parent.removeView(row)
            }
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun sameIdRebindCancelsOldGestureAndCurrentActionsRemainUsable() {
        val first = Any()
        val second = Any()
        var active: Any = first
        val actions = mutableListOf<String>()
        val old = NativeMessageItemView.Message(0, "First", "Synthetic", "", "", false, false)
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val row = NativeMessageItemView(activity, NativeColorScheme.fallback(false), intArrayOf(Color.BLUE),
                onOpen = { actions.add("open:$it") }, onSelect = { actions.add("select:$it") },
                onStar = { actions.add("star:$it") }, onSeen = { actions.add("seen:$it") })
            val parent = FrameLayout(activity)
            parent.addView(row, FrameLayout.LayoutParams(-1, -1))
            activity.setContentView(parent)
            fun bind(message: NativeMessageItemView.Message, owner: Any) {
                row.bind(message, false, "", owner) { id -> id == 0 && active === owner }
            }
            bind(old, first)
            val density = activity.resources.displayMetrics.density
            val width = (360 * density).toInt()
            val height = (100 * density).toInt()
            parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            parent.layout(0, 0, width, height)
            assertTrue(row.isAttachedToWindow)
            val x = row.width / 2f
            val y = row.height / 2f
            val start = SystemClock.uptimeMillis()
            fun touch(action: Int, position: Float, offset: Long) {
                val event = MotionEvent.obtain(start, start + offset, action, position, y, 0)
                try { event.source = InputDevice.SOURCE_TOUCHSCREEN; row.dispatchTouchEvent(event) }
                finally { event.recycle() }
            }
            touch(MotionEvent.ACTION_DOWN, x, 0)
            touch(MotionEvent.ACTION_MOVE, x - 75 * density, 30)
            assertEquals(-75 * density, row.translationX, .1f)
            touch(MotionEvent.ACTION_MOVE, x - 138 * density, 35)
            assertEquals(-138 * density, row.translationX, .1f)
            touch(MotionEvent.ACTION_MOVE, x - 40 * density, 40)
            assertEquals(-40 * density, row.translationX, .1f)
            bind(old.copy(star = true), first)
            assertTrue("Same-owner presentation must not cancel", row.translationX < 0f)
            active = second
            bind(old.copy(subject = "Second"), second)
            assertEquals(0f, row.translationX, 0f)
            touch(MotionEvent.ACTION_UP, x - 75 * density, 60)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Old gesture must not act on new row", actions.isEmpty())
            assertTrue(row.performClick())
            assertTrue(row.findViewById<View>(R.id.message_list_star).performClick())
            assertEquals(listOf("open:0", "star:0"), actions)
            active = first
            row.performClick()
            row.findViewById<View>(R.id.message_list_star).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("open:0", "star:0"), actions)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
