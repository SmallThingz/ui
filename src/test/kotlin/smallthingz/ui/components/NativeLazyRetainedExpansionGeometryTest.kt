package smallthingz.ui.components

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.View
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeLazyRetainedExpansionGeometryTest {
    private val frameClock = RetainedGeometryTestFrameClock()
    private class Content(context:Context):View(context) {
        override fun onMeasure(w:Int,h:Int) = setMeasuredDimension(MeasureSpec.getSize(w),160)
    }

    @Test fun lazyBodyRetainsThroughReversalAndReleasesExactlyAtTerminal() {
        val controller=Robolectric.buildActivity(Activity::class.java).setup().visible()
        val host=FrameLayout(controller.get())
        controller.get().setContentView(host)
        val created=mutableListOf<View>()
        val retired=mutableListOf<View>()
        val reveal=NativeLazyRetainedExpansion(controller.get(),false,onRetired={retired+=it}){
            Content(controller.get()).also{created+=it}
        }
        host.addView(reveal.view, FrameLayout.LayoutParams(-1,-2))
        fun layout() {
            host.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(640,View.MeasureSpec.EXACTLY))
            host.layout(0,0,360,640)
        }
        fun frame(){frameClock.step();layout()}
        fun until(ready:()->Boolean){val started=System.nanoTime();repeat(180){if(ready())return;frame();assertTrue("real monotonic settlement budget 2.88s",System.nanoTime()-started<=2_880_000_000L)};assertTrue("real lazy panel did not reach pose: height=${reveal.view.height} measured=${reveal.view.measuredHeight} visibility=${reveal.view.visibility} window=${reveal.view.windowVisibility} shown=${reveal.view.isShown} attached=${reveal.view.isAttachedToWindow} acceptsActions=${reveal.acceptsActions}",ready())}
        try {
            controller.visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            layout()
            assertTrue(ValueAnimator.areAnimatorsEnabled())
            assertTrue(reveal.view.isAttachedToWindow)
            assertEquals(View.VISIBLE, reveal.view.windowVisibility)
            frameClock.configure()
            assertTrue(created.isEmpty()&&retired.isEmpty())
            reveal.visible(true,true)
            layout()
            until { reveal.view.height in 64..112 }
            val one=created.single()
            reveal.visible(false,true)
            frame()
            assertTrue(one.parent!=null && retired.isEmpty())
            val before=reveal.view.height
            reveal.visible(true,true);layout()
            assertEquals(before,reveal.view.height)
            until{reveal.acceptsActions&&reveal.view.height==160}
            assertSame(one,created.single())
            assertEquals(1f,one.alpha,0f)
            reveal.visible(false,true)
            until{reveal.view.visibility==View.GONE}
            assertNull(one.parent);assertEquals(listOf(one),retired)
            reveal.visible(true,false);layout()
            val two=created.last();assertNotSame(one,two);assertEquals(2,created.size)
            reveal.close();reveal.close()
            assertNull(two.parent);assertEquals(listOf(one,two),retired)
        }finally {reveal.close();frameClock.restore();controller.pause().stop().destroy()}
    }
    @Test fun retainedPolicyDoesNotReleaseCollapsedBodyUntilOwnerCloses() {
        val controller=Robolectric.buildActivity(Activity::class.java).setup().visible()
        val host=FrameLayout(controller.get())
        controller.get().setContentView(host)
        val retired=mutableListOf<View>()
        var creations=0
        val child=Content(controller.get())
        val reveal=NativeLazyRetainedExpansion(controller.get(),true,releaseWhenCollapsed=false,
            onRetired={retired+=it}) { creations++;child }
        host.addView(reveal.view,FrameLayout.LayoutParams(-1,-2))
        try {
            reveal.visible(false,false)
            assertEquals(1,creations)
            assertNotNull(child.parent);assertTrue(retired.isEmpty())
            reveal.visible(true,false)
            assertEquals(1,creations)
            reveal.close();reveal.close()
            assertEquals(listOf(child),retired);assertNull(child.parent)
        }finally{reveal.close();controller.pause().stop().destroy()}
    }

}
