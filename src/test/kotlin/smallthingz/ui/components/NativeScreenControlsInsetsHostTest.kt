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
import smallthingz.ui.common.ScreenControls

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeScreenControlsInsetsHostTest {
    private fun insets(bottom: Int = 40) = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(1, 2, 3, 4))
        .setVisible(WindowInsetsCompat.Type.systemBars(), true)
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
        .setVisible(WindowInsetsCompat.Type.ime(), bottom > 0)
        .build()

    @Test fun screenControlsOwnsOneRootAndReplacesItWithoutPaddingAccumulation() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        val ui = ScreenControls(activity, NativeThemeMode.SYSTEM)
        val first = FrameLayout(activity).apply { setPadding(10, 20, 30, 40) }
        val second = FrameLayout(activity).apply { setPadding(5, 6, 7, 8) }
        try {
            ui.install(first)
            controller.visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            ViewCompat.dispatchApplyWindowInsets(first, insets())
            assertEquals(11, first.paddingLeft)
            assertEquals(80, first.paddingBottom)
            // Reinstalling the same owned content keeps the original baseline
            // and attachment; no transient reset or focus disruption.
            var detaches = 0
            first.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) { detaches++ }
            })
            val parent = first.parent
            ui.install(first)
            assertSame(parent, first.parent)
            assertEquals(0, detaches)
            assertEquals(11, first.paddingLeft)
            assertEquals(80, first.paddingBottom)
            ViewCompat.dispatchApplyWindowInsets(first, insets())
            assertEquals(80, first.paddingBottom)
            ui.install(second)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(10, 20, 30, 40), listOf(first.paddingLeft, first.paddingTop, first.paddingRight, first.paddingBottom))
            ViewCompat.dispatchApplyWindowInsets(second, insets())
            repeat(5) { ViewCompat.dispatchApplyWindowInsets(second, insets()) }
            assertEquals(listOf(6, 8, 10, 48), listOf(second.paddingLeft, second.paddingTop, second.paddingRight, second.paddingBottom))
            ui.close()
            assertEquals(listOf(5, 6, 7, 8), listOf(second.paddingLeft, second.paddingTop, second.paddingRight, second.paddingBottom))
        } finally {
            ui.close()
            controller.pause().stop().destroy()
        }
    }
}
