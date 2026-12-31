package smallthingz.ui.components

import android.app.Dialog
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.BackEventCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real attached floating windows, key dispatcher and owner retirement; no personal data. */
@RunWith(AndroidJUnit4::class)
class NativeFloatingDialogTerminalIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun escapeNeedsFocusedUnmodifiedDownAndUpAndDisposesOnce() {
        withDialog { fixture ->
            val dialog = fixture.dialog
            val decor = fixture.decor
            await("Initial motion settled") { fixture.content.alpha == 1f && fixture.content.translationY == 0f }
            val time = SystemClock.uptimeMillis()
            fun key(action: Int, modifiers: Int = 0, flags: Int = 0,
                device: Int = 0, downTime: Long = time) =
                KeyEvent(downTime, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_ESCAPE,
                    0, modifiers, device, 0, flags)
            main {
                // Orphan UP, modified pair and cancelled terminal event never dismiss.
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_UP, flags = KeyEvent.FLAG_TRACKING))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN, KeyEvent.META_SHIFT_ON))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_UP, KeyEvent.META_SHIFT_ON))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_UP, flags = KeyEvent.FLAG_CANCELED))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN, device = 1))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_UP, device = 2, flags = KeyEvent.FLAG_TRACKING))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN))
                dialog.dispatchKeyEvent(key(KeyEvent.ACTION_UP, downTime = time - 1, flags = KeyEvent.FLAG_TRACKING))
                assertEquals(0, fixture.callbacks)
            }

            instrumentation.sendKeySync(key(KeyEvent.ACTION_DOWN))
            var covering: Dialog? = null
            try {
                main {
                    covering = Dialog(fixture.activity).apply {
                        setContentView(View(fixture.activity))
                        show()
                    }
                }
                await("Covering window owns focus") {
                    !decor.hasWindowFocus() && covering?.window?.decorView?.hasWindowFocus() == true
                }
            } finally { main { covering?.dismiss() } }
            await("Original dialog regains focus") { decor.hasWindowFocus() }
            instrumentation.sendKeySync(key(KeyEvent.ACTION_UP))
            val deniedDeadline = SystemClock.uptimeMillis() + 500
            while (SystemClock.uptimeMillis() < deniedDeadline) {
                main {
                    assertEquals(0, fixture.callbacks)
                    assertEquals(1f, fixture.content.alpha, 0f)
                    assertEquals(0f, fixture.content.translationY, 0f)
                }
                SystemClock.sleep(20)
            }

            // Real Android hardware-style dispatch through the focused dialog.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
            await("Escape terminal owner") { fixture.callbacks == 1 }
            main {
                assertTrue("Deferred owner still controls exact disposal", dialog.isShowing)
                dialog.requestDismiss()
                dialog.onBackPressedDispatcher.onBackPressed()
                dialog.dismiss()
                dialog.dismiss()
                assertEquals(1, fixture.callbacks)
                assertEquals(1, fixture.disposals)
            }
        }
    }

    @Test fun predictiveCancellationCanRestartButCommittedBackCannotRedeliver() {
        withDialog { fixture ->
            val dialog = fixture.dialog
            val dispatcher = dialog.onBackPressedDispatcher
            fun event(progress: Float) = BackEventCompat(0f, 0f, progress, BackEventCompat.EDGE_LEFT)
            await("Initial motion settled") { fixture.content.alpha == 1f && fixture.content.translationY == 0f }
            main {
                dispatcher.dispatchOnBackStarted(event(0f))
                dispatcher.dispatchOnBackProgressed(event(.45f))
                assertTrue(fixture.content.translationY < 0f)
                dispatcher.dispatchOnBackCancelled()
            }
            await("Cancelled predictive motion settled") {
                fixture.content.alpha == 1f && fixture.content.translationY == 0f
            }
            main {
                assertEquals(0, fixture.callbacks)
                dispatcher.dispatchOnBackStarted(event(0f))
                dispatcher.dispatchOnBackProgressed(event(.5f))
                dispatcher.onBackPressed()
                // Neither repeated Back, new gesture nor alternate close can reset
                // the admitted commit or start a parallel visibility exit.
                repeat(3) { dispatcher.onBackPressed() }
                dispatcher.dispatchOnBackStarted(event(0f))
                dispatcher.dispatchOnBackProgressed(event(.3f))
                dispatcher.dispatchOnBackCancelled()
                dialog.requestDismiss()
            }
            await("Committed predictive owner exactly once") { fixture.callbacks == 1 }
            main {
                assertTrue(dialog.isShowing)
                repeat(3) { dispatcher.onBackPressed() }
                dialog.requestDismiss()
            }
            // Observe real frame scheduling beyond a second ordinary transition.
            val deadline = SystemClock.uptimeMillis() + 1500
            while (SystemClock.uptimeMillis() < deadline) {
                main { assertEquals(1, fixture.callbacks) }
                SystemClock.sleep(25)
            }
            main {
                dialog.dismiss()
                assertEquals(1, fixture.disposals)
            }
        }
    }

    private class Fixture(val activity: NativeMenuAccessibilityTestActivity) {
        lateinit var dialog: NativeFloatingDialog
        lateinit var decor: View
        lateinit var content: View
        var callbacks = 0
        var disposals = 0
    }

    private fun withDialog(block: (Fixture) -> Unit) {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.context,
            NativeMenuAccessibilityTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            as NativeMenuAccessibilityTestActivity
        val fixture = Fixture(activity)
        var root: View? = null
        var dialog: NativeFloatingDialog? = null
        withRetiringTestActivity(activity, root = { root }, cleanup = { dialog?.dismiss() }) {
            lateinit var anchor: View
            main {
                anchor = View(activity)
                activity.setContentView(FrameLayout(activity).apply {
                    addView(anchor, FrameLayout.LayoutParams(160, 100))
                })
            }
            await("Attached anchor owns focus") { anchor.isLaidOut && anchor.hasWindowFocus() }
            main {
                fixture.dialog = NativeFloatingDialog(anchor, activity.resources.displayMetrics.density,
                    { fixture.callbacks++ }) { context, _, _ ->
                    fixture.content = FrameLayout(context).apply {
                        addView(View(context), FrameLayout.LayoutParams(240, 150))
                    }
                    NativeFloatingDialogContent(fixture.content, bindWindowAccessibility = {},
                        dispose = { fixture.disposals++ })
                }
                dialog = fixture.dialog
                fixture.dialog.show()
                fixture.decor = requireNotNull(fixture.dialog.window).decorView
                root = fixture.decor
            }
            await("Attached floating window owns focus") {
                fixture.decor.isAttachedToWindow && fixture.decor.hasWindowFocus() && fixture.content.isLaidOut
            }
            block(fixture)
        }
    }

    private fun main(block: () -> Unit) {
        var result: Result<Unit>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        checkNotNull(result).getOrThrow()
    }

    private fun await(label: String, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8000
        do {
            var ready = false
            main { ready = predicate() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        fail(label)
    }
}
