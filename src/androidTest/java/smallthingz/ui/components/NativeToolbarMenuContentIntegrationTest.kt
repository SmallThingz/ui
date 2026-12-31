package smallthingz.ui.components

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

/** Attached neutral menu projection: synthetic art and actions, no package or product data. */
@RunWith(AndroidJUnit4::class)
class NativeToolbarMenuContentIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    @Test fun iconOnlyStripAndOriginalColorAppArtKeepAccessibleActionsAndScroll() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var content: NativeToolbarMenuContent
        var owned: NativeToolbarMenuContent? = null
        val callbacks = mutableListOf<String>()
        try {
            onMain {
                content = NativeToolbarMenuContent(activity, Density(activity.resources.displayMetrics.density),
                    createFontFamilyResolver(activity), NativeColorScheme.fallback(false), NativeUiAppearance.Default,
                    NativeToolbarMenuModel(actions = listOf(
                        NativeToolbarMenuAction("reload", "Reload", ColorDrawable(Color.RED)),
                        NativeToolbarMenuAction("share", "Share", ColorDrawable(Color.BLUE), enabled = false)) + (0..4).map { NativeToolbarMenuAction("extra$it", "Extra $it", ColorDrawable(Color.CYAN)) },
                        summary = NativeToolbarMenuRow(null, "https://fixture.invalid/long/synthetic-origin", titleLtr = true),
                        rows = listOf(NativeToolbarMenuRow("app", "Synthetic app", icon = ColorDrawable(Color.MAGENTA),
                            applicationIcon = true)) + (0..35).map { NativeToolbarMenuRow("row$it", "Fixture $it") }),
                    { callbacks.add(it) })
                owned = content
                content.layoutDirection = View.LAYOUT_DIRECTION_RTL
                val inset = FrameLayout(activity)
                inset.addView(content, FrameLayout.LayoutParams((232 * activity.resources.displayMetrics.density + .5f).toInt(), -1))
                activity.setContentView(inset)
            }
            await { content.isLaidOut && content.hasWindowFocus() }
            onMain {
                val views = descendants(content).toList()
                val reload = views.filterIsInstance<NativeMaterialButtonView>().single { it.contentDescription == "Reload" }
                val share = views.filterIsInstance<NativeMaterialButtonView>().single { it.contentDescription == "Share" }
                assertNull(reload.label.parent); assertNull(share.label.parent)
                assertEquals("Reload", reload.tooltipText.toString())
                assertEquals("Reload", requireNotNull(reload.createAccessibilityNodeInfo()).contentDescription.toString())
                assertTrue(reload.isEnabled); assertFalse(share.isEnabled)
                val art = views.filterIsInstance<ImageView>().single {
                    (it.drawable as? ColorDrawable)?.color == Color.MAGENTA
                }
                assertNull(art.imageTintList)
                assertEquals(Color.MAGENTA, (art.drawable as ColorDrawable).color)
                val app = views.filterIsInstance<NativeMaterialButtonView>().single { it.label.getText().toString() == "Synthetic app" }
                assertTrue(app.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null))
                assertEquals(listOf("app"), callbacks)
                assertTrue(reload.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null))
                assertEquals(listOf("app", "reload"), callbacks)
                assertFalse(share.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null))
                val strip = content.getChildAt(0) as HorizontalScrollView
                val scroll = content.getChildAt(1) as ScrollView
                assertTrue(strip.getChildAt(0).width > strip.width)
                val origin = views.filterIsInstance<NativeSettingsRow>().single { it.titleView.text.toString().startsWith("https://fixture.invalid/") }
                assertEquals(View.TEXT_DIRECTION_LTR, origin.titleView.textDirection)
                scroll.scrollTo(0, 100)
                val y = scroll.scrollY
                assertTrue(y > 0)
                content.position(NativeToolbarPopupSide.ABOVE)
                assertSame(scroll, content.getChildAt(0)); assertSame(strip, content.getChildAt(1))
                assertEquals(y, scroll.scrollY)
                content.position(NativeToolbarPopupSide.BELOW)
                assertSame(strip, content.getChildAt(0)); assertSame(scroll, content.getChildAt(1))
                assertEquals(y, scroll.scrollY)
                content.close()
                reload.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null)
                assertEquals(listOf("app", "reload"), callbacks)
            }
        } finally { onMain { owned?.close(); activity.finish() } }
    }
    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }
    private fun onMain(action: () -> Unit) {
        var result: Result<Unit>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        checkNotNull(result).getOrThrow()
    }
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        do { var ready = false; onMain { ready = condition() }; if (ready) return; SystemClock.sleep(20) }
        while (SystemClock.uptimeMillis() < deadline)
        fail("Actual menu content did not attach")
    }
}
