package smallthingz.ui.email

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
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
