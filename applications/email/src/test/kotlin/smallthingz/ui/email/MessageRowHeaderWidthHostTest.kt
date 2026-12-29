package smallthingz.ui.email

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.widget.TextView
import android.view.View
import android.view.ViewGroup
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
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class MessageRowHeaderWidthHostTest {
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun ordinaryMessageGeometryAndOwnerStayStable() = exercise(listOf(360, 720, 360))

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun retainedNativeMessageHeaderKeepsLogicalDateAndBoundedGutters() =
        exercise(listOf(360, 160, 100, 60, 360))

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun recycledPreviewPaintsBothLinesAtLargeFontAndMirrorsItsActionTargets() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val flags = activity.applicationInfo.flags
        try {
            activity.applicationInfo.flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            for (rtl in listOf(false, true)) {
                val context = activity.createConfigurationContext(Configuration(activity.resources.configuration).apply {
                    fontScale = 1.6f
                    setLayoutDirection(if (rtl) Locale("ar") else Locale.ENGLISH)
                })
                val row = NativeMessageItemView(context, NativeColorScheme.fallback(false), intArrayOf(Color.BLUE),
                    onOpen = {}, onSelect = {}, onStar = {}, onSeen = {}, previewLines = 2)
                row.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                activity.setContentView(row)
                val preview = row.findViewById<TextView>(R.id.message_list_preview)
                val avatar = row.findViewById<View>(R.id.message_list_avatar)
                val star = row.findViewById<View>(R.id.message_list_star)
                val message = NativeMessageItemView.Message(0, "Subject", "Sender", "", "", false, false)
                fun bind(lines: Int) {
                    val sample = when (lines) { 0 -> ""; 1 -> "Hi"; else -> "Visible preview words ".repeat(12) }
                    row.bind(message.copy(preview = sample, star = lines == 2, answered = lines == 2), lines == 1, "12:30")
                    val width = (320 * context.resources.displayMetrics.density).toInt()
                    row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    row.layout(0, 0, width, row.measuredHeight)
                    assertEquals(if (rtl) width - avatar.width else 0, avatar.left)
                    assertEquals(if (rtl) 0 else width - star.width, star.left)
                    assertEquals(lines == 1, avatar.isSelected)
                    assertEquals(lines == 2, star.isSelected)
                    assertEquals(lines == 2, row.findViewById<View>(R.id.message_list_status).isShown)
                    assertEquals(lines > 0, preview.isShown)
                    if (lines == 0) return
                    assertEquals(lines, preview.lineCount)
                    val bounds = Rect(0, 0, preview.width, preview.height)
                    row.offsetDescendantRectToMyCoords(preview, bounds)
                    assertTrue(Rect(0, 0, width, row.height).contains(bounds))
                    val bitmap = Bitmap.createBitmap(preview.width, preview.height, Bitmap.Config.ARGB_8888)
                    try {
                        preview.draw(Canvas(bitmap))
                        val layout = preview.layout
                        val top = preview.baseline - layout.getLineBaseline(0)
                        repeat(lines) { line ->
                            val start = maxOf(0, top + layout.getLineTop(line))
                            val end = minOf(preview.height, top + layout.getLineBottom(line))
                            assertTrue("No preview ink on line $line, rtl=$rtl", (start until end).any { y ->
                                (0 until bitmap.width).any { x -> Color.alpha(bitmap.getPixel(x, y)) != 0 }
                            })
                        }
                    } finally { bitmap.recycle() }
                }
                bind(2)
                val tall = row.height
                bind(1)
                assertTrue(row.height < tall)
                bind(0)
                bind(2)
                assertEquals(tall, row.height)
            }
        } finally {
            activity.applicationInfo.flags = flags
            controller.pause().stop().destroy()
        }
    }

    private fun exercise(widths: List<Int>) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            activity.applicationInfo.flags = activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            val owner = Any()
            val actions = mutableListOf<String>()
            val message = NativeMessageItemView.Message(7, "Synthetic subject", "Synthetic sender",
                "sender@example.invalid", "Synthetic preview", false, false, answered = true,
                forwarded = true, attachments = true, threadCount = 12345, account = "fixture@example.invalid")
            for (rtl in listOf(false, true)) for (scale in listOf(1f, 1.6f)) {
                val config = Configuration(activity.resources.configuration).apply {
                    fontScale = scale
                    setLayoutDirection(if (rtl) Locale("ar") else Locale.ENGLISH)
                }
                val context = activity.createConfigurationContext(config)
                val row = NativeMessageItemView(context, NativeColorScheme.fallback(false), intArrayOf(Color.BLUE),
                    onOpen = { actions += "open:$it" }, onSelect = { actions += "select:$it" },
                    onStar = { actions += "star:$it" }, onSeen = {}, unified = true)
                row.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                activity.setContentView(row)
                row.bind(message, false, "Wednesday 11:59 PM", owner) { it == 7 }
                val date = row.findViewById<View>(R.id.message_list_date)
                val title = row.findViewById<View>(R.id.message_list_first_line)
                val header = date.parent as ViewGroup
                header.layoutDirection = row.layoutDirection
                val density = context.resources.displayMetrics.density
                assertEquals(scale, context.resources.configuration.fontScale, .001f)
                val normal = mutableListOf<String>()
                for (widthDp in widths) {
                    val width = (widthDp * density).toInt()
                    row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    row.layout(0, 0, width, row.measuredHeight)
                    assertTrue(row.isAttachedToWindow)
                    assertEquals(row.layoutDirection, header.layoutDirection)
                    val children = (0 until header.childCount).map { header.getChildAt(it) }
                        .filter { it.visibility != View.GONE }
                    assertEquals(6, children.size)
                    val label = "rtl=$rtl scale=$scale width=$widthDp header=${header.width}"
                    for (child in children) {
                        assertTrue("$label id=${child.id} outside: ${child.left}..${child.right}",
                            child.left >= header.paddingLeft && child.right <= header.width - header.paddingRight &&
                                child.left <= child.right)
                    }
                    val nonEmpty = children.filter { it.width > 0 }.sortedBy { it.left }
                    for ((a, b) in nonEmpty.zipWithNext())
                        assertTrue("$label overlapping ${a.id} and ${b.id}", a.right <= b.left)
                    if (rtl) assertEquals("$label logical trailing timestamp", header.paddingLeft, date.left)
                    else assertEquals("$label logical trailing timestamp", header.width - header.paddingRight, date.right)
                    if (widthDp == 360) {
                        assertTrue("$label useful normal text", title.width > 0 && date.width > 0)
                        normal += children.joinToString(" ") { "${it.id}:${it.left}-${it.right}:${it.top}-${it.bottom}" }
                    }
                }
                assertEquals("Wide layout must be restored after narrow measurements", normal[0], normal[1])
                println("MAIL_ROW_WIDE rtl=$rtl scale=$scale ${normal[0]}")
                assertTrue(row.performClick())
                assertTrue(row.findViewById<View>(R.id.message_list_star).performClick())
            }
            assertEquals(List(4) { listOf("open:7", "star:7") }.flatten(), actions)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
