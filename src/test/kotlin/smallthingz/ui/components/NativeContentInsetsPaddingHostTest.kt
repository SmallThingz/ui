package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeContentInsetsPaddingHostTest {
    private fun insets(bottom: Int = 40) = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(1, 2, 3, 4))
        .setVisible(WindowInsetsCompat.Type.systemBars(), true)
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
        .setVisible(WindowInsetsCompat.Type.ime(), bottom > 0)
        .build()

    @Test fun attachedScreenAddsToBaselineAndRetiresWithoutRepeatedPadding() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        val view = object : FrameLayout(activity) {
            var writes = 0
            override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
                writes++
                super.setPadding(left, top, right, bottom)
            }
        }
        activity.setContentView(view)
        controller.visible().windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(view.isAttachedToWindow)
        view.setPadding(10, 20, 30, 40)
        val owned = NativeContentInsetsPadding(view)
        try {
            ViewCompat.dispatchApplyWindowInsets(view, insets())
            assertEquals(listOf(11, 22, 33, 80), listOf(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom))
            val count = view.writes
            repeat(1_024) { ViewCompat.dispatchApplyWindowInsets(view, insets()) }
            assertEquals("same insets must not request another padding/layout write", count, view.writes)
            ViewCompat.dispatchApplyWindowInsets(view, insets(0))
            assertEquals(44, view.paddingBottom)
            owned.close()
            assertEquals(listOf(10, 20, 30, 40), listOf(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom))
            val retired = view.writes
            ViewCompat.dispatchApplyWindowInsets(view, insets())
            assertEquals(retired, view.writes)
        } finally {
            owned.close()
            controller.pause().stop().destroy()
        }
    }

    @Test fun relativeBaselineAndOptOutImeAndNewOwnerPaddingSurvive() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        val flags = activity.applicationInfo.flags
        activity.applicationInfo.flags = flags or android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL
        val view = FrameLayout(activity)
        activity.setContentView(view)
        controller.visible().windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        view.layoutDirection = View.LAYOUT_DIRECTION_RTL
        assertEquals(View.LAYOUT_DIRECTION_RTL, view.layoutDirection)
        view.setPaddingRelative(10, 20, 30, 40)
        val owned = NativeContentInsetsPadding(view, WindowInsetsCompat.Type.systemBars())
        try {
            ViewCompat.dispatchApplyWindowInsets(view, insets())
            assertEquals(13, view.paddingStart)
            assertEquals(31, view.paddingEnd)
            assertEquals(44, view.paddingBottom)
            view.layoutDirection = View.LAYOUT_DIRECTION_LTR
            ViewCompat.dispatchApplyWindowInsets(view, insets())
            assertEquals(11, view.paddingStart)
            assertEquals(33, view.paddingEnd)
            assertEquals(44, view.paddingBottom)
            view.setPaddingRelative(7, 8, 9, 10)
            owned.close()
            assertEquals(listOf(7, 8, 9, 10), listOf(view.paddingStart, view.paddingTop, view.paddingEnd, view.paddingBottom))
        } finally {
            owned.close()
            activity.applicationInfo.flags = flags
            controller.pause().stop().destroy()
        }
    }
}
