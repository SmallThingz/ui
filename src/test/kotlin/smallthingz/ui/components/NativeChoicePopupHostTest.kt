package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.common.NativeChoicePopup
import smallthingz.ui.text.view.ParagraphView

/** Real framework sub-panel and actual popup row input in a paused host window.
 * Host focus events are explicitly delivered through ActivityController; device
 * WindowManager routing/physical timing is covered separately by AndroidTest. */
@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35],qualifiers="w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeChoicePopupHostTest {
    private fun frameUntil(label: String, ready: () -> Boolean) {
        repeat(75) {
            if (ready()) return
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        assertTrue(label,ready())
    }
    private fun exact(v: Int) = View.MeasureSpec.makeMeasureSpec(v,View.MeasureSpec.EXACTLY)
    private fun menu(): NativePopupMenu<*>? = WindowInspector.getGlobalWindowViews()
        .filterIsInstance<NativePopupMenu<*>>().singleOrNull { it.isAttachedToWindow }
    private fun panel(m: NativePopupMenu<*>) = m.getChildAt(0) as NativeAnchoredMenuPanel
    private fun rows(m: NativePopupMenu<*>) = (panel(m).getChildAt(0) as NativeMenuContent<*>).column.rows
    private fun tap(m: NativePopupMenu<*>, row: NativeMenuRowView<*>) {
        val leaf=row.getChildAt(0)
        val origin=IntArray(2).also(m::getLocationOnScreen)
        val point=IntArray(2).also(leaf::getLocationOnScreen)
        val x=point[0]-origin[0]+leaf.width/2f;val y=point[1]-origin[1]+leaf.height/2f
        val start=SystemClock.uptimeMillis()
        for(action in intArrayOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,x,y,0).apply { source=InputDevice.SOURCE_TOUCHSCREEN }
            try { assertTrue(m.dispatchTouchEvent(event)) } finally { event.recycle() }
        }
    }
    @Test fun actualAnchoredRowsAcceptOnceAfterHostFocusReturnsAndRejectDetachedOwner() {
        val controller=Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity=controller.get();val theme=ControlTheme.resolve(activity)
        val host=FrameLayout(activity);val top=NativeSettingsRow(activity,theme.palette.settingsControls).apply { bind("Message preview",value="2 lines") }
        val bottom=NativeSettingsRow(activity,theme.palette.settingsControls).apply { bind("Backup") }
        host.addView(top,FrameLayout.LayoutParams(-1,52,Gravity.TOP).apply { topMargin=64 })
        host.addView(bottom,FrameLayout.LayoutParams(-1,52,Gravity.BOTTOM).apply { bottomMargin=64 })
        activity.setContentView(host);controller.visible().windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle();host.measure(exact(360),exact(640));host.layout(0,0,360,640)
        assertTrue(top.hasWindowFocus() && bottom.hasWindowFocus() && top.isAttachedToWindow && bottom.isAttachedToWindow)
        val owner=NativeChoicePopup(theme) { host.isAttachedToWindow }
        val accepted=mutableListOf<Int>();var terminal=0
        fun open(anchor:View,names:List<String>,selected:Int):NativePopupMenu<*> {
            assertTrue(owner.show(anchor,NativeMenuChoices(selected,names.indices.toList()){names[it]},onTerminal={terminal++}) {
                assertTrue("Accepted value requires actual current host focus",anchor.hasWindowFocus())
                accepted+=it
            })
            frameUntil("Actual framework popup window and rows must attach") {
                menu()?.let { m -> rows(m).size==names.size && rows(m).all { it.width>0&&it.height>0 } && panel(m).alpha==1f && panel(m).scaleX==1f }==true
            }
            val opened=checkNotNull(menu());val actual=rows(opened)
            assertEquals(names,actual.map{(it.getChildAt(0) as ParagraphView).getText().toString()})
            assertEquals(names.indices.map{it==selected},actual.map{it.createAccessibilityNodeInfo().isSelected})
            val anchorY=IntArray(2).also(anchor::getLocationOnScreen)[1]
            val panelY=IntArray(2).also(panel(opened)::getLocationOnScreen)[1]
            if(anchor===top) assertTrue(panelY>=anchorY+anchor.height)
            else assertTrue(panelY+panel(opened).height<=anchorY)
            return opened
        }
        fun acceptWithoutFocus(anchor:View,m:NativePopupMenu<*>,index:Int) {
            controller.windowFocusChanged(false)
            assertFalse(anchor.hasWindowFocus())
            m.dispatchWindowFocusChanged(true)
            tap(m,rows(m)[index])
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(anchor.hasWindowFocus())
        }
        try {
            val ordinary=open(top,listOf("1 line","2 lines","3 lines"),1)
            acceptWithoutFocus(top,ordinary,2)
            assertTrue(accepted.isEmpty())
            controller.windowFocusChanged(true)
            frameUntil("Exact accepted value and terminal host cleanup") { accepted==listOf(2) && terminal==1&&!owner.isShowing }
            val backup=open(bottom,listOf("Back up encrypted JSON","Back up JSON","Restore","Review MySync connection"),-1)
            acceptWithoutFocus(bottom,backup,0)
            assertEquals(listOf(2),accepted)
            controller.windowFocusChanged(true)
            frameUntil("Exact encrypted first command") { accepted==listOf(2,0)&&terminal==2&&!owner.isShowing }
            val stale=open(bottom,listOf("Back up encrypted JSON","Back up JSON","Restore","Review MySync connection"),-1)
            acceptWithoutFocus(bottom,stale,1)
            host.removeView(bottom);controller.windowFocusChanged(true)
            frameUntil("Detached owner terminal only") { terminal==3&&!owner.isShowing }
            assertEquals(listOf(2,0),accepted)
        } finally {
            owner.close();controller.pause().stop().destroy();shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
