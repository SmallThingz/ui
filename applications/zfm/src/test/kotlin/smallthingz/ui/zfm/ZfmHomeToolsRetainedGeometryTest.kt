package smallthingz.ui.zfm

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.components.NativeRetainedHeightPanel
import smallthingz.ui.components.RetainedGeometryTestFrameClock

/** Actual shared FM home-tools owner with bottom-aligned content, real framework frame delivery. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ZfmHomeToolsRetainedGeometryTest {
    private class Body(context: Context) : View(context) {
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            setMeasuredDimension(width, if (width < 320) 200 else 128)
        }
    }
    @Test fun bottomAndTopBrowsingDirectionsKeepOpaqueOwnedChildrenAcrossRealResizeAndReverse() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        val host = FrameLayout(activity)
        val clock = RetainedGeometryTestFrameClock()
        val prior = ValueAnimator.getDurationScale()
        val setter = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType).apply { isAccessible = true }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            activity.setContentView(host)
            controller.visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
            host.layout(0,0,360,600)
            setter.invoke(null,1f)
            assertTrue(host.isAttachedToWindow && host.isShown && ValueAnimator.areAnimatorsEnabled())
            clock.configure()
            for (bottomFirst in listOf(true,false)) {
                val toggle = object: View(activity) {
                    override fun onMeasure(w:Int,h:Int) { setMeasuredDimension(MeasureSpec.getSize(w),48) }
                }
                val body = Body(activity)
                val tools = ZfmHomeToolsLayout(activity,toggle,body,false,scope)
                val panel = tools.getChildAt(1) as NativeRetainedHeightPanel
                host.addView(tools,FrameLayout.LayoutParams(-1,-2))
                fun layout(width:Int) {
                    tools.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                    tools.layout(0,0,width,tools.measuredHeight)
                    assertSame(body,panel.getChildAt(0));assertTrue(body.isAttachedToWindow)
                    assertEquals(1f,body.alpha,0f)
                    assertEquals(panel.height,body.bottom)
                    assertEquals(48+panel.height,tools.height)
                    if (bottomFirst) { assertEquals(0,panel.top);assertEquals(panel.bottom,toggle.top) }
                    else { assertEquals(0,toggle.top);assertEquals(toggle.bottom,panel.top) }
                }
                fun frame(width:Int) { clock.step();layout(width) }
                fun until(width:Int, condition:()->Boolean) {
                    repeat(180) { if (condition()) return;frame(width) }
                    assertTrue("Actual retained section failed bounded settlement",condition())
                }
                try {
                    tools.bindDirection(bottomFirst)
                    tools.layoutDirection=if(bottomFirst)View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_RTL
                    layout(360)
                    assertEquals(0,panel.height);assertFalse(panel.acceptsActions)
                    tools.setExpanded(true);layout(360)
                    until(360) { panel.height in 1 until 128 }
                    val before=panel.height
                    tools.setExpanded(false);layout(360)
                    assertEquals(before,panel.height);assertFalse(panel.acceptsActions)
                    tools.setExpanded(true);layout(360)
                    assertEquals(before,panel.height)
                    // Actual width-dependent body changes in the very same framework frame.
                    layout(300)
                    assertEquals(before,panel.height);assertEquals(200,body.measuredHeight)
                    assertEquals(300,body.measuredWidth);assertEquals(0,body.left)
                    until(300) { panel.height==200 && panel.acceptsActions }
                    tools.setExpanded(false);until(300) { panel.visibility==View.GONE }
                    layout(300);assertEquals(0,panel.height);assertFalse(panel.acceptsActions)
                    tools.setExpanded(true);layout(300);until(300) { panel.height==200 && panel.acceptsActions }
                    assertSame(body,panel.getChildAt(0));assertTrue(body.isAttachedToWindow)
                } finally { tools.close();host.removeView(tools) }
            }
        } finally {
            clock.restore();scope.cancel();controller.pause().stop().destroy();shadowOf(Looper.getMainLooper()).idle();setter.invoke(null,prior)
        }
    }
}
