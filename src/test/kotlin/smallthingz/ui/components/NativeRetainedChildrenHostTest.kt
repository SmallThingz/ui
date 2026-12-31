package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class NativeRetainedChildrenHostTest {
    private class Attachment : View.OnAttachStateChangeListener {
        var detaches = 0
        var attaches = 0
        override fun onViewAttachedToWindow(view: View) { attaches++ }
        override fun onViewDetachedFromWindow(view: View) { detaches++ }
    }

    private fun assertOrder(parent: LinearLayout, desired: List<View>) {
        assertEquals(desired.size, parent.childCount)
        desired.forEachIndexed { index, view -> assertSame(view, parent.getChildAt(index)) }
    }

    @Test fun optionalFieldDoesNotDetachEditorOrActionRowAndUnchangedBindsDoNothing() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        val surface = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        activity.setContentView(surface)
        owner.visible().windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        val fields = EditText(activity)
        val authentication = View(activity)
        val optional = View(activity)
        val actions = LinearLayout(activity)
        val original = listOf(fields, authentication, actions)
        val watches = original.associateWith { Attachment().also(it::addOnAttachStateChangeListener) }
        try {
            assertTrue(surface.reconcileOwnedChildren(original))
            shadowOf(Looper.getMainLooper()).idle()
            fields.setText("Retained editor")
            fields.setSelection(5)
            assertTrue(fields.requestFocus())
            val originalParams = original.map { it.layoutParams }
            repeat(1_024) {
                assertFalse(surface.reconcileOwnedChildren(original) { _, _ ->
                    fail("Already-owned child must not allocate a new layout parameter")
                    LinearLayout.LayoutParams(-1, -2)
                })
            }
            assertTrue(surface.reconcileOwnedChildren(listOf(fields, authentication, optional, actions)))
            assertOrder(surface, listOf(fields, authentication, optional, actions))
            assertTrue(surface.reconcileOwnedChildren(original))
            assertNull(optional.parent)
            assertOrder(surface, original)
            assertTrue(fields.hasFocus())
            assertEquals("Retained editor", fields.text.toString())
            assertEquals(5, fields.selectionStart)
            original.forEachIndexed { index, child ->
                assertSame(originalParams[index], child.layoutParams)
                assertEquals(0, watches.getValue(child).detaches)
                assertEquals(1, watches.getValue(child).attaches)
            }
        } finally {
            owner.pause().stop().destroy()
        }
    }

    @Test fun orderedRowsKeepFocusAndParamsAcrossMixedReorderInsertRemove() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        val queue = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        activity.setContentView(queue)
        owner.visible().windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        val a = View(activity)
        val b = EditText(activity)
        val c = View(activity)
        val d = View(activity)
        val e = View(activity)
        val inserted = View(activity)
        val before = listOf(a, b, c, d, e)
        val watches = before.associateWith { Attachment().also(it::addOnAttachStateChangeListener) }
        try {
            var paramsCreated = 0
            val factory: (View, Int) -> LinearLayout.LayoutParams = { _, index ->
                paramsCreated++
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = index }
            }
            assertTrue(queue.reconcileOwnedChildren(before, factory))
            assertEquals(5, paramsCreated)
            shadowOf(Looper.getMainLooper()).idle()
            b.setText("Focused download")
            b.setSelection(4)
            assertTrue(b.requestFocus())
            val retained = listOf(a, b, d)
            val oldParams = retained.map { it.layoutParams }
            val after = listOf(d, b, inserted, a)
            assertTrue(queue.reconcileOwnedChildren(after, factory))
            assertOrder(queue, after)
            assertEquals(6, paramsCreated)
            assertNull(c.parent)
            assertNull(e.parent)
            assertEquals(1, watches.getValue(c).detaches)
            assertEquals(1, watches.getValue(e).detaches)
            retained.forEachIndexed { index, child ->
                assertSame(oldParams[index], child.layoutParams)
                assertEquals(0, watches.getValue(child).detaches)
            }
            assertTrue(b.hasFocus())
            assertEquals(4, b.selectionStart)
            assertEquals("Focused download", b.text.toString())
            assertFalse(queue.reconcileOwnedChildren(after, factory))
            assertEquals(6, paramsCreated)
        } finally {
            owner.pause().stop().destroy()
        }
    }

    @Test fun invalidOwnershipDuplicatesAndFactoryFailureAreRejectedBeforeRetirement() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        val surface = LinearLayout(activity)
        val foreignParent = LinearLayout(activity)
        val a = View(activity)
        val b = View(activity)
        val foreign = View(activity)
        val fresh = View(activity)
        foreignParent.addView(foreign)
        activity.setContentView(surface)
        val original = listOf(a, b)
        surface.reconcileOwnedChildren(original)
        val watch = Attachment().also(a::addOnAttachStateChangeListener)
        try {
            assertTrue(runCatching { surface.reconcileOwnedChildren(listOf(a, foreign)) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { surface.reconcileOwnedChildren(listOf(a, a)) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { surface.reconcileOwnedChildren(listOf(surface)) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { surface.reconcileOwnedChildren(listOf(a, fresh)) { _, _ ->
                error("Invalid factory")
            } }.exceptionOrNull() is IllegalStateException)
            assertOrder(surface, original)
            assertSame(foreignParent, foreign.parent)
            assertNull(fresh.parent)
            assertEquals(0, watch.detaches)
        } finally {
            owner.pause().stop().destroy()
        }
    }
}
